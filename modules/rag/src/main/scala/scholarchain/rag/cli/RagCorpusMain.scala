package scholarchain.rag.cli

import java.lang.management.{ManagementFactory, MemoryType}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, LinkOption, Path, Paths}
import java.time.{Duration, Instant}

import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

import scholarchain.core.ids.{IdEncoding, RunIdGenerator, RunIds}
import scholarchain.core.model.SummarySubjectType
import scholarchain.rag.context.{SemanticContext, SemanticContextRetriever, SemanticQuery}
import scholarchain.rag.corpus.*
import scholarchain.rag.embed.Descriptors
import scholarchain.rag.local.{LocalFileObjectStore, LocalMount}
import scholarchain.rag.templates.RagTemplates
import scholarchain.storage.aws.{
  EnqueueResult,
  ScheduledHeartbeats,
  SqsBatchProducer,
  SqsQueueSettings,
  SqsWorkQueue
}
import scholarchain.storage.cli.{EmbeddingCommands, EmbeddingStores}
import scholarchain.storage.embedding.*
import scholarchain.storage.retry.{Retrier, RetryPolicy}
import scholarchain.storage.uri.S3Uri
import scholarchain.storage.vectors.IndexSchemas
import software.amazon.awssdk.services.sqs.SqsClient

/**
 * The rag corpus CLI (RAG.md sections 9 and 12; R-D8-2 MINOR-3, ruling O10, repair-02).
 * Subcommands:
 *
 *   - `dry-run --graph-root file://<dir> --graph-run run1:<g> --run-id run1:<corpus> [--out <dir>]
 *     [--dimension d] [--ingest-run run1:<i>] [--attempt-run run1:<a>]`: the project's only dry
 *     run. Reads a local copy of a graph run through the read-only `LocalFileObjectStore`, builds
 *     the corpus, plans and ingests it with the **offline** embedder into storage's in-memory
 *     fakes, runs smoke queries, deletes its own temporary directory, and prints a JSON count
 *     report (also written to `<out>/corpus-report.json`). Labelled `offline-test`.
 *   - `build-corpus --config <file> --graph-root s3a://… --graph-run run1:<g> --run-id run1:<c>
 *     --ingest-run run1:<i> --store-root s3://… --profile <p> --confirm-run run1:<g>`: reads the
 *     graph run from S3, builds the corpus, applies the Titan token guard (bedrock), and writes the
 *     work-unit manifest through storage's planner against the live stores.
 *   - `ingest --config <file> --manifest <uri> --attempt-run run1:<a> [--verify] --provider
 *     bedrock|voyage --profile <p> --confirm-run run1:<g> [--queue manifest|sqs] [--skip-enqueue]`:
 *     runs storage's ingest runner against the live stores with the configured provider.
 *     `--queue manifest` (the default) leases batches from the manifest, as before; `--queue sqs`
 *     (H13-15) sends one message per batch to `queue.embedding-url` (skipped with `--skip-enqueue`)
 *     and consumes them with storage's `SqsWorkQueue` (DLQ `queue.embedding-dlq-url`); `--verify`
 *     is refused with SQS. Run only by the human, with a profile, in an approved ingestion window.
 *
 * `dry-run` and `build-corpus` accept `--shard i/n` (one subject shard of the builder; each shard
 * goes to its own `--ingest-run`) and record every unit or source record dropped before planning in
 * `corpus-rejected.jsonl` ([[CorpusRejectedFile]]). `ingest` refuses a `--manifest` outside the
 * configured store root (`STORE_ROOT_MISMATCH`).
 *
 * Live commands refuse a missing `--profile`, a missing or mismatched `--confirm-run`, the
 * `offline-test` embedder, and a missing or invalid `--config`. They are built and tested with
 * fakes only; they are never run without a recorded human approval (H8-5).
 *
 * Exit codes: 0 success, 1 failure, 2 refusal or usage error.
 */
object RagCorpusMain {

  def main(args: Array[String]): Unit = {
    val code = run(args.toVector, line => println(line))
    if (code != 0) sys.exit(code)
  }

  private val Flags = Set("--verify", "--skip-enqueue")

  def parse(args: Vector[String]): Either[String, (String, Map[String, String])] =
    args match {
      case cmd +: rest =>
        def loop(xs: List[String], acc: Map[String, String]): Either[String, Map[String, String]] =
          xs match {
            case Nil => Right(acc)
            case f :: tail if Flags(f) => loop(tail, acc + (f -> "true"))
            case k :: v :: tail if k.startsWith("--") && !v.startsWith("--") =>
              if (acc.contains(k)) Left(s"$k given twice") else loop(tail, acc + (k -> v))
            case k :: _ => Left(s"unexpected or incomplete argument '${k.take(40)}'")
          }
        loop(rest.toList, Map()).map(cmd -> _)
      case _ => Left("usage: dry-run | build-corpus | ingest")
    }

  private def refuse(out: String => Unit, m: String): Int = { out(s"REFUSED: $m"); 2 }

  def run(
      args: Vector[String],
      out: String => Unit,
      factory: LiveFactoryMaker = AwsLiveFactory.maker
  ): Int =
    parse(args) match {
      case Left(m) => refuse(out, m)
      case Right(("dry-run", a)) => dryRun(a, out)
      case Right(("build-corpus", a)) => buildCorpus(a, out, factory)
      case Right(("ingest", a)) => ingest(a, out, factory)
      case Right((c, _)) => refuse(out, s"unknown subcommand '${c.take(40)}'")
    }

  private def runId(a: Map[String, String], k: String): Either[String, String] =
    a.get(k)
      .toRight(s"$k is required")
      .flatMap(r => if (RunIds.isValid(r)) Right(r) else Left(s"$k is not a run1: ID"))

  /** The live refusals shared by `build-corpus` and `ingest` (Phase 7 pattern). */
  private def liveArgs(a: Map[String, String], graphRun: Option[String]): Either[String, Unit] =
    if (a.get("--profile").forall(_.isBlank)) Left("writing to AWS requires --profile")
    else if (!a.contains("--confirm-run")) Left("writing to AWS requires --confirm-run <graph run>")
    else if (!RunIds.isValid(a("--confirm-run"))) Left("--confirm-run is not a run1: graph run ID")
    else if (graphRun.exists(g => !a.get("--confirm-run").contains(g)))
      Left("CONFIRM_RUN_MISMATCH: --confirm-run is not the graph run")
    else Right(())

  private def config(a: Map[String, String]): Either[String, RagIngestConfig] =
    a.get("--config")
      .toRight("--config <file> is required for a live command")
      .flatMap(p => RagIngestConfig.load(Paths.get(p)).left.map(_.mkString("; ")))

  private def nowIso(): String = Instant.now().toString

  // ---- live commands

  /**
   * `--shard i/n` (review R-P8-2 N-MINOR-2): the builder's subject shard (SHA-256 of the subject ID
   * mod n equals i), 0 <= i < n <= [[MaxShards]]. Absent: the whole corpus.
   */
  def shardArg(a: Map[String, String]): Either[String, Option[(Int, Int)]] =
    a.get("--shard") match {
      case None => Right(None)
      case Some(v) =>
        v.split('/') match {
          case Array(i, n) =>
            (i.toIntOption, n.toIntOption) match {
              case (Some(x), Some(y)) if y >= 1 && y <= MaxShards && x >= 0 && x < y =>
                Right(Some(x -> y))
              case _ => Left(s"--shard must be i/n with 0 <= i < n <= $MaxShards")
            }
          case _ => Left(s"--shard must be i/n with 0 <= i < n <= $MaxShards")
        }
    }

  val MaxShards: Int = 1024

  private def shardJson(s: Option[(Int, Int)]): ujson.Value =
    s.fold[ujson.Value](ujson.Null)((i, n) => ujson.Str(s"$i/$n"))

  def buildCorpus(a: Map[String, String], out: String => Unit, maker: LiveFactoryMaker): Int =
    (for {
      g <- runId(a, "--graph-run")
      c <- runId(a, "--run-id")
      i <- runId(a, "--ingest-run")
      gr <- a.get("--graph-root").toRight("--graph-root is required")
      sr <- a.get("--store-root").toRight("--store-root is required")
      _ <- S3Uri.parse(sr).left.map(_ => "--store-root is not an s3:// URI")
      shard <- shardArg(a)
      _ <- liveArgs(a, Some(g))
      cfg <- config(a)
      _ <-
        if (cfg.storeRoot == sr.stripSuffix("/")) Right(())
        else Left("STORE_ROOT_MISMATCH: --store-root differs from the configured store-root")
    } yield (g, c, i, gr, cfg, shard)) match {
      case Left(m) => refuse(out, m)
      case Right((g, c, i, gr, cfg, shard)) =>
        val profile = a("--profile")
        val f = maker(cfg.region, profile, Duration.ofSeconds(cfg.apiCallTimeoutSeconds.toLong))
        val stores = LiveWiring.stores(cfg, f, () => nowIso())
        val tmp = Files.createTempDirectory("rag-build-corpus-")
        val result =
          try
            GraphReader
              .read(stores.objects, stores.retrier, gr, g, tmp)
              .left
              .map(e => CommandRefusal1(s"FAILED: ${e.code}: ${e.detail}"))
              .flatMap(tables =>
                planTables(tables, c, i, cfg, stores, profile, a.get("--confirm-run"), shard)
              )
          finally TempDir.delete(tmp)
        result match {
          case Left(r) => out(r.message); r.exitCode
          case Right(o) =>
            out(ujson.write(o, indent = 2))
            if (o("manifestUri").isNull) 1 else 0
        }
    }

  /**
   * The part of `build-corpus` after the graph run is read (tested with in-memory tables and
   * storage's fakes): build (one shard when given), Titan token guard, then `corpus-rejected.jsonl`
   * beside the manifest (review R-P8-2 N-MINOR-5; every unit or source record dropped before
   * planning, with its IDs and reason), then the plan. The rejections file is written **before**
   * the plan, put-if-absent with its SHA-256, so a manifest never exists without it; an identical
   * rerun finds the same bytes, a different one is refused (`CORPUS_REJECTED_CONFLICT`).
   */
  def planTables(
      tables: GraphTables,
      corpusRunId: String,
      ingestRunId: String,
      cfg: RagIngestConfig,
      stores: EmbeddingStores,
      profile: String,
      confirmRun: Option[String],
      shard: Option[(Int, Int)] = None
  ): Either[CommandRefusal1, ujson.Obj] = {
    val g = tables.graphRunId
    val built = new CorpusBuilder(tables, corpusRunId, shard = shard).build()
    val (kept, guarded) = tokenGuard(cfg.descriptor, built.units)
    val rejectedLines = CorpusRejectedFile.lines(g, corpusRunId, built, guarded)
    for {
      written <- CorpusRejectedFile
        .write(stores, g, ingestRunId, rejectedLines)
        .left
        .map(m => CommandRefusal1(s"FAILED: $m"))
      plan <- EmbeddingCommands
        .plan(
          PlanRequest(
            g,
            corpusRunId,
            ingestRunId,
            cfg.storeRoot,
            cfg.vectorStore,
            cfg.descriptor,
            nowIso(),
            cfg.codeVersion,
            cfg.bounds,
            tables.corpusInputs
          ),
          kept,
          stores,
          Some(profile),
          confirmRun
        )
        .left
        .map(r => CommandRefusal1(r.message, r.exitCode))
    } yield ujson.Obj(
      "command" -> "build-corpus",
      "embeddingModel" -> cfg.descriptor.version,
      "graphRunId" -> g,
      "corpusRunId" -> corpusRunId,
      "ingestRunId" -> ingestRunId,
      "shard" -> shardJson(shard),
      "corpusUnits" -> built.units.size,
      "titanTokenBoundRejected" -> guarded.size,
      "buildRejected" -> built.rejected.size,
      "buildExcluded" -> built.excluded.size,
      "corpusRejected" -> CorpusRejectedFile.summary(
        rejectedLines,
        ujson.Str(written._1),
        ujson.Str(written._2)
      ),
      "plannedUnits" -> plan.units.size,
      "planRejected" -> plan.rejected.size,
      "planCode" -> plan.code.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
      "manifestUri" -> plan.manifestUri.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
      "manifestSha256" -> plan.manifestSha256.fold[ujson.Value](ujson.Null)(ujson.Str(_))
    )
  }

  /** True when `manifestUri` names an object under the configured store root (N-NIT-3). */
  def underStoreRoot(manifestUri: String, storeRoot: String): Boolean =
    (S3Uri.parse(manifestUri), S3Uri.parse(storeRoot.stripSuffix("/") + "/_")) match {
      case (Right(m), Right(r)) =>
        m.bucket == r.bucket && m.key.startsWith(r.key.dropRight(1))
      case _ => false
    }

  /** The work queue of `ingest` (H13-15): `manifest` (default) or `sqs`. */
  enum IngestQueueKind(val wire: String) {
    case Manifest extends IngestQueueKind("manifest")
    case Sqs extends IngestQueueKind("sqs")
  }

  /** `--queue manifest|sqs` and its companion flag `--skip-enqueue` (SQS only). */
  def queueArg(a: Map[String, String]): Either[String, IngestQueueKind] =
    a.get("--queue")
      .fold[Either[String, IngestQueueKind]](Right(IngestQueueKind.Manifest)) { v =>
        IngestQueueKind.values.find(_.wire == v).toRight("--queue must be manifest or sqs")
      }
      .flatMap {
        case IngestQueueKind.Manifest if a.contains("--skip-enqueue") =>
          Left("--skip-enqueue needs --queue sqs")
        case IngestQueueKind.Sqs if a.contains("--verify") =>
          Left("SQS_VERIFY_UNSUPPORTED: --verify leases every batch from the manifest queue")
        case k => Right(k)
      }

  def ingest(a: Map[String, String], out: String => Unit, maker: LiveFactoryMaker): Int =
    (for {
      m <- a.get("--manifest").toRight("--manifest is required")
      queue <- queueArg(a)
      p <- a.get("--provider").toRight("--provider bedrock|voyage is required")
      _ <-
        if (p == EmbeddingProvider.OfflineTest.wire)
          Left("OFFLINE_EMBEDDER_REFUSED: the offline-test embedder is for tests only, never live")
        else if (p != "bedrock" && p != "voyage") Left("--provider must be bedrock or voyage")
        else Right(())
      _ <- liveArgs(a, None)
      at <- runId(a, "--attempt-run")
      cfg <- config(a)
      _ <-
        if (cfg.provider.wire == p) Right(())
        else Left(s"PROVIDER_MISMATCH: --provider $p is not the configured ${cfg.provider.wire}")
      _ <-
        if (underStoreRoot(m, cfg.storeRoot)) Right(())
        else Left("STORE_ROOT_MISMATCH: --manifest is not under the configured store-root")
      qs <- queue match {
        case IngestQueueKind.Manifest => Right(None)
        case IngestQueueKind.Sqs =>
          cfg.embeddingQueue
            .map(Some(_))
            .toRight(
              "QUEUE_NOT_CONFIGURED: --queue sqs needs queue.embedding-url and " +
                "queue.embedding-dlq-url in --config"
            )
      }
    } yield (m, at, cfg, qs)) match {
      case Left(msg) => refuse(out, msg)
      case Right((m, at, cfg, qs)) =>
        val profile = a("--profile")
        val f = maker(cfg.region, profile, Duration.ofSeconds(cfg.apiCallTimeoutSeconds.toLong))
        val stores = LiveWiring.stores(cfg, f, () => nowIso())
        val heartbeats = qs.map(_ => new ScheduledHeartbeats)
        val prepared: Either[CommandRefusal1, (IngestQueueFactory, Option[EnqueueResult])] =
          qs match {
            case None => Right((IngestQueueFactory.manifest, None))
            case Some(q) =>
              sqsQueue(m, q, stores, f, a.get("--confirm-run"), a.contains("--skip-enqueue"))
                .map((enq, client) =>
                  (SqsWorkQueue.factory(client, q, stores.retrier, heartbeats.get), enq)
                )
          }
        val result =
          try
            prepared.flatMap { (queues, enq) =>
              EmbeddingCommands
                .ingest(
                  m,
                  LiveWiring.embedder(cfg, f),
                  stores,
                  a.contains("--verify"),
                  at,
                  Some(profile),
                  a.get("--confirm-run"),
                  cfg.prices,
                  queues
                )
                .left
                .map(r => CommandRefusal1(r.message, r.exitCode))
                .map(res => (res, enq))
            }
          finally heartbeats.foreach(_.close())
        result match {
          case Left(r) => out(r.message); r.exitCode
          case Right((res, enq)) =>
            out(
              ujson.write(
                ujson.Obj(
                  "command" -> "ingest",
                  "queue" -> qs.fold(IngestQueueKind.Manifest.wire)(_ => IngestQueueKind.Sqs.wire),
                  "enqueued" -> enq.fold[ujson.Value](ujson.Null)(e =>
                    ujson.Num(e.sent.size.toDouble)
                  ),
                  "embeddingModel" -> cfg.descriptor.version,
                  "attemptRunId" -> res.attemptRunId,
                  "succeeded" -> res.succeeded,
                  "code" -> res.code.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
                  "detail" -> res.detail.take(500),
                  "counters" -> ujson.Obj.from(
                    res.counters.toVector.sortBy(_._1).map((k, v) => k -> ujson.Num(v.toDouble))
                  ),
                  "reportUri" -> res.reportUri.fold[ujson.Value](ujson.Null)(ujson.Str(_))
                ),
                indent = 2
              )
            )
            if (res.succeeded) 0 else 1
        }
    }

  /**
   * The SQS part of `ingest --queue sqs` (H13-15, STORAGE.md section 16.4), before the runner: the
   * manifest header is read, `--confirm-run` must name its graph run (`CONFIRM_RUN_MISMATCH`, exit
   * 2) so nothing is sent for the wrong run, then, unless `--skip-enqueue` (a further consumer of
   * batches already queued), one message per manifest batch is sent to the configured queue with
   * storage's `SqsBatchProducer` (a rerun sends duplicates, which the consumer deletes or skips).
   * Returns the enqueue result and the factory's SQS client.
   */
  def sqsQueue(
      manifestUri: String,
      q: SqsQueueSettings,
      stores: EmbeddingStores,
      f: LiveFactory,
      confirmRun: Option[String],
      skipEnqueue: Boolean
  ): Either[CommandRefusal1, (Option[EnqueueResult], SqsClient)] =
    for {
      read <- ManifestReading
        .readUri(stores.objects, stores.retrier, manifestUri)
        .left
        .map(e => CommandRefusal1(s"FAILED: ${e.code} ${e.message}"))
      _ <-
        if (confirmRun.contains(read.header.graphRunId)) Right(())
        else
          Left(
            CommandRefusal1(
              s"REFUSED: CONFIRM_RUN_MISMATCH: the graph run is ${read.header.graphRunId}, " +
                "not --confirm-run",
              2
            )
          )
      specs <- ManifestWorkQueue
        .specs(read.header)
        .left
        .map(m => CommandRefusal1(s"FAILED: INVALID_MANIFEST $m"))
      client = f.sqs
      enq <-
        if (skipEnqueue) Right(None)
        else
          SqsBatchProducer
            .enqueue(client, q.queueUrl, read, specs, stores.retrier)
            .left
            .map(e => CommandRefusal1(s"FAILED: ${e.code} ${e.message}"))
            .map(Some(_))
    } yield (enq, client)

  /** A failure or refusal of a live command: its printed message and exit code. */
  final case class CommandRefusal1(message: String, exitCode: Int = 1)

  /**
   * The plan-time Titan token guard (NIT-9): for a Titan descriptor, every embedded text (the
   * summary, or each chunk) must pass `Descriptors.titanTokenGuard`; other units pass unchanged.
   */
  def tokenGuard(
      d: EmbeddingModelDescriptor,
      units: Vector[CorpusUnit]
  ): (Vector[CorpusUnit], Vector[CorpusRejection]) =
    if (d.provider != EmbeddingProvider.Bedrock) (units, Vector())
    else {
      val checked = units.map(u => u -> titanExceeds(u))
      (
        checked.collect { case (u, None) => u },
        checked.collect { case (u, Some(m)) =>
          CorpusRejection(
            u.summary.subjectId,
            u.summary.windowLabel,
            "TITAN_TOKEN_BOUND",
            m,
            Some(u.summary.summaryId)
          )
        }
      )
    }

  private def titanExceeds(u: CorpusUnit): Option[String] =
    (if (u.chunks.isEmpty) Vector(u.summary.text) else u.chunks.map(_.text)).iterator
      .map(Descriptors.titanTokenGuard)
      .collectFirst { case Left(m) => m }

  // ---- dry run

  final case class DryRunSetup(
      graphRoot: Path,
      graphRunId: String,
      corpusRunId: String,
      ingestRunId: String,
      attemptRunId: String,
      dimension: Int,
      outDir: Option[Path],
      policy: ChunkPolicy,
      shard: Option[(Int, Int)] = None
  )

  private def derivedRun(seed: String): String =
    RunIdGenerator
      .seeded(java.lang.Long.parseLong(IdEncoding.textHash(seed).take(15), 16))
      .nextRunId()

  def setup(a: Map[String, String]): Either[String, DryRunSetup] =
    for {
      rootUri <- a.get("--graph-root").toRight("--graph-root is required")
      root <-
        if (rootUri.startsWith("file://")) Right(Paths.get(java.net.URI.create(rootUri)))
        else Left("dry-run reads only a file:// graph root")
      g <- runId(a, "--graph-run")
      c <- runId(a, "--run-id")
      i <- a
        .get("--ingest-run")
        .fold(Right(derivedRun(s"ingest|$c")))(_ => runId(a, "--ingest-run"))
      at <- a
        .get("--attempt-run")
        .fold(Right(derivedRun(s"attempt|$i")))(_ => runId(a, "--attempt-run"))
      d <- a
        .get("--dimension")
        .getOrElse("1024")
        .toIntOption
        .filter(x => x >= 2 && x <= 4096)
        .toRight("--dimension must be 2..4096")
      max <- a
        .get("--max-chars")
        .getOrElse("8000")
        .toIntOption
        .filter(_ >= 2)
        .toRight("bad --max-chars")
      ov <- a
        .get("--overlap-chars")
        .getOrElse("200")
        .toIntOption
        .filter(x => x >= 0 && x < max)
        .toRight("bad --overlap-chars")
      shard <- shardArg(a)
    } yield DryRunSetup(
      root,
      g,
      c,
      i,
      at,
      d,
      a.get("--out").map(Paths.get(_)),
      ChunkPolicy(max, ov),
      shard
    )

  /** The logical graph root (`arg.graph-root`) from the local run manifest. */
  def logicalRoot(local: Path, graphRunId: String): Either[String, String] =
    for {
      label <- RunIds.snapshotLabel(graphRunId)
      p = local.resolve(s"graph/run=$label/run-manifest.json")
      text <-
        try Right(new String(Files.readAllBytes(p), StandardCharsets.UTF_8))
        catch {
          case NonFatal(_) => Left("RUN_MANIFEST_NOT_FOUND: no run manifest for the graph run")
        }
      r <-
        try Right(ujson.read(text)("parameters")("arg.graph-root").str)
        catch { case NonFatal(_) => Left("RUN_MANIFEST_MALFORMED: no arg.graph-root") }
    } yield r

  def dryRun(a: Map[String, String], out: String => Unit): Int =
    setup(a) match {
      case Left(m) => refuse(out, m)
      case Right(s) =>
        dryRunReport(s) match {
          case Left(m) => out(s"FAILED: $m"); 1
          case Right((report, rejectedLines)) =>
            // N-MINOR-5: the dropped units and records go to `<out>/corpus-rejected.jsonl`; without
            // --out they are printed inside the report (`corpusRejected.lines`).
            s.outDir match {
              case Some(d) =>
                Files.createDirectories(d)
                val f = d.resolve(CorpusRejectedFile.FileName)
                val b = CorpusRejectedFile.bytes(rejectedLines)
                Files.write(f, b)
                report("corpusRejected") = CorpusRejectedFile.summary(
                  rejectedLines,
                  ujson.Str(f.toString),
                  ujson.Str(IdEncoding.sha256Hex(b))
                )
              case None =>
                val sm = CorpusRejectedFile.summary(rejectedLines, ujson.Null, ujson.Null)
                sm("lines") = ujson.Arr.from(rejectedLines.map(ujson.Str(_)))
                report("corpusRejected") = sm
            }
            val text = ujson.write(report, indent = 2)
            s.outDir.foreach { d =>
              Files.write(d.resolve("corpus-report.json"), text.getBytes(StandardCharsets.UTF_8))
            }
            out(text)
            0
        }
    }

  /**
   * The dry run itself; returns the report or a failure message. The temporary directory it creates
   * for downloaded Parquet files is deleted before it returns (NIT-2, [[TempDir]]).
   */
  def dryRunReport(s: DryRunSetup): Either[String, (ujson.Obj, Vector[String])] =
    for {
      root <- logicalRoot(s.graphRoot, s.graphRunId)
      loc <- S3Uri.parse(root).left.map(e => s"INVALID_GRAPH_ROOT: ${e.message}")
      tmp = Files.createTempDirectory(
        Files.createDirectories(
          s.outDir.getOrElse(Paths.get(System.getProperty("java.io.tmpdir"))).toAbsolutePath
        ),
        "rag-dry-run-"
      )
      report <- {
        val r =
          try dryRunIn(s, root, loc.bucket, loc.key, tmp)
          catch { case e: OutOfMemoryError => Left(s"OUT_OF_MEMORY: ${e.getMessage}") }
        val cleanup = TempDir.delete(tmp)
        r.map { (o, lines) => o("tempDirectory") = cleanup; (o, lines) }
      }
    } yield report

  private def dryRunIn(
      s: DryRunSetup,
      root: String,
      bucket: String,
      key: String,
      tmp: Path
  ): Either[String, (ujson.Obj, Vector[String])] = {
    val local =
      new LocalFileObjectStore(Vector(LocalMount(bucket, key.stripSuffix("/") + "/", s.graphRoot)))
    val retrier = Retrier.noWait(RetryPolicy.Default)
    GraphReader
      .read(local, retrier, root, s.graphRunId, tmp)
      .left
      .map(e => s"${e.code}: ${e.detail}")
      .flatMap { t =>
        val prepared = prepare(s, t)
        LocalPipeline
          .run(
            prepared.units,
            t.corpusInputs,
            s.graphRunId,
            s.corpusRunId,
            s.ingestRunId,
            s.attemptRunId,
            s.dimension,
            retrier
          )
          .map(lp => (report(s, t, prepared, lp), prepared.rejectedLines))
      }
  }

  /** One smoke query on the real corpus, computed before ingest. */
  private final case class Smoke(
      name: String,
      text: String,
      index: String,
      filters: SearchFilters,
      expected: String
  )

  /**
   * Everything the report needs from the corpus, computed once before planning so that the report
   * never needs the corpus again (MAJOR-2): counts and the smoke queries.
   */
  private final case class Prepared(
      units: Vector[CorpusUnit],
      corpusUnits: Int,
      countsBy: ujson.Obj,
      exclusions: Map[String, Long],
      buildRejectedReasons: Vector[String],
      chunkedDocuments: Int,
      longest: Int,
      titanTokenBoundExceeded: Int,
      smokes: Vector[Smoke],
      rejectedLines: Vector[String]
  )

  private def prepare(s: DryRunSetup, t: GraphTables): Prepared = {
    val b = new CorpusBuilder(t, s.corpusRunId, s.policy, s.shard).build()
    val g = b.units
      .groupBy(u => (u.index, u.summary.subjectType.wire, u.summary.templateVersion))
      .toVector
      .map((k, v) => k -> v.size)
      .sortBy(x => (x._1._1, x._1._2, x._1._3))
    Prepared(
      b.units,
      b.units.size,
      ujson.Obj.from(g.map { case ((ix, st, tv), n) => s"$ix|$st|$tv" -> ujson.Num(n.toDouble) }),
      b.exclusions,
      b.rejected.map(_.reason),
      b.chunkedDocuments,
      b.longestTextCodePoints,
      b.units.count(u => titanExceeds(u).isDefined),
      smokes(t, b),
      // The dry run's offline embedder applies no Titan guard: over-bound units are only counted.
      CorpusRejectedFile.lines(s.graphRunId, s.corpusRunId, b, Vector())
    )
  }

  private def heapJson(): ujson.Obj = {
    val pools = ManagementFactory.getMemoryPoolMXBeans.asScala.filter(_.getType == MemoryType.HEAP)
    val rt = Runtime.getRuntime
    ujson.Obj(
      "maxBytes" -> rt.maxMemory().toDouble,
      "usedBytesAtReport" -> (rt.totalMemory() - rt.freeMemory()).toDouble,
      "peakPoolUsageSumBytes" -> pools.map(_.getPeakUsage.getUsed).sum.toDouble,
      "note" -> ("peakPoolUsageSumBytes sums each heap pool's own peak; pools peak at different " +
        "times, so it can exceed maxBytes and is not a simultaneous peak; the JVM is sbt's own")
    )
  }

  private def report(s: DryRunSetup, t: GraphTables, p: Prepared, lp: LocalRun): ujson.Obj = {
    val perIndex =
      IndexSchemas
        .all(s.dimension)
        .toOption
        .get
        .map(x => x.name -> lp.vectors.contents(x.name).size)
    val rejectedReasons = (p.buildRejectedReasons ++ lp.plan.rejected.map(_.reason))
      .groupBy(identity)
      .toVector
      .sortBy(_._1)
      .map((k, v) => k -> ujson.Num(v.size.toDouble))
    val res = lp.result
    ujson.Obj(
      "label" -> "DRY RUN with the offline-test embedder (lexical, not a semantic model)",
      "embeddingModel" -> lp.embedder.descriptor.version,
      "graphRunId" -> s.graphRunId,
      "corpusRunId" -> s.corpusRunId,
      "ingestRunId" -> s.ingestRunId,
      "attemptRunId" -> s.attemptRunId,
      "shard" -> shardJson(s.shard),
      "windows" -> ujson.Arr.from(t.windows.map(w => ujson.Str(w.label))),
      "headline" -> t.headline.label,
      "corpusUnits" -> p.corpusUnits,
      "unitsByIndexSubjectTemplate" -> p.countsBy,
      "exclusions" -> ujson.Obj.from(
        p.exclusions.toVector.sortBy(_._1).map((k, v) => k -> ujson.Num(v.toDouble))
      ),
      "rejectedByReason" -> ujson.Obj.from(rejectedReasons),
      "chunkedDocuments" -> p.chunkedDocuments,
      "longestTextCodePoints" -> p.longest,
      "titanTokenBoundExceeded" -> p.titanTokenBoundExceeded,
      "titanTokenBound" -> s"UTF-8 bytes <= ${Descriptors.TitanTokenGuardBytes} (conservative)",
      "plannedUnits" -> lp.plan.plannedUnits,
      "planRejected" -> lp.plan.rejected.size,
      "manifestUri" -> lp.manifestUri,
      "ingestSucceeded" -> res.succeeded,
      "ingestCode" -> res.code.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
      "ingestOutcomes" -> lp.outcomeCount,
      "ingestCounters" -> ujson.Obj.from(
        res.counters.toVector.sortBy(_._1).map((k, v) => k -> ujson.Num(v.toDouble))
      ),
      "vectorsPerIndex" -> ujson.Obj.from(perIndex.map((k, v) => k -> ujson.Num(v.toDouble))),
      "costAndObjects" -> res.report.flatMap(_.obj.get("costAndObjects")).getOrElse(ujson.Null),
      "smokeQueries" -> runSmokes(p.smokes, lp.retriever),
      "jvmHeap" -> heapJson()
    )
  }

  private def runSmokes(qs: Vector[Smoke], r: SemanticContextRetriever): ujson.Arr =
    ujson.Arr.from(qs.map { q =>
      val (res, timing) = r.retrieveMeasured(
        SemanticQuery(Some(q.text), Vector(q.index), q.filters, topK = 5, charBudget = 20000)
      )
      res match {
        case Left(e) => ujson.Obj("query" -> q.name, "error" -> s"${e.code} ${e.detail}")
        case Right(ctx) =>
          val keys = ctx.items.map(_.vectorKey)
          ujson.Obj(
            "query" -> q.name,
            "index" -> q.index,
            "expected" -> q.expected,
            "expectedRank" -> keys.indexOf(q.expected).match {
              case -1 => ujson.Null; case i => ujson.Num(i + 1.0)
            },
            "top" -> ujson.Arr.from(
              ctx.items.map(i =>
                ujson.Str(
                  s"${i.rank} ${i.subjectType} ${i.subjectId} ${i.windowLabel} ${i.vectorKey.take(16)}"
                )
              )
            ),
            "dropped" -> ujson.Obj.from(
              ctx.dropped.toVector.map((k, v) => k -> ujson.Num(v.toDouble))
            ),
            "role" -> ctx.items.headOption.map(_.role).getOrElse(SemanticContext.Role),
            "embedMillis" -> timing.embedMillis.toDouble,
            "searchMillis" -> timing.searchMillis.toDouble
          )
      }
    })

  /** Smoke queries (b), (c), (d), (e), (g) on the real corpus; reported, not asserted. */
  private def smokes(t: GraphTables, b: CorpusBuild): Vector[Smoke] = {
    val labels = t.nodes.map(n => n.row.nodeId -> n.row.label).toMap
    def label(id: String) = labels.getOrElse(id, id)
    def firstOf(st: SummarySubjectType, tv: String) =
      b.units.find(u => u.summary.subjectType == st && u.summary.templateVersion == tv)
    val p6 = "p6-summary-v1"
    val rag = RagTemplates.TemplateVersion
    Vector(
      firstOf(SummarySubjectType.Topic, p6).map(u =>
        Smoke(
          "(b) topic name",
          label(u.summary.subjectId),
          u.index,
          SearchFilters(),
          u.summary.summaryId
        )
      ),
      firstOf(SummarySubjectType.Community, rag).map { u =>
        val names = t.communities
          .filter(c =>
            c.row.communityId == u.summary.subjectId && c.row.windowLabel == u.summary.windowLabel
          )
          .map(c => label(c.row.researcherId))
          .sorted
          .take(5)
        Smoke(
          "(c) community member names",
          names.mkString(" "),
          u.index,
          SearchFilters(windowLabel = Some(u.summary.windowLabel)),
          u.summary.summaryId
        )
      },
      firstOf(SummarySubjectType.Institution, rag).map(u =>
        Smoke(
          "(d) institution name",
          label(u.summary.subjectId),
          u.index,
          SearchFilters(),
          u.summary.summaryId
        )
      ), {
        val ws = t.windows.filter(_ != t.headline).map(_.label)
        val prof = b.units.filter(u =>
          u.summary.subjectType == SummarySubjectType.Researcher && u.summary.templateVersion == rag
        )
        val byKey = prof.map(u => (u.summary.subjectId, u.summary.windowLabel) -> u).toMap
        ws.combinations(2)
          .flatMap {
            case Vector(w1, w2) =>
              prof
                .find(u => u.summary.windowLabel == w1 && byKey.contains((u.summary.subjectId, w2)))
                .map(u => (u, byKey((u.summary.subjectId, w2))))
            case _ => None
          }
          .toVector
          .headOption
          .map { (u, v) =>
            Smoke(
              s"(e) ${u.summary.windowLabel} profile text, filter ${v.summary.windowLabel}",
              u.summary.text,
              u.index,
              SearchFilters(windowLabel = Some(v.summary.windowLabel)),
              v.summary.summaryId
            )
          }
      },
      firstOf(SummarySubjectType.Work, rag).map(u =>
        Smoke(
          "(g) paper title",
          t.nodes
            .find(_.row.nodeId == u.summary.subjectId)
            .flatMap(_.row.properties.get("title"))
            .getOrElse(u.summary.subjectId),
          u.index,
          SearchFilters(),
          u.summary.summaryId
        )
      )
    ).flatten
  }
}

/**
 * Deletion of a temporary directory this process created (review R-P8 NIT-2): API-based and
 * non-recursive. Only regular files directly inside the directory are deleted (never a symbolic
 * link target, never a subdirectory's content), at most [[MaxEntries]] entries, then the directory
 * itself when it is empty. Returns what was done; never throws.
 */
object TempDir {

  val MaxEntries: Int = 100000

  def delete(dir: Path): ujson.Obj = {
    var deleted = 0
    var kept = 0
    var error: Option[String] = None
    try {
      val s = Files.list(dir)
      try
        s.iterator()
          .asScala
          .take(MaxEntries)
          .foreach { p =>
            if (Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
              Files.delete(p); deleted += 1
            } else kept += 1
          }
      finally s.close()
      if (kept == 0) Files.deleteIfExists(dir)
    } catch { case NonFatal(e) => error = Some(e.getClass.getSimpleName) }
    ujson.Obj(
      "filesDeleted" -> deleted,
      "entriesKept" -> kept,
      "directoryRemoved" -> !Files.exists(dir, LinkOption.NOFOLLOW_LINKS),
      "error" -> error.fold[ujson.Value](ujson.Null)(ujson.Str(_))
    )
  }
}
