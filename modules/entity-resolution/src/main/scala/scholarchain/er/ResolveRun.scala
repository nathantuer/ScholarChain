package scholarchain.er

import java.io.{BufferedWriter, OutputStreamWriter, PrintStream}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths, StandardCopyOption}
import java.nio.file.attribute.PosixFilePermissions
import java.time.{Clock, Instant}
import java.util.zip.GZIPOutputStream

import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal
import scala.util.{Try, Using}

import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.layout.{CuratedLayout, JsonLinesFiles, ResolutionLayout, RunCompletion}
import scholarchain.core.model.{
  AuthorshipRecord,
  CanonicalResearcher,
  MatchCandidateKind,
  MatchDecision,
  MatchOutcome,
  Provenance,
  RunInput,
  RunCompleteFile,
  RunManifest,
  SnapshotRef,
  SourceType
}
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.er.adjudication.{
  Adjudication,
  AdjudicationCache,
  AdjudicationItem,
  AdjudicationLimits,
  AdjudicationMode,
  AdjudicationRunner,
  AdjudicationSettings,
  AdjudicationSummary,
  AdjudicationVersions,
  Adjudicator,
  AdjudicatorKind,
  AttemptJournal,
  DisabledAdjudicator,
  ItemResult,
  PromptTemplate,
  ProvenanceStore,
  ReplayAdjudicator,
  BedrockAdjudicator,
  FakeAdjudicator,
  SideEvidence,
  TokenEstimate,
  WritePermit
}
import scholarchain.er.cluster.{
  CanonicalResearchers,
  ClusterPolicy,
  ClusterRun,
  Clusters,
  SharedIdMerge
}
import scholarchain.er.decision.{DecisionContext, Pipeline}
import scholarchain.er.resolve.{
  Authorships,
  ClusterReport,
  ReferenceCheck,
  ResolvedWork,
  ResolvedWorks
}
import scholarchain.er.exact.{
  ConflictGroups,
  ConflictReport,
  EntityLevel,
  ExactIdRules,
  ExactPolicy
}
import scholarchain.er.features.Features
import scholarchain.er.input.{Coverage, CuratedIndex}
import scholarchain.er.normalize.CompareNormalization
import scholarchain.er.scoring.{PipelineRules, ScoringPolicy, Thresholds}

/**
 * The entity-resolution run (work order ER-B2; ER.md section 11). It reads one Hadoop run of a
 * local curated root, decides every `MatchCandidate` with [[Pipeline.decideAll]] and writes the
 * outputs under the interim O5 layout.
 *
 * Usage (six arguments, all required, no defaults):
 * {{{
 * ResolveRun <curated root> <hadoop run> <output root> <er run ID> <decidedAt> <policy version>
 * }}}
 *   - `curated root`: a local directory holding `curated/<record-type>/...`;
 *   - `hadoop run`: the Hadoop run to read, `run1:<uuid>` or its label `run-<uuid>`;
 *   - `output root`: a local directory; the run writes
 *     `<output root>/derived/entity-resolution/run=run-<uuid>/`;
 *   - `er run ID`: `run1:<uuid>` of this run, different from the Hadoop run;
 *   - `decidedAt`: an ISO-8601 UTC instant ending in `Z`, the logical time of every decision (the
 *     manifest `startedAt` is the real wall-clock start, read from the injected clock);
 *   - `policy version`: a known scoring policy version ([[ResolveRun.KnownPolicies]], `er-v1`).
 *
 * Exit status: 0 on success, 1 on a run failure (unreadable or invalid input, no candidates
 * directory, an existing output directory, a pipeline, cluster-stage, F9 or write error, a
 * researcherId, resolvedWorkId or record work ID collision), 2 on a usage error.
 *
 * Outputs (written to a temporary directory beside the target, then renamed in one move; ER.md
 * section 13.5):
 *   - `match-decisions/part-00000.jsonl.gz` (every pairwise decision before the cluster stage,
 *     sorted by `decisionId`, canonical JSON Lines, one gzip stream) and `_SUCCESS`;
 *   - `resolved-decisions/part-00000.jsonl.gz` (the same decisions after the cluster-conflict and
 *     link rewrites) and `_SUCCESS`;
 *   - `canonical-researchers/part-00000.jsonl.gz`, `resolved-works/resolved-works.jsonl.gz` and
 *     `authorships/part-00000.jsonl.gz`, each with `_SUCCESS`;
 *   - `cluster-report.json`, `conflict-groups.json` (the K1 report), `coverage.json`,
 *     `summary.json` (canonical JSON);
 *   - `run-manifest.json` (a core `RunManifest`, one canonical line plus `\n`);
 *   - `_RUN_COMPLETE.json` (core `RunComplete`, `run-complete-v1`, D4-4), written last: it lists
 *     every other file of the run directory with size, SHA-256 and JSON Lines record count.
 *
 * On an unmergeable collision (DP-5 option b, H21; ER.md section 12.7) no run directory is written;
 * the diagnostic `_collisions-run=<label>.json` is written atomically beside it. A later successful
 * run of the same label removes it (and any leftover `_tmp-collisions-run=<label>-*.json`) before
 * its run directory is published (review R-ER-C2-2 MINOR-A, NIT-E).
 */
object ResolveRun {

  val Stage: String = "entity-resolution"

  /**
   * Code version written into the run manifest. A hand-maintained literal (review R-ER-B2 NIT-7),
   * not the git commit or build version: that choice is open point P8 (ER.md section 11.4).
   */
  val CodeVersion: String = "scholarchain-entity-resolution/er-e1"

  /** Directory of the derived outputs under the output root (decision O5, interim). */
  val DerivedDir: String = "derived/entity-resolution"

  val DecisionsDir: String = "match-decisions"
  val DecisionsFile: String = "part-00000.jsonl.gz"
  val ConflictsFile: String = "conflict-groups.json"
  val CoverageFile: String = "coverage.json"
  val SummaryFile: String = "summary.json"
  val ManifestFile: String = "run-manifest.json"

  // ER-C2 outputs (ER.md section 13.5). `match-decisions/` keeps the pairwise decisions before the
  // cluster stage (byte-identical to ER-B2 for the same input); `resolved-decisions/` holds the
  // same decisions after the cluster-conflict and link rewrites.
  val ResolvedDecisionsDir: String = "resolved-decisions"
  val ResearchersDir: String = "canonical-researchers"
  val ResolvedWorksDir: String = "resolved-works"
  val ResolvedWorksFile: String = "resolved-works.jsonl.gz"
  val AuthorshipsDir: String = "authorships"
  val ClusterReportFile: String = "cluster-report.json"

  /**
   * The run completion marker (D4-4; CONTRACTS.md section 6.4), written last in the temporary run
   * directory, before the rename. The name comes from core [[ResolutionLayout]] (`er-layout-v1`).
   */
  val RunCompleteName: String = ResolutionLayout.Files.RunComplete

  /** Prefix of the temporary marker file inside the temporary run directory. */
  val TmpRunCompletePrefix: String = "_tmp-run-complete-"

  /** Prefix of the DP-5 collision diagnostic written beside the (absent) run directory. */
  val CollisionsFilePrefix: String = "_collisions-run="

  /** Every output of a successful run, relative to the run directory (manifest `parameters`). */
  val Outputs: Vector[(String, String)] = Vector(
    "output.match-decisions" -> s"$DecisionsDir/$DecisionsFile",
    "output.resolved-decisions" -> s"$ResolvedDecisionsDir/$DecisionsFile",
    "output.canonical-researchers" -> s"$ResearchersDir/$DecisionsFile",
    "output.resolved-works" -> s"$ResolvedWorksDir/$ResolvedWorksFile",
    "output.authorships" -> s"$AuthorshipsDir/$DecisionsFile",
    "output.cluster-report" -> ClusterReportFile,
    "output.conflict-groups" -> ConflictsFile,
    "output.coverage" -> CoverageFile,
    "output.summary" -> SummaryFile
  )

  /** Scoring policies a run may name. Only `er-v1` exists (interim O9 policy). */
  val KnownPolicies: Map[String, ScoringPolicy] = Map(ScoringPolicy.V1.version -> ScoringPolicy.V1)

  val Usage: String =
    "usage: ResolveRun <curated root> <hadoop run> <output root> <er run ID> <decidedAt> " +
      "<policy version> [--adjudication-settings=<path>] [--adjudicate-only=<path> " +
      "[--base-run=<dir>]]"

  /**
   * ER-G2 (HQ1, PROPOSED): the optional ninth argument, only after `--adjudicate-only`: the base
   * run the targeted run is compared against. Its run ID and part sha256s are recorded in the
   * manifest parameter `adjudication.base-run` ([[baseRunRecord]]).
   */
  val BaseRunFlag: String = "--base-run="

  /** The base run of a targeted run (ER-G2, HQ1): its run ID and decision part sha256s. */
  final case class BaseRun(dir: Path, runId: String, partSha256: Vector[(String, String)])

  /** The canonical `adjudication.base-run` value: run ID and part sha256s (ER-G2, HQ1). */
  def baseRunRecord(runId: String, partSha256: Vector[(String, String)]): String =
    Adjudication.canonical(
      ujson.Obj(
        "resolvedDecisionsSha256" -> ujson.Obj.from(
          partSha256.sortBy(_._1).map((k, v) => k -> ujson.Str(v))
        ),
        "runId" -> runId
      )
    )

  /**
   * ER-G2 (HQ3, PROPOSED): the live calls already recorded in the configured cache and provenance
   * directories: the larger of the cache entries of kind `live` (one per call that returned a
   * response, retries included) and the provenance entries of kind `live` (one per adjudicated
   * decision). A call that failed without a response (a fault) is not recorded; the run fails
   * closed on it, and the per-run guard still charged it.
   */
  def recordedLiveCalls(s: AdjudicationSettings): Either[String, Int] =
    for {
      c <- AdjudicationCache(s.cacheDir).entries
      p <- ProvenanceStore(s.provenanceDir).entries
      // ER-G3 (MINOR-C, HQ-A): the attempt journal counts every send, faulted calls and sends of
      // failed or crashed runs included; it is read under the provenance store lock, and an
      // unreadable journal fails closed.
      j <- AttemptJournal(s.provenanceDir).count
    } yield {
      def live(es: Vector[ujson.Obj]) =
        es.count(_.value.get("adjudicatorKind").exists(_.strOpt.contains("live")))
      Vector(live(c), live(p), j).max
    }

  /**
   * ER-G2 (HQ3, PROPOSED): the cumulative L1 cap. Recorded live calls plus this run's `max-calls`
   * must not exceed `AdjudicationSettings.LiveMaxCalls`; otherwise the run is refused before any
   * call. Reset only by a fresh cache and provenance directory, recorded in the gate record.
   */
  def cumulativeCap(s: AdjudicationSettings): Either[String, Int] =
    recordedLiveCalls(s).left
      .map(e => s"adjudication: cannot count the recorded live calls: $e")
      .filterOrElse(
        n => n.toLong + s.budget.maxCalls <= AdjudicationSettings.LiveMaxCalls,
        s"adjudication: the cumulative live cap would be exceeded: recorded live calls plus " +
          s"max-calls ${s.budget.maxCalls} exceed ${AdjudicationSettings.LiveMaxCalls} (HQ3); a " +
          "reset needs fresh cache and provenance directories, recorded in the gate record"
      )

  /** The optional seventh argument (ER-D2b; ER.md section 14.7). */
  val AdjudicationFlag: String = "--adjudication-settings="

  /** ER-G1 (L1, PROPOSED): the optional targeted list; needs the settings flag (ER.md 14.8). */
  val AdjudicateOnlyFlag: String = "--adjudicate-only="

  /**
   * The targeted list of `--adjudicate-only` (ER-G1): its path, the sha256 of its bytes and its
   * `mc1:` candidate IDs (sorted, distinct, at least one).
   */
  final case class TargetList(path: Path, sha256: String, candidateIds: Vector[String])

  private val Mc1Line = "mc1:[0-9a-f]{64}".r

  /**
   * Reads a targeted list: one `mc1:<64 lowercase hex>` per line, LF line ends, a final LF,
   * strictly ascending (so sorted and without duplicates), at least one line. A path with a
   * `labels` segment (raw, absolute, or real) is refused: the list is selected by queue membership,
   * never by labels, and the runner never reads a labels path.
   */
  def readTargetList(p: Path): Either[String, TargetList] = {
    def labelsSeg(x: Path): Boolean =
      x.iterator().asScala.exists(_.toString.toLowerCase(java.util.Locale.ROOT) == "labels")
    for {
      abs <- Try(p.toAbsolutePath.normalize).toEither.left.map(_ => "invalid adjudicate-only path")
      real <- Try(abs.toRealPath()).toEither.left.map(_ => "cannot read the adjudicate-only list")
      _ <- Either.cond(
        !labelsSeg(p) && !labelsSeg(abs) && !labelsSeg(real),
        (),
        "adjudicate-only: a path with a labels segment is refused (P13)"
      )
      bytes <- Try(Files.readAllBytes(real)).toEither.left
        .map(_ => "cannot read the adjudicate-only list")
      text = new String(bytes, StandardCharsets.UTF_8)
      _ <- Either.cond(
        text.nonEmpty && text.endsWith("\n"),
        (),
        "adjudicate-only: the list must be non-empty and end with a line feed"
      )
      ids = text.stripSuffix("\n").split("\n", -1).toVector
      bad = ids.indexWhere(l => !Mc1Line.matches(l))
      _ <- Either.cond(
        bad < 0,
        (),
        s"adjudicate-only: line ${bad + 1} is not an mc1: candidate ID (the line is not shown)"
      )
      _ <- Either.cond(
        ids.zip(ids.drop(1)).forall((a, b) => a < b),
        (),
        "adjudicate-only: the IDs must be sorted and distinct"
      )
    } yield TargetList(
      abs,
      java.security.MessageDigest
        .getInstance("SHA-256")
        .digest(bytes)
        .map(b => f"${b & 0xff}%02x")
        .mkString,
      ids
    )
  }

  /**
   * Validated arguments. `adjudication` is the settings file path and its loaded settings; None
   * means no adjudication stage, and the outputs are byte-identical to a run without the flag.
   */
  final case class Args(
      curatedRoot: Path,
      hadoopRun: String,
      outputRoot: Path,
      runId: String,
      decidedAt: String,
      policy: ScoringPolicy,
      adjudication: Option[(Path, AdjudicationSettings)] = None,
      adjudicateOnly: Option[TargetList] = None,
      baseRun: Option[BaseRun] = None
  ) {
    def runLabel: String = RunIds.snapshotLabel(runId).getOrElse(runId)
    def hadoopRunId: String =
      if (RunIds.isValid(hadoopRun)) hadoopRun
      else s"run1:${hadoopRun.stripPrefix("run-")}"
  }

  /** A usage error (exit 2) or a run failure (exit 1). */
  final case class Failure(exitCode: Int, message: String)

  private val UtcInstant = "^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]+)?Z$".r

  /**
   * Parses and checks the six positional arguments and the optional flags (settings, targeted list,
   * base run); every error is a usage error. ER-G2 (HQ2, PROPOSED): settings `mode = live` requires
   * `--adjudicate-only` and `--base-run` (only L1 targeted adjudication is approved).
   */
  def parseArgs(args: Seq[String]): Either[String, Args] =
    parseFlags(args).flatMap(a => liveFlagRefusal(a).toLeft(a))

  /**
   * The live-mode flag rule (HQ1, HQ2): Some refusal when settings `mode = live` lack
   * `--adjudicate-only` or `--base-run`. ER-G4 (optional hardening, R-ER-G3): checked by
   * [[parseArgs]] and again by `run`, so a programmatic `run(a)` cannot skip it.
   */
  def liveFlagRefusal(a: Args): Option[String] = {
    val live = a.adjudication.exists(_._2.mode == AdjudicationMode.Live)
    if (live && a.adjudicateOnly.isEmpty)
      Some(s"settings mode live requires $AdjudicateOnlyFlag<path> (HQ2, L1 targeted only)")
    else if (live && a.baseRun.isEmpty)
      Some(s"settings mode live requires $BaseRunFlag<dir> (HQ1)")
    else None
  }

  /** Reads the base run of `--base-run` (ER-G2, HQ1); it must differ from this run. */
  def readBaseRun(a: Args, dir: Path): Either[String, BaseRun] =
    for {
      d <- Try(dir.toAbsolutePath.normalize).toEither.left.map(_ => "invalid base-run path")
      r <- scholarchain.er.review.QueueRun
        .readResolution(d, a.hadoopRunId)
        .left
        .map(e => s"base-run: $e")
      _ <- Either.cond(
        r.runId != a.runId,
        (),
        "base-run: the targeted run needs its own run ID, not the base run's (HQ1)"
      )
    } yield BaseRun(d, r.runId, r.partSha256)

  private def parseFlags(args: Seq[String]): Either[String, Args] =
    if (args.size == 9) {
      val base = args(8)
      if (!base.startsWith(BaseRunFlag) || base.length == BaseRunFlag.length)
        Left(s"the ninth argument must be $BaseRunFlag<dir>")
      else
        for {
          a <- parseFlags(args.take(8))
          p <- Try(Paths.get(base.stripPrefix(BaseRunFlag))).toEither.left
            .map(e => s"invalid base-run path: ${e.getMessage}")
          b <- readBaseRun(a, p)
        } yield a.copy(baseRun = Some(b))
    } else if (args.size == 8) {
      // ER-G1: the eighth argument is the targeted list, after the settings flag.
      val only = args(7)
      if (!only.startsWith(AdjudicateOnlyFlag) || only.length == AdjudicateOnlyFlag.length)
        Left(s"the eighth argument must be $AdjudicateOnlyFlag<path>")
      else
        for {
          a <- parseFlags(args.take(7))
          p <- Try(Paths.get(only.stripPrefix(AdjudicateOnlyFlag))).toEither.left
            .map(e => s"invalid adjudicate-only path: ${e.getMessage}")
          t <- readTargetList(p)
        } yield a.copy(adjudicateOnly = Some(t))
    } else if (args.size == 7) {
      val flag = args(6)
      if (flag.startsWith(AdjudicateOnlyFlag))
        Left(s"$AdjudicateOnlyFlag needs $AdjudicationFlag<path> before it (ER-G1)")
      else if (!flag.startsWith(AdjudicationFlag) || flag.length == AdjudicationFlag.length)
        Left(s"the seventh argument must be $AdjudicationFlag<path>")
      else
        for {
          a <- parseFlags(args.take(6))
          p <- Try(
            Paths.get(flag.stripPrefix(AdjudicationFlag)).toAbsolutePath.normalize
          ).toEither.left
            .map(e => s"invalid adjudication settings path: ${e.getMessage}")
          s <- AdjudicationSettings.load(p)
          b = a.copy(adjudication = Some(p -> s))
          _ <- directoryOverlap(b).toLeft(())
        } yield b
    } else if (args.size != 6) Left(s"expected 6 to 9 arguments, got ${args.size}")
    else {
      val (curated, hadoop, out, run, decidedAt, policy) =
        (args(0), args(1), args(2), args(3), args(4), args(5))
      for {
        _ <- Either.cond(curated.strip().nonEmpty, (), "curated root must not be empty")
        _ <- Either.cond(out.strip().nonEmpty, (), "output root must not be empty")
        _ <- Either.cond(
          RunIds.isValid(hadoop) || RunIds.isRunSnapshotLabel(hadoop),
          (),
          s"hadoop run must be run1:<uuid> or run-<uuid>, got '$hadoop'"
        )
        _ <- Either.cond(RunIds.isValid(run), (), s"er run ID must be run1:<uuid>, got '$run'")
        _ <- Either.cond(
          UtcInstant.matches(decidedAt) && Try(Instant.parse(decidedAt)).isSuccess,
          (),
          s"decidedAt must be an ISO-8601 UTC instant ending in Z, got '$decidedAt'"
        )
        p <- KnownPolicies
          .get(policy)
          .toRight(
            s"unknown policy version '$policy'; known: ${KnownPolicies.keys.toVector.sorted.mkString(", ")}"
          )
        // NIT-N6 (review R-ER-B2-2): path parsing inside the error handling, so a malformed path
        // (for example one with a NUL character) is a usage error (exit 2), not an exception.
        paths <- Try(
          (Paths.get(curated).toAbsolutePath.normalize, Paths.get(out).toAbsolutePath.normalize)
        ).toEither.left.map(e => s"invalid path argument: ${e.getMessage}")
        a = Args(paths._1, hadoop, paths._2, run, decidedAt, p)
        _ <- Either.cond(
          a.hadoopRunId != run,
          (),
          "the er run ID must differ from the hadoop run"
        )
      } yield a
    }

  /**
   * R-ER-D2b NIT-4: with adjudication settings, the curated root, the output root, the cache
   * directory and the provenance directory must be pairwise distinct and not nested (lexical, on
   * normalized absolute paths; symbolic links are not resolved). None when they are, or when there
   * are no settings.
   */
  def directoryOverlap(a: Args): Option[String] =
    a.adjudication.flatMap { (_, s) =>
      val named = Vector(
        "curated root" -> a.curatedRoot,
        "output root" -> a.outputRoot,
        "cache-dir" -> s.cacheDir,
        "provenance-dir" -> s.provenanceDir
      )
      named.combinations(2).collectFirst {
        case Vector((n1, p1), (n2, p2)) if AdjudicationSettings.overlap(p1, p2) =>
          s"$n1 and $n2 must be distinct and not nested (NIT-4)"
      }
    }

  /** The decisions of one index and the K1 report they were decided against. */
  final case class Resolution(
      index: CuratedIndex,
      conflicts: ConflictReport,
      decisions: Vector[MatchDecision],
      resolved: Option[Resolved] = None,
      adjudication: Option[AdjudicationStage] = None
  )

  /**
   * The adjudication stage of a run (ER-D2b; ER.md section 14.7): the settings, the run summary,
   * the number of write permits, the template sha256 and the store manifest hashes (`absent` when a
   * store has no manifest).
   */
  final case class AdjudicationStage(
      settingsPath: Path,
      settings: AdjudicationSettings,
      summary: AdjudicationSummary,
      permits: Int,
      templateSha256: String,
      cacheManifestSha256: String,
      provenanceManifestSha256: String,
      writePermits: Vector[WritePermit] = Vector.empty,
      targets: Option[TargetList] = None,
      targetedSent: Int = 0,
      liveUsage: Option[String] = None,
      cacheManifestAfterSha256: Option[String] = None,
      liveCallsRecordedBefore: Option[Int] = None
  )

  /**
   * R-ER-D2b NIT-1: every `path:llm-adjudicated` decision in `decisions` must be exactly the
   * decision of one write permit of the stage (H16 Q3). A Left names the first one without.
   */
  def permitCheck(
      decisions: Vector[MatchDecision],
      stage: Option[AdjudicationStage]
  ): Either[String, Unit] = {
    val permitted =
      stage.toVector.flatMap(_.writePermits).map(p => p.decision.decisionId -> p.decision).toMap
    decisions
      .find(d =>
        d.rulesFired.contains(AdjudicationVersions.PathRule) &&
          !permitted.get(d.decisionId).contains(d)
      )
      .map(d => s"adjudicated decision ${d.decisionId} has no write permit (H16 Q3, NIT-1)")
      .toLeft(())
  }

  private def fileSha(p: Path): String =
    if (!Files.isRegularFile(p)) "absent"
    else
      java.security.MessageDigest
        .getInstance("SHA-256")
        .digest(Files.readAllBytes(p))
        .map(b => f"${b & 0xff}%02x")
        .mkString

  /** The policy-permitted evidence of one side (`am1:` mention or `sw1:` work), plain text. */
  private[er] def sideEvidence(
      index: CuratedIndex,
      mentionWork: Map[String, String],
      id: String
  ): SideEvidence = {
    val b = index.bibliography
    def names(w: scholarchain.core.model.WorkRecord, skip: String) =
      w.authors.filter(_.mentionId != skip).sortBy(_.position).map(_.rawName)
    b.mentions.get(id) match {
      case Some(m) =>
        val w = mentionWork.get(id).flatMap(b.works.get)
        SideEvidence(
          name = Some(m.rawName),
          title = w.map(_.title),
          year = w.flatMap(_.year),
          coauthors = w.toVector.flatMap(names(_, id))
        )
      case None =>
        b.works.get(id) match {
          case Some(w) =>
            SideEvidence(title = Some(w.title), year = w.year, coauthors = names(w, ""))
          case None => SideEvidence()
        }
    }
  }

  /**
   * The adjudication stage (ER-D2b; ER.md section 14.7), after `decideAll` and before the cluster
   * stage:
   *   1. every sendable decision becomes an item (its candidate is the `mc1:` in its provenance);
   *      with `--adjudicate-only` only the listed ones (ER-G1);
   *   2. `AdjudicationRunner` runs them with the adjudicator of the settings mode: Disabled, Replay
   *      of the live-only cache, Fake (offline ABSTAIN), or Live (the injected or built Bedrock
   *      adjudicator, after the cumulative cap check, ER-G2 HQ3);
   *   3. every adjudicated decision gets a `WritePermit` from one batch `persistAllThenVerify` (H16
   *      Q3; R-ER-D2b MINOR-1: one store write per run); any failure is a Left, so the run fails
   *      and publishes nothing, and no permit is issued;
   *   4. the permitted or kept decision replaces the prior by `md1:`; exactly one decision per
   *      `md1:` (O15 P1), a duplicate or an unknown ID is a Left; every `path:llm-adjudicated`
   *      decision must carry a permit (NIT-1).
   *
   * The cache manifest hash is taken before the replay and checked unchanged after it (NIT-3).
   */
  private[er] def adjudicateStage(
      res: Resolution,
      settingsPath: Path,
      s: AdjudicationSettings,
      ctx: DecisionContext,
      targets: Option[TargetList] = None,
      liveAdjudicator: AdjudicationSettings => Either[String, Adjudicator] = BedrockAdjudicator.live
  ): Either[String, Resolution] = {
    val cacheManifest = fileSha(s.cacheDir.resolve("cache-manifest.json"))
    for {
      items <- selectTargets(itemsOf(res), targets)
      // ER-G2 (HQ3): the cumulative cap is checked before the live client is built.
      before <-
        if (s.mode == AdjudicationMode.Live) cumulativeCap(s).map(Option(_))
        else Right(None)
      // ER-G1: the adjudicator comes from the settings mode only; the live client is built only
      // in mode live (R-DP3B2 NOTE-3), after the targets are known and before any call.
      adjudicator <- (s.mode match {
        case AdjudicationMode.Disabled => Right(DisabledAdjudicator(s.modelId))
        case AdjudicationMode.Replay =>
          Right(ReplayAdjudicator(s.modelId, AdjudicationCache(s.cacheDir)))
        case AdjudicationMode.Fake =>
          Right(FakeAdjudicator(s.modelId, FakeAdjudicator.abstainScript))
        case AdjudicationMode.Live => liveAdjudicator(s)
      }): Either[String, Adjudicator]
      _ <- Either.cond(
        (s.mode == AdjudicationMode.Live) == (adjudicator.kind == AdjudicatorKind.Live),
        (),
        "adjudication: the adjudicator kind does not match the settings mode (fail closed)"
      )
      r <- adjudicateItems(res, items, adjudicator, cacheManifest, settingsPath, s, ctx)
    } yield r.copy(adjudication =
      r.adjudication.map(
        _.copy(
          targets = targets,
          targetedSent = if (targets.isDefined) items.size else 0,
          liveCallsRecordedBefore = before,
          liveUsage = adjudicator match {
            case b: BedrockAdjudicator => Some(Adjudication.canonical(b.usageJson))
            case _ => None
          }
        )
      )
    )
  }

  /**
   * ER-G1 (L1): with a targeted list, only the sendable items whose `mc1:` candidate is listed stay
   * items; every other sendable decision is left exactly as built (it is never offered, so it gets
   * no fallback code). Every listed ID must name the candidate of a sendable decision, otherwise
   * the stage fails (fail closed). A Left item (no candidate) fails the stage as before.
   */
  private[er] def selectTargets(
      items: Vector[Either[String, AdjudicationItem]],
      targets: Option[TargetList]
  ): Either[String, Vector[Either[String, AdjudicationItem]]] =
    targets match {
      case None => Right(items)
      case Some(t) =>
        items.collectFirst { case Left(e) => e } match {
          case Some(e) => Left(e)
          case None =>
            val its = items.collect { case Right(i) => i }
            val listed = t.candidateIds.toSet
            val known = its.map(_.candidate.candidateId).toSet
            val missing = t.candidateIds.count(id => !known.contains(id))
            if (missing > 0)
              Left(
                s"adjudicate-only: $missing listed IDs name no sendable decision of this run " +
                  "(fail closed)"
              )
            else Right(its.filter(i => listed.contains(i.candidate.candidateId)).map(Right(_)))
        }
    }

  /** Every sendable decision of `res` as an item, or a Left naming one without a candidate. */
  private[er] def itemsOf(res: Resolution): Vector[Either[String, AdjudicationItem]] = {
    val byId = res.index.candidates.map(c => c.candidateId -> c).toMap
    val mentionWork: Map[String, String] =
      res.index.bibliography.works.toVector
        .flatMap((sw, w) => w.authors.map(_.mentionId -> sw))
        .toMap
    val sendable = res.decisions.filter(Adjudication.isSendable)
    val items = sendable.map { d =>
      d.provenance.sourceRecordIds
        .collectFirst { case id if byId.contains(id) => byId(id) }
        .toRight(s"adjudication: no candidate for ${d.decisionId}")
        .map(c =>
          AdjudicationItem(
            c,
            d,
            sideEvidence(res.index, mentionWork, d.sourceId),
            sideEvidence(res.index, mentionWork, d.targetId)
          )
        )
    }
    items
  }

  /**
   * Steps 2-4 of [[adjudicateStage]] with a given adjudicator. `private[er]`: ResolveRun passes the
   * adjudicator of the settings mode (disabled, replay, fake or live, checked against the mode in
   * [[adjudicateStage]]); tests use it to show that a non-live answer gets no permit (O18 P1).
   */
  private[er] def adjudicateItems(
      res: Resolution,
      items: Vector[Either[String, AdjudicationItem]],
      adjudicator: Adjudicator,
      cacheManifest: String,
      settingsPath: Path,
      s: AdjudicationSettings,
      ctx: DecisionContext
  ): Either[String, Resolution] =
    for {
      its <- items.collectFirst { case Left(e) => e }.toLeft(items.collect { case Right(i) => i })
      template <- PromptTemplate.load(s.promptVersion)
      live = s.mode == AdjudicationMode.Live && adjudicator.kind == AdjudicatorKind.Live
      // ER-G1: only a live run uses (reads and records into) the cache, under its lock.
      ran <- AdjudicationRunner.run(
        its,
        adjudicator,
        s.budget,
        Option.when(live)(AdjudicationCache(s.cacheDir)),
        template,
        ctx,
        // ER-G3 (MINOR-C, HQ-A): every live send is journaled before it leaves.
        Option.when(live)(AttemptJournal(s.provenanceDir))
      )
      // NIT-3 (R-ER-D2b): the replay read the cache without its lock; the manifest recorded in
      // the run manifest must still be the one the replay read. A live run records into the
      // cache, so its manifest legitimately changes; the after-hash is recorded instead (ER-G1).
      cacheAfter = fileSha(s.cacheDir.resolve("cache-manifest.json"))
      _ <- Either.cond(
        live || cacheAfter == cacheManifest,
        (),
        "adjudication: the cache manifest changed during the replay (NIT-3, fail closed)"
      )
      store = ProvenanceStore(s.provenanceDir)
      adjudicated = ran._1.collect { case ItemResult.Adjudicated(a) => a }
      // MINOR-1 (R-ER-D2b, O19): one locked store update for the whole run, then verify, then
      // the permits; all or nothing. ER-G1: a fake answer gets a permit only in mode fake.
      permits <- store
        .persistAllThenVerify(adjudicated, s.promptVersion, s.mode == AdjudicationMode.Fake)
        .left
        .map(e => s"adjudication: no write permit: $e")
      kept = ran._1.collect {
        case ItemResult.KeptUnresolved(d, _) => d
        case ItemResult.NotSent(d, _) => d
      }
      // NIT-1: adjudicated decisions enter only through their permits.
      written = permits.map(_.decision -> true) ++ kept.map(_ -> false)
      ids = written.map(_._1.decisionId)
      _ <- Either.cond(
        ids.distinct.size == ids.size,
        (),
        s"adjudication: more than one decision for one md1 (O15 P1)"
      )
      known = res.decisions.map(_.decisionId).toSet
      _ <- Either.cond(ids.forall(known.contains), (), "adjudication: unknown md1 (O15 P1)")
      byMd1 = written.map(x => x._1.decisionId -> x._1).toMap
      merged = res.decisions.map(d => byMd1.getOrElse(d.decisionId, d))
      _ <- Either.cond(
        merged.map(_.decisionId).distinct.size == merged.size,
        (),
        "adjudication: more than one decision per md1 in match-decisions (O15 P1)"
      )
      // NIT-5 (R-ER-D2b): the runner sees only sendable items; the decisions that were never
      // offered are counted here, from the full decision set, so items = every decision.
      unsent = res.decisions.size - its.size
      summary = ran._2.copy(
        items = ran._2.items + unsent,
        notSendable = ran._2.notSendable + unsent
      )
      _ <- Either.cond(
        unsent >= 0 && summary.invariantErrors.isEmpty,
        (),
        s"adjudication: run summary invariant broken: ${summary.invariantErrors.mkString("; ")}"
      )
      stage = AdjudicationStage(
        settingsPath,
        s,
        summary,
        permits.size,
        template.sha256,
        cacheManifest,
        fileSha(s.provenanceDir.resolve("provenance-manifest.json")),
        permits,
        cacheManifestAfterSha256 = Option.when(live)(cacheAfter)
      )
      _ <- permitCheck(merged, Some(stage))
    } yield res.copy(decisions = merged, adjudication = Some(stage))

  /** Manifest `parameters` and `policyVersions` entries of the adjudication stage. */
  def adjudicationParameters(st: AdjudicationStage): Map[String, String] = {
    val s = st.settings
    Map(
      "adjudication.settings-version" -> AdjudicationSettings.Version,
      "adjudication.settings-path" -> st.settingsPath.toString,
      "adjudication.mode" -> s.mode.wire,
      "adjudication.model-id" -> s.modelId,
      "adjudication.region" -> s.region,
      "adjudication.prompt-version" -> s.promptVersion,
      "adjudication.template-sha256" -> st.templateSha256,
      "adjudication.max-calls" -> s.budget.maxCalls.toString,
      "adjudication.max-input-tokens" -> s.budget.maxInputTokens.toString,
      "adjudication.max-output-tokens" -> s.budget.maxOutputTokens.toString,
      "adjudication.max-concurrency" -> s.budget.maxConcurrency.toString,
      "adjudication.input.cache-dir" -> s.cacheDir.toUri.toString,
      "adjudication.input.cache-manifest-sha256" -> st.cacheManifestSha256,
      "adjudication.input.provenance-dir" -> s.provenanceDir.toUri.toString,
      "adjudication.input.provenance-manifest-sha256" -> st.provenanceManifestSha256,
      "adjudication.write-permits" -> st.permits.toString,
      "adjudication.summary" -> Adjudication.canonical(st.summary.toJson)
    ) ++ st.targets.toVector.flatMap { t =>
      // ER-G1 (L1): the targeted list and the number of items actually offered.
      Vector(
        "adjudication.input.adjudicate-only" -> t.path.toUri.toString,
        "adjudication.input.adjudicate-only-sha256" -> t.sha256,
        "adjudication.adjudicate-only.listed" -> t.candidateIds.size.toString,
        "adjudication.adjudicate-only.sent" -> st.targetedSent.toString
      )
    } ++ st.liveUsage.map("adjudication.live-usage" -> _) ++
      st.cacheManifestAfterSha256.map("adjudication.output.cache-manifest-sha256" -> _) ++
      st.liveCallsRecordedBefore.map("adjudication.live-calls-recorded-before" -> _.toString)
  }

  /**
   * Version entries of the adjudication stage. NIT-F (R-ER-D2b-2): `adjudication-prompt` records
   * the configured prompt version of the run, not the default.
   */
  def adjudicationVersions(promptVersion: String): Map[String, String] = Map(
    "adjudication-prompt" -> promptVersion,
    "adjudication-response-schema" -> AdjudicationVersions.ResponseSchemaVersion,
    "adjudication-mapping" -> AdjudicationVersions.MappingVersion,
    "adjudication-limits" -> AdjudicationLimits.Version,
    "adjudication-cache" -> AdjudicationCache.Format,
    // NIT-7 (R-ER-D2b): the cache-key encoding is a versioned part of the run.
    "adjudication-cache-key" -> AdjudicationCache.KeyEncoding,
    "adjudication-provenance" -> ProvenanceStore.SchemaVersion,
    "adjudication-token-estimate" -> TokenEstimate.Version,
    "adjudication-settings" -> AdjudicationSettings.Version
  )

  /**
   * The cluster stage of a run (ER-C2): the cluster run (with the rewritten decisions), canonical
   * researchers, resolved works, authorships and the mentions without a source work.
   */
  final case class Resolved(
      clusters: ClusterRun,
      researchers: Vector[CanonicalResearcher],
      works: Vector[ResolvedWork],
      authorships: Vector[AuthorshipRecord],
      unplaced: Vector[String]
  )

  /**
   * A DP-5 identifier collision (researcherId, resolvedWorkId or record work ID; O11 Q3, O13 P3,
   * O14 Q1): the failure message and the diagnostic JSON.
   */
  final case class Collision(message: String, diagnostic: ujson.Value)

  /**
   * The cluster stage over a resolution, in this order (review R-ER-C2-2 NIT-A):
   *   1. `Clusters.run`;
   *   2. decision-level F9 on `match-decisions` and `resolved-decisions`;
   *   3. canonical researchers, then resolved works;
   *   4. the collision check: researcherId (O11 Q3), resolvedWorkId (O13 P3) and record work ID
   *      (O14 Q1) collisions, all reported together;
   *   5. authorships;
   *   6. the core validator on every resolved decision;
   *   7. the record-level F9 check.
   *
   * Mergeable collisions are merged inside `Clusters.run` (H21, ER.md section 12.7); any collision
   * that remains (unmergeable) is `Left(Right(collision))`; every other failure is
   * `Left(Left(message))`.
   */
  def resolveClusters(
      res: Resolution,
      ctx: DecisionContext
  ): Either[Either[String, Collision], Resolved] =
    for {
      cr <- Clusters.run(res.index, res.conflicts, res.decisions).left.map(Left(_))
      // Decision-level F9 (review R-ER-C2 MAJOR-1, O13 P4), before anything is written.
      f9d = ReferenceCheck.decisionErrors(DecisionsDir, res.decisions, res.index, cr.works) ++
        ReferenceCheck.decisionErrors(ResolvedDecisionsDir, cr.decisions, res.index, cr.works)
      _ <- Either.cond(
        f9d.isEmpty,
        (),
        Left(s"${f9d.size} F9 decision reference errors; first: ${f9d.headOption.getOrElse("")}")
      )
      all <- CanonicalResearchers.buildAll(res.index, cr, ctx).left.map(Left(_))
      works <- ResolvedWorks.build(res.index, cr, ctx).left.map(Left(_))
      collided = CanonicalResearchers.collisionsOf(all)
      workCollided = ResolvedWorks.collisionsOf(works)
      recordCollided = ResolvedWorks.recordCollisionsOf(works)
      // NIT-4 (R-ER-F1): an unmergeable shared ID fails closed explicitly, even if no ID collision
      // is left to detect it.
      _ <-
        if (
          collided.isEmpty && workCollided.isEmpty && recordCollided.isEmpty &&
          unmergeableMessage(cr).isEmpty
        ) Right(())
        else
          Left(
            Right(
              collision(res, cr, all.size, works.size, collided, workCollided, recordCollided)
            )
          )
      au <- Authorships.build(res.index, cr, all, works, ctx).left.map(Left(_))
      invalid = cr.decisions.flatMap(d =>
        Validation.validate(d).left.toOption.map(d.decisionId -> _)
      )
      _ <- Either.cond(
        invalid.isEmpty,
        (),
        Left(s"invalid resolved decision ${invalid.headOption}")
      )
      f9 = ReferenceCheck.all(
        cr.decisions,
        all,
        works,
        au._1,
        ReferenceCheck.mentionWorks(res.index, au._1)
      )
      _ <- Either.cond(
        f9.isEmpty,
        (),
        Left(s"${f9.size} F9 reference errors; first: ${f9.headOption.getOrElse("")}")
      )
    } yield Resolved(cr, all, works, au._1, au._2)

  /** Prefix of the explicit fail-closed message part for unmergeable shared IDs (NIT-4). */
  val UnmergeablePrefix: String = "CLUSTER_UNMERGEABLE:"

  /**
   * NIT-4 (review R-ER-F1): the explicit fail-closed check of the DP-5 merge. Some message when
   * either level lists an unmergeable shared ID, else None. `resolveClusters` fails the run on Some
   * whether or not an ID collision remains, so fail-closed does not rely on the collision check.
   */
  def unmergeableMessage(cr: ClusterRun): Option[String] = {
    val (w, r) = (cr.works.unmergeable.size, cr.researchers.unmergeable.size)
    Option.when(w + r > 0)(
      s"$UnmergeablePrefix $w work and $r researcher shared-ID collisions are unmergeable"
    )
  }

  /**
   * The collision failure (O11 Q3, DP-5; O13 P3; O14 Q1): the message names every kind that
   * occurred (researcher IDs first, then resolved work IDs, then record work IDs), and the
   * diagnostic holds all three parts and the cluster statistics of the failed run. Counts the stage
   * never computed (authorships, mentions without a work) are null (review R-ER-C2 MINOR-2).
   */
  private def collision(
      res: Resolution,
      cr: ClusterRun,
      researchers: Int,
      works: Int,
      collided: Map[String, Vector[CanonicalResearcher]],
      workCollided: Map[String, Vector[ResolvedWork]],
      recordCollided: Map[String, Vector[ResolvedWork]]
  ): Collision = {
    val parts =
      Option.when(collided.nonEmpty)(
        s"${CanonicalResearchers.CollisionPrefix} ${collided.size} researcher IDs issued " +
          s"to ${collided.values.map(_.size).sum} clusters"
      ) ++ Option.when(workCollided.nonEmpty)(
        s"${ResolvedWorks.CollisionPrefix} ${workCollided.size} resolved work IDs issued to " +
          s"${workCollided.values.map(_.map(_.clusterSourceWorkIds).distinct.size).sum} clusters"
      ) ++ Option.when(recordCollided.nonEmpty)(
        s"${ResolvedWorks.RecordCollisionPrefix} ${recordCollided.size} record work IDs carried " +
          s"by ${recordCollided.values.map(_.map(_.clusterSourceWorkIds).distinct.size).sum} clusters"
      ) ++ unmergeableMessage(cr)
    val report = ClusterReport.json(cr, res.decisions, researchers, works, 0, Vector.empty)
    report("authorships") = ujson.Null
    report("mentionsWithoutWork") = ujson.Null
    Collision(
      parts.mkString("; "),
      ujson.Obj(
        "diagnostic" -> ClusterReport.collisions(collided, cr.decisions),
        "workCollisions" -> ClusterReport.workCollisions(workCollided),
        "recordWorkCollisions" -> ClusterReport.recordWorkCollisions(recordCollided),
        // The cluster statistics of the failed run (no output is written), so the cluster stage
        // can still be reviewed while DP-5 is pending.
        "clusterReport" -> report
      )
    )
  }

  /**
   * Decides every candidate of `index` (NIT-R2): the K1 report is built with
   * `ConflictGroups.detect(index.occurrences)` from the **same** index, never the empty report.
   */
  def resolve(
      index: CuratedIndex,
      policy: ScoringPolicy,
      ctx: DecisionContext
  ): Either[String, Resolution] = {
    val conflicts = ConflictGroups.detect(index.occurrences)
    Pipeline.decideAll(index, conflicts, policy, ctx).map(ds => Resolution(index, conflicts, ds))
  }

  /** Every entity-resolution version label of a run under `policy`. */
  def policyVersions(policy: ScoringPolicy): Map[String, String] = Map(
    "compare-normalization" -> CompareNormalization.Version,
    "exact-id" -> ExactIdRules.Version,
    "exact-policy" -> ExactPolicy.Version,
    "features" -> Features.Version,
    "scoring" -> policy.version,
    "deterministic" -> Pipeline.DeterministicVersion,
    "pipeline" -> PipelineRules.Version,
    "cluster" -> ClusterPolicy.Version,
    // DP-5 option (b) (H21): the merge rule of the cluster stage (ER.md section 12.7).
    "cluster-merge" -> SharedIdMerge.Rule,
    "resolved-works" -> ResolvedWorks.Version,
    "authorship" -> Authorships.Version
  )

  private def thresholdParams(kind: String, t: Thresholds): Map[String, String] = Map(
    s"threshold.$kind.accept" -> t.accept.toString,
    s"threshold.$kind.reject" -> t.reject.toString,
    s"threshold.$kind.llmBandMin" -> t.llmBandMin.toString,
    s"threshold.$kind.llmBandMax" -> t.llmBandMax.toString
  )

  /** Run arguments, thresholds and the policy digest (manifest `parameters`). */
  def parameters(a: Args): Map[String, String] =
    Map(
      "arg.curated-root" -> a.curatedRoot.toString,
      "arg.hadoop-run" -> a.hadoopRun,
      "arg.output-root" -> a.outputRoot.toString,
      "arg.run-id" -> a.runId,
      "arg.decided-at" -> a.decidedAt,
      "arg.policy-version" -> a.policy.version,
      "policy.digest" -> ScoringPolicy.digest(a.policy)
    ) ++ thresholdParams("researcher", a.policy.researcher.thresholds) ++
      thresholdParams("work", a.policy.work.thresholds) ++ Outputs.toMap

  /**
   * Record types whose directories are the manifest `inputs`: every record type `CuratedIndex.load`
   * reads (review R-ER-B2 MAJOR-1, O10 P1; CONTRACTS.md:1010-1011). The same list, so the two
   * cannot drift.
   */
  val InputRecordTypes: Vector[String] = CuratedIndex.ReadRecordTypes

  private def segment(dir: Path, prefix: String): Option[String] =
    dir.iterator().asScala.map(_.toString).toVector.reverse.collectFirst {
      case s if s.startsWith(prefix) => s.stripPrefix(prefix)
    }

  /**
   * Every `run=<label>` directory of the selected run under [[InputRecordTypes]], with its record
   * type (the first segment below `curated/`), sorted by path.
   */
  def selectedRunDirectories(curatedRoot: Path, runLabel: String): Vector[(String, Path)] =
    InputRecordTypes
      .flatMap { t =>
        val base = curatedRoot.resolve(CuratedLayout.Zone).resolve(t)
        if (!Files.isDirectory(base)) Vector.empty
        else
          Using.resource(Files.walk(base)) { s =>
            s.iterator()
              .asScala
              .filter(p => Files.isDirectory(p) && p.getFileName.toString == s"run=$runLabel")
              .map(p => t -> p)
              .toVector
          }
      }
      .sortBy(_._2.toString)

  /**
   * The directories of the run for [[InputRecordTypes]], as `RunInput`s sorted by URI. A
   * selected-run directory without `_SUCCESS` (review R-ER-B2 MINOR-3, O10 P3) and a directory
   * whose `source=` or `snapshot=` segment is unreadable are errors; so is a run with no
   * `match-candidates` directory (checked on the record-type segment, NIT-2).
   */
  def runInputs(curatedRoot: Path, runLabel: String): Either[String, Vector[RunInput]] = {
    val selected = selectedRunDirectories(curatedRoot, runLabel)
    val incomplete =
      selected.filterNot((_, d) => Files.isRegularFile(d.resolve(JsonLinesFiles.SuccessMarker)))
    val dirs = selected.map(_._2)
    if (incomplete.nonEmpty)
      return Left(
        s"${incomplete.size} incomplete directories (no ${JsonLinesFiles.SuccessMarker}) of " +
          s"run $runLabel; first: ${incomplete.head._2}"
      )
    if (!selected.exists(_._1 == CuratedLayout.RecordTypes.MatchCandidates))
      return Left(s"no complete match-candidates directory for $runLabel in $curatedRoot")
    val inputs = dirs.map { d =>
      for {
        src <- segment(d, "source=").toRight(s"$d: no source= segment")
        st <- SourceType.fromManifestKey(src).toRight(s"$d: unknown source '$src'")
        snap <- segment(d, "snapshot=").toRight(s"$d: no snapshot= segment")
      } yield RunInput(st, snap, d.toUri.toString)
    }
    inputs.collectFirst { case Left(e) => e } match {
      case Some(e) => Left(e)
      case None =>
        Right(
          inputs
            .collect { case Right(i) => i }
            .sortWith((x, y) => IdEncoding.compareUtf8(x.uri, y.uri) < 0)
        )
    }
  }

  /**
   * The core run manifest of a run; validated with the core validator. `startedAt` is the real
   * wall-clock start of the run (review R-ER-B2 MINOR-1, O10 P2), not `decidedAt`.
   */
  def manifest(
      a: Args,
      inputs: Vector[RunInput],
      startedAt: String,
      stage: Option[AdjudicationStage] = None
  ): Either[String, RunManifest] = {
    val ds = inputs.map(i => StableIds.datasetSnapshot(i.sourceType, i.snapshot))
    ds.collectFirst { case Left(e) => e } match {
      case Some(e) => Left(e)
      case None =>
        val m = RunManifest(
          runId = a.runId,
          schemaVersion = 1,
          stage = Stage,
          codeVersion = CodeVersion,
          startedAt = startedAt,
          inputs = inputs,
          parentRunIds = Vector(a.hadoopRunId),
          // ER-D2b: the adjudication entries exist only when the stage ran, so a run without
          // settings writes the same manifest as before.
          policyVersions = policyVersions(a.policy) ++
            stage.map(st => adjudicationVersions(st.settings.promptVersion)).getOrElse(Map.empty),
          // ER-G2 (HQ1): a targeted run records its base run explicitly.
          parameters = parameters(a) ++ stage.map(adjudicationParameters).getOrElse(Map.empty) ++
            stage
              .flatMap(_ => a.baseRun)
              .map(b => "adjudication.base-run" -> baseRunRecord(b.runId, b.partSha256)),
          provenance = Provenance(
            sourceType = SourceType.ScholarChain,
            snapshot = a.runLabel,
            sourceRecordIds = IdEncoding.sortedDistinct(ds.collect { case Right(x) => x }),
            runId = a.runId,
            schemaVersion = 1,
            upstreamSnapshots = inputs
              .map(i => SnapshotRef(i.sourceType, i.snapshot))
              .distinct
              .sortWith((x, y) =>
                val k = IdEncoding.compareUtf8(x.snapshot, y.snapshot)
                if (k != 0) k < 0
                else IdEncoding.compareUtf8(x.sourceType.wire, y.sourceType.wire) < 0
              ),
            policyVersion = Some(a.policy.version)
          )
        )
        Validation.validate(m).left.map(es => s"invalid run manifest: ${es.mkString("; ")}")
    }
  }

  // --- report bodies ------------------------------------------------------------------------------

  /** The candidate kind of each decided pair, keyed by (leftId, rightId). */
  private def kindOf(index: CuratedIndex): Map[(String, String), MatchCandidateKind] =
    index.candidates.map(c => (c.leftId, c.rightId) -> c.candidateKind).toMap

  private def kindWire(k: Option[MatchCandidateKind]): String =
    k.map(_.wire).getOrElse("UNKNOWN")

  private def stateOf(d: MatchDecision): String =
    d.rulesFired.find(_.startsWith("state:")).getOrElse("state:none")

  private def counted(xs: Iterable[String]): ujson.Obj =
    ujson.Obj.from(xs.groupBy(identity).toVector.sortBy(_._1).map((k, v) => k -> ujson.Num(v.size)))

  /**
   * The declared wire value of a conflict group's `level` (NIT-6; the spelling of ER-B2 is kept).
   */
  def levelWire(l: EntityLevel): String = l match {
    case EntityLevel.Researcher => "Researcher"
    case EntityLevel.Work => "Work"
  }

  /**
   * `conflict-groups.json`: the K1 report (fields in ER.md section 11.2), with the ER run ID and
   * the Hadoop run it was read from (NIT-6). Absent run IDs (`None`) are omitted.
   */
  def conflictsJson(
      r: ConflictReport,
      runId: Option[String] = None,
      hadoopRunId: Option[String] = None
  ): ujson.Value = {
    val o = conflictsBody(r)
    runId.foreach(x => o.value("runId") = ujson.Str(x))
    hadoopRunId.foreach(x => o.value("hadoopRunId") = ujson.Str(x))
    o
  }

  private def conflictsBody(r: ConflictReport): ujson.Obj = ujson.Obj(
    "policyVersion" -> r.policyVersion,
    "groupsExamined" -> r.groupsExamined,
    "multiMemberGroups" -> r.multiMemberGroups,
    "conflictGroupCount" -> r.conflictGroups.size,
    "conflictGroups" -> ujson.Arr.from(r.conflictGroups.map { g =>
      ujson.Obj(
        "groupKey" -> g.groupKey,
        "namespace" -> g.namespace.key,
        "level" -> levelWire(g.level),
        "members" -> ujson.Arr.from(g.members.map(ujson.Str(_))),
        "disagreements" -> ujson.Arr.from(g.disagreements.map { dg =>
          ujson.Obj(
            "namespace" -> dg.namespace.key,
            "members" -> ujson.Arr.from(dg.members.map { m =>
              ujson.Obj(
                "member" -> m.member,
                "values" -> ujson.Arr.from(m.values.map(ujson.Str(_)))
              )
            })
          )
        })
      )
    })
  )

  /** `coverage.json`: namespace, record-type and feature coverage. */
  def coverageJson(res: Resolution): ujson.Value = {
    val kinds = kindOf(res.index)
    val byKind = res.decisions.groupBy(d => kindWire(kinds.get((d.sourceId, d.targetId))))
    ujson.Obj(
      "namespaces" -> ujson.Obj.from(
        res.index.coverage.map(c =>
          c.namespace.key -> ujson.Obj("valueCount" -> c.valueCount, "status" -> c.status)
        )
      ),
      "recordTypes" -> ujson.Obj.from(
        res.index.recordCoverage.map(c =>
          c.recordType -> ujson.Obj("recordCount" -> c.recordCount, "status" -> c.status)
        )
      ),
      "citationCoverage" -> Coverage.CitationsUnavailable,
      "features" -> ujson.Obj.from(byKind.toVector.sortBy(_._1).map { (k, ds) =>
        k -> ujson.Obj(
          "decisions" -> ds.size,
          "present" -> counted(ds.flatMap(_.features.keys)),
          "missing" -> counted(ds.flatMap(_.reasonCodes).filter(_.startsWith("MISSING_")))
        )
      })
    )
  }

  private def pathOf(d: MatchDecision): String =
    d.rulesFired.find(_.startsWith("path:")).getOrElse("path:none")

  /**
   * A path relative to `root` when it lies under it (so summary.json does not depend on where the
   * curated root is); otherwise the path as given.
   */
  private def relativeTo(root: Option[Path], s: String): String =
    root
      .flatMap(r => Try(Paths.get(s)).toOption.filter(_.startsWith(r)).map(p => r.relativize(p)))
      .map(_.toString)
      .getOrElse(s)

  /**
   * `summary.json`: counts by kind, outcome, path and state; rates; LLM and missing counts; input
   * hygiene (blank lines, duplicate candidates, differing duplicates per record type, skipped
   * directories; review R-ER-B2 MINOR-3). Paths are relative to `curatedRoot` when given.
   */
  def summaryJson(res: Resolution, curatedRoot: Option[Path] = None): ujson.Value = {
    val kinds = kindOf(res.index)
    val byKind = res.decisions.groupBy(d => kindWire(kinds.get((d.sourceId, d.targetId))))
    def nested(ds: Vector[MatchDecision]): ujson.Obj =
      ujson.Obj.from(ds.groupBy(_.decision.wire).toVector.sortBy(_._1).map { (o, xs) =>
        o -> ujson.Obj.from(xs.groupBy(pathOf).toVector.sortBy(_._1).map { (p, ys) =>
          p -> counted(ys.map(stateOf))
        })
      })
    val skipped =
      IdEncoding.sortedDistinct(res.index.skippedDirectories.map(relativeTo(curatedRoot, _)))
    ujson.Obj(
      "candidates" -> res.index.candidates.size,
      "decisions" -> res.decisions.size,
      "inputErrors" -> res.index.errors.size,
      "skippedDirectories" -> ujson.Arr.from(skipped.map(ujson.Str(_))),
      "blankLines" -> res.index.blankLineCount,
      "duplicateCandidates" -> ujson.Obj(
        "ids" -> res.index.duplicateCandidates.size,
        "copies" -> res.index.duplicateCandidates.map(_._2).sum
      ),
      "differingDuplicates" -> ujson.Obj.from(
        res.index.bibliography.differingDuplicates.sortBy(_._1).map((t, n) => t -> ujson.Num(n))
      ),
      "unreadRuns" -> ujson.Arr.from(res.index.unreadRuns.map(ujson.Str(_))),
      "conflictGroups" -> res.conflicts.conflictGroups.size,
      "byKindOutcomePathState" -> ujson.Obj.from(
        byKind.toVector.sortBy(_._1).map((k, ds) => k -> nested(ds))
      ),
      "unresolvedRate" -> ujson.Obj.from(byKind.toVector.sortBy(_._1).map { (k, ds) =>
        k -> ujson.Num(ds.count(_.decision == MatchOutcome.Unresolved).toDouble / ds.size)
      }),
      "llmEligible" -> ujson.Obj.from(byKind.toVector.sortBy(_._1).map { (k, ds) =>
        k -> ujson.Num(ds.count(_.reasonCodes.contains("LLM_ELIGIBLE")))
      }),
      "missingFeatures" -> counted(
        res.decisions.flatMap(_.reasonCodes).filter(_.startsWith("MISSING_"))
      )
    )
  }

  // --- writing ------------------------------------------------------------------------------------

  private def writeText(p: Path, s: String): Unit =
    Files.write(p, s.getBytes(StandardCharsets.UTF_8))

  private def writeDecisions(dir: Path, ds: Vector[MatchDecision]): Unit =
    writeLines(dir, DecisionsFile, ds)

  /** One gzip stream of canonical JSON Lines in `dir/file`, then `dir/_SUCCESS`. */
  private def writeLines[A: upickle.default.ReadWriter](
      dir: Path,
      file: String,
      xs: Vector[A]
  ): Unit = {
    Files.createDirectories(dir)
    Using.resource(
      new BufferedWriter(
        new OutputStreamWriter(
          new GZIPOutputStream(Files.newOutputStream(dir.resolve(file))),
          StandardCharsets.UTF_8
        )
      )
    ) { w =>
      xs.foreach { x =>
        w.write(Json.canonicalLine(x))
        w.write("\n")
      }
    }
    Files.createFile(dir.resolve(JsonLinesFiles.SuccessMarker))
  }

  /** Lowercase hex SHA-256 of a file's bytes, streamed. */
  private def sha256Hex(p: Path): String = {
    val md = java.security.MessageDigest.getInstance("SHA-256")
    Using.resource(Files.newInputStream(p)) { in =>
      val buf = new Array[Byte](1 << 16)
      var n = in.read(buf)
      while (n >= 0) {
        if (n > 0) md.update(buf, 0, n)
        n = in.read(buf)
      }
    }
    md.digest().map(b => f"${b & 0xff}%02x").mkString
  }

  /**
   * Line count of a JSON Lines file (`.jsonl` or `.jsonl.gz`, decompressed): the number of `\n`,
   * plus one for a final line without a line feed.
   */
  private[er] def lineCount(p: Path): Long = {
    val raw = Files.newInputStream(p)
    val in =
      if (p.getFileName.toString.endsWith(".gz")) new java.util.zip.GZIPInputStream(raw) else raw
    Using.resource(in) { s =>
      val buf = new Array[Byte](1 << 16)
      var lines = 0L
      var last: Int = '\n'.toInt
      var n = s.read(buf)
      while (n >= 0) {
        var i = 0
        while (i < n) {
          if (buf(i) == '\n'.toByte) lines += 1
          i += 1
        }
        if (n > 0) last = buf(n - 1).toInt
        n = s.read(buf)
      }
      if (last != '\n'.toInt) lines + 1 else lines
    }
  }

  /**
   * The listing of a run directory for the marker (D4-4): every regular file under `dir`, with its
   * path relative to `dir` (`/` separators), size, SHA-256, and the line count of a JSON Lines
   * file. The order is not significant; [[RunCompletion.build]] sorts.
   */
  def listing(dir: Path): Vector[RunCompleteFile] =
    Using
      .resource(Files.walk(dir))(_.iterator().asScala.filter(Files.isRegularFile(_)).toVector)
      .map { f =>
        val rel = dir.relativize(f).iterator().asScala.map(_.toString).mkString("/")
        RunCompleteFile(
          path = rel,
          bytes = Files.size(f),
          sha256 = sha256Hex(f),
          records = Option.when(RunCompletion.isJsonLines(rel))(lineCount(f))
        )
      }

  /**
   * Builds and writes `_RUN_COMPLETE.json` in `dir` (E1 item 1; CONTRACTS.md section 6.4): the
   * listing of every file already in `dir` except the marker, stage `entity-resolution`, the
   * manifest's parent run IDs, policy versions and code version; canonical JSON line plus `\n`,
   * written to a temporary file in `dir` and moved into place. Throws when the marker does not
   * build or cannot be written; the caller fails the run and publishes nothing.
   */
  private[er] def writeRunComplete(dir: Path, m: RunManifest): Path = {
    val marker = RunCompletion
      .build(
        runId = m.runId,
        stage = Stage,
        parentRunIds = m.parentRunIds,
        policyVersions = m.policyVersions,
        codeVersion = m.codeVersion,
        listing = listing(dir),
        markerPath = RunCompleteName
      )
      .fold(es => throw new IllegalStateException(s"run marker: ${es.mkString("; ")}"), identity)
    val path = dir.resolve(RunCompleteName)
    val tmp = Files.createTempFile(dir, TmpRunCompletePrefix, ".json")
    try {
      writeText(tmp, RunCompletion.render(marker))
      // createTempFile makes the file 600; the marker is 644 like the other files.
      Files.setPosixFilePermissions(tmp, DiagnosticPermissions)
      Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE)
    } finally Files.deleteIfExists(tmp): Unit
    path
  }

  private def deleteTree(p: Path): Unit =
    if (Files.exists(p))
      Using.resource(Files.walk(p))(_.iterator().asScala.toVector).reverse.foreach(Files.delete)

  /** The output directory of a run. */
  def runDir(a: Args): Path = a.outputRoot.resolve(DerivedDir).resolve(s"run=${a.runLabel}")

  /**
   * Executes one run: load, resolve, validate, write to a temporary directory, rename. Returns the
   * run directory.
   */
  def run(a: Args): Either[Failure, (Path, Resolution)] = run(a, Clock.systemUTC())

  /** [[run]] with an injected clock for the manifest `startedAt` (review R-ER-B2 MINOR-1). */
  def run(a: Args, clock: Clock): Either[Failure, (Path, Resolution)] = run(a, clock, _ => ())

  /**
   * [[run]] with an injected clock and a test hook. `beforeMove` runs on the complete temporary
   * directory, after its mode is set, just before the rename; it exists so tests can force a
   * partial-write failure (MINOR-5) and observe the mode (MINOR-N1). It is `private[er]` (review
   * R-ER-B2-2 NIT-N2). Every I/O exception of load, walk, directory creation or write is a run
   * failure (exit 1), never an escaping exception (MINOR-2).
   */
  private[er] def run(
      a: Args,
      clock: Clock,
      beforeMove: Path => Unit
  ): Either[Failure, (Path, Resolution)] =
    run(a, clock, beforeMove, tmp => Files.setPosixFilePermissions(tmp, RunDirPermissions): Unit)

  /**
   * [[run]] with a further test hook: `setMode` sets the mode of the temporary directory (O10 P6),
   * so a test can simulate a failure to set it (review R-ER-C1 NIT-4). `private[er]`.
   */
  private[er] def run(
      a: Args,
      clock: Clock,
      beforeMove: Path => Unit,
      setMode: Path => Unit
  ): Either[Failure, (Path, Resolution)] =
    run(a, clock, beforeMove, setMode, (dir, m) => writeRunComplete(dir, m): Unit)

  /**
   * [[run]] with a further test hook (work order E1): `markerWriter` writes the run completion
   * marker into the temporary directory, so a test can force a marker failure. `private[er]`.
   */
  private[er] def run(
      a: Args,
      clock: Clock,
      beforeMove: Path => Unit,
      setMode: Path => Unit,
      markerWriter: (Path, RunManifest) => Unit
  ): Either[Failure, (Path, Resolution)] = {
    def fail(m: String) = Left(Failure(1, m))
    val startedAt = Instant.now(clock).toString
    val target = runDir(a)
    def body: Either[Failure, (Path, Resolution)] =
      if (liveFlagRefusal(a).nonEmpty) fail(liveFlagRefusal(a).get)
      else if (Files.exists(target)) fail(s"output exists (runs are write-once): $target")
      else
        for {
          inputs <- runInputs(a.curatedRoot, a.runLabelOfHadoop).left.map(Failure(1, _))
          index <- CuratedIndex.load(a.curatedRoot, a.hadoopRun).left.map(Failure(1, _))
          _ <-
            if (index.errors.nonEmpty)
              fail(s"${index.errors.size} invalid input lines; first: ${index.errors.head}")
            else Right(())
          m0 <- manifest(a, inputs, startedAt).left.map(Failure(1, _))
          res0 <- resolve(index, a.policy, DecisionContext(a.runId, a.decidedAt)).left
            .map(Failure(1, _))
          // ER-D2b (ER.md section 14.7): the adjudication stage, after decideAll and before the
          // cluster stage, only when settings are given. Every adjudicated decision is written
          // only with a WritePermit (H16 Q3); a failure fails the run before anything is written.
          _ <- directoryOverlap(a).map(Failure(1, _)).toLeft(())
          res <- a.adjudication match {
            case None => Right(res0)
            case Some((p, s)) =>
              adjudicateStage(
                res0,
                p,
                s,
                DecisionContext(a.runId, a.decidedAt),
                a.adjudicateOnly
              ).left
                .map(e => Failure(1, s"adjudication stage: $e"))
          }
          m <- res.adjudication match {
            case None => Right(m0)
            case st => manifest(a, inputs, startedAt, st).left.map(Failure(1, _))
          }
          invalid = res.decisions
            .flatMap(d => Validation.validate(d).left.toOption.map(d.decisionId -> _))
          _ <-
            if (invalid.nonEmpty) fail(s"invalid decision ${invalid.head._1}: ${invalid.head._2}")
            else Right(())
          resolved <- resolveClusters(res, DecisionContext(a.runId, a.decidedAt)) match {
            case Right(r) => Right(r)
            case Left(Left(m)) => fail(s"cluster stage: $m")
            case Left(Right(c)) =>
              // An unmergeable collision (H21, DP-5 option b): the run fails closed; the diagnostic is written
              // beside the absent run directory so the collision can be inspected. No run output
              // is written.
              // NIT-E (review R-ER-C2-2): a failure to write the diagnostic keeps the collision
              // message.
              Try(writeDiagnostic(a, target, c)) match {
                case scala.util.Success(diag) => fail(s"${c.message}; diagnostic: $diag")
                case scala.util.Failure(e) =>
                  fail(s"${c.message}; diagnostic not written: $e")
              }
          }
          full = res.copy(resolved = Some(resolved))
          // MINOR-A (review R-ER-C2-2, O14): a diagnostic left by an earlier failed attempt of
          // this run label is stale once the run succeeds. `write` removes it before the run
          // directory is published, so a failure to remove it publishes nothing.
          // NIT-1 (R-ER-D2b): the final check before the writer: every `path:llm-adjudicated`
          // decision in match-decisions is exactly a permitted decision (H16 Q3).
          _ <- permitCheck(res.decisions, res.adjudication).left.map(Failure(1, _))
          dir <- write(a, target, full, m, beforeMove, setMode, markerWriter)
        } yield (dir, full)
    try body
    catch { case NonFatal(e) => fail(s"I/O or input failure: $e") }
  }

  /** File-name prefix of a temporary collision diagnostic (followed by the run label and `-`). */
  val TmpCollisionsPrefix: String = "_tmp-collisions-run="

  /**
   * NIT-E (review R-ER-C2-2): removes every temporary diagnostic of this run label
   * (`_tmp-collisions-run=<label>-*.json`) beside the run directory, such as one left by a crash
   * between `createTempFile` and the move. Called before a diagnostic is written and before a run
   * directory is published.
   */
  private def removeTmpDiagnostics(a: Args, target: Path): Unit = {
    val parent = target.getParent
    val tmpPrefix = s"$TmpCollisionsPrefix${a.runLabel}-"
    if (Files.isDirectory(parent))
      Using
        .resource(Files.list(parent))(
          _.iterator().asScala
            .filter { p =>
              val n = p.getFileName.toString
              n.startsWith(tmpPrefix) && n.endsWith(".json") && Files.isRegularFile(p)
            }
            .toVector
        )
        .foreach(Files.deleteIfExists)
  }

  /** The collision diagnostic path of a run: beside the (absent) run directory. */
  def diagnosticPath(a: Args, target: Path): Path =
    target.getParent.resolve(s"$CollisionsFilePrefix${a.runLabel}.json")

  /**
   * Writes the collision diagnostic (review R-ER-C2 MINOR-2): the diagnostic plus `runId`,
   * `hadoopRunId`, `policyDigest`, `policyVersion` and `codeVersion`, canonical JSON plus `\n`,
   * written to a temporary file in the same directory and renamed over the path in one move. A
   * rerun of the same failing run writes the same bytes; a later success of the same run label
   * removes it.
   */
  private def writeDiagnostic(a: Args, target: Path, c: Collision): Path = {
    val path = diagnosticPath(a, target)
    val body = c.diagnostic match {
      case o: ujson.Obj => ujson.Obj.from(o.value)
      case other => ujson.Obj("diagnostic" -> other)
    }
    body("runId") = a.runId
    body("hadoopRunId") = a.hadoopRunId
    body("policyVersion") = a.policy.version
    body("policyDigest") = ScoringPolicy.digest(a.policy)
    body("codeVersion") = CodeVersion
    Files.createDirectories(path.getParent)
    removeTmpDiagnostics(a, target)
    val tmp = Files.createTempFile(path.getParent, s"$TmpCollisionsPrefix${a.runLabel}-", ".json")
    try {
      writeText(tmp, Json.canonical(body) + "\n")
      // createTempFile makes the file 600; the published diagnostic is 644, as before.
      Files.setPosixFilePermissions(tmp, DiagnosticPermissions)
      Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally Files.deleteIfExists(tmp): Unit
    path
  }

  extension (a: Args) {
    private def runLabelOfHadoop: String =
      if (RunIds.isRunSnapshotLabel(a.hadoopRun)) a.hadoopRun
      else RunIds.snapshotLabel(a.hadoopRun).getOrElse(a.hadoopRun)
  }

  private def write(
      a: Args,
      target: Path,
      res: Resolution,
      m: RunManifest,
      beforeMove: Path => Unit,
      setMode: Path => Unit,
      markerWriter: (Path, RunManifest) => Unit
  ): Either[Failure, Path] = {
    val parent = target.getParent
    Try {
      Files.createDirectories(parent)
      Files.createTempDirectory(parent, s"_tmp-run=${a.runLabel}-")
    }.toEither.left.map(e => Failure(1, s"cannot create the output directory: $e")).flatMap { tmp =>
      Try {
        writeDecisions(tmp.resolve(DecisionsDir), res.decisions)
        res.resolved.foreach { r =>
          writeDecisions(tmp.resolve(ResolvedDecisionsDir), r.clusters.decisions)
          writeLines(tmp.resolve(ResearchersDir), DecisionsFile, r.researchers)
          writeLines(tmp.resolve(ResolvedWorksDir), ResolvedWorksFile, r.works)
          writeLines(tmp.resolve(AuthorshipsDir), DecisionsFile, r.authorships)
          writeText(
            tmp.resolve(ClusterReportFile),
            Json.canonical(
              ClusterReport.json(
                r.clusters,
                res.decisions,
                r.researchers.size,
                r.works.size,
                r.authorships.size,
                r.unplaced
              )
            )
          )
        }
        writeText(
          tmp.resolve(ConflictsFile),
          Json.canonical(conflictsJson(res.conflicts, Some(a.runId), Some(a.hadoopRunId)))
        )
        writeText(tmp.resolve(CoverageFile), Json.canonical(coverageJson(res)))
        writeText(
          tmp.resolve(SummaryFile),
          Json.canonical(summaryJson(res, Some(a.curatedRoot)))
        )
        writeText(tmp.resolve(ManifestFile), Json.canonicalLine(m) + "\n")
        // E1 item 1 (D4-4): the run completion marker, last, after every file and `_SUCCESS`,
        // inside this Try, so a failure to build or write it deletes the temporary directory and
        // publishes nothing (exit 1).
        markerWriter(tmp, m)
        // MINOR-4 (O10 P6) as repaired by review R-ER-B2-2 MINOR-N1: createTempDirectory makes
        // the directory 700; it is set to 755 here, before the rename and inside this Try, so a
        // failure to set the mode deletes the temporary directory and publishes nothing, and the
        // published directory is never 700.
        setMode(tmp)
        beforeMove(tmp)
        // MINOR-A (review R-ER-C2-2, O14): the stale diagnostic is removed before the rename,
        // inside this Try, never after; a failure here deletes the temporary directory.
        Files.deleteIfExists(diagnosticPath(a, target))
        removeTmpDiagnostics(a, target)
        Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE)
        target
      }.toEither.left
        .map { e =>
          Try(deleteTree(tmp))
          Failure(1, s"write failed: $e")
        }
    }
  }

  /** Mode of the collision diagnostic after the rename (review R-ER-C2 MINOR-2). */
  val DiagnosticPermissions: java.util.Set[java.nio.file.attribute.PosixFilePermission] =
    PosixFilePermissions.fromString("rw-r--r--")

  /** Mode of the run directory after the rename (O10 P6). */
  val RunDirPermissions: java.util.Set[java.nio.file.attribute.PosixFilePermission] =
    PosixFilePermissions.fromString("rwxr-xr-x")

  /** Runs with `args`; returns the exit status and writes messages to `out` and `err`. */
  def execute(args: Seq[String], out: PrintStream, err: PrintStream): Int =
    execute(args, out, err, Clock.systemUTC())

  /** [[execute]] with an injected clock for the manifest `startedAt` (MINOR-1). */
  def execute(args: Seq[String], out: PrintStream, err: PrintStream, clock: Clock): Int =
    parseArgs(args) match {
      case Left(m) =>
        err.println(s"error: $m")
        err.println(Usage)
        2
      case Right(a) =>
        run(a, clock) match {
          case Left(f) =>
            err.println(s"error: ${f.message}")
            f.exitCode
          case Right((dir, res)) =>
            out.println(s"run=${a.runId} decisions=${res.decisions.size} output=$dir")
            0
        }
    }

  def main(args: Array[String]): Unit = {
    val code = execute(args.toVector, System.out, System.err)
    if (code != 0) sys.exit(code)
  }
}
