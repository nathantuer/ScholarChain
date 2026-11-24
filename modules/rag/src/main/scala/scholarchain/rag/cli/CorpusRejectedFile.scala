package scholarchain.rag.cli

import java.nio.charset.StandardCharsets

import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.Json
import scholarchain.rag.corpus.{CorpusBuild, CorpusRejection}
import scholarchain.storage.cli.EmbeddingStores
import scholarchain.storage.embedding.EmbeddingLayout
import scholarchain.storage.ports.PutOutcome
import scholarchain.storage.uri.S3Uri

/**
 * `corpus-rejected.jsonl` (review R-P8-2 N-MINOR-5, RAG.md section 12.3): every unit or existing
 * source record dropped **before planning**, one canonical JSON line each, sorted byte-wise:
 *
 *   - `stage` `corpus-build-rejected`: a record the builder could not emit (`INVALID_RECORD`,
 *     `TEXT_NOT_NFC`, `CORPUS_DUPLICATE_SUBJECT`);
 *   - `stage` `corpus-build-excluded`: an existing source record left without a document
 *     (`COMMUNITY_BELOW_MIN_SIZE`, `RESEARCHER_YEAR_COUNT_MISMATCH`, `WORK_UNDATED`,
 *     `INSTITUTION_WITHOUT_FACTS`);
 *   - `stage` `titan-token-guard`: a unit refused by the plan-time Titan bound
 *     (`TITAN_TOKEN_BOUND`).
 *
 * Fields: `stage`, `reason`, `subjectId`, `windowLabel`, `recordId` (the `ss1:` summary ID when a
 * summary existed, else `null`), `detail`, and the provenance `graphRunId` and `corpusRunId`. The
 * live command writes it beside the manifest (`EmbeddingLayout.manifestDir` + [[FileName]]),
 * put-if-absent with its SHA-256 under the ingest run; the dry run writes it into `--out`.
 * Rejections from storage's planner stay in storage's `plan-rejected.jsonl`.
 */
object CorpusRejectedFile {

  val FileName: String = "corpus-rejected.jsonl"

  val BuildRejected: String = "corpus-build-rejected"
  val BuildExcluded: String = "corpus-build-excluded"
  val TitanGuard: String = "titan-token-guard"

  private def line(stage: String, g: String, c: String, r: CorpusRejection): String =
    Json.canonicalLine[ujson.Value](
      ujson.Obj(
        "stage" -> stage,
        "reason" -> r.reason,
        "subjectId" -> r.subjectId,
        "windowLabel" -> r.windowLabel,
        "recordId" -> r.recordId.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
        "detail" -> r.detail.take(300),
        "graphRunId" -> g,
        "corpusRunId" -> c
      )
    )

  /** The sorted lines of one build: rejections, exclusions and Titan-guarded units. */
  def lines(
      graphRunId: String,
      corpusRunId: String,
      built: CorpusBuild,
      guarded: Vector[CorpusRejection]
  ): Vector[String] =
    (built.rejected.map(line(BuildRejected, graphRunId, corpusRunId, _)) ++
      built.excluded.map(line(BuildExcluded, graphRunId, corpusRunId, _)) ++
      guarded.map(line(TitanGuard, graphRunId, corpusRunId, _)))
      .sortWith((a, b) => IdEncoding.compareUtf8(a, b) < 0)

  def bytes(lines: Vector[String]): Array[Byte] =
    lines.map(_ + "\n").mkString.getBytes(StandardCharsets.UTF_8)

  /** The object URI beside the manifest of (graph run, ingest run). */
  def uri(storeRoot: String, graphRunId: String, ingestRunId: String): Either[String, String] =
    EmbeddingLayout
      .manifestDir(storeRoot, graphRunId, ingestRunId)
      .flatMap(d => S3Uri.parse(d + FileName).map(S3Uri.render).left.map(_.message))

  /**
   * Writes the file put-if-absent (one retrier call, storage's retry policy) and returns its URI
   * and SHA-256. Same bytes already present: success. Other bytes: `CORPUS_REJECTED_CONFLICT`.
   */
  def write(
      stores: EmbeddingStores,
      graphRunId: String,
      ingestRunId: String,
      lines: Vector[String]
  ): Either[String, (String, String)] = {
    val b = bytes(lines)
    val sha = IdEncoding.sha256Hex(b)
    for {
      u <- uri(stores.storeRoot, graphRunId, ingestRunId).left.map(m => s"INVALID_OBJECT_KEY: $m")
      loc <- S3Uri.parse(u).left.map(e => s"INVALID_OBJECT_KEY: ${e.message}")
      _ <- stores.retrier(stores.objects.putIfAbsent(loc, b, sha, ingestRunId)) match {
        case Left(e) => Left(s"CORPUS_REJECTED_WRITE: ${e.code}")
        case Right(PutOutcome.Conflict(_)) =>
          Left(s"CORPUS_REJECTED_CONFLICT: $u holds other content")
        case Right(_) => Right(())
      }
    } yield (u, sha)
  }

  /** The report entry: count, counts by stage and reason, and where the file is. */
  def summary(lines: Vector[String], location: ujson.Value, sha256: ujson.Value): ujson.Obj = {
    val parsed = lines.map(ujson.read(_))
    def counts(k: String) = ujson.Obj.from(
      parsed
        .groupBy(_(k).str)
        .toVector
        .sortBy(_._1)
        .map((r, xs) => r -> ujson.Num(xs.size.toDouble))
    )
    ujson.Obj(
      "records" -> lines.size,
      "byStage" -> counts("stage"),
      "byReason" -> counts("reason"),
      "file" -> location,
      "sha256" -> sha256
    )
  }
}
