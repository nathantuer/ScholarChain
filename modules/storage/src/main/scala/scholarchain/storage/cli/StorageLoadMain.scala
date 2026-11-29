package scholarchain.storage.cli

import java.nio.file.{Files, LinkOption, Path, Paths}
import java.time.Instant

import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

import scholarchain.core.config.ConfigSource
import scholarchain.core.ids.{RunIdGenerator, RunIds}
import scholarchain.core.json.Json
import scholarchain.core.model.LoadTarget
import scholarchain.storage.aws.*
import scholarchain.storage.config.{StorageSettings, StorageSettingsLoader}
import scholarchain.storage.load.*
import scholarchain.storage.parquet.ParquetRows
import scholarchain.storage.ports.*
import scholarchain.storage.repo.*
import scholarchain.storage.retry.{MonotonicClock, Retrier, Sleeper}
import scholarchain.storage.vectors.{IndexSchemas, IndexSpec}

/** The store clients one CLI invocation uses (AWS adapters in production, fakes in tests). */
final case class CliServices(
    objects: ObjectStore,
    table: String => KeyValueTable,
    vectors: VectorStore,
    bulk: GraphBulkLoader,
    graph: GraphQuery,
    retrier: Retrier,
    dynamoDbRetrier: Retrier,
    sleeper: Sleeper,
    clock: MonotonicClock
)

/** Builds [[CliServices]] from validated settings. Called only after every refusal check. */
trait CliWiring {
  def services(settings: StorageSettings): Either[String, CliServices]
}

/** Production wiring: SDK clients from the named profile and Region (never the default chain). */
object AwsCliWiring extends CliWiring {
  def services(s: StorageSettings): Either[String, CliServices] =
    try {
      val ddb = AwsClients.dynamoDb(s)
      val neptune =
        NeptuneData.client(s, java.time.Duration.ofSeconds(s.queryTimeoutSeconds.toLong))
      Right(
        CliServices(
          new S3ObjectStore(AwsClients.s3(s)),
          suffix => new DynamoDbTable(ddb, s.tableName(suffix)),
          new S3VectorsStore(AwsClients.s3Vectors(s), s.vectorBucket),
          new NeptuneDataBulkLoader(neptune),
          new NeptuneDataQuery(neptune),
          Retrier.production(s.retry),
          Retrier.production(s.dynamoDbRetry),
          Sleeper.real,
          MonotonicClock.system
        )
      )
    } catch { case NonFatal(e) => Left(s"cannot build clients: ${e.getClass.getSimpleName}") }
}

/**
 * `StorageLoadMain` (STORAGE.md sections 1, 4.5): the human-run loader CLI.
 *
 * {{{
 * verify        --config <file> --profile <p> --manifest <uri>
 * status        --config <file> --profile <p> --store neptune|s3-vectors|dynamodb [--neptune-cluster-id <id>]
 *               [--graph-run <graphRunId>] (dynamodb: also the entity-link RUN# entry, NIT-7)
 * load-dynamodb --config <file> --profile <p> --manifest <uri> --confirm-run <graphRunId>
 * load-entity-links --config <file> --profile <p> --manifest <S3 load manifest uri>
 *               --confirm-run <graphRunId>
 * load-neptune  --config <file> --profile <p> --manifest <uri> --confirm-run <graphRunId>
 *               --neptune-cluster-id <id> [--s3-manifest <uri>]
 * load-vectors  --config <file> --profile <p> --manifest <uri> --confirm-run <graphRunId> --dimension <n>
 * abandon-load  --config <file> --profile <p> --store neptune|s3-vectors --load-run <id>
 *               --confirm-run <graphRunId> (--neptune-cluster-id <id> | --index <name>)
 * activate      --config <file> --profile <p> --graph-run <graphRunId> --confirm-run <graphRunId>
 *               [--neptune-cluster-id <id>] [--replace-active <graphRunId now ACTIVE>]
 * embedding-status          --config <file> --profile <p> --ingest-run <id> --graph-run <id>
 * verify-embedding-manifest --config <file> --profile <p> --manifest <uri>
 * }}}
 *
 * The two `embedding-*` subcommands (S8-1, section 16.10) are read-only. Planning and ingestion are
 * library entry points ([[EmbeddingCommands]]) called by rag's CLI.
 *
 * Every subcommand that writes to AWS (`load-*`, `abandon-load`, `activate`) requires `--profile`
 * and `--confirm-run <graphRunId>` and refuses without them (exit 2) before any client is built; a
 * load also refuses when the manifest's graph run differs from `--confirm-run`, and `activate` when
 * `--graph-run` differs from it. `activate` ([[GraphRunActivation]], STORAGE.md section 4.5) sets
 * `ACTIVE` only for a run that is `LOADED` and verified on every store the runtime reads together,
 * and never switches away from another `ACTIVE` run unless `--replace-active` names that run.
 * `verify` and `status` are read-only and require `--profile`. No subcommand creates or deletes a
 * store, an index or a registry occupant. `load-vectors` refuses in Phase 7: no `EmbeddingSource`
 * exists until Phase 8 (P7-0). `--profile` replaces the configured profile. Exit codes: 0 success,
 * 1 the load or check failed (a report says why), 2 refused or invalid arguments.
 */
object StorageLoadMain {

  val Subcommands: Vector[String] =
    Vector(
      "verify",
      "status",
      "load-dynamodb",
      "load-entity-links",
      "load-neptune",
      "load-vectors",
      "abandon-load",
      "activate",
      "embedding-status",
      "verify-embedding-manifest"
    )

  /** Subcommands that write to AWS: `--profile` and `--confirm-run` are required. */
  val Writing: Set[String] =
    Set(
      "load-dynamodb",
      "load-entity-links",
      "load-neptune",
      "load-vectors",
      "abandon-load",
      "activate"
    )

  /** The usage line printed for an unknown subcommand. */
  val Usage: String =
    s"usage: StorageLoadMain <${Subcommands.mkString("|")}> [--option value]… " +
      "(activate: --config <file> --profile <p> --graph-run <id> --confirm-run <id> " +
      "[--neptune-cluster-id <id>] [--replace-active <id>])"

  final case class Io(
      env: Map[String, String],
      wiring: CliWiring,
      out: String => Unit,
      err: String => Unit,
      runIds: RunIdGenerator,
      now: () => String,
      codeVersion: String
  )

  def main(args: Array[String]): Unit = {
    val io = Io(
      sys.env,
      AwsCliWiring,
      println(_),
      System.err.println(_),
      RunIdGenerator.secureRandom,
      () => Instant.now().toString,
      Option(getClass.getPackage.getImplementationVersion).getOrElse("dev")
    )
    sys.exit(run(args.toVector, io))
  }

  /** Parses `--key value` pairs; a repeated key, a missing value or a bare word is an error. */
  def parseOptions(args: Vector[String]): Either[String, Map[String, String]] = {
    @annotation.tailrec
    def loop(rest: Vector[String], acc: Map[String, String]): Either[String, Map[String, String]] =
      rest match {
        case k +: v +: tail if k.startsWith("--") && !v.startsWith("--") =>
          val key = k.drop(2)
          if (acc.contains(key)) Left(s"option --$key is given twice")
          else loop(tail, acc + (key -> v))
        case k +: _ if k.startsWith("--") => Left(s"option $k needs a value")
        case w +: _ => Left(s"unexpected argument '$w'")
        case _ => Right(acc)
      }
    loop(args, Map.empty)
  }

  private def refuse(io: Io, msg: String): Int = { io.err(s"REFUSED: $msg"); 2 }

  /**
   * Runs `body` with a new temporary directory (under `parent`, default the system one) and deletes
   * the directory and everything in it afterwards, also when `body` throws (review R-P7 n4: the
   * `load-dynamodb` Parquet downloads). A file that cannot be deleted is left in place and named on
   * `warn`; it never changes the result.
   */
  def withTempDirectory[A](
      prefix: String,
      parent: Option[Path] = None,
      warn: String => Unit = _ => ()
  )(
      body: Path => A
  ): A = {
    val dir =
      parent.fold(Files.createTempDirectory(prefix))(p => Files.createTempDirectory(p, prefix))
    try body(dir)
    finally deleteTree(dir, warn)
  }

  /** Deletes `root` and its contents, deepest first; never follows symbolic links. */
  def deleteTree(root: Path, warn: String => Unit = _ => ()): Unit =
    if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
      val walk = Files.walk(root)
      val paths =
        try walk.iterator().asScala.toVector
        finally walk.close()
      paths.sortBy(-_.getNameCount).foreach { p =>
        try Files.deleteIfExists(p)
        catch {
          case NonFatal(e) => warn(s"temporary file not deleted: $p (${e.getClass.getSimpleName})")
        }
      }
    }

  def run(args: Vector[String], io: Io): Int =
    args match {
      case cmd +: rest if Subcommands.contains(cmd) =>
        parseOptions(rest) match {
          case Left(m) => refuse(io, m)
          case Right(o) => dispatch(cmd, o, io)
        }
      case _ =>
        refuse(io, Usage)
    }

  private def dispatch(cmd: String, o: Map[String, String], io: Io): Int = {
    val missing =
      (Vector("profile") ++ (if (Writing.contains(cmd)) Vector("confirm-run") else Vector()))
        .filterNot(o.contains)
    if (missing.nonEmpty)
      refuse(
        io,
        s"$cmd ${if (Writing.contains(cmd)) "writes to AWS" else "reads AWS"} and requires " +
          missing.map("--" + _).mkString(" and ")
      )
    else if (o.get("confirm-run").exists(r => !RunIds.isValid(r)))
      refuse(io, s"--confirm-run '${o("confirm-run")}' is not a run1: graph run ID")
    else {
      val required: Vector[String] = cmd match {
        case "verify" | "load-dynamodb" | "load-entity-links" => Vector("config", "manifest")
        case "load-neptune" => Vector("config", "manifest", "neptune-cluster-id")
        case "load-vectors" => Vector("config", "manifest", "dimension")
        case "status" => Vector("config", "store")
        case "abandon-load" => Vector("config", "store", "load-run")
        case "activate" => Vector("config", "graph-run")
        case "embedding-status" => Vector("config", "ingest-run", "graph-run")
        case "verify-embedding-manifest" => Vector("config", "manifest")
        case _ => Vector()
      }
      required.filterNot(o.contains) match {
        case Vector() => checked(cmd, o, io)
        case ms => refuse(io, s"$cmd requires ${ms.map("--" + _).mkString(", ")}")
      }
    }
  }

  private def checked(cmd: String, o: Map[String, String], io: Io): Int =
    cmd match {
      case "load-vectors" =>
        o("dimension").toIntOption.map(IndexSchemas.all) match {
          case Some(Right(_)) =>
            refuse(
              io,
              "load-vectors needs an EmbeddingSource, which Phase 8 provides; no vector is " +
                "written in Phase 7"
            )
          case Some(Left(m)) => refuse(io, s"--dimension: $m")
          case None => refuse(io, s"--dimension '${o("dimension")}' is not an integer")
        }
      case "embedding-status"
          if !RunIds.isValid(o("ingest-run")) || !RunIds.isValid(o("graph-run")) =>
        refuse(io, "--ingest-run and --graph-run must be run1: IDs")
      case "activate" if !RunIds.isValid(o("graph-run")) =>
        refuse(io, s"--graph-run '${o("graph-run")}' is not a run1: graph run ID")
      case "activate" if o("graph-run") != o("confirm-run") =>
        refuse(
          io,
          s"CONFIRM_RUN_MISMATCH: --graph-run is ${o("graph-run")}, not --confirm-run " +
            o("confirm-run")
        )
      case "activate" if o.get("replace-active").exists(r => !RunIds.isValid(r)) =>
        refuse(io, s"--replace-active '${o("replace-active")}' is not a run1: graph run ID")
      case "activate" if o.get("replace-active").contains(o("graph-run")) =>
        refuse(io, "--replace-active names the run being activated")
      case "abandon-load" if !RunIds.isValid(o("load-run")) =>
        refuse(io, s"--load-run '${o("load-run")}' is not a run1: load run ID")
      case "abandon-load" | "status"
          if !Set("neptune", "s3-vectors", "dynamodb").contains(o("store")) =>
        refuse(io, s"--store '${o("store")}' is not neptune, s3-vectors or dynamodb")
      case "abandon-load" if o("store") == "dynamodb" =>
        refuse(io, "abandon-load applies to neptune and s3-vectors only (DYNAMODB has no occupant)")
      case "abandon-load" if o("store") == "neptune" && !o.contains("neptune-cluster-id") =>
        refuse(io, "abandon-load --store neptune requires --neptune-cluster-id")
      case "abandon-load"
          if o("store") == "s3-vectors" && !o.get("index").exists(IndexSpec.isValidName) =>
        refuse(io, "abandon-load --store s3-vectors requires a valid --index")
      case "status" if o.get("graph-run").exists(g => !RunIds.isValid(g)) =>
        refuse(io, s"--graph-run '${o("graph-run")}' is not a run1: graph run ID")
      case "status" if o("store") == "neptune" && !o.contains("neptune-cluster-id") =>
        refuse(io, "status --store neptune requires --neptune-cluster-id")
      case _ =>
        StorageSettingsLoader.load(io.env, ConfigSource.File(Paths.get(o("config")))) match {
          case Left(es) =>
            refuse(io, s"invalid configuration: ${es.map(_.toString).mkString("; ")}")
          case Right(base) =>
            val s = base.copy(profile = o("profile"))
            io.wiring.services(s) match {
              case Left(m) => io.err(m); 1
              case Right(svc) => execute(cmd, o, s, svc, io)
            }
        }
    }

  private def report(io: Io, r: LoadResult): Int = {
    r.report.foreach(rep => io.out(LoadReport.toJson(rep).trim))
    r.reportUri.foreach(u => io.out(s"report: $u"))
    r.reportError.foreach(e => io.err(s"report not written: $e"))
    r.code.foreach(c => io.err(s"FAILED: $c ${r.detail}"))
    if (r.outcome == LoadOutcome.Succeeded) 0 else 1
  }

  private def registry(svc: CliServices, io: Io) =
    new ArtifactRegistry(
      KeyValueOps(svc.table("artifact-registry"), svc.dynamoDbRetrier),
      io.now
    )

  private def ledger(s: StorageSettings, svc: CliServices) =
    new RunLedger(
      KeyValueOps(svc.table("run-ledger"), svc.dynamoDbRetrier),
      s.itemInlineThresholdBytes.toLong
    )

  /** Reads the manifest and refuses when its graph run is not `--confirm-run`. */
  private def confirmed(
      o: Map[String, String],
      svc: CliServices,
      target: LoadTarget,
      io: Io
  ): Either[Int, ManifestRead] =
    ManifestReader.read(svc.objects, svc.retrier, o("manifest"), Some(target)) match {
      case Left(e) => io.err(s"FAILED: ${e.code} ${e.detail}"); Left(1)
      case Right(r) if r.manifest.runId != o("confirm-run") =>
        Left(
          refuse(
            io,
            s"CONFIRM_RUN_MISMATCH: the manifest is graph run ${r.manifest.runId}, not --confirm-run"
          )
        )
      case Right(r) => Right(r)
    }

  private def execute(
      cmd: String,
      o: Map[String, String],
      s: StorageSettings,
      svc: CliServices,
      io: Io
  ): Int = cmd match {
    case "verify" =>
      val loadRun = io.runIds.nextRunId()
      ManifestReader
        .read(svc.objects, svc.retrier, o("manifest"), None)
        .flatMap(r =>
          S3ManifestVerifier.verify(svc.objects, svc.retrier, r, s.graphRoot, loadRun)
        ) match {
        case Left(e) => io.err(s"FAILED: ${e.code} ${e.detail}"); 1
        case Right(v) =>
          v.rejected.foreach(r => io.out(RejectedRecord.toLine(r)))
          io.out(Json.canonicalLine(v.counters))
          if (v.ok) 0 else 1
      }
    case "status" =>
      val reg = registry(svc, io)
      val (store, slots) = o("store") match {
        case "neptune" =>
          StoreInstance(LoadTarget.Neptune, o("neptune-cluster-id")) -> Vector(OccupantSlot.Graph)
        case "s3-vectors" =>
          StoreInstance(LoadTarget.S3Vectors, s.vectorBucket) ->
            IndexSchemas.all(1).fold(_ => Vector.empty, _.map(x => OccupantSlot.Index(x.name)))
        case _ => StoreInstance(LoadTarget.DynamoDb, s.tablePrefix) -> Vector.empty
      }
      val occupantLines = slots.map { slot =>
        reg.occupant(store, slot).map(oc => s"${slot.sk}: ${oc.fold("absent")(x => s"${x.graphRunId} ${x.state.wire} ${x.loadRunId} v${x.version}")}")
      } :+ reg.active(store).map(a => s"ACTIVE: ${a.getOrElse("none")}")
      // R-P7-3 NIT-7 (S8-1): the entity-link RUN# entry of a graph run (section 4.2).
      val runLines = o.get("graph-run").filter(_ => o("store") == "dynamodb").toVector.map { g =>
        val links = StoreInstance(LoadTarget.DynamoDb, s.tableName("entity-link-cache"))
        reg
          .registryRun(links, g)
          .map(r =>
            s"ENTITY_LINKS RUN#$g: ${r
                .fold("absent")(x => s"${x.state} loads=${x.loadRunIds.size} v${x.version}")}"
          )
      }
      val lines = occupantLines ++ runLines
      lines.collectFirst { case Left(e) => e } match {
        case Some(e) => io.err(s"FAILED: ${e.code} ${e.message}"); 1
        case None => lines.collect { case Right(l) => l }.foreach(io.out); 0
      }
    case "verify-embedding-manifest" =>
      EmbeddingCommands.verifyManifest(svc.objects, svc.retrier, o("manifest")) match {
        case Left(m) => io.err(s"FAILED: $m"); 1
        case Right(lines) => lines.foreach(io.out); 0
      }
    case "embedding-status" =>
      val reg = registry(svc, io)
      val bindings =
        new scholarchain.storage.embedding.IndexBindings(
          KeyValueOps(svc.table("artifact-registry"), svc.dynamoDbRetrier)
        )
      EmbeddingCommands.status(
        reg,
        ledger(s, svc),
        bindings,
        StoreInstance(LoadTarget.S3Vectors, s.vectorBucket),
        o("graph-run"),
        o("ingest-run"),
        IndexSchemas.all(1).fold(_ => Vector.empty, _.map(_.name))
      ) match {
        case Left(m) => io.err(s"FAILED: $m"); 1
        case Right(lines) => lines.foreach(io.out); 0
      }
    case "abandon-load" =>
      val (store, slot) =
        if (o("store") == "neptune")
          StoreInstance(LoadTarget.Neptune, o("neptune-cluster-id")) -> OccupantSlot.Graph
        else StoreInstance(LoadTarget.S3Vectors, s.vectorBucket) -> OccupantSlot.Index(o("index"))
      registry(svc, io).abandonLoad(store, slot, o("load-run"), o("confirm-run")) match {
        case Right(t) => io.out(s"${slot.sk}: ${t.value.state.wire} (data untouched)"); 0
        case Left(Left(e)) => io.err(s"FAILED: ${e.code} ${e.message}"); 1
        case Left(Right(r)) => refuse(io, s"${r.code}: ${r.detail}")
      }
    case "activate" =>
      val neptune =
        o.get("neptune-cluster-id").toVector.map(StoreInstance(LoadTarget.Neptune, _))
      scholarchain.storage.runtime.GraphRunActivation.activate(
        registry(svc, io),
        svc.objects,
        svc.retrier,
        s.graphRoot,
        scholarchain.storage.runtime.LiveGraphRunStores.of(s),
        o("graph-run"),
        io.runIds.nextRunId(),
        neptune,
        o.get("replace-active")
      ) match {
        case Right(a) =>
          a.written.foreach((st, before) =>
            io.out(
              s"ACTIVE ${st.pk}: ${a.graphRunId} " +
                before.fold("(activated)")(b => s"(replaced $b)")
            )
          )
          a.unchanged.foreach(st => io.out(s"ACTIVE ${st.pk}: ${a.graphRunId} (unchanged)"))
          io.out(
            s"verified: manifest ${a.manifestUri} sha256 ${a.manifestSha256} " +
              s"policy ${a.policyVersion} windows ${a.windowLabels.mkString(",")}"
          )
          io.out(Json.canonicalLine(a.counters))
          0
        case Left(Left(e)) => io.err(s"FAILED: ${e.code} ${e.message}"); 1
        case Left(Right(r)) => refuse(io, s"${r.code}: ${r.detail}")
      }
    case "load-dynamodb" =>
      confirmed(o, svc, LoadTarget.DynamoDb, io) match {
        case Left(code) => code
        case Right(_) =>
          withTempDirectory("scholarchain-load-", warn = io.err) { dir =>
            val loader = new MetricCacheLoader(
              svc.objects,
              new ResearcherMetricCache(
                KeyValueOps(svc.table("researcher-metric-cache"), svc.dynamoDbRetrier),
                s.itemInlineThresholdBytes.toLong
              ),
              registry(svc, io),
              ledger(s, svc),
              svc.retrier,
              io.now,
              MetricCacheLoaderConfig(
                s.storeRoot,
                s.graphRoot,
                StoreInstance(LoadTarget.DynamoDb, s.tablePrefix),
                io.codeVersion
              )
            )
            report(
              io,
              loader.load(
                o("manifest"),
                io.runIds.nextRunId(),
                ParquetRows.metrics(ParquetRows.downloader(svc.objects, svc.retrier, dir))
              )
            )
          }
      }
    case "load-entity-links" =>
      confirmed(o, svc, LoadTarget.S3, io) match {
        case Left(code) => code
        case Right(_) =>
          withTempDirectory("scholarchain-links-", warn = io.err) { dir =>
            val fetch = ParquetRows.downloader(svc.objects, svc.retrier, dir)
            val loader = new EntityLinkLoader(
              svc.objects,
              new EntityLinkCache(
                KeyValueOps(svc.table("entity-link-cache"), svc.dynamoDbRetrier),
                s.itemInlineThresholdBytes.toLong,
                s.entityLinkResultBound
              ),
              registry(svc, io),
              ledger(s, svc),
              svc.retrier,
              io.now,
              EntityLinkLoaderConfig(
                s.storeRoot,
                s.graphRoot,
                StoreInstance(LoadTarget.DynamoDb, s.tableName("entity-link-cache")),
                io.codeVersion,
                s.entityLinkResultBound
              )
            )
            report(
              io,
              loader.load(
                o("manifest"),
                io.runIds.nextRunId(),
                ParquetRows.graphNodes(fetch),
                ParquetRows.graphEdges(fetch)
              )
            )
          }
      }
    case "load-neptune" =>
      confirmed(o, svc, LoadTarget.Neptune, io) match {
        case Left(code) => code
        case Right(_) =>
          val loader = new NeptuneLoader(
            svc.objects,
            svc.bulk,
            svc.graph,
            registry(svc, io),
            ledger(s, svc),
            svc.retrier,
            svc.sleeper,
            svc.clock,
            io.now,
            NeptuneLoaderConfig.from(s, o("neptune-cluster-id"), io.codeVersion)
          )
          val r = loader.load(o("manifest"), io.runIds.nextRunId(), o.get("s3-manifest"))
          report(
            io,
            LoadResult(
              r.outcome,
              r.code,
              r.detail,
              r.report,
              r.reportUri,
              r.rejected,
              r.reportError
            )
          )
      }
    case other => refuse(io, s"unknown subcommand $other")
  }
}
