package scholarchain.storage.aws

import java.nio.charset.StandardCharsets
import java.time.Duration

import munit.FunSuite
import scholarchain.core.ids.IdEncoding
import scholarchain.core.model.NeptuneCsv
import scholarchain.storage.contract.PortContractSuite
import scholarchain.storage.graph.*
import scholarchain.storage.ports.*
import scholarchain.storage.uri.{S3Location, S3Uri}

/**
 * `NeptuneIT` (STORAGE.md section 9): the `[U]` Neptune behaviours the design relies on, on a real
 * cluster of a dedicated integration stack. **Written, never run in Phase 7**: tagged `RequiresAws`
 * (excluded by `sbt check`); a run needs a separate human approval (B-25) and the variables of
 * [[AwsIntegration]]. Settings and clients are built only inside test bodies.
 *
 * Bound: a 10-vertex, 12-edge fixture (6 researchers, 4 works; 8 `AUTHORED`, 4 `COAUTHORED_WITH`
 * forming two equal-length paths r1-r2-r4 and r1-r3-r4), uploaded under the test run's prefix,
 * loaded twice. Observations (`totalRecords`, `totalDuplicates`, the `ListLoaderJobs` response, the
 * status field holding the source URI) are printed for the evidence file. Cleanup: the human
 * destroys the cluster and removes the test prefix.
 */
class NeptuneIT extends FunSuite {

  private val Tag = PortContractSuite.RequiresAws

  private def r(n: Int) = s"sr1:${n.toString * 64}"
  private def w(n: Int) = s"wf1:${(n + 4).toString * 64}"
  private def ge(s: String) = s"ge1:${IdEncoding.sha256Hex(s.getBytes(StandardCharsets.UTF_8))}"
  private def ce(s: String) = s"ce1:${IdEncoding.sha256Hex(s.getBytes(StandardCharsets.UTF_8))}"
  private val Window = "w2020-2025"
  private val Pairs = Vector((1, 2, 1), (2, 4, 2), (1, 3, 3), (3, 4, 4)) // (a, b, work)

  private def files(run: String): Vector[(String, String)] = {
    def csv(h: Vector[String], rows: Vector[Vector[String]]) =
      (h +: rows).map(NeptuneCsv.row).mkString
    Vector(
      "vertices-researcher" -> csv(
        NeptuneCsv.ResearcherVertexHeader,
        (1 to 6).toVector.map(i =>
          Vector(r(i), "Researcher", s"Researcher $i", "CLUSTERED", "1", "", "it", run)
        )
      ),
      "vertices-work" -> csv(
        NeptuneCsv.WorkVertexHeader,
        (1 to 4).toVector.map(i => Vector(w(i), "Work", s"Work $i", "2021", "2", "1", "it", run))
      ),
      "edges-authored" -> csv(
        NeptuneCsv.AuthoredEdgeHeader,
        Pairs.flatMap((a, b, k) =>
          Vector(a, b).map(x =>
            Vector(
              ge(s"au-$x-$k"),
              r(x),
              w(k),
              "AUTHORED",
              s"au1:${"0" * 64}",
              s"am1:${"0" * 64}",
              "1",
              "1.0",
              "it",
              run
            )
          )
        )
      ),
      "edges-coauthored-with" -> csv(
        NeptuneCsv.CoauthoredWithEdgeHeader,
        Pairs.map((a, b, k) =>
          Vector(
            ge(s"co-$a-$b"),
            r(a),
            r(b),
            "COAUTHORED_WITH",
            Window,
            "1",
            "2021",
            "2021",
            w(k),
            "",
            "0",
            "0",
            ce(s"$a-$b"),
            "it",
            run
          )
        )
      )
    )
  }

  test(
    "NeptuneIT: load, reload, counts, Q1-Q5, list and status fields (bounded, 22 elements)".tag(Tag)
  ) {
    val it = AwsIntegration.it
    val s = it.settings
    val run = it.testRunId
    val objects = new S3ObjectStore(AwsClients.s3(s))
    val client = NeptuneData.client(s, Duration.ofSeconds(s.queryTimeoutSeconds.toLong))
    val bulk = new NeptuneDataBulkLoader(client)
    val graph = new NeptuneDataQuery(client)
    val root = S3Uri.parse(s.storeRoot + "/x").toOption.get
    val prefix = s"${root.key.dropRight(1)}it/${AwsIntegration.prefix}/neptune"
    val sources = files(run).map { (set, text) =>
      val loc = S3Location(root.bucket, s"$prefix/$set/part-00000.csv")
      val bytes = text.getBytes(StandardCharsets.UTF_8)
      assert(objects.putIfAbsent(loc, bytes, IdEncoding.sha256Hex(bytes), run).isRight)
      (S3Uri.render(loc), text)
    }
    def loadAll(): Vector[LoaderJobState] = sources.map { (src, text) =>
      val id = bulk
        .startLoad(LoaderRequest.forFile(src, s.loaderRoleArn, s.bucketRegion, "LOW"))
        .toOption
        .get
      var st = bulk.loadStatus(id, 1).toOption.get
      var waited = 0
      while (LoaderStatus.classify(st) == StatusClass.Continue && waited < 600) {
        Thread.sleep(5000L); waited += 5; st = bulk.loadStatus(id, 1).toOption.get
      }
      val rows = Rfc4180.parse(text).toOption.get
      println(
        s"NeptuneIT $src rows=${rows.size - 1} columns=${rows.head.size} status=${st.status.wire} " +
          s"totalRecords=${st.totalRecords} totalDuplicates=${st.totalDuplicates} sourceUri=${st.sourceUri}"
      )
      assertEquals(LoaderStatus.classify(st), StatusClass.Succeeded)
      st
    }
    loadAll()
    val second = loadAll() // reload: same ~id, endpoints and values (section 3.1 [U])
    println(s"NeptuneIT reload totalDuplicates=${second.map(_.totalDuplicates)}")
    println(s"NeptuneIT ListLoaderJobs=${bulk.listLoads(10)}")
    def q(c: Either[StoreError, CypherCall]) = CypherQueries.run(graph, c.toOption.get)
    val expected = Map("Researcher" -> 6L, "Work" -> 4L, "AUTHORED" -> 8L, "COAUTHORED_WITH" -> 4L)
    expected.foreach((label, n) =>
      assertEquals(q(CypherQueries.count(label, run)).flatMap(CypherQueries.decodeCount), Right(n))
    )
    val n = q(CypherQueries.neighbours(r(1), Window, run, ResultLimit.L10))
      .flatMap(CypherQueries.decodeNeighbours(_, 10))
    assertEquals(n.map(_.map(_.coauthorId)), Right(Vector(r(2), r(3))))
    val e = q(CypherQueries.pairEdge(r(1), r(2), Window, run))
      .flatMap(CypherQueries.decodePairEdge)
      .toOption
      .flatten
      .get
    assertEquals(e.edgeId, ge("co-1-2")) // id() equals the loaded ~id [V5]
    val p =
      q(CypherQueries.path(r(1), r(4), Window, run, HopBound.H3)).flatMap(CypherQueries.decodePath)
    assertEquals(p.map(_.map(_.researcherIds)), Right(Some(Vector(r(1), r(2), r(4)))))
    val v = q(CypherQueries.researcherVertex(r(5), run)).flatMap(CypherQueries.decodeResearcher)
    assertEquals(v.map(_.map(_.researcherId)), Right(Some(r(5))))
    val works = q(CypherQueries.supportingWorks(r(1), r(2), Vector(w(1)), run))
      .flatMap(CypherQueries.decodeWorks)
    assertEquals(works.map(_.map(_.workId)), Right(Vector(w(1))))
  }
}
