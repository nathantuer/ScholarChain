package scholarchain.storage.load

import munit.FunSuite
import scholarchain.core.model.LoadTarget

private object ReportFixtures {
  val Graph = "run1:5a1e3c00-0000-4000-8000-00000000e301"
  val Load = "run1:0f0e0d0c-0000-4000-8000-000000000001"
  val Hex1: String = "ab" * 32
  val Hex2: String = "cd" * 32
}

/** STORAGE.md sections 3.7, 5.3: `RejectedRecord` canonical JSON line, literal. */
class RejectedRecordCodecSuite extends FunSuite {
  import ReportFixtures.*

  private val rec = RejectedRecord(
    target = LoadTarget.S3Vectors,
    index = Some("researcher-profile-v1"),
    recordId = "ss1:" + Hex1,
    reason = "FILTERABLE_METADATA_TOO_LARGE",
    detail = "2311 bytes > 2048",
    sourcePath = "s3a://example-graph-bucket/output/graph/graph/part-00003.parquet",
    sourceSha256 = Hex2,
    graphRunId = Graph,
    loadRunId = Load
  )

  private val line =
    "{\"detail\":\"2311 bytes > 2048\",\"graphRunId\":\"" + Graph + "\"," +
      "\"index\":\"researcher-profile-v1\",\"loadRunId\":\"" + Load + "\"," +
      "\"reason\":\"FILTERABLE_METADATA_TOO_LARGE\",\"recordId\":\"ss1:" + Hex1 + "\"," +
      "\"sourcePath\":\"s3a://example-graph-bucket/output/graph/graph/part-00003.parquet\"," +
      "\"sourceSha256\":\"" + Hex2 + "\",\"target\":\"S3_VECTORS\"}"

  test("canonical line, literal; parse gives the record back") {
    assertEquals(RejectedRecord.toLine(rec), line)
    assertEquals(RejectedRecord.parseLine(line), Right(rec))
  }

  test("index absent is null; a Neptune rejection round-trips") {
    val n = rec.copy(
      target = LoadTarget.Neptune,
      index = None,
      reason = "EDGE_ENDPOINT_MISSING",
      detail = "line 7\nx"
    )
    val l = RejectedRecord.toLine(n)
    assert(l.contains("\"index\":null"), l)
    assert(l.contains("\"detail\":\"line 7\\nx\""), l)
    assert(!l.contains("\n"))
    assertEquals(RejectedRecord.parseLine(l), Right(n))
  }

  test("every validation error") {
    val bad = rec.copy(
      target = LoadTarget.DynamoDb,
      recordId = "",
      reason = "bad reason",
      sourcePath = "",
      sourceSha256 = "ABC",
      graphRunId = "run1:x",
      loadRunId = "run-1"
    )
    assertEquals(
      RejectedRecord.errors(bad),
      Vector(
        "index is set only for S3_VECTORS",
        "recordId is empty",
        "reason 'bad reason' is not an upper snake code",
        "sourcePath is empty",
        "sourceSha256 is not 64 lowercase hex",
        "graphRunId 'run1:x' is not a run ID",
        "loadRunId 'run-1' is not a run ID"
      )
    )
    assertEquals(RejectedRecord.parseLine(RejectedRecord.toLine(bad)).left.map(_.size), Left(7))
  }

  test("malformed JSON and an unknown target are parse errors") {
    assert(RejectedRecord.parseLine("{").isLeft)
    assert(
      RejectedRecord
        .parseLine(line.replace("S3_VECTORS", "OPENSEARCH"))
        .left
        .exists(_.head.contains("LoadTarget"))
    )
  }
}

/** STORAGE.md sections 1, 2.2: `LoadReport` canonical JSON, literal. */
class LoadReportCodecSuite extends FunSuite {
  import ReportFixtures.*

  private val manifest =
    "s3a://example-graph-bucket/output/graph/graph/load-manifests/type=dynamodb/window=all/" +
      "run=run-5a1e3c00-0000-4000-8000-00000000e301/load-manifest.json"

  private val report = LoadReport(
    schemaVersion = 1,
    layoutVersion = "storage-layout-v1",
    loadRunId = Load,
    graphRunId = Graph,
    target = LoadTarget.DynamoDb,
    manifestUri = manifest,
    manifestSha256 = Hex1,
    outcome = LoadOutcome.Succeeded,
    startedAt = "2026-11-23T01:00:00Z",
    endedAt = "2026-11-23T01:05:00Z",
    counters = Map("unchanged" -> 0L, "created" -> 5483L),
    rejectedRecords = 0L,
    issues = Vector(
      ReportIssue(IssueSeverity.Warning, "TOTAL_RECORDS_MISMATCH", "rows 10, totalRecords 30")
    ),
    parameters = Map("batchSize" -> "25"),
    provenanceIds = Vector("ds1:dblp:2026-01-01", Graph)
  )

  private val json =
    s"""{
       |  "counters": {
       |    "created": 5483,
       |    "unchanged": 0
       |  },
       |  "endedAt": "2026-11-23T01:05:00Z",
       |  "graphRunId": "$Graph",
       |  "issues": [
       |    {
       |      "code": "TOTAL_RECORDS_MISMATCH",
       |      "detail": "rows 10, totalRecords 30",
       |      "severity": "WARNING"
       |    }
       |  ],
       |  "layoutVersion": "storage-layout-v1",
       |  "loadRunId": "$Load",
       |  "manifestSha256": "$Hex1",
       |  "manifestUri": "$manifest",
       |  "outcome": "SUCCEEDED",
       |  "parameters": {
       |    "batchSize": "25"
       |  },
       |  "provenanceIds": [
       |    "ds1:dblp:2026-01-01",
       |    "$Graph"
       |  ],
       |  "rejectedRecords": 0,
       |  "schemaVersion": 1,
       |  "startedAt": "2026-11-23T01:00:00Z",
       |  "target": "DYNAMODB"
       |}
       |""".stripMargin

  test("canonical JSON, literal; parse gives the report back") {
    assertEquals(LoadReport.toJson(report), json)
    assertEquals(LoadReport.parse(json), Right(report))
  }

  test("a FAILED report with an ERROR issue is valid") {
    val failed = report.copy(
      outcome = LoadOutcome.Failed,
      issues = Vector(
        ReportIssue(IssueSeverity.Error, "ELEMENT_COUNT_MISMATCH", "Researcher 2104 != 2105")
      )
    )
    assertEquals(LoadReport.parse(LoadReport.toJson(failed)), Right(failed))
  }

  test("every validation error") {
    val bad = report.copy(
      schemaVersion = 2,
      layoutVersion = "v0",
      loadRunId = Graph,
      manifestUri = "",
      manifestSha256 = "x",
      startedAt = "2026-11-23T02:00:00Z",
      endedAt = "2026-11-23T01:00:00Z",
      counters = Map("created" -> -1L),
      issues = Vector(ReportIssue(IssueSeverity.Error, "lower", "")),
      provenanceIds = Vector.empty
    )
    assertEquals(
      LoadReport.errors(bad),
      Vector(
        "schemaVersion 2 is not 1",
        "layoutVersion 'v0' is not storage-layout-v1",
        "loadRunId equals graphRunId",
        "manifestUri is empty",
        "manifestSha256 is not 64 lowercase hex",
        "endedAt is before startedAt",
        "a counter is negative",
        "an issue code is not an upper snake code",
        "a SUCCEEDED report has an ERROR issue",
        "provenanceIds is empty"
      )
    )
  }

  test("run IDs and timestamps that are not UTC instants are reported") {
    val bad = report.copy(
      loadRunId = "x",
      graphRunId = "y",
      startedAt = "2026-11-23T01:00:00+01:00",
      endedAt = "today"
    )
    assertEquals(
      LoadReport.errors(bad),
      Vector(
        "loadRunId 'x' is not a run ID",
        "graphRunId 'y' is not a run ID",
        "startedAt '2026-11-23T01:00:00+01:00' is not an ISO-8601 UTC instant",
        "endedAt 'today' is not an ISO-8601 UTC instant"
      )
    )
    assert(LoadReport.errors(report.copy(rejectedRecords = -1L)).contains("a counter is negative"))
  }

  test("unknown enum wire values and malformed JSON are parse errors") {
    assert(
      LoadReport
        .parse(json.replace("SUCCEEDED", "DONE"))
        .left
        .exists(_.head.contains("LoadOutcome"))
    )
    assert(
      LoadReport
        .parse(json.replace("WARNING", "INFO"))
        .left
        .exists(_.head.contains("IssueSeverity"))
    )
    assert(LoadReport.parse("[]").isLeft)
  }
}
