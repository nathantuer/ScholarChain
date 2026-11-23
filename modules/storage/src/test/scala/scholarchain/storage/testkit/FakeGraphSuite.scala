package scholarchain.storage.testkit

import java.nio.charset.StandardCharsets

import munit.FunSuite
import scholarchain.core.ids.IdEncoding
import scholarchain.storage.contract.GraphContractSuite
import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.uri.S3Location

/** The graph contract on the fake. */
class FakeGraphContractSuite extends GraphContractSuite {
  def newFixture(): (ObjectStore, GraphBulkLoader) = {
    val s = new FakeObjectStore
    (s, new FakeGraph(s))
  }
  def bucket: String = "example-graph-bucket"
}

/** Fake-only Neptune behaviour (sections 3.1, 3.2, 3.6). */
class FakeGraphSuite extends FunSuite {

  private val bucket = "example-graph-bucket"
  private val run = "run1:00000000-0000-4000-8000-0000000000c1"
  private val ra = "r1:orcid:0000-0002-1825-0097"
  private val rb = "r1:orcid:0000-0001-5109-3700"

  private def fixture(): (FakeObjectStore, FakeGraph) = {
    val s = new FakeObjectStore
    (s, new FakeGraph(s))
  }

  private def put(s: FakeObjectStore, key: String, text: String): String = {
    val b = text.getBytes(StandardCharsets.UTF_8)
    val l = S3Location(bucket, key)
    s.putIfAbsent(l, b, IdEncoding.sha256Hex(b), run)
    l.render
  }

  private def req(src: String, replace: Boolean = true) = {
    val r = LoaderRequest.forFile(src, "arn:aws:iam::000000000000:role/x", "us-east-2", "LOW")
    if (replace) r else r.copy(updateSingleCardinalityProperties = "FALSE")
  }

  private val vertices =
    s"~id,~label,displayName:String(single)\n$ra,Researcher,Ada\n$rb,Researcher,Grace\n"
  private val edge = s"~id,~from,~to,~label,w:String\nge1:e1,$rb,$ra,COAUTHORED_WITH,w1\n"

  private def status(g: FakeGraph, id: String) = g.loadStatus(id, 1).toOption.get

  test("LoaderRequest.forFile sets the section 3.1 parameters") {
    assertEquals(
      req("s3://b/k"),
      LoaderRequest(
        "s3://b/k",
        "csv",
        "arn:aws:iam::000000000000:role/x",
        "us-east-2",
        "NEW",
        "TRUE",
        "LOW",
        "TRUE",
        "TRUE"
      )
    )
  }

  test("~id upsert: a reload changes nothing and counts every row as a duplicate") {
    val (s, g) = fixture()
    val v = put(s, "g/v.csv", vertices)
    val e = put(s, "g/e.csv", edge)
    g.startLoad(req(v)); g.startLoad(req(e))
    val before = g.snapshot
    val rv = status(g, g.startLoad(req(v)).toOption.get)
    val re = status(g, g.startLoad(req(e)).toOption.get)
    assertEquals(g.snapshot, before)
    assertEquals((rv.totalRecords, rv.totalDuplicates), (2L, 2L))
    assertEquals((re.totalRecords, re.totalDuplicates), (1L, 1L))
    assertEquals(before.vertices.keySet, Set(ra, rb))
    assertEquals(
      before.edges("ge1:e1"),
      FakeEdge("ge1:e1", "COAUTHORED_WITH", rb, ra, Map("w" -> "w1"))
    )
  }

  test("a changed single value is replaced with updateSingleCardinalityProperties = TRUE") {
    val (s, g) = fixture()
    g.startLoad(req(put(s, "g/v.csv", vertices)))
    g.startLoad(
      req(put(s, "g/v2.csv", s"~id,~label,displayName:String(single)\n$ra,Researcher,Ada L\n"))
    )
    assertEquals(g.snapshot.vertices(ra).properties, Map("displayName" -> "Ada L"))
  }

  test("a changed single value fails SINGLE_CARDINALITY_VIOLATION with FALSE") {
    val (s, g) = fixture()
    g.startLoad(req(put(s, "g/v.csv", vertices)))
    val st = status(
      g,
      g.startLoad(
        req(put(s, "g/v2.csv", s"~id,~label,displayName\n$ra,Researcher,X\n"), replace = false)
      ).toOption
        .get
    )
    assertEquals(st.status, LoaderJobStatus.Failed)
    assertEquals(st.errors.map(_.errorCode), Vector("SINGLE_CARDINALITY_VIOLATION"))
  }

  test("an empty cell is absent and does not remove a loaded value") {
    val (s, g) = fixture()
    g.startLoad(req(put(s, "g/v.csv", vertices)))
    g.startLoad(
      req(put(s, "g/v2.csv", s"~id,~label,displayName:String(single)\n$ra,Researcher,\n"))
    )
    assertEquals(g.snapshot.vertices(ra).properties, Map("displayName" -> "Ada"))
  }

  test("an edge ~id reused with other endpoints fails ID_ASSIGNED_TO_MULTIPLE_EDGES") {
    val (s, g) = fixture()
    g.startLoad(req(put(s, "g/v.csv", vertices)))
    g.startLoad(req(put(s, "g/e.csv", edge)))
    val st = status(
      g,
      g.startLoad(
        req(put(s, "g/e2.csv", s"~id,~from,~to,~label\nge1:e1,$ra,$rb,COAUTHORED_WITH\n"))
      ).toOption
        .get
    )
    assertEquals(st.errors.map(_.errorCode), Vector("ID_ASSIGNED_TO_MULTIPLE_EDGES"))
  }

  test("a vertex ~id with another label fails LABEL_CONFLICT") {
    val (s, g) = fixture()
    g.startLoad(req(put(s, "g/v.csv", vertices)))
    val st = status(g, g.startLoad(req(put(s, "g/w.csv", s"~id,~label\n$ra,Work\n"))).toOption.get)
    assertEquals(st.errors.map(_.errorCode), Vector("LABEL_CONFLICT"))
  }

  test("failOnError: rows before the failing row persist (no rollback)") {
    val (s, g) = fixture()
    g.startLoad(req(put(s, "g/v.csv", vertices)))
    val mixed = s"~id,~from,~to,~label\nge1:ok,$ra,$rb,AUTHORED\nge1:bad,$ra,r1:none,AUTHORED\n"
    val st = status(g, g.startLoad(req(put(s, "g/m.csv", mixed))).toOption.get)
    assertEquals(st.status, LoaderJobStatus.Failed)
    assertEquals(st.insertErrors, 1L)
    assertEquals(g.snapshot.edges.keySet, Set("ge1:ok"))
  }

  test("parsing errors: no ~id header, a short row, an empty file, a BOM") {
    val (s, g) = fixture()
    val cases = Vector(
      "g/p1.csv" -> "id,~label\nx,Researcher\n",
      "g/p2.csv" -> s"~id,~label\n$ra\n",
      "g/p3.csv" -> "",
      "g/p4.csv" -> s"﻿~id,~label\n$ra,Researcher\n"
    )
    cases.foreach { (k, text) =>
      val st = status(g, g.startLoad(req(put(s, k, text))).toOption.get)
      assertEquals(st.errors.map(_.errorCode), Vector("PARSING_ERROR"), k)
      assertEquals(st.parsingErrors, 1L, k)
    }
  }

  test("a source is a key prefix: s3://b/a also loads a/bc and ab (section 3.1)") {
    val (s, g) = fixture()
    put(s, "p/a", vertices)
    put(s, "p/ab", s"~id,~label\nr1:orcid:0000-0003-1415-9269,Researcher\n")
    val st = status(g, g.startLoad(req(s"s3://$bucket/p/a")).toOption.get)
    assertEquals(st.totalRecords, 3L)
    assertEquals(g.snapshot.vertices.size, 3)
  }

  test("a prefix with no object fails NO_SOURCE_FILES") {
    val (_, g) = fixture()
    val st = status(g, g.startLoad(req(s"s3://$bucket/none")).toOption.get)
    assertEquals(st.errors.map(_.errorCode), Vector("NO_SOURCE_FILES"))
  }

  test("a source listing error fails the load with S3_ACCESS_DENIED_ERROR") {
    val (s, g) = fixture()
    s.injector.inject(
      FakeObjectStore.Ops.List,
      InjectedFailure(StoreError(ErrorClass.Authorization, "AccessDenied", "denied", Some(403)))
    )
    val st = status(g, g.startLoad(req(s"s3://$bucket/g/v.csv")).toOption.get)
    assertEquals(st.errors.map(_.errorCode), Vector("S3_ACCESS_DENIED_ERROR"))
  }

  test("vertex files load before edge files within one request") {
    val (s, g) = fixture()
    put(s, "q/0-edges.csv", edge)
    put(s, "q/1-vertices.csv", vertices)
    val st = status(g, g.startLoad(req(s"s3://$bucket/q/")).toOption.get)
    assertEquals(st.status, LoaderJobStatus.Completed)
  }

  test("polls in progress, then the terminal status; error pages after the first are empty") {
    val (s, g) = fixture()
    g.setPollsInProgress(2)
    val id =
      g.startLoad(req(put(s, "g/v.csv", "~id,~label\nr1:x,Researcher\n" + "bad\n"))).toOption.get
    assertEquals(status(g, id).status, LoaderJobStatus.InProgress)
    assertEquals(status(g, id).status, LoaderJobStatus.InProgress)
    assertEquals(status(g, id).status, LoaderJobStatus.Failed)
    assertEquals(g.loadStatus(id, 2).map(_.errors), Right(Vector.empty))
    assertEquals(g.loadStatus(id, 0).left.map(_.code), Left("INVALID_PAGE"))
  }

  test("a scripted status ends the next load of the source and applies nothing") {
    val (s, g) = fixture()
    val v = put(s, "g/v.csv", vertices)
    g.scriptStatus(v, LoaderJobStatus.S3ReadError)
    assertEquals(status(g, g.startLoad(req(v)).toOption.get).status, LoaderJobStatus.S3ReadError)
    assertEquals(g.snapshot.vertices, Map.empty)
    assertEquals(status(g, g.startLoad(req(v)).toOption.get).status, LoaderJobStatus.Completed)
  }

  test("an ambiguous StartLoaderJob (applied) starts a load that listLoads shows") {
    val (s, g) = fixture()
    val v = put(s, "g/v.csv", vertices)
    val amb = StoreError(ErrorClass.NeptuneLoadAmbiguous, "Timeout", "client timeout", None)
    g.injector.inject(FakeGraph.Ops.StartLoad, InjectedFailure(amb, applied = true))
    assertEquals(g.startLoad(req(v)), Left(amb))
    val listed = g.listLoads(50).toOption.get
    assertEquals(listed, Vector("load-0001"))
    assertEquals(status(g, "load-0001").sourceUri, Some(v))
    assertEquals(g.snapshot.vertices.size, 2)
  }

  test("a failed StartLoaderJob (not applied) starts nothing; requests are all recorded") {
    val (s, g) = fixture()
    val v = put(s, "g/v.csv", vertices)
    g.injector.inject(FakeGraph.Ops.StartLoad, InjectedFailure(StoreError.throttled()))
    assert(g.startLoad(req(v)).isLeft)
    assertEquals(g.listLoads(50), Right(Vector.empty))
    assertEquals(g.requests.size, 1)
  }

  test("startLoad refuses a non-csv format; loadStatus of an unknown ID is LOAD_NOT_FOUND") {
    val (_, g) = fixture()
    assertEquals(
      g.startLoad(req(s"s3://$bucket/x").copy(format = "opencypher")).left.map(_.code),
      Left("INVALID_FORMAT")
    )
    assertEquals(g.loadStatus("load-9999", 1).left.map(_.code), Left("LOAD_NOT_FOUND"))
    assertEquals(g.listLoads(0).left.map(_.code), Left("INVALID_LIMIT"))
  }

  test("injected status and list failures are returned") {
    val (_, g) = fixture()
    g.injector.inject(FakeGraph.Ops.LoadStatus, InjectedFailure(StoreError.throttled()))
    g.injector.inject(FakeGraph.Ops.ListLoads, InjectedFailure(StoreError.serverError()))
    assertEquals(g.loadStatus("x", 1).left.map(_.code), Left("THROTTLED"))
    assertEquals(g.listLoads(1).left.map(_.code), Left("INTERNAL_ERROR"))
  }

  test(
    "query dispatches a registered text with its parameters; other texts are UNSUPPORTED_QUERY"
  ) {
    val (s, g) = fixture()
    g.startLoad(req(put(s, "g/v.csv", vertices)))
    val text = "MATCH (n:Researcher) RETURN count(n) AS c"
    g.registerQuery(text)((snap, _) =>
      Right(Vector(Map("c" -> ujson.Num(snap.vertices.size.toDouble))))
    )
    assertEquals(
      g.query(text, ujson.Obj("runId" -> "run1:x")),
      Right(Vector(Map("c" -> ujson.Num(2))))
    )
    assertEquals(
      g.query("MATCH (n) RETURN n", ujson.Obj()).left.map(_.code),
      Left("UNSUPPORTED_QUERY")
    )
  }

  test("query parameters are strings, integers or lists of strings only") {
    val (_, g) = fixture()
    g.registerQuery("Q")((_, _) => Right(Vector.empty))
    assertEquals(
      g.query("Q", ujson.Obj("a" -> "s", "n" -> 3, "l" -> ujson.Arr("x"))),
      Right(Vector.empty)
    )
    assertEquals(g.query("Q", ujson.Obj("d" -> 1.5)).left.map(_.code), Left("INVALID_PARAMETER"))
    assertEquals(g.query("Q", ujson.Obj("b" -> true)).left.map(_.code), Left("INVALID_PARAMETER"))
  }

  test("an injected query bound is QueryBound and not retryable") {
    val (_, g) = fixture()
    g.registerQuery("Q")((_, _) => Right(Vector.empty))
    g.injector.inject(
      FakeGraph.Ops.Query,
      InjectedFailure(FakeGraph.queryBound("TimeLimitExceededException"))
    )
    val r = g.query("Q", ujson.Obj())
    assertEquals(r.left.map(_.errorClass), Left(ErrorClass.QueryBound))
    assert(!ErrorClass.QueryBound.retryable)
  }

  test("parseCsv: quotes, doubled quotes, CRLF, embedded comma and line break") {
    val text = "a,b\r\n\"x,1\",\"say \"\"hi\"\"\"\n\"two\nlines\",\n"
    assertEquals(
      FakeGraph.parseCsv(text),
      Vector(Vector("a", "b"), Vector("x,1", "say \"hi\""), Vector("two\nlines", ""))
    )
  }
}
