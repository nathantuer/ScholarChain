package scholarchain.er.eval

import java.io.{BufferedReader, InputStreamReader}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.util.zip.GZIPInputStream

import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.{MatchDecision, RunManifest}
import scholarchain.er.ResolveRun
import scholarchain.er.adjudication.{Adjudication, AdjudicationSettings, AdjudicationVocabulary}
import scholarchain.er.decision.DecisionContext
import scholarchain.er.exact.{ConflictGroups, ConflictReport}
import scholarchain.er.input.CuratedIndex
import scholarchain.er.resolve.ClusterReport
import scholarchain.er.review.QueueRun
import scholarchain.er.tools.QueueLlmBandList

/**
 * ER-G1 item 3, revised by ER-G2 and extended by ER-G3, approved (H24 HQ-B): the fail-closed rule
 * `er-eval-compat-v2` under which EvaluateRun evaluates a targeted, adjudicated resolution run
 * against a queue sealed on its base run (ER.md section 14.8). Without `--base-run` nothing
 * changes: the run must be the sealed run (same run ID, same part sha256s). With it, every
 * condition below must hold, or the run is refused (exit 1):
 *
 *   1. the base run is the sealed run: its run ID is the queue's `resolutionRunId` and its part
 *      sha256s equal the sealed `resolvedDecisionsSha256`;
 *   2. (ER-G2, HQ1) the adjudicated run has its **own** run ID, and its manifest parameter
 *      `adjudication.base-run` is exactly [[ResolveRun.baseRunRecord]] of the base run (its run ID
 *      and its part sha256s); it has the same parent runs (the Hadoop run), the same dataset
 *      inputs, and the same policy versions and parameters once the `adjudication*` entries and the
 *      run-ID-derived or run-local parameters [[SetAsideParameters]] are set aside;
 *   3. its manifest records `adjudication.mode` `live` or `replay` (a `fake` or `disabled` run is
 *      never a result), and an `--adjudicate-only` list whose sha256 equals the file given here;
 *   4. (ER-G2, HQ4) the list equals exactly the `QueueLlmBandList` selection recomputed from the
 *      sealed items (their `candidateId` and `primary`, read from the sha256-checked sealed
 *      `strata.jsonl`) and the base run's decisions; a hand-modified list is refused even when its
 *      sha256 is the one the manifest records;
 *   5. decisions pair one to one by `(sourceId, targetId, policyVersion)`, the inputs of the `md1:`
 *      formula other than the run ID. Each base decision is first moved to the adjudicated run
 *      ([[relabel]]: only the run-ID-derived fields [[SetAsideDecisionFields]] change). Every
 *      untargeted decision must then be byte-identical (its JSON encoding) to the relabelled base
 *      decision. Every targeted decision that differs is either LLM-adjudicated (it carries
 *      `path:llm-adjudicated`), or (ER-G2, MINOR-1) a fallback: exactly what
 *      `Adjudication.keepUnresolved` makes of a sendable prior with one of [[FallbackCodes]] (the
 *      code appended to `reasonCodes`, nothing else changed). Fallbacks are recorded separately and
 *      reported as UNRESOLVED, not as LLM-adjudicated.
 *
 * ER-G3 (`er-eval-compat-v3`, H24 HQ-B): an LLM ACCEPT whose cluster rewrite changes another
 * decision is no longer refused outright. When the run has entity outputs (every real ResolveRun
 * output) or a change is not explained by condition 5, [[recompute]] rebuilds the expected run
 * deterministically (base decisions, targeted pairs replaced, the same cluster stage rerun) and the
 * adjudicated run must equal it exactly; anything else is still refused. Changed decisions are
 * reported in three classes: LLM-adjudicated, fallback (UNRESOLVED) and cluster-caused
 * (`cluster-rewritten`, never LLM-adjudicated). MINOR-A: a `fake-` model ID or `modelVersion` is
 * refused whatever the mode. NIT-3: an LLM decision may differ from its prior only in the fields
 * `Adjudication.toDecision` writes ([[isLlmChange]]).
 *
 * The result is recorded in `evaluation.json` under `inputs.compatibility`.
 */
object Compatibility {
  val Version: String = "er-eval-compat-v3"
  val ResultModes: Set[String] = Set("live", "replay")
  private val LlmPath = "path:llm-adjudicated"
  // The list's sha256 is bound to the run manifest; ResolveRun already enforced the strict form.
  private val Mc1Line = "mc1:[0-9a-z]+".r

  /** The manifest parameter that names the base run (ER-G2, HQ1). */
  val BaseRunParameter: String = "adjudication.base-run"

  /**
   * Manifest parameters set aside besides the `adjudication.*` entries: the run ID argument (a new
   * run ID per HQ1) and the output root (each run writes to its own root).
   */
  val SetAsideParameters: Set[String] = Set("arg.run-id", "arg.output-root")

  /**
   * The decision fields derived from the run ID (ER-G2, HQ1), the only ones [[relabel]] changes:
   * `decisionId` (`md1:` hashes the run ID), `runId`, `provenance.runId`, `provenance.snapshot`
   * (the run's snapshot label), and the `md1:` IDs cited in `provenance.sourceRecordIds` (work
   * links of the same run; the list is then sorted again, as built). Every stable entity ID
   * (`am1:`, `sw1:`, `mc1:`, researcher and work IDs) contains no run ID and is unchanged.
   */
  val SetAsideDecisionFields: Vector[String] = Vector(
    "decisionId",
    "runId",
    "provenance.runId",
    "provenance.snapshot",
    "provenance.sourceRecordIds (md1: entries)"
  )

  /** The fallback codes a targeted pair may gain (MINOR-1); `LLM_DISABLED` is never a result. */
  val FallbackCodes: Vector[String] = Vector(
    AdjudicationVocabulary.LlmInvalidOutput,
    AdjudicationVocabulary.LlmBudgetExhausted,
    AdjudicationVocabulary.LlmCacheMiss
  )

  private def manifest(dir: Path): Either[String, RunManifest] =
    Try(
      upickle.default.read[RunManifest](
        Files.readString(dir.resolve(ResolveRun.ManifestFile)).strip()
      )
    ).toEither.left.map(_ => s"cannot read the run manifest of $dir")

  private def strip(m: RunManifest): (Map[String, String], Map[String, String]) =
    (
      m.policyVersions.filterNot(_._1.startsWith("adjudication")),
      m.parameters.filterNot((k, _) => k.startsWith("adjudication.") || SetAsideParameters(k))
    )

  private def json(d: MatchDecision): String = upickle.default.write(d)

  /**
   * The `md1:` ID of `d` recomputed for `toRun`, when `d`'s own ID is the formula's for `fromRun`;
   * None for an ID that is not run-derived (it then must not change).
   */
  def movedId(d: MatchDecision, fromRun: String, toRun: String): Option[String] =
    StableIds
      .matchDecision(d.sourceId, d.targetId, d.policyVersion, fromRun)
      .toOption
      .filter(_ == d.decisionId)
      .flatMap(_ =>
        StableIds.matchDecision(d.sourceId, d.targetId, d.policyVersion, toRun).toOption
      )

  /**
   * Moves a base decision to the adjudicated run: only [[SetAsideDecisionFields]] change, and only
   * where they hold the base run's value (`ids` maps every run-derived base `md1:` to its new ID).
   */
  def relabel(
      d: MatchDecision,
      fromRun: String,
      toRun: String,
      ids: Map[String, String]
  ): MatchDecision = {
    val fromLabel = RunIds.snapshotLabel(fromRun).toOption
    val toLabel = RunIds.snapshotLabel(toRun).toOption
    val p = d.provenance
    val cited = p.sourceRecordIds.map(x => ids.getOrElse(x, x))
    d.copy(
      decisionId = ids.getOrElse(d.decisionId, d.decisionId),
      runId = if (d.runId == fromRun) toRun else d.runId,
      provenance = p.copy(
        runId = if (p.runId == fromRun) toRun else p.runId,
        snapshot = (fromLabel, toLabel) match {
          case (Some(f), Some(t)) if p.snapshot == f => t
          case _ => p.snapshot
        },
        sourceRecordIds =
          if (cited == p.sourceRecordIds) cited else IdEncoding.sortedDistinct(cited)
      )
    )
  }

  /** True when `a` is the `keepUnresolved` fallback of the sendable prior `b` (MINOR-1). */
  def isFallback(b: MatchDecision, a: MatchDecision): Option[String] =
    if (!Adjudication.isSendable(b)) None
    else
      FallbackCodes.find(c => json(a) == json(b.copy(reasonCodes = (b.reasonCodes :+ c).distinct)))

  /** The selection `QueueLlmBandList` makes from the sealed items and a run's decisions (HQ4). */
  def recomputedList(q: SealedQueue, ds: Vector[MatchDecision]): Either[String, Vector[String]] =
    QueueLlmBandList
      .select(
        q.items
          .map(i => ujson.write(ujson.Obj("candidateId" -> i.candidateId, "primary" -> i.primary)))
          .mkString("\n"),
        ds
      )
      .map(_.ids)

  /** Checks the rule; the adjudicated run's resolution and the record for `evaluation.json`. */
  def check(
      q: SealedQueue,
      baseDir: Path,
      adjDir: Path,
      list: Path
  ): Either[String, (QueueRun.Resolution, ujson.Obj)] =
    for {
      base <- QueueRun.readResolution(baseDir, q.hadoopRun)
      _ <- Either.cond(
        base.runId == q.resolutionRunId && base.partSha256.toMap == q.partSha256,
        (),
        s"$Version: the base run is not the sealed run (run ID or part sha256s differ)"
      )
      adj <- QueueRun.readResolution(adjDir, q.hadoopRun)
      bm <- manifest(baseDir)
      am <- manifest(adjDir)
      _ <- Either.cond(
        am.runId != bm.runId && adj.runId == am.runId,
        (),
        s"$Version: the adjudicated run must have its own run ID, not the base run's (HQ1)"
      )
      _ <- Either.cond(
        am.parameters
          .get(BaseRunParameter)
          .contains(ResolveRun.baseRunRecord(base.runId, base.partSha256)),
        (),
        s"$Version: the adjudicated run's $BaseRunParameter record is missing or does not name " +
          "the sealed base run and its part sha256s (HQ1)"
      )
      _ <- Either.cond(
        am.parentRunIds == bm.parentRunIds && am.inputs == bm.inputs && strip(am) == strip(bm),
        (),
        s"$Version: the adjudicated run differs from the base run in its Hadoop run, inputs, " +
          "policy or parameters"
      )
      mode = am.parameters.getOrElse("adjudication.mode", "")
      _ <- Either.cond(
        ResultModes.contains(mode),
        (),
        s"$Version: adjudication.mode '$mode' is never evaluated (live or replay only)"
      )
      // MINOR-A (R-ER-G1-2): the fake adjudicator is never a result, whatever the mode says.
      _ <- Either.cond(
        !isFakeModel(am.parameters.getOrElse("adjudication.model-id", "")) &&
          !adj.decisions.exists(_.modelVersion.exists(isFakeModel)),
        (),
        s"$Version: the run records the fake adjudicator (a fake- model ID or modelVersion); " +
          "it is never evaluated (MINOR-A)"
      )
      bytes <- Try(Files.readAllBytes(list)).toEither.left
        .map(_ => s"$Version: cannot read the adjudicate-only list")
      sha = Labels.sha256Hex(bytes)
      _ <- Either.cond(
        am.parameters.get("adjudication.input.adjudicate-only-sha256").contains(sha),
        (),
        s"$Version: the adjudicate-only list is not the one the run manifest records"
      )
      ids = new String(bytes, StandardCharsets.UTF_8).split("\n").toVector.filter(_.nonEmpty)
      _ <- Either.cond(
        ids.nonEmpty && ids.forall(Mc1Line.matches),
        (),
        s"$Version: the adjudicate-only list is malformed"
      )
      expected <- recomputedList(q, base.decisions).left.map(e => s"$Version: $e")
      _ <- Either.cond(
        ids == expected,
        (),
        s"$Version: the adjudicate-only list is not the QueueLlmBandList selection recomputed " +
          s"from the sealed queue and the base run (${ids.size} listed, ${expected.size} " +
          "selected; HQ4)"
      )
      listed = ids.toSet
      key = (d: MatchDecision) => (d.sourceId, d.targetId, d.policyVersion)
      bByKey = base.decisions.map(d => key(d) -> d).toMap
      aByKey = adj.decisions.map(d => key(d) -> d).toMap
      _ <- Either.cond(
        bByKey.size == base.decisions.size && aByKey.size == adj.decisions.size &&
          bByKey.keySet == aByKey.keySet,
        (),
        s"$Version: the two runs do not hold the same decisions (source, target, policy)"
      )
      moved = base.decisions.flatMap(d => movedId(d, base.runId, adj.runId).map(d.decisionId -> _))
      idMap = moved.toMap
      relabelled = base.decisions.map(d => key(d) -> relabel(d, base.runId, adj.runId, idMap)).toMap
      _ <- Either.cond(
        aByKey.forall((k, a) => a.decisionId == relabelled(k).decisionId),
        (),
        s"$Version: the two runs do not hold the same md1 decision IDs once the run ID is " +
          "set aside"
      )
      // A decision is targeted when it cites a listed mc1: ID, or, citing none, when its pair is
      // the source record pair of a sealed queue item whose candidate is listed (the queue join,
      // ER.md section 15.1).
      listedPairs = q.items
        .filter(i => listed.contains(i.candidateId))
        .map(_.sourceRecordIds.toSet)
        .toSet
      targeted = (d: MatchDecision) => {
        val mc1 = d.provenance.sourceRecordIds.filter(_.startsWith("mc1:"))
        if (mc1.nonEmpty) mc1.exists(listed.contains)
        else listedPairs.contains(Set(d.sourceId, d.targetId))
      }
      keys = bByKey.keys.toVector.sortBy(k => relabelled(k).decisionId)
      changed = keys.filter(k => json(relabelled(k)) != json(aByKey(k)))
      fallbacks = changed.flatMap(k =>
        Option
          .when(targeted(bByKey(k)))(isFallback(relabelled(k), aByKey(k)))
          .flatten
          .map(c => (aByKey(k).decisionId, c))
      )
      fallbackIds = fallbacks.map(_._1).toSet
      llm = changed.filter(k =>
        targeted(bByKey(k)) && isLlmChange(relabelled(k), aByKey(k)) &&
          !fallbackIds.contains(aByKey(k).decisionId)
      )
      bad = changed.filterNot(k => llm.contains(k) || fallbackIds.contains(aByKey(k).decisionId))
      // ER-G3 (HQ-B): a real run, or any change the v2 classes do not explain, goes through the
      // deterministic recomputation; a synthetic run that declares no cluster-stage output and has
      // no such change keeps the v2 result. ER-G4 (MINOR-1): "a real run" is decided by the
      // outputs the adjudicated run's manifest declares, never by which files are present, so a
      // declared output that is missing is a refusal. ER-I1 (MINOR-N1): a cluster-stage output
      // file present in the adjudicated run directory also forces the recomputation, declared or
      // not.
      rc <-
        if (bad.isEmpty && !declaresClusterOutputs(am) && !hasClusterOutputFiles(adjDir))
          Right(None)
        else
          recompute(q, baseDir, adjDir, base, adj, bm, am, idMap, targeted).left
            .map(why =>
              s"$Version: ${bad.size} decisions differ from the base run other than by an LLM " +
                "adjudication or a fallback of a listed pair (outside the adjudicate-only list, " +
                "or another change), and the deterministic cluster recomputation does not " +
                s"explain the run: $why; first " +
                bad.headOption.map(k => relabelled(k).decisionId).getOrElse("")
            )
            .map(Some(_))
      classes = rc match {
        case None =>
          Classes(llm.map(k => aByKey(k).decisionId), fallbacks, Vector.empty)
        case Some(r) => r.classify(changed, aByKey)
      }
    } yield (
      adj,
      ujson.Obj(
        "rule" -> s"$Version, approved (H24 HQ-B)",
        "baseRun" -> ujson.Obj(
          "resolutionRunId" -> base.runId,
          "resolvedDecisionsSha256" -> ujson.Obj.from(
            base.partSha256.map((k, v) => k -> ujson.Str(v))
          )
        ),
        "adjudicatedRunId" -> adj.runId,
        "setAsideDecisionFields" -> ujson.Arr.from(SetAsideDecisionFields.map(ujson.Str(_))),
        "setAsideParameters" -> ujson.Arr.from(
          SetAsideParameters.toVector.sorted.map(ujson.Str(_))
        ),
        "md1Relabelled" -> moved.size,
        "adjudicationMode" -> mode,
        "adjudicationModelId" -> am.parameters.getOrElse("adjudication.model-id", ""),
        "adjudicateOnlySha256" -> sha,
        "listed" -> ids.size,
        "listEqualsRecomputedSelection" -> true,
        "changedDecisions" -> changed.size,
        "llmAdjudicated" -> classes.llm.size,
        "fallback" -> ujson.Obj(
          "count" -> classes.fallbacks.size,
          "reportedAs" -> "UNRESOLVED",
          "decisions" -> ujson.Arr.from(
            classes.fallbacks.sorted.map((id, c) => ujson.Obj("decisionId" -> id, "code" -> c))
          )
        ),
        "clusterCaused" -> ujson.Obj(
          "count" -> classes.cluster.size,
          "reportedAs" -> Evaluation.ClusterRewrittenPath,
          "note" -> ("decisions whose final (resolved) form differs from the base run only " +
            "through the deterministic cluster stage rerun on the targeted decisions (HQ-B); " +
            "never reported as LLM-adjudicated"),
          "decisions" -> ujson.Arr.from(classes.cluster.sorted.map(ujson.Str(_)))
        ),
        "recomputation" -> rc.fold[ujson.Value](
          ujson.Obj(
            "performed" -> false,
            "note" -> ("not performed: the run has no entity outputs (synthetic) and every " +
              "change is a targeted LLM adjudication or fallback")
          )
        )(_.record),
        "unchangedDecisions" -> (bByKey.size - changed.size)
      )
    )

  // --- ER-G3 (HQ-B): the deterministic recomputation of cluster-caused changes -----------------

  /** The three reported classes of changed decisions (decision IDs of the adjudicated run). */
  final case class Classes(
      llm: Vector[String],
      fallbacks: Vector[(String, String)],
      cluster: Vector[String]
  )

  /** A changed targeted pre-cluster decision: an LLM adjudication, or a fallback with its code. */
  enum TargetedChange {
    case Llm
    case Fallback(code: String)
  }

  /**
   * The result of [[recompute]]: the targeted pre-cluster changes (by pair key), the adjudicated
   * run's pre-cluster decisions, and the record for `inputs.compatibility`.
   */
  final case class Recomputed(
      targetedChanges: Map[(String, String, String), TargetedChange],
      adjMatch: Map[(String, String, String), MatchDecision],
      record: ujson.Obj
  ) {

    /**
     * Classifies the changed final decisions: a targeted pair whose final decision is its
     * pre-cluster LLM or fallback decision unchanged by the cluster stage keeps that class; every
     * other changed decision (untargeted, or targeted and then rewritten by the cluster stage) is
     * cluster-caused.
     */
    def classify(
        changed: Vector[(String, String, String)],
        aByKey: Map[(String, String, String), MatchDecision]
    ): Classes = {
      val c = changed.map { k =>
        val a = aByKey(k)
        val same = adjMatch.get(k).exists(m => json(m) == json(a))
        (targetedChanges.get(k), same) match {
          case (Some(TargetedChange.Llm), true) => (Some(a.decisionId), None, None)
          case (Some(TargetedChange.Fallback(code)), true) =>
            (None, Some(a.decisionId -> code), None)
          case _ => (None, None, Some(a.decisionId))
        }
      }
      Classes(c.flatMap(_._1), c.flatMap(_._2), c.flatMap(_._3))
    }
  }

  /** True for the fake adjudicator's model ID or `modelVersion` (MINOR-A). */
  def isFakeModel(s: String): Boolean =
    s.strip().toLowerCase(java.util.Locale.ROOT).startsWith(AdjudicationSettings.FakeModelPrefix)

  /**
   * NIT-3: `a` is an LLM adjudication of the prior `b` when it carries `path:llm-adjudicated` and
   * differs from `b` only in the fields `Adjudication.toDecision` writes: `decision`, `rulesFired`,
   * `reasonCodes`, `confidence` and `modelVersion`.
   */
  def isLlmChange(b: MatchDecision, a: MatchDecision): Boolean =
    a.rulesFired.contains(LlmPath) &&
      json(
        a.copy(
          decision = b.decision,
          rulesFired = b.rulesFired,
          reasonCodes = b.reasonCodes,
          confidence = b.confidence,
          modelVersion = b.modelVersion
        )
      ) == json(b)

  private def gzLines(f: Path): Vector[String] =
    Using.resource(
      new BufferedReader(
        new InputStreamReader(new GZIPInputStream(Files.newInputStream(f)), StandardCharsets.UTF_8)
      )
    )(_.lines().iterator().asScala.toVector.filter(_.nonEmpty))

  private def outputFile(dir: Path, key: String): Path =
    dir.resolve(ResolveRun.Outputs.toMap.apply(key))

  private def lines(dir: Path, key: String): Either[String, Vector[String]] =
    Try(gzLines(outputFile(dir, key))).toEither.left
      .map(e => s"cannot read $key of $dir (${e.getClass.getSimpleName})")

  /**
   * ER-G4 (MINOR-1): the cluster-stage outputs. A run manifest that declares any of them is a real
   * ResolveRun output and always goes through [[recompute]], which then requires every one of them
   * to be declared at the path ResolveRun writes and to be readable.
   */
  val ClusterStageOutputs: Vector[String] = Vector(
    "output.match-decisions",
    "output.canonical-researchers",
    "output.resolved-works",
    "output.authorships",
    "output.cluster-report"
  )

  /** True when `m` declares any cluster-stage output (ER-G4, MINOR-1). */
  def declaresClusterOutputs(m: RunManifest): Boolean =
    ClusterStageOutputs.exists(m.parameters.contains)

  /**
   * ER-I1 (R-ER-G3-2 MINOR-N1): true when any cluster-stage output file exists at the path
   * ResolveRun writes in `dir`, declared or not. A present file also forces [[recompute]], so
   * stripping the declarations from the manifests cannot skip the base reproduction.
   */
  def hasClusterOutputFiles(dir: Path): Boolean =
    ClusterStageOutputs.exists(k => Files.exists(outputFile(dir, k)))

  /** The refusal prefix of the base-run reproduction (ER-G4, MAJOR-1). */
  val BaseNotReproducible: String = "base run not reproducible by current code"

  private def sortedJson(ds: Vector[MatchDecision]): Vector[String] = ds.map(json(_)).sorted

  private def readMatch(dir: Path): Either[String, Vector[MatchDecision]] =
    lines(dir, "output.match-decisions").flatMap(ls =>
      Try(ls.map(upickle.default.read[MatchDecision](_))).toEither.left
        .map(_ => s"cannot decode the match-decisions of $dir")
    )

  private def entityLines(dir: Path): Either[String, Map[String, Vector[String]]] =
    StableIdOutputs
      .map((_, k, _) => lines(dir, k).map(k -> _))
      .foldLeft[Either[String, Map[String, Vector[String]]]](Right(Map.empty))((acc, x) =>
        acc.flatMap(m => x.map(m + _))
      )

  /**
   * ER-G4: the run directory `dir` holds exactly what the cluster stage result `r` (computed from
   * the pre-cluster decisions `pairwise`) writes: canonical researchers, resolved works and
   * authorships (canonical JSON lines, in any order), and `cluster-report.json` (MINOR-1), built as
   * ResolveRun builds it. The comparison is exact: the recomputation runs under the run's own run
   * ID, so the run-ID-derived fields of the report (`md1:` IDs in `outsideUniverse` and
   * `differingDecisionCopies`) are already in the run's frame and nothing is set aside.
   */
  private def outputsMatch(
      dir: Path,
      r: ResolveRun.Resolved,
      pairwise: Vector[MatchDecision]
  ): Either[String, Unit] = {
    val expected = Map(
      "output.canonical-researchers" -> r.researchers.map(Json.canonicalLine(_)),
      "output.resolved-works" -> r.works.map(Json.canonicalLine(_)),
      "output.authorships" -> r.authorships.map(Json.canonicalLine(_))
    )
    val report = ClusterReport.json(
      r.clusters,
      pairwise,
      r.researchers.size,
      r.works.size,
      r.authorships.size,
      r.unplaced
    )
    for {
      got <- entityLines(dir)
      badOut = StableIdOutputs.map(_._2).filter(k => got(k).sorted != expected(k).sorted)
      _ <- Either.cond(badOut.isEmpty, (), s"${badOut.mkString(", ")} not the recomputed records")
      written <- Try(
        ujson.read(Files.readString(outputFile(dir, "output.cluster-report")))
      ).toEither.left
        .map(_ => s"cannot read output.cluster-report of $dir")
      _ <- Either.cond(
        written == ujson.read(Json.canonical(report)),
        (),
        "output.cluster-report is not the recomputed cluster report"
      )
    } yield ()
  }

  /**
   * ER-G4 (MAJOR-1): reruns the cluster stage of the current code on a run's own pre-cluster
   * `match-decisions` (`ms`), with the run's ID and its `arg.decided-at`, and requires the result
   * to equal the run's `resolved-decisions` (`resolvedDecisions`, the sealed ones for the base run)
   * and its entity outputs and cluster report exactly. Returns the recomputed result.
   */
  def reproduce(
      dir: Path,
      runId: String,
      decidedAt: String,
      index: CuratedIndex,
      conflicts: ConflictReport,
      ms: Vector[MatchDecision],
      resolvedDecisions: Vector[MatchDecision]
  ): Either[String, ResolveRun.Resolved] =
    for {
      r <- ResolveRun
        .resolveClusters(
          ResolveRun.Resolution(index, conflicts, ms),
          DecisionContext(runId, decidedAt)
        )
        .left
        .map(e => s"the cluster stage failed: ${e.fold(identity, _.message)}")
      _ <- Either.cond(
        sortedJson(r.clusters.decisions) == sortedJson(resolvedDecisions),
        (),
        "the resolved-decisions are not the ones the cluster stage produces from its " +
          "match-decisions"
      )
      _ <- outputsMatch(dir, r, ms)
    } yield r

  /**
   * ER-G4 (item 5): loads the curated index a run manifest records (`arg.curated-root`), and
   * requires that it still gives the recorded `inputs` and loads without errors.
   */
  def recordedIndex(m: RunManifest, hadoopRun: String): Either[String, CuratedIndex] = {
    val hadoopLabel =
      if (RunIds.isRunSnapshotLabel(hadoopRun)) hadoopRun
      else RunIds.snapshotLabel(hadoopRun).getOrElse(hadoopRun)
    for {
      rootText <- m.parameters.get("arg.curated-root").toRight("no arg.curated-root recorded")
      root <- Try(Paths.get(rootText)).toEither.left.map(_ => "invalid arg.curated-root")
      inputs <- ResolveRun.runInputs(root, hadoopLabel)
      _ <- Either.cond(
        inputs == m.inputs,
        (),
        "the recorded curated root no longer gives the recorded inputs"
      )
      index <- CuratedIndex.load(root, hadoopRun)
      _ <- Either.cond(index.errors.isEmpty, (), "the curated index has invalid lines")
    } yield index
  }

  /**
   * ER-G4 (item 5): reproduces one run from its own `match-decisions` (curated root, run ID and
   * `arg.decided-at` from its manifest); used by the real-data harness without a sealed queue.
   */
  def reproduceRun(dir: Path, hadoopRun: String): Either[String, ResolveRun.Resolved] =
    Try {
      for {
        run <- QueueRun.readResolution(dir, hadoopRun)
        m <- manifest(dir)
        decidedAt <- m.parameters.get("arg.decided-at").toRight("no arg.decided-at recorded")
        index <- recordedIndex(m, hadoopRun)
        ms <- readMatch(dir)
        r <- reproduce(
          dir,
          run.runId,
          decidedAt,
          index,
          ConflictGroups.detect(index.occurrences),
          ms,
          run.decisions
        )
      } yield r
    }.toEither.left.map(e => s"the reproduction failed (${e.getClass.getSimpleName})").flatten

  /** Stable entity ID fields, by output (researcher, resolved work, authorship). */
  val StableIdOutputs: Vector[(String, String, String)] = Vector(
    ("researcher", "output.canonical-researchers", "researcherId"),
    ("resolvedWork", "output.resolved-works", "resolvedWorkId"),
    ("authorship", "output.authorships", "authorshipId")
  )

  /**
   * ER-G3 (HQ-B, `er-eval-compat-v3`): recomputes the expected adjudicated run deterministically
   * and requires the adjudicated run to equal it exactly:
   *
   *   1. the curated root the run manifest records (`arg.curated-root`) must still give the
   *      recorded `inputs` (`ResolveRun.runInputs`), and load without errors; (ER-G4, MINOR-1)
   *      every [[ClusterStageOutputs]] entry is declared at the path ResolveRun writes; 1a. (ER-G4,
   *      MAJOR-1) the base run is reproducible by the current code ([[reproduce]]): the cluster
   *      stage rerun on the base `match-decisions`, with the base run ID and the base
   *      `arg.decided-at`, gives exactly the sealed base `resolved-decisions`, the base entity
   *      outputs and the base `cluster-report.json`; otherwise the run is refused with
   *      [[BaseNotReproducible]] (a hand-edited base `match-decisions`, or code drift in the
   *      cluster stage, is never credited as cluster-caused);
   *   2. the pre-cluster `match-decisions` of both runs pair one to one; each base decision is
   *      relabelled for the adjudicated run ([[relabel]]); every untargeted one must be
   *      byte-identical, and every targeted one that differs must be an LLM adjudication within the
   *      `toDecision` fields (NIT-3) or a fallback ([[isFallback]]); a `fake-` `modelVersion` is
   *      refused (MINOR-A);
   *   3. the expected input of the cluster stage is the relabelled base decisions with only the
   *      targeted pairs replaced by the adjudicated run's decisions;
   *   4. `ResolveRun.resolveClusters` (the same code and policy as the run) runs on it, with the
   *      adjudicated run's run ID and `arg.decided-at`;
   *   5. the adjudicated run's `resolved-decisions`, canonical researchers, resolved works,
   *      authorships and (ER-G4, MINOR-1) `cluster-report.json` must equal the recomputation
   *      exactly (canonical JSON lines, as written);
   *   6. every stable entity ID that differs from the base run is recorded with its reason.
   */
  def recompute(
      q: SealedQueue,
      baseDir: Path,
      adjDir: Path,
      base: QueueRun.Resolution,
      adj: QueueRun.Resolution,
      bman: RunManifest,
      am: RunManifest,
      ids: Map[String, String],
      targeted: MatchDecision => Boolean
  ): Either[String, Recomputed] =
    // Any exception (an unreadable curated root or output) is a refusal, never an escape.
    Try(recomputeUnsafe(q, baseDir, adjDir, base, adj, bman, am, ids, targeted)).toEither.left
      .map(e => s"the recomputation failed (${e.getClass.getSimpleName})")
      .flatten

  private def recomputeUnsafe(
      q: SealedQueue,
      baseDir: Path,
      adjDir: Path,
      base: QueueRun.Resolution,
      adj: QueueRun.Resolution,
      bman: RunManifest,
      am: RunManifest,
      ids: Map[String, String],
      targeted: MatchDecision => Boolean
  ): Either[String, Recomputed] = {
    type K = (String, String, String)
    val key = (d: MatchDecision) => (d.sourceId, d.targetId, d.policyVersion)
    for {
      rootText <- am.parameters.get("arg.curated-root").toRight("no arg.curated-root recorded")
      decidedAt <- am.parameters.get("arg.decided-at").toRight("no arg.decided-at recorded")
      baseDecidedAt <- bman.parameters
        .get("arg.decided-at")
        .toRight("no arg.decided-at recorded for the base run")
      _ <- ClusterStageOutputs
        .find(k => am.parameters.get(k) != ResolveRun.Outputs.toMap.get(k))
        .map(k => s"the run manifest does not declare $k as ResolveRun writes it (MINOR-1)")
        .toLeft(())
      index <- recordedIndex(am, q.hadoopRun)
      conflicts = ConflictGroups.detect(index.occurrences)
      bMatch <- readMatch(baseDir)
      // MAJOR-1: the base run must be what the current code produces from its match-decisions.
      baseResolved <- reproduce(
        baseDir,
        base.runId,
        baseDecidedAt,
        index,
        conflicts,
        bMatch,
        base.decisions
      ).left.map(e => s"$BaseNotReproducible: $e")
      aMatch <- readMatch(adjDir)
      bm = bMatch.map(d => key(d) -> d).toMap
      amap = aMatch.map(d => key(d) -> d).toMap
      _ <- Either.cond(
        bm.size == bMatch.size && amap.size == aMatch.size && bm.keySet == amap.keySet,
        (),
        "the match-decisions of the two runs do not hold the same decisions"
      )
      _ <- Either.cond(
        !(aMatch ++ adj.decisions).exists(_.modelVersion.exists(isFakeModel)),
        (),
        "a decision records a fake- modelVersion (MINOR-A)"
      )
      matchIds = bMatch
        .flatMap(d => movedId(d, base.runId, adj.runId).map(d.decisionId -> _))
        .toMap ++ ids
      rel = bm.map((k, d) => k -> relabel(d, base.runId, adj.runId, matchIds))
      classified = bm.keys.toVector.map { k =>
        val (b, a) = (rel(k), amap(k))
        if (json(b) == json(a)) Right(None)
        else if (!targeted(bm(k))) Left(s"untargeted match-decision ${a.decisionId} changed")
        else if (isLlmChange(b, a)) Right(Some(k -> TargetedChange.Llm))
        else
          isFallback(b, a)
            .map(c => Right(Some(k -> TargetedChange.Fallback(c))))
            .getOrElse(
              Left(s"targeted match-decision ${a.decisionId} changed beyond toDecision (NIT-3)")
            )
      }
      _ <- classified.collectFirst { case Left(e) => e }.toLeft(())
      changes = classified.collect { case Right(Some(x)) => x }.toMap[K, TargetedChange]
      // The expected cluster-stage input, in the adjudicated run's order.
      merged = aMatch.map(a => if (changes.contains(key(a))) a else rel(key(a)))
      resolved <- ResolveRun
        .resolveClusters(
          ResolveRun.Resolution(index, conflicts, merged),
          DecisionContext(adj.runId, decidedAt)
        )
        .left
        .map(e => s"the recomputed cluster stage failed: ${e.fold(identity, _.message)}")
      _ <- Either.cond(
        sortedJson(resolved.clusters.decisions) == sortedJson(adj.decisions),
        (),
        "the resolved-decisions are not the recomputed ones"
      )
      // The entity outputs and (MINOR-1) the cluster report, built as ResolveRun builds them from
      // the run's own pre-cluster decisions.
      _ <- outputsMatch(adjDir, resolved, aMatch)
      adjEntity <- entityLines(adjDir)
      baseEntity <- entityLines(baseDir)
      idsOf = (ls: Vector[String], f: String) =>
        Try(ls.map(l => ujson.read(l)(f).str).toSet).toEither.left
          .map(_ => s"a record without $f")
      diffs <- StableIdOutputs
        .map { (kind, k, f) =>
          for {
            b <- idsOf(baseEntity(k), f)
            a <- idsOf(adjEntity(k), f)
          } yield (kind, b, a)
        }
        .foldLeft[Either[String, Vector[(String, Set[String], Set[String])]]](Right(Vector.empty))(
          (acc, x) => acc.flatMap(v => x.map(v :+ _))
        )
    } yield {
      val idJson = ujson.Arr.from(diffs.flatMap { (kind, b, a) =>
        (b -- a).toVector.sorted.map(id =>
          ujson.Obj(
            "kind" -> kind,
            "id" -> id,
            "change" -> "absent from the adjudicated run",
            "reason" -> ("the recomputed cluster stage over the targeted decisions changed the " +
              "membership this ID is derived from")
          )
        ) ++ (a -- b).toVector.sorted.map(id =>
          ujson.Obj(
            "kind" -> kind,
            "id" -> id,
            "change" -> "new in the adjudicated run",
            "reason" -> ("the recomputed cluster stage over the targeted decisions changed the " +
              "membership this ID is derived from")
          )
        )
      })
      val total = diffs.map((_, b, a) => (b -- a).size + (a -- b).size).sum
      Recomputed(
        changes,
        amap,
        ujson.Obj(
          "performed" -> true,
          "curatedRoot" -> rootText,
          "decidedAt" -> decidedAt,
          "targetedPreClusterChanges" -> changes.size,
          "baseRunReproduced" -> ujson.Obj(
            "performed" -> true,
            "baseDecidedAt" -> baseDecidedAt,
            "resolvedDecisions" -> baseResolved.clusters.decisions.size,
            "note" -> ("the current cluster stage rerun on the base match-decisions gives the " +
              "sealed base resolved-decisions, entity outputs and cluster report exactly " +
              "(MAJOR-1)")
          ),
          "resolvedDecisionsEqualRecomputation" -> true,
          "entityOutputsEqualRecomputation" -> true,
          "clusterReportEqualRecomputation" -> true,
          "stableIdsDiffering" -> ujson.Obj(
            "count" -> total,
            "ids" -> idJson,
            "statement" -> (s"every other stable ID (researcher, resolved work, authorship; " +
              s"${diffs.map((_, b, a) => (b intersect a).size).sum} IDs) is identical to the " +
              "base run")
          )
        )
      )
    }
  }
}
