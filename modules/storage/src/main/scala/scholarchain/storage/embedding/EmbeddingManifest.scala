package scholarchain.storage.embedding

import scholarchain.core.ids.{IdKind, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.layout.CuratedLayout
import scholarchain.core.model.TimeWindow
import scholarchain.storage.layout.StorageLayout
import scholarchain.storage.uri.S3Uri
import scholarchain.storage.vectors.MetadataValue

/**
 * Object keys of section 16.3 (colon-free segments, put-if-absent, never overwritten):
 *
 * {{{
 * {root}/semantic-context/type=embedding-manifest/graph-run=run-<g>/ingest=run-<i>/manifest.json
 * {root}/semantic-context/type=embedding-manifest/graph-run=run-<g>/ingest=run-<i>/units/part-<nnnnn>.jsonl
 * {root}/semantic-context/type=embedding-manifest/graph-run=run-<g>/ingest=run-<i>/plan-rejected.jsonl
 * {root}/semantic-context/type=summary-doc/window=<w>/run=run-<r>/<ss1 hex>.json
 * {root}/semantic-context/type=chunk-doc/window=<w>/run=run-<r>/<ch1 hex>.json
 * {root}/reports/embedding-ingest/graph-run=run-<g>/ingest=run-<i>/attempt=run-<a>/<file>
 * }}}
 */
object EmbeddingLayout {

  val HeaderFile: String = "manifest.json"
  val PlanRejectedFile: String = "plan-rejected.jsonl"
  val UnitOutcomesFile: String = "unit-outcomes.jsonl"

  private def root(r: String): Either[String, String] =
    CuratedLayout.validateRoot(r).flatMap { v =>
      if (v.startsWith("s3://") || v.startsWith("s3a://"))
        Right(S3Uri.toSdkUri(v).fold(_ => v, identity))
      else Left(s"store root '$r' must be an s3:// or s3a:// URI")
    }

  private def checked(uri: String): Either[String, String] =
    S3Uri.parse(uri).map(S3Uri.render).left.map(e => s"INVALID_OBJECT_KEY: ${e.message}")

  private def label(run: String) = RunIds.snapshotLabel(run)

  def manifestDir(
      storeRoot: String,
      graphRunId: String,
      ingestRunId: String
  ): Either[String, String] =
    for {
      r <- root(storeRoot)
      g <- label(graphRunId)
      i <- label(ingestRunId)
    } yield s"$r/${StorageLayout.SemanticContextZone}/type=embedding-manifest/graph-run=$g/ingest=$i/"

  def header(storeRoot: String, graphRunId: String, ingestRunId: String): Either[String, String] =
    manifestDir(storeRoot, graphRunId, ingestRunId).flatMap(d => checked(d + HeaderFile))

  def part(
      storeRoot: String,
      graphRunId: String,
      ingestRunId: String,
      n: Int
  ): Either[String, String] =
    manifestDir(storeRoot, graphRunId, ingestRunId).flatMap(d =>
      checked(f"${d}units/part-$n%05d.jsonl")
    )

  def planRejected(
      storeRoot: String,
      graphRunId: String,
      ingestRunId: String
  ): Either[String, String] =
    manifestDir(storeRoot, graphRunId, ingestRunId).flatMap(d => checked(d + PlanRejectedFile))

  /** The summary document (section 5.4); `recordRunId` is the record's `provenance.runId`. */
  def summaryDoc(storeRoot: String, windowLabel: String, recordRunId: String, ss1: String) =
    StorageLayout.summaryDoc(storeRoot, windowLabel, recordRunId, ss1).flatMap(checked)

  def chunkDoc(
      storeRoot: String,
      windowLabel: String,
      recordRunId: String,
      ch1: String
  ): Either[String, String] =
    for {
      r <- root(storeRoot)
      w <- TimeWindow.parse(windowLabel).map(_.label)
      g <- label(recordRunId)
      _ <- StableIds.validate(IdKind.TextUnit, ch1)
      u <- checked(
        s"$r/${StorageLayout.SemanticContextZone}/type=chunk-doc/window=$w/run=$g/${ch1.stripPrefix("ch1:")}.json"
      )
    } yield u

  def attemptDir(
      storeRoot: String,
      graphRunId: String,
      ingestRunId: String,
      attemptRunId: String
  ): Either[String, String] =
    for {
      r <- root(storeRoot)
      g <- label(graphRunId)
      i <- label(ingestRunId)
      a <- label(attemptRunId)
    } yield s"$r/${StorageLayout.ReportsZone}/embedding-ingest/graph-run=$g/ingest=$i/attempt=$a/"
}

/**
 * Bounds of one ingest run (section 16.3; configuration, recorded in the header). `maxUnitsPerRun`
 * 1..100,000 (default 10,000, Q1 human-reported): planning above it fails `MANIFEST_BOUND_EXCEEDED`
 * and writes nothing. `putBatchSize` 1..500, `embedBatchSize` ≥ 1 (capped by the model's
 * `maxBatchSize`), `maxReceives` ≥ 1, `getBatchSize` 1..100, `unitsPerPart` ≥ 1.
 */
final case class PlanBounds(
    maxUnitsPerRun: Int = 10000,
    unitsPerPart: Int = 5000,
    putBatchSize: Int = 100,
    embedBatchSize: Int = 16,
    maxReceives: Int = 3,
    getBatchSize: Int = 100
) {
  def errors: Vector[String] = Vector(
    Option.when(maxUnitsPerRun < 1 || maxUnitsPerRun > 100000)("maxUnitsPerRun outside 1..100000"),
    Option.when(unitsPerPart < 1)("unitsPerPart < 1"),
    Option.when(putBatchSize < 1 || putBatchSize > 500)("putBatchSize outside 1..500"),
    Option.when(embedBatchSize < 1)("embedBatchSize < 1"),
    Option.when(maxReceives < 1)("maxReceives < 1"),
    Option.when(getBatchSize < 1 || getBatchSize > 100)("getBatchSize outside 1..100")
  ).flatten

  def toJson: ujson.Obj = ujson.Obj(
    "embedBatchSize" -> embedBatchSize,
    "getBatchSize" -> getBatchSize,
    "maxReceives" -> maxReceives,
    "maxUnitsPerRun" -> maxUnitsPerRun,
    "putBatchSize" -> putBatchSize,
    "unitsPerPart" -> unitsPerPart
  )
}

object PlanBounds {
  def fromJson(j: ujson.Value): PlanBounds = PlanBounds(
    j("maxUnitsPerRun").num.toInt,
    j("unitsPerPart").num.toInt,
    j("putBatchSize").num.toInt,
    j("embedBatchSize").num.toInt,
    j("maxReceives").num.toInt,
    j("getBatchSize").num.toInt
  )
}

/** A document to write before its vector: object URI, canonical bytes (as UTF-8), SHA-256. */
final case class PlannedDocument(uri: String, content: String, sha256: String)

/**
 * The parent summary document of a chunk unit (review R-P8 MAJOR-2): every chunk line carries the
 * parent's URI and SHA-256; only the first chunk of the parent in manifest order (the carrier)
 * carries its `content`, so a parent is stored once per manifest. The runner writes the parent from
 * the carrier and checks it (`head`, SHA-256) for every other chunk.
 */
final case class ParentDocument(uri: String, sha256: String, content: Option[String]) {
  def planned: Option[PlannedDocument] = content.map(PlannedDocument(uri, _, sha256))
}

object ParentDocument {
  def of(d: PlannedDocument): ParentDocument = ParentDocument(d.uri, d.sha256, Some(d.content))
}

/**
 * One unit line (section 16.3), canonical JSON. Besides the design's fields it carries the document
 * to write (`document`, and for a chunk its `parentDocument`, whose content only the carrier chunk
 * holds), because the runner writes documents after the unchanged check (m6) and has no other copy
 * of the text; the part's SHA-256 pins them. `text` is not stored separately: it is read from the
 * document.
 */
final case class ManifestUnit(
    unitIndex: Int,
    vectorKey: String,
    index: String,
    slot: String,
    textS3Uri: String,
    textHash: String,
    textChars: Int,
    metadata: Map[String, MetadataValue],
    chunk: Option[ujson.Obj],
    evidenceCount: Int,
    templateVersion: String,
    sourceRefs: Vector[SourceRef],
    document: PlannedDocument,
    parentDocument: Option[ParentDocument]
) {

  /** The embedded text, read from the document (summary `text` or chunk `text`). */
  def text: Either[String, String] =
    try Right(ujson.read(document.content)("text").str)
    catch { case _: Exception => Left("the unit's document has no text") }
}

object ManifestUnit {

  def metadataToJson(m: Map[String, MetadataValue]): ujson.Obj =
    ujson.Obj.from(m.toVector.sortBy(_._1).map((k, v) => k -> v.toJson))

  def metadataFromJson(j: ujson.Value): Map[String, MetadataValue] =
    j.obj.toVector.map { (k, v) =>
      k -> (v match {
        case ujson.Str(s) => MetadataValue.Str(s)
        case ujson.Num(n) => MetadataValue.Num(n)
        case ujson.Bool(b) => MetadataValue.Bool(b)
        case ujson.Arr(xs) => MetadataValue.StrList(xs.toVector.map(_.str))
        case _ => throw new IllegalArgumentException(s"metadata $k is not a value")
      })
    }.toMap

  private def doc(d: PlannedDocument) =
    ujson.Obj("content" -> d.content, "sha256" -> d.sha256, "uri" -> d.uri)

  private def docFrom(j: ujson.Value) =
    PlannedDocument(j("uri").str, j("content").str, j("sha256").str)

  private def parent(p: ParentDocument) =
    ujson.Obj.from(
      p.content.map(c => "content" -> ujson.Str(c)).toVector ++ Vector(
        "sha256" -> ujson.Str(p.sha256),
        "uri" -> ujson.Str(p.uri)
      )
    )

  private def parentFrom(j: ujson.Value) =
    ParentDocument(j("uri").str, j("sha256").str, j.obj.get("content").map(_.str))

  def toJson(u: ManifestUnit): ujson.Obj = ujson.Obj(
    "chunk" -> u.chunk.getOrElse(ujson.Null),
    "document" -> doc(u.document),
    "documentKey" -> S3Uri.parse(u.document.uri).fold(_ => "", _.key),
    "documentSha256" -> u.document.sha256,
    "evidenceCount" -> u.evidenceCount,
    "index" -> u.index,
    "metadata" -> metadataToJson(u.metadata),
    "parentDocument" -> u.parentDocument.fold[ujson.Value](ujson.Null)(parent),
    "slot" -> u.slot,
    "sourceRefs" -> ujson.Arr.from(
      u.sourceRefs.map(r => ujson.Obj("path" -> r.path, "sha256" -> r.sha256))
    ),
    "templateVersion" -> u.templateVersion,
    "textChars" -> u.textChars,
    "textHash" -> u.textHash,
    "textS3Uri" -> u.textS3Uri,
    "unitIndex" -> u.unitIndex,
    "vectorKey" -> u.vectorKey
  )

  def line(u: ManifestUnit): String = Json.canonicalLine[ujson.Value](toJson(u))

  def fromLine(s: String): Either[String, ManifestUnit] =
    try {
      val j = ujson.read(s)
      Right(
        ManifestUnit(
          j("unitIndex").num.toInt,
          j("vectorKey").str,
          j("index").str,
          j("slot").str,
          j("textS3Uri").str,
          j("textHash").str,
          j("textChars").num.toInt,
          metadataFromJson(j("metadata")),
          j("chunk") match {
            case o: ujson.Obj => Some(o)
            case _ => None
          },
          j("evidenceCount").num.toInt,
          j("templateVersion").str,
          j("sourceRefs").arr.toVector.map(r => SourceRef(r("path").str, r("sha256").str)),
          docFrom(j("document")),
          j("parentDocument") match {
            case ujson.Null => None
            case o => Some(parentFrom(o))
          }
        )
      )
    } catch { case e: Exception => Left(s"malformed unit line: ${e.getClass.getSimpleName}") }
}

/** One part of the manifest as listed in the header. */
final case class ManifestPart(uri: String, sha256: String, units: Int, bytes: Long)

/** Per-index entry of the header: unit count and the index spec values. */
final case class ManifestIndex(name: String, units: Int, spec: ujson.Obj)

/** The header `manifest.json` (section 16.3). */
final case class ManifestHeader(
    ingestRunId: String,
    graphRunId: String,
    corpusRunId: String,
    createdAt: String,
    descriptor: EmbeddingModelDescriptor,
    indexes: Vector[ManifestIndex],
    parts: Vector[ManifestPart],
    unitCount: Int,
    planRejected: Int,
    duplicateSkipped: Int,
    sourceOmitted: Long,
    bounds: PlanBounds,
    corpusInputs: Vector[SourceRef],
    templateVersions: Vector[String],
    codeVersion: String,
    mode: String = "s3vectors"
)

object ManifestHeader {

  val Format: String = "scholarchain-embedding-manifest/v1"

  def toJson(h: ManifestHeader): ujson.Obj = ujson.Obj(
    "bounds" -> h.bounds.toJson,
    "codeVersion" -> h.codeVersion,
    "corpusInputs" -> ujson.Arr.from(
      h.corpusInputs.map(r => ujson.Obj("path" -> r.path, "sha256" -> r.sha256))
    ),
    "corpusRunId" -> h.corpusRunId,
    "createdAt" -> h.createdAt,
    "descriptor" -> EmbeddingModelDescriptor.toJson(h.descriptor),
    "duplicateSkipped" -> h.duplicateSkipped,
    "format" -> Format,
    "graphRunId" -> h.graphRunId,
    "indexes" -> ujson.Arr.from(
      h.indexes.map(i => ujson.Obj("name" -> i.name, "spec" -> i.spec, "units" -> i.units))
    ),
    "ingestRunId" -> h.ingestRunId,
    "mode" -> h.mode,
    "parts" -> ujson.Arr.from(
      h.parts.map(p =>
        ujson.Obj(
          "bytes" -> p.bytes.toDouble,
          "sha256" -> p.sha256,
          "units" -> p.units,
          "uri" -> p.uri
        )
      )
    ),
    "planRejected" -> h.planRejected,
    "sourceOmitted" -> h.sourceOmitted.toDouble,
    "templateVersions" -> ujson.Arr.from(h.templateVersions.map(ujson.Str(_))),
    "unitCount" -> h.unitCount
  )

  def bytes(h: ManifestHeader): Array[Byte] =
    Json.canonical[ujson.Value](toJson(h)).getBytes("UTF-8")

  def fromBytes(b: Array[Byte]): Either[String, ManifestHeader] =
    try {
      val j = ujson.read(new String(b, "UTF-8"))
      if (j("format").str != Format) Left(s"format is not $Format")
      else
        EmbeddingModelDescriptor.fromJson(j("descriptor")).map { d =>
          ManifestHeader(
            j("ingestRunId").str,
            j("graphRunId").str,
            j("corpusRunId").str,
            j("createdAt").str,
            d,
            j("indexes").arr.toVector
              .map(i => ManifestIndex(i("name").str, i("units").num.toInt, i("spec").obj)),
            j("parts").arr.toVector.map(p =>
              ManifestPart(
                p("uri").str,
                p("sha256").str,
                p("units").num.toInt,
                p("bytes").num.toLong
              )
            ),
            j("unitCount").num.toInt,
            j("planRejected").num.toInt,
            j("duplicateSkipped").num.toInt,
            j("sourceOmitted").num.toLong,
            PlanBounds.fromJson(j("bounds")),
            j("corpusInputs").arr.toVector.map(r => SourceRef(r("path").str, r("sha256").str)),
            j("templateVersions").arr.toVector.map(_.str),
            j("codeVersion").str,
            j("mode").str
          )
        }
    } catch { case e: Exception => Left(s"malformed manifest header: ${e.getClass.getSimpleName}") }
}
