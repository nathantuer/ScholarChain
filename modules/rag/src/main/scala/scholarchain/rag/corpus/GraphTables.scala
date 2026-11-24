package scholarchain.rag.corpus

import java.nio.charset.StandardCharsets
import java.nio.file.Path

import scholarchain.core.ids.RunIds
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.storage.embedding.SourceRef
import scholarchain.storage.load.{LoadError, RecordSource}
import scholarchain.storage.parquet.ParquetRows
import scholarchain.storage.ports.ObjectStore
import scholarchain.storage.retry.Retrier
import scholarchain.storage.uri.S3Uri
import upickle.default.ReadWriter

/** One row and the table file it was read from (`LoadFile.path` as written, `sha256`). */
final case class Sourced[A](row: A, ref: SourceRef)

/**
 * The Phase 6 tables the corpus builder reads (RAG.md section 1), each row with its file. Windows
 * come from the graph run manifest (`windows.computed`, `windows.headline`), never hard-coded.
 * `provenance` and `policyVersion` are the graph run's (its `S3` load manifest).
 */
final case class GraphTables(
    graphRunId: String,
    provenance: Provenance,
    policyVersion: String,
    windows: Vector[TimeWindow],
    headline: TimeWindow,
    nodes: Vector[Sourced[GraphNode]],
    edges: Vector[Sourced[GraphEdge]],
    metrics: Vector[Sourced[ResearcherMetricsV2]],
    components: Vector[Sourced[ComponentMembership]],
    communities: Vector[Sourced[CommunityMembership]],
    bridges: Vector[Sourced[BridgeMetric]],
    coreness: Vector[Sourced[Coreness]],
    crossEdges: Vector[Sourced[CrossCommunityEdge]],
    paths: Vector[Sourced[PathEvidence]],
    summaries: Vector[Sourced[SemanticSummary]],
    corpusInputs: Vector[SourceRef]
)

/** A failure to read the graph run: a code and a detail without data values. */
final case class GraphReadError(code: String, detail: String)

/**
 * Reads a graph run's tables through storage's object-store port and Parquet reader (RAG.md section
 * 9). Order: `_RUN_COMPLETE.json` (its run ID must be the graph run), the run manifest (windows),
 * the `S3` and `S3_VECTORS` load manifests; then every table file the builder needs, each checked
 * twice: against the run completion marker (`MARKER_MISMATCH`) and, by storage's downloader,
 * against the manifest SHA-256 (`HASH_MISMATCH`). Undecodable rows fail the read
 * (`ROW_DECODE_FAILED`): the builder never works on a partial table.
 */
object GraphReader {

  private val TablePattern =
    "^.*/graph/(nodes|edges|metrics|path-evidence|semantic-summaries)/type=([^/]+)/window=([^/]+)/.*$".r

  /** `(family, type, window)` of a table file path, when it is a table file. */
  def classify(path: String): Option[(String, String, String)] = path match {
    case TablePattern(f, t, w) => Some((f, t, w))
    case _ => None
  }

  private val SummaryTypes = Set("researcher", "community", "path", "work", "topic")
  private val NodeTypes = Set("researcher", "work", "topic", "venue", "institution")
  private val EdgeTypes =
    Set("authored", "has-topic", "published-in", "affiliated-with", "coauthored-with")

  def runDir(root: String, graphRunId: String): Either[GraphReadError, String] =
    RunIds
      .snapshotLabel(graphRunId)
      .left
      .map(GraphReadError("INVALID_RUN_ID", _))
      .map(l => s"${root.stripSuffix("/")}/graph/run=$l")

  def manifestUri(
      root: String,
      graphRunId: String,
      target: String
  ): Either[GraphReadError, String] =
    RunIds
      .snapshotLabel(graphRunId)
      .left
      .map(GraphReadError("INVALID_RUN_ID", _))
      .map(l =>
        s"${root.stripSuffix("/")}/graph/load-manifests/type=$target/window=all/run=$l/load-manifest.json"
      )

  private def fetch(
      objects: ObjectStore,
      retrier: Retrier,
      uri: String
  ): Either[GraphReadError, Array[Byte]] =
    for {
      loc <- S3Uri.parse(uri).left.map(e => GraphReadError("INVALID_URI", e.message))
      o <- retrier(objects.get(loc)).left.map(e => GraphReadError(e.code, e.message))
      b <- o.map(_.bytes).toRight(GraphReadError("NOT_FOUND", uri))
    } yield b

  private def text(b: Array[Byte]) = new String(b, StandardCharsets.UTF_8)

  def read(
      objects: ObjectStore,
      retrier: Retrier,
      root: String,
      graphRunId: String,
      tmpDir: Path
  ): Either[GraphReadError, GraphTables] =
    for {
      dir <- runDir(root, graphRunId)
      markerBytes <- fetch(objects, retrier, s"$dir/_RUN_COMPLETE.json")
      marker <- Json
        .parse[RunComplete](text(markerBytes))
        .left
        .map(GraphReadError("MARKER_MALFORMED", _))
      _ <-
        if (marker.runId == graphRunId) Right(())
        else Left(GraphReadError("MARKER_RUN_MISMATCH", s"marker names ${marker.runId}"))
      runBytes <- fetch(objects, retrier, s"$dir/run-manifest.json")
      windows <- windowsOf(text(runBytes))
      s3Uri <- manifestUri(root, graphRunId, "s3")
      s3Bytes <- fetch(objects, retrier, s3Uri)
      s3 <- Json
        .parse[LoadManifest](text(s3Bytes))
        .left
        .map(GraphReadError("MANIFEST_MALFORMED", _))
      svUri <- manifestUri(root, graphRunId, "s3-vectors")
      svBytes <- fetch(objects, retrier, svUri)
      sv <- Json
        .parse[LoadManifest](text(svBytes))
        .left
        .map(GraphReadError("MANIFEST_MALFORMED", _))
      _ <-
        if (s3.runId == graphRunId && sv.runId == graphRunId) Right(())
        else Left(GraphReadError("MANIFEST_RUN_MISMATCH", "a load manifest names another run"))
      markerFiles = marker.files.map(f => f.path -> f.sha256).toMap
      graphPrefix = s"${root.stripSuffix("/")}/graph/"
      wanted = s3.files.filter(f =>
        classify(f.path).exists {
          case ("nodes", t, _) => NodeTypes(t)
          case ("edges", t, _) => EdgeTypes(t)
          case ("metrics", t, _) =>
            Set(
              "researcher-collaboration",
              "components",
              "communities",
              "bridges",
              "kcore",
              "cross-community-edges"
            )(t)
          case ("path-evidence", _, _) => true
          case _ => false
        }
      ) ++ sv.files.filter(f =>
        classify(f.path).exists((fam, tp, _) => fam == "semantic-summaries" && SummaryTypes(tp))
      )
      _ <- wanted.find { f =>
        val rel = f.path.stripPrefix(graphPrefix)
        rel == f.path || !markerFiles.get(rel).contains(f.sha256)
      } match {
        case Some(f) =>
          Left(GraphReadError("MARKER_MISMATCH", s"${f.path} differs from _RUN_COMPLETE.json"))
        case None => Right(())
      }
      dl = ParquetRows.downloader(objects, retrier, tmpDir)
      tables <- readTables(wanted, dl)
    } yield {
      val (w, h) = windows
      def rows[A](family: String, types: Set[String]): Vector[Sourced[A]] =
        tables.collect {
          case (f, t, refRows) if f == family && types(t) =>
            refRows.asInstanceOf[Vector[Sourced[A]]]
        }.flatten
      GraphTables(
        graphRunId = graphRunId,
        provenance = s3.provenance,
        policyVersion = s3.policyVersion,
        windows = w,
        headline = h,
        nodes = rows[GraphNode]("nodes", NodeTypes),
        edges = rows[GraphEdge]("edges", EdgeTypes),
        metrics = rows[ResearcherMetricsV2]("metrics", Set("researcher-collaboration")),
        components = rows[ComponentMembership]("metrics", Set("components")),
        communities = rows[CommunityMembership]("metrics", Set("communities")),
        bridges = rows[BridgeMetric]("metrics", Set("bridges")),
        coreness = rows[Coreness]("metrics", Set("kcore")),
        crossEdges = rows[CrossCommunityEdge]("metrics", Set("cross-community-edges")),
        paths = rows[PathEvidence]("path-evidence", Set("path-evidence")),
        summaries = rows[SemanticSummary](
          "semantic-summaries",
          Set("researcher", "community", "path", "work", "topic")
        ),
        corpusInputs = Vector(
          SourceRef(s3Uri, scholarchain.core.ids.IdEncoding.sha256Hex(s3Bytes)),
          SourceRef(svUri, scholarchain.core.ids.IdEncoding.sha256Hex(svBytes))
        )
      )
    }

  /** `windows.computed` and `windows.headline` of the graph run manifest. */
  def windowsOf(runManifest: String): Either[GraphReadError, (Vector[TimeWindow], TimeWindow)] =
    try
      {
        val p = ujson.read(runManifest)("parameters").obj
        val computed = p("windows.computed").str.split(',').toVector.filter(_.nonEmpty)
        for {
          ws <- computed.foldLeft[Either[String, Vector[TimeWindow]]](Right(Vector()))((acc, l) =>
            acc.flatMap(v => TimeWindow.parse(l).map(v :+ _))
          )
          h <- TimeWindow.parse(p("windows.headline").str)
          _ <- if (ws.contains(h)) Right(()) else Left("the headline window is not computed")
        } yield (ws, h)
      }.left.map(GraphReadError("RUN_MANIFEST_MALFORMED", _))
    catch {
      case _: Exception => Left(GraphReadError("RUN_MANIFEST_MALFORMED", "no window parameters"))
    }

  private def decoderOf(family: String, tpe: String): (ReadWriter[?], String) =
    (family, tpe) match {
      case ("nodes", _) => (summon[ReadWriter[GraphNode]], "nodeId")
      case ("edges", _) => (summon[ReadWriter[GraphEdge]], "edgeId")
      case ("metrics", "researcher-collaboration") =>
        (summon[ReadWriter[ResearcherMetricsV2]], "researcherId")
      case ("metrics", "components") => (summon[ReadWriter[ComponentMembership]], "researcherId")
      case ("metrics", "communities") => (summon[ReadWriter[CommunityMembership]], "researcherId")
      case ("metrics", "bridges") => (summon[ReadWriter[BridgeMetric]], "researcherId")
      case ("metrics", "kcore") => (summon[ReadWriter[Coreness]], "researcherId")
      case ("metrics", _) => (summon[ReadWriter[CrossCommunityEdge]], "communityA")
      case ("path-evidence", _) => (summon[ReadWriter[PathEvidence]], "pathId")
      case _ => (summon[ReadWriter[SemanticSummary]], "summaryId")
    }

  private def readTables(
      files: Vector[LoadFile],
      dl: LoadFile => Either[LoadError, Path]
  ): Either[GraphReadError, Vector[(String, String, Vector[Sourced[Any]])]] =
    files.foldLeft[Either[GraphReadError, Vector[(String, String, Vector[Sourced[Any]])]]](
      Right(Vector())
    ) { (acc, f) =>
      acc.flatMap { v =>
        val (family, tpe, _) = classify(f.path).get
        val (rw, idField) = decoderOf(family, tpe)
        val src: RecordSource[Any] =
          ParquetRows.source[Any](dl, idField)(using rw.asInstanceOf[ReadWriter[Any]])
        src.read(f) match {
          case Left(e) => Left(GraphReadError(e.code, e.detail))
          case Right(rows) =>
            rows.collectFirst { case Left(re) => re } match {
              case Some(re) => Left(GraphReadError(re.reason, s"${f.path}: ${re.detail.take(200)}"))
              case None =>
                val ref = SourceRef(f.path, f.sha256)
                Right(v :+ ((family, tpe, rows.collect { case Right(a) => Sourced(a, ref) })))
            }
        }
      }
    }
}
