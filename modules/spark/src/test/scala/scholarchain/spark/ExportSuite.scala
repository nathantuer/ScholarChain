package scholarchain.spark

import java.nio.charset.StandardCharsets
import java.nio.file.{Files as JFiles, Path}

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import org.apache.spark.sql.SparkSession

import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.Validation

/**
 * Work order S5, job 11 (export): the Neptune CSV header and RFC 4180 quoting on a fixture with
 * commas, quotes, a line feed and non-ASCII names; CSV record counts; a load manifest whose hash,
 * size and count match its files.
 */
class ExportSuite extends munit.FunSuite {

  import AnalyticsFixtures.*
  import GraphFixtures.{ErRun, GraphRunId, HadoopRun, deleteRecursively}

  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(5, "min")

  private var tmp: Path = scala.compiletime.uninitialized
  private var spark: SparkSession = scala.compiletime.uninitialized

  private val ctx: RunContext =
    RunContext
      .of(GraphRunId, ErRun, HadoopRun)
      .fold(m => throw new IllegalStateException(m), identity)

  override def beforeAll(): Unit = {
    tmp = JFiles.createTempDirectory("scholarchain-spark-s5-export-")
    spark = SparkSessions.local("local[2]", "scholarchain-s5-export", 2, tmp.resolve("cp").toString)
    spark.sparkContext.setLogLevel("WARN")
  }

  override def afterAll(): Unit = {
    if (spark != null) spark.stop()
    if (tmp != null) deleteRecursively(tmp)
  }

  private def node(id: String, name: String, orcid: Option[String]): GraphNode =
    GraphNode(
      nodeId = id,
      schemaVersion = 1,
      nodeType = GraphNodeType.Researcher,
      label = name,
      properties = Map(
        "displayName" -> name,
        "identityStatus" -> "SINGLETON",
        "mentionCount" -> "1"
      ) ++ orcid.map("orcid" -> _),
      provenance = ctx.provenance(Seq(id), Seq(ctx.erSnapshot))
    )

  test("Neptune CSV: header, RFC 4180 quoting, CRLF, UTF-8, empty cells for absent properties") {
    val nodes = Vector(
      node(n(1), "Lee, Ann", Some(orcid(1))),
      node(n(2), "Bob \"the\" Ray", None),
      node(n(3), "Zoë Åström", None),
      node(n(4), " Line\nbreak", None)
    )
    val dir = tmp.resolve("nodes").toUri.toString
    spark
      .createDataFrame(nodes.map(OutputRows.nodeRow).asJava, OutputRows.GraphNodeSchema)
      .write
      .parquet(dir)
    val spec = ExportJob.Specs.find(_.name == "vertices-researcher").get
    val out = tmp.resolve("csv").toUri.toString
    ExportJob.writeCsv(spark, spec, Seq(dir), 1, out, new Configuration())
    val files =
      JFiles.list(tmp.resolve("csv")).iterator().asScala.map(_.getFileName.toString).toVector
    assertEquals(files.filter(_.endsWith(".csv")), Vector("part-00000.csv"))
    val bytes = JFiles.readAllBytes(tmp.resolve("csv").resolve("part-00000.csv"))
    // No byte-order mark.
    assertNotEquals(bytes.take(3).toVector, Vector(0xef, 0xbb, 0xbf).map(_.toByte))
    val text = new String(bytes, StandardCharsets.UTF_8)
    val tail = s"SINGLETON,1,,spark-graph-v1,$GraphRunId\r\n"
    assertEquals(
      text,
      "~id,~label,displayName:String(single),identityStatus:String(single)," +
        "mentionCount:Long(single),orcid:String(single),policyVersion:String(single)," +
        "runId:String(single)\r\n" +
        s"${n(1)},Researcher,\"Lee, Ann\",SINGLETON,1,${orcid(1)},spark-graph-v1,$GraphRunId\r\n" +
        s"${n(2)},Researcher,\"Bob \"\"the\"\" Ray\",$tail" +
        s"${n(3)},Researcher,Zoë Åström,$tail" +
        s"${n(4)},Researcher,\" Line\nbreak\",$tail"
    )
    // 4 data rows: the line feed inside the quoted field is not a row end.
    assertEquals(
      ExportJob.csvRecords(new java.io.ByteArrayInputStream(bytes)),
      4L
    )
  }

  test("COAUTHORED_WITH and AUTHORED edge files use core's headers; coauthorEdgeId is the ce1:") {
    val ge = edgeId(W1, n(1), n(2))
    val ce = "ce1:" + "a" * 64
    val e = GraphEdge(
      edgeId = ge,
      schemaVersion = 1,
      fromId = n(1),
      edgeType = GraphEdgeType.CoauthoredWith,
      toId = n(2),
      policyVersion = "spark-graph-v1",
      sourceEvidenceIds = Vector(ce),
      properties = Map(
        "jointPublicationCount" -> "2",
        "firstCollaborationYear" -> "2016",
        "lastCollaborationYear" -> "2019",
        "supportingWorkIds" -> "w1:doi:10.1000/a w1:doi:10.1000/b",
        "windowLabel" -> "w2016-2020",
        "ambiguousWorkCount" -> "0",
        "excludedUndatedWorkCount" -> "0"
      ),
      provenance = ctx.provenance(Seq(ce), Seq(ctx.erSnapshot))
    )
    val spec = ExportJob.Specs.find(_.name == "edges-coauthored-with").get
    assertEquals(spec.header, NeptuneCsv.CoauthoredWithEdgeHeader)
    assertEquals(
      ExportJob.cells(
        spark
          .createDataFrame(java.util.List.of(OutputRows.edgeRow(e)), OutputRows.GraphEdgeSchema)
          .head(),
        spec.header,
        vertex = false
      ),
      Vector(
        ge,
        n(1),
        n(2),
        "COAUTHORED_WITH",
        "w2016-2020",
        "2",
        "2016",
        "2019",
        "w1:doi:10.1000/a w1:doi:10.1000/b",
        "",
        "0",
        "0",
        ce,
        "spark-graph-v1",
        GraphRunId
      )
    )
    assertEquals(
      ExportJob.Specs.find(_.name == "edges-authored").get.header,
      NeptuneCsv.AuthoredEdgeHeader
    )
    assertEquals(
      ExportJob.Specs.find(_.name == "vertices-work").get.header,
      NeptuneCsv.WorkVertexHeader
    )
    // Every vertex property column declares (single); no edge column does.
    ExportJob.Specs.foreach { s =>
      val props = s.header.filterNot(_.startsWith("~"))
      if (s.vertex) props.foreach(h => assert(h.endsWith("(single)"), h))
      else props.foreach(h => assert(!h.contains("(single)"), h))
    }
    // The internal edge tables are not exported (SPARK.md §8a.8).
    assert(!ExportJob.Specs.exists(s => s.tpe == "coauthor-edge" || s.tpe == "coauthor-candidates"))
  }

  test("a load manifest's hashes, sizes and counts match its files; it validates") {
    val d = tmp.resolve("m")
    JFiles.createDirectories(d)
    JFiles.writeString(d.resolve("a.csv"), "h\r\nx\r\ny\r\n")
    JFiles.writeString(d.resolve("b.csv"), "h\r\n")
    val staged = d.toUri.toString
    val published = "s3a://graph-bucket/graph/exports/"
    val conf = new Configuration()
    val files = ExportJob.listed(published, staged, ".csv", _ => 0L, conf).map { l =>
      val in = JFiles.newInputStream(Path.of(new java.net.URI(l.staged)))
      try l.copy(records = ExportJob.csvRecords(in))
      finally in.close()
    }
    val m = ExportJob.manifest(
      ctx,
      LoadTarget.Neptune,
      ExportJob.NeptuneFormat,
      files,
      Map("GraphNode" -> 1),
      Vector(n(1)),
      conf
    )
    assertEquals(Validation.errors(m), Vector.empty)
    assertEquals(m.files.map(_.path), Vector(published + "a.csv", published + "b.csv"))
    assertEquals(m.files.map(_.records), Vector(2L, 0L))
    assertEquals(m.files.map(_.bytes), Vector(9L, 3L))
    def sha(p: Path) =
      java.security.MessageDigest
        .getInstance("SHA-256")
        .digest(JFiles.readAllBytes(p))
        .map(b => f"${b & 0xff}%02x")
        .mkString
    assertEquals(m.files.map(_.sha256), Vector(sha(d.resolve("a.csv")), sha(d.resolve("b.csv"))))
    assertEquals(ExportJob.manifestType(LoadTarget.S3Vectors), "s3-vectors")
  }

  test(
    "R-S5R NIT 7: a max-team-works table with rows: its S3 manifest entries (records, hash, bytes)"
  ) {
    // Three rows of job 3's MaxTeamWorksSchema, written as GraphRun writes them (one file), then
    // listed and measured as job 11 lists the run tables (parquetRecords, listed, manifest).
    val w = "w2016-2020"
    val rowsIn = Vector(
      org.apache.spark.sql.Row(n(1), w, "w1:doi:10.1000/a"),
      org.apache.spark.sql.Row(n(1), w, "w1:doi:10.1000/b"),
      org.apache.spark.sql.Row(n(2), w, "w1:doi:10.1000/c")
    )
    val staged = tmp.resolve("mtw").resolve(s"window=$w").toUri.toString.stripSuffix("/") + "/"
    GraphRun.writeParquet(
      spark.createDataFrame(rowsIn.asJava, CollaborationMetricsJob.MaxTeamWorksSchema),
      "researcherId",
      1,
      staged,
      Seq("workId")
    )
    val published = s"s3a://graph-bucket/graph/run=run-x/intermediate/max-team-works/window=$w/"
    val conf = new Configuration()
    val counts = ExportJob.parquetRecords(spark, staged)
    val files =
      ExportJob.listed(
        published,
        staged,
        ".parquet",
        p => counts.getOrElse(p.split('/').last, 0L),
        conf
      )
    val m = ExportJob.manifest(
      ctx,
      LoadTarget.S3,
      ExportJob.ParquetFormat,
      files,
      Map(ExportJob.MaxTeamWorksSchemaName -> 1),
      Vector(n(1)),
      conf
    )
    assertEquals(Validation.errors(m), Vector.empty)
    assertEquals(m.schemaVersions, Map("spark:MaxTeamWorks" -> 1))
    assertEquals(m.files.size, 1)
    val f = m.files.head
    assert(f.path.startsWith(published) && f.path.endsWith(".parquet"), f.path)
    assertEquals(f.records, 3L)
    val local = Path.of(new java.net.URI(staged)).resolve(f.path.stripPrefix(published))
    val bytes = JFiles.readAllBytes(local)
    assertEquals(f.bytes, bytes.length.toLong)
    assert(f.bytes > 0L)
    assertEquals(
      f.sha256,
      java.security.MessageDigest
        .getInstance("SHA-256")
        .digest(bytes)
        .map(b => f"${b & 0xff}%02x")
        .mkString
    )
    assertEquals(spark.read.parquet(staged).count(), 3L)
  }
}
