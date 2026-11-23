package scholarchain.storage.fixtures

import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.graph.Rfc4180
import scholarchain.storage.testkit.FakeObjectStore
import scholarchain.storage.uri.S3Location

/**
 * A Spark-shaped Neptune export (SPARK.md section 8k): two researchers in canonical order, one work
 * with a quoted title, both `AUTHORED` edges, one `COAUTHORED_WITH` edge whose supporting work is
 * that work, and a header-only `COAUTHORED_WITH` part. Rows are rendered with core `NeptuneCsv.row`
 * (CRLF, RFC 4180). Hand-checkable: Researcher 2, Work 1, AUTHORED 2, COAUTHORED_WITH 1.
 */
object NeptuneFixtures {

  def ge(name: String): String = s"ge1:${sha(name)}"

  val ResearcherA: String = researcherA // r1:… sorts before sr1:…
  val ResearcherB: String = researcherB
  val Work: String = workId
  val Window = "w2020-2025"
  val AuthoredA: String = ge("authored-a")
  val AuthoredB: String = ge("authored-b")
  val Coauthored: String = ge("coauthored-ab")
  val Title = "A study, with \"quotes\""

  def researcherRows(run: String = GraphRunId): Vector[Vector[String]] = Vector(
    Vector(ResearcherA, "Researcher", "Josiah Carberry", "CLUSTERED", "2", Orcid, GraphPolicy, run),
    Vector(ResearcherB, "Researcher", "Alex Sample", "SINGLETON", "1", "", GraphPolicy, run)
  )

  def workRows(run: String = GraphRunId): Vector[Vector[String]] =
    Vector(Vector(Work, "Work", Title, "2021", "2", "1", GraphPolicy, run))

  def authoredRows(run: String = GraphRunId): Vector[Vector[String]] = Vector(
    Vector(
      AuthoredA,
      ResearcherA,
      Work,
      "AUTHORED",
      s"au1:${sha("au-a")}",
      s"am1:${sha("am-a")}",
      "1",
      "1.0",
      GraphPolicy,
      run
    ),
    Vector(
      AuthoredB,
      ResearcherB,
      Work,
      "AUTHORED",
      s"au1:${sha("au-b")}",
      s"am1:${sha("am-b")}",
      "2",
      "1.0",
      GraphPolicy,
      run
    )
  )

  def coauthoredRow(
      from: String = ResearcherA,
      to: String = ResearcherB,
      joint: String = "1",
      works: String = Work,
      ref: String = "",
      run: String = GraphRunId
  ): Vector[String] =
    Vector(
      Coauthored,
      from,
      to,
      "COAUTHORED_WITH",
      Window,
      joint,
      "2021",
      "2021",
      works,
      ref,
      "0",
      "0",
      coauthorEdgeId,
      GraphPolicy,
      run
    )

  def csv(header: Vector[String], rows: Vector[Vector[String]]): String =
    (header +: rows).map(NeptuneCsv.row).mkString

  /** One export file: file set folder, part name, text. */
  final case class ExportFile(set: String, part: String, text: String) {
    def key: String = s"$CsvDir/$set/$part"
    def path: String = s"s3a://$Bucket/$key"
  }

  def defaultFiles(run: String = GraphRunId): Vector[ExportFile] = Vector(
    ExportFile(
      "vertices-researcher",
      "part-00000.csv",
      csv(NeptuneCsv.ResearcherVertexHeader, researcherRows(run))
    ),
    ExportFile("vertices-work", "part-00000.csv", csv(NeptuneCsv.WorkVertexHeader, workRows(run))),
    ExportFile(
      "edges-authored",
      "part-00000.csv",
      csv(NeptuneCsv.AuthoredEdgeHeader, authoredRows(run))
    ),
    ExportFile(
      "edges-coauthored-with",
      "part-00000.csv",
      csv(NeptuneCsv.CoauthoredWithEdgeHeader, Vector(coauthoredRow(run = run)))
    ),
    ExportFile(
      "edges-coauthored-with",
      "part-00001.csv",
      csv(NeptuneCsv.CoauthoredWithEdgeHeader, Vector.empty)
    )
  )

  /** Data rows of a CSV text (header excluded). */
  def dataRows(text: String): Long =
    Rfc4180.parse(text).fold(_ => 0L, rows => math.max(0, rows.size - 1).toLong)

  def loadFile(f: ExportFile): LoadFile =
    LoadFile(f.path, sha(f.text), utf8(f.text).length.toLong, dataRows(f.text))

  def neptuneManifest(files: Vector[ExportFile], runId: String = GraphRunId): LoadManifest =
    loadManifest(files.map(loadFile).sortBy(_.path)).copy(runId = runId)

  val S3ManifestKey: String =
    s"output/graph/graph/load-manifests/type=s3/window=all/run=$GraphRunLabel/load-manifest.json"
  val CandidatesKey: String =
    s"output/graph/graph/edges/type=coauthor-candidates/window=$Window/run=$GraphRunLabel/part-00000.parquet"
  val CandidatesRef: String =
    s"s3a://$Bucket/output/graph/graph/edges/type=coauthor-candidates/window=$Window/run=$GraphRunLabel/"

  /** The run's `S3` load manifest listing one coauthor-candidates file. */
  val s3Manifest: LoadManifest = loadManifest(
    Vector(LoadFile(s"s3a://$Bucket/$CandidatesKey", sha("parquet"), 7L, 1L))
  ).copy(
    target = LoadTarget.S3,
    format = "parquet",
    schemaVersions = Map("CoauthorPairCandidate" -> 1)
  )

  /**
   * A fake store with the NEPTUNE manifest (bytes of `manifest`, default from `files`), every file,
   * the S3 manifest and the candidates file, and a marker listing all of them.
   */
  def store(
      files: Vector[ExportFile] = defaultFiles(),
      manifest: Option[LoadManifest] = None,
      extra: Vector[(String, String)] = Vector.empty
  ): FakeObjectStore = {
    val m = manifest.getOrElse(neptuneManifest(files))
    val line = Json.canonicalLine(m)
    val s3Line = Json.canonicalLine(s3Manifest)
    val s = new FakeObjectStore
    def put(key: String, text: String) = s.seed(S3Location(Bucket, key), utf8(text), Map.empty)
    put(ManifestKey, line)
    put(S3ManifestKey, s3Line)
    put(CandidatesKey, "parquet")
    files.foreach(f => put(f.key, f.text))
    extra.foreach((k, t) => put(k, t))
    val entries =
      Vector(
        RunCompleteFile(rel(ManifestKey), utf8(line).length.toLong, sha(line), None),
        RunCompleteFile(rel(S3ManifestKey), utf8(s3Line).length.toLong, sha(s3Line), None),
        RunCompleteFile(rel(CandidatesKey), 7L, sha("parquet"), None)
      ) ++ m.files.map { lf =>
        val key = lf.path.stripPrefix(s"s3a://$Bucket/")
        RunCompleteFile(rel(key), lf.bytes, lf.sha256, None)
      }
    put(MarkerKey, marker(entries.distinctBy(_.path)))
    s
  }

  val S3ManifestUri: String = s"s3a://$Bucket/$S3ManifestKey"
}
