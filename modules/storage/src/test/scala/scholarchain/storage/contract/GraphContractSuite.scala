package scholarchain.storage.contract

import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.uri.S3Location

/**
 * Contract of [[GraphBulkLoader]] (STORAGE.md sections 3.1, 3.2) over a small Gremlin CSV fixture
 * (2 vertices, 1 edge). The AWS subclass runs it as part of `NeptuneIT`.
 */
abstract class GraphContractSuite extends PortContractSuite {

  /** A fresh graph and the object store its loader reads from. */
  def newFixture(): (ObjectStore, GraphBulkLoader)
  def bucket: String
  def roleArn: String = "arn:aws:iam::000000000000:role/example-neptune-loader"
  def region: String = "us-east-2"

  private val run = "run1:00000000-0000-4000-8000-0000000000c1"

  val VertexCsv: String =
    "~id,~label,displayName:String(single),runId:String(single)\n" +
      "r1:orcid:0000-0002-1825-0097,Researcher,Ada,run1:x\n" +
      "r1:orcid:0000-0001-5109-3700,Researcher,Grace,run1:x\n"
  val EdgeCsv: String =
    "~id,~from,~to,~label,windowLabel:String\n" +
      "ge1:e1,r1:orcid:0000-0001-5109-3700,r1:orcid:0000-0002-1825-0097,COAUTHORED_WITH,w1985-2026\n"
  val BadEdgeCsv: String =
    "~id,~from,~to,~label\n" + "ge1:e2,r1:orcid:0000-0001-5109-3700,r1:missing,COAUTHORED_WITH\n"

  private def put(s: ObjectStore, name: String, text: String): String = {
    val l = S3Location(bucket, s"$uniquePrefix/graph/$name")
    s.putIfAbsent(l, utf8(text), sha(text), run)
    l.render
  }

  private def await(g: GraphBulkLoader, id: String): LoaderJobState = {
    var st = g.loadStatus(id, 1).toOption.get
    var polls = 0
    while (
      Set[LoaderJobStatus](
        LoaderJobStatus.NotStarted,
        LoaderJobStatus.InQueue,
        LoaderJobStatus.InProgress
      ).contains(st.status) && polls < 100
    ) {
      st = g.loadStatus(id, 1).toOption.get
      polls += 1
    }
    st
  }

  private def req(src: String) = LoaderRequest.forFile(src, roleArn, region, "LOW")

  contract("a vertex file then an edge file load to LOAD_COMPLETED with no errors") {
    val (s, g) = newFixture()
    val v = put(s, "vertices.csv", VertexCsv)
    val e = put(s, "edges.csv", EdgeCsv)
    val sv = await(g, g.startLoad(req(v)).toOption.get)
    val se = await(g, g.startLoad(req(e)).toOption.get)
    assertEquals(sv.status, LoaderJobStatus.Completed)
    assertEquals(se.status, LoaderJobStatus.Completed)
    assertEquals((se.parsingErrors, se.datatypeMismatchErrors, se.insertErrors), (0L, 0L, 0L))
  }

  contract("reloading the same files with the same ~id values completes again") {
    val (s, g) = newFixture()
    val v = put(s, "vertices.csv", VertexCsv)
    val e = put(s, "edges.csv", EdgeCsv)
    Vector(v, e, v, e).foreach(src =>
      assertEquals(await(g, g.startLoad(req(src)).toOption.get).status, LoaderJobStatus.Completed)
    )
  }

  contract("an edge whose endpoint is not a vertex fails with FROM_OR_TO_VERTEX_ARE_MISSING") {
    val (s, g) = newFixture()
    await(g, g.startLoad(req(put(s, "vertices.csv", VertexCsv))).toOption.get)
    val st = await(g, g.startLoad(req(put(s, "bad-edges.csv", BadEdgeCsv))).toOption.get)
    assertEquals(st.status, LoaderJobStatus.Failed)
    assertEquals(st.errors.map(_.errorCode), Vector("FROM_OR_TO_VERTEX_ARE_MISSING"))
  }

  contract("listLoads names the submitted loads, newest first") {
    val (s, g) = newFixture()
    val a = g.startLoad(req(put(s, "vertices.csv", VertexCsv))).toOption.get
    val b = g.startLoad(req(put(s, "edges.csv", EdgeCsv))).toOption.get
    assertEquals(g.listLoads(50).map(_.take(2)), Right(Vector(b, a)))
  }

  contract("an s3a:// source is refused as a validation error (the loader needs s3://)") {
    val (_, g) = newFixture()
    val r = g.startLoad(req(s"s3a://$bucket/$uniquePrefix/graph/vertices.csv"))
    assertEquals(r.left.map(_.errorClass), Left(ErrorClass.Validation))
  }
}
