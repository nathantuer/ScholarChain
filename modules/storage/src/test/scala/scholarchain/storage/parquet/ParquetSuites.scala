package scholarchain.storage.parquet

import java.nio.file.{Files, Path, Paths}

import scala.jdk.CollectionConverters.*
import scala.util.Using

import munit.FunSuite
import org.apache.parquet.example.data.Group
import org.apache.parquet.example.data.simple.SimpleGroupFactory
import org.apache.parquet.hadoop.example.ExampleParquetWriter
import org.apache.parquet.hadoop.metadata.CompressionCodecName
import org.apache.parquet.io.LocalOutputFile
import org.apache.parquet.schema.{
  GroupType,
  LogicalTypeAnnotation,
  MessageType,
  MessageTypeParser,
  PrimitiveType
}
import scholarchain.core.model.{LoadFile, ResearcherMetricsV2, SemanticSummary}
import scholarchain.storage.fixtures.LoaderFixtures.researcherSummary
import scholarchain.storage.fixtures.StorageFixtures.{metrics, researcherB, retrier, sha}
import scholarchain.storage.testkit.FakeObjectStore
import scholarchain.storage.uri.S3Location
import upickle.default.{ReadWriter, writeJs}

/** Writes Spark-shaped Parquet files from core JSON with parquet-mr (test only). */
object ParquetTestFiles {

  private val Prov =
    """optional group provenance {
      |  optional binary sourceType (STRING);
      |  optional binary snapshot (STRING);
      |  optional group sourceRecordIds (LIST) { repeated group list { optional binary element (STRING); } }
      |  optional binary runId (STRING);
      |  required int32 schemaVersion;
      |  optional group upstreamSnapshots (LIST) { repeated group list { optional group element {
      |    optional binary sourceType (STRING); optional binary snapshot (STRING); } } }
      |  optional binary policyVersion (STRING);
      |}""".stripMargin

  val MetricsSchema: MessageType = MessageTypeParser.parseMessageType(
    s"""message spark_schema {
       |  optional binary researcherId (STRING);
       |  required int32 schemaVersion;
       |  required int64 publicationCount;
       |  required int64 distinctCoauthorCount;
       |  required int64 totalCoauthorOccurrences;
       |  required double averageCoauthorsPerPaper;
       |  required int64 maximumCoauthorsOnOnePaper;
       |  required double weightedDegree;
       |  optional binary componentId (STRING);
       |  optional binary communityId (STRING);
       |  optional double bridgeScore;
       |  optional int32 coreness;
       |  required int32 windowStartYear;
       |  required int32 windowEndYear;
       |  optional binary policyVersion (STRING);
       |  required int64 excludedUndatedWorkCount;
       |  $Prov
       |  optional binary windowLabel (STRING);
       |  optional group maxTeamWorkIds (LIST) { repeated group list { optional binary element (STRING); } }
       |  required boolean maxTeamWorkIdsComplete;
       |  optional binary maxTeamWorksRef (STRING);
       |  required int64 ambiguousCoauthorLinks;
       |  optional binary bridgeMeasure (STRING);
       |  optional binary identityStatus (STRING);
       |}""".stripMargin
  )

  val SummarySchema: MessageType = MessageTypeParser.parseMessageType(
    s"""message spark_schema {
       |  optional binary summaryId (STRING);
       |  required int32 schemaVersion;
       |  optional binary windowLabel (STRING);
       |  optional binary subjectType (STRING);
       |  optional binary subjectId (STRING);
       |  optional binary text (STRING);
       |  optional binary textRef (STRING);
       |  optional group evidenceIds (LIST) { repeated group list { optional binary element (STRING); } }
       |  optional group metricsUsed (MAP) { repeated group key_value {
       |    required binary key (STRING); optional binary value (STRING); } }
       |  optional binary templateVersion (STRING);
       |  optional binary policyVersion (STRING);
       |  $Prov
       |}""".stripMargin
  )

  private val Props =
    """optional group properties (MAP) { repeated group key_value {
      |  required binary key (STRING); optional binary value (STRING); } }""".stripMargin

  val GraphNodeSchema: MessageType = MessageTypeParser.parseMessageType(
    s"""message spark_schema {
       |  optional binary nodeId (STRING);
       |  required int32 schemaVersion;
       |  optional binary nodeType (STRING);
       |  optional binary label (STRING);
       |  $Props
       |  $Prov
       |}""".stripMargin
  )

  val GraphEdgeSchema: MessageType = MessageTypeParser.parseMessageType(
    s"""message spark_schema {
       |  optional binary edgeId (STRING);
       |  required int32 schemaVersion;
       |  optional binary fromId (STRING);
       |  optional binary edgeType (STRING);
       |  optional binary toId (STRING);
       |  optional binary policyVersion (STRING);
       |  optional group sourceEvidenceIds (LIST) { repeated group list { optional binary element (STRING); } }
       |  $Props
       |  $Prov
       |}""".stripMargin
  )

  private def fill(g: Group, t: GroupType, o: ujson.Value): Unit =
    t.getFields.asScala.foreach { f =>
      o.obj.get(f.getName).filterNot(_.isNull).foreach { v =>
        if (f.isPrimitive)
          f.asPrimitiveType.getPrimitiveTypeName match {
            case PrimitiveType.PrimitiveTypeName.INT32 => g.append(f.getName, v.num.toInt)
            case PrimitiveType.PrimitiveTypeName.INT64 => g.append(f.getName, v.num.toLong)
            case PrimitiveType.PrimitiveTypeName.DOUBLE => g.append(f.getName, v.num)
            case PrimitiveType.PrimitiveTypeName.BOOLEAN => g.append(f.getName, v.bool)
            case _ => g.append(f.getName, v.str)
          }
        else {
          val gt = f.asGroupType
          val sub = g.addGroup(f.getName)
          gt.getLogicalTypeAnnotation match {
            case _: LogicalTypeAnnotation.ListLogicalTypeAnnotation =>
              val el = gt.getType(0).asGroupType.getType(0)
              v.arr.foreach { e =>
                val item = sub.addGroup("list")
                if (el.isPrimitive) item.append("element", e.str)
                else fill(item.addGroup("element"), el.asGroupType, e)
              }
            case _: LogicalTypeAnnotation.MapLogicalTypeAnnotation =>
              v.obj.toVector
                .sortBy(_._1)
                .foreach((k, x) =>
                  sub.addGroup("key_value").append("key", k).append("value", x.str)
                )
            case _ => fill(sub, gt, v)
          }
        }
      }
    }

  def write[A: ReadWriter](path: Path, schema: MessageType, rows: Seq[A]): Unit = {
    val factory = new SimpleGroupFactory(schema)
    Using.resource(
      ExampleParquetWriter
        .builder(new LocalOutputFile(path))
        .withType(schema)
        .withCompressionCodec(CompressionCodecName.SNAPPY)
        .build()
    ) { w =>
      rows.foreach { r =>
        val g = factory.newGroup()
        fill(g, schema, writeJs(r))
        w.write(g)
      }
    }
  }
}

class ParquetRowsSuite extends FunSuite {

  private val tmp = FunFixture[Path](
    _ => Files.createTempDirectory("parquet-rows-"),
    d => {
      Files.walk(d).iterator.asScala.toVector.reverse.foreach(Files.deleteIfExists)
    }
  )

  private val m1 = metrics("w2016-2020", 2016, 2020)
  private val m2 = metrics("w2020-2025", 2020, 2025, researcherB).copy(
    communityId = None,
    coreness = None,
    bridgeScore = None,
    bridgeMeasure = None
  )

  tmp.test(
    "ResearcherMetricsV2 rows written with parquet-mr (Snappy) read back into equal core records"
  ) { d =>
    val p = d.resolve("metrics.parquet")
    ParquetTestFiles.write(p, ParquetTestFiles.MetricsSchema, Vector(m1, m2))
    val f = LoadFile("s3a://b/k/metrics.parquet", "0" * 64, Files.size(p), 2)
    assertEquals(ParquetRows.metrics(_ => Right(p)).read(f), Right(Vector(Right(m1), Right(m2))))
  }

  tmp.test("SemanticSummary rows (list, map, nested provenance, absent textRef) read back equal") {
    d =>
      val p = d.resolve("summaries.parquet")
      ParquetTestFiles.write(p, ParquetTestFiles.SummarySchema, Vector(researcherSummary))
      val rows =
        ParquetRows.summaries(_ => Right(p)).read(LoadFile("s3a://b/s.parquet", "0" * 64, 1, 1))
      assertEquals(rows, Right(Vector(Right(researcherSummary))))
  }

  tmp.test(
    "a row that does not decode is ROW_DECODE_FAILED, named by its ID; a non-Parquet file is PARQUET_UNREADABLE"
  ) { d =>
    val p = d.resolve("summaries.parquet")
    ParquetTestFiles.write(p, ParquetTestFiles.SummarySchema, Vector(researcherSummary))
    val asMetrics =
      ParquetRows.metrics(_ => Right(p)).read(LoadFile("s3a://b/s.parquet", "0" * 64, 1, 1))
    assertEquals(
      asMetrics.map(_.map(_.left.map(e => e.reason))),
      Right(Vector(Left("ROW_DECODE_FAILED")))
    )
    val junk = d.resolve("junk.parquet")
    Files.writeString(junk, "not parquet")
    assertEquals(
      ParquetRows
        .metrics(_ => Right(junk))
        .read(LoadFile("s3a://b/j", "0" * 64, 1, 1))
        .left
        .map(_.code),
      Left("PARQUET_UNREADABLE")
    )
  }

  tmp.test(
    "S7-5: GraphNode (researcher, author-mention) and RESOLVES_TO GraphEdge rows read back equal"
  ) { d =>
    import scholarchain.storage.fixtures.EntityLinkFixtures.{e1, e3, n1, rA, rB}
    val np = d.resolve("nodes.parquet")
    ParquetTestFiles.write(np, ParquetTestFiles.GraphNodeSchema, Vector(rA, rB, n1))
    val ep = d.resolve("edges.parquet")
    ParquetTestFiles.write(ep, ParquetTestFiles.GraphEdgeSchema, Vector(e1, e3))
    assertEquals(
      ParquetRows.graphNodes(_ => Right(np)).read(LoadFile("s3a://b/n.parquet", "0" * 64, 1, 3)),
      Right(Vector(Right(rA), Right(rB), Right(n1)))
    )
    assertEquals(
      ParquetRows.graphEdges(_ => Right(ep)).read(LoadFile("s3a://b/e.parquet", "0" * 64, 1, 2)),
      Right(Vector(Right(e1), Right(e3)))
    )
    // A node file read as edges: each row is ROW_DECODE_FAILED, named by its edgeId or position.
    assertEquals(
      ParquetRows
        .graphEdges(_ => Right(np))
        .read(LoadFile("s3a://b/n.parquet", "0" * 64, 1, 3))
        .map(_.map(_.left.map(_.reason))),
      Right(Vector.fill(3)(Left("ROW_DECODE_FAILED")))
    )
  }

  tmp.test("the downloader copies the verified object to a local file and refuses a changed one") {
    d =>
      val p = d.resolve("m.parquet")
      ParquetTestFiles.write(p, ParquetTestFiles.MetricsSchema, Vector(m1))
      val bytes = Files.readAllBytes(p)
      val store = new FakeObjectStore
      store.seed(S3Location("example-graph-bucket", "k/m.parquet"), bytes, Map.empty)
      val h = scholarchain.core.ids.IdEncoding.sha256Hex(bytes)
      val file = LoadFile("s3a://example-graph-bucket/k/m.parquet", h, bytes.length.toLong, 1)
      val fetch = ParquetRows.downloader(store, retrier, d)
      assertEquals(ParquetRows.metrics(fetch).read(file), Right(Vector(Right(m1))))
      assertEquals(fetch(file.copy(sha256 = sha("other"))).left.map(_.code), Left("HASH_MISMATCH"))
      assertEquals(
        fetch(file.copy(path = "s3a://example-graph-bucket/k/absent")).left.map(_.code),
        Left("FILE_MISSING")
      )
  }
}

/**
 * `ParquetIsolationSuite` (STORAGE.md sections 1, 8, 9; ruling O9): over the compiled class files
 * of the storage module, no class outside `scholarchain.storage.parquet` and
 * `scholarchain.storage.cli` references a parquet-mr or Hadoop class (`org/apache/parquet`,
 * `org/apache/hadoop` in the constant pool), so `rag` and `services`, which never get the
 * `Optional` jars, cannot hit a missing class through `load`, `repo`, `ports` or `testkit`.
 */
class ParquetIsolationSuite extends FunSuite {

  private val root: Path =
    Paths.get(
      classOf[
        scholarchain.storage.uri.S3Location
      ].getProtectionDomain.getCodeSource.getLocation.toURI
    )

  private def classes: Vector[(String, String)] =
    Using
      .resource(Files.walk(root))(_.iterator.asScala.toVector)
      .filter(_.toString.endsWith(".class"))
      .map(p =>
        root.relativize(p).toString.replace('\\', '/') -> new String(
          Files.readAllBytes(p),
          "ISO-8859-1"
        )
      )

  private def refs(body: String) =
    body.contains("org/apache/parquet") || body.contains("org/apache/hadoop")

  test("the scan sees the storage classes, and the parquet package does reference parquet-mr") {
    val cs = classes
    assert(cs.size > 50, s"${cs.size} classes under $root")
    assert(cs.exists((p, b) => p.startsWith("scholarchain/storage/parquet/") && refs(b)))
  }

  test("no class outside scholarchain.storage.parquet and .cli references parquet-mr or Hadoop") {
    val offenders = classes.collect {
      case (p, b)
          if refs(b) && !p.startsWith("scholarchain/storage/parquet/") &&
            !p.startsWith("scholarchain/storage/cli/") =>
        p
    }
    assertEquals(offenders, Vector.empty[String])
  }
}
