package scholarchain.er.decision

import scholarchain.core.ids.IdEncoding
import scholarchain.core.model.{MatchCandidate, MatchCandidateKind, MatchDecision, MatchOutcome}
import scholarchain.er.decision.ExactDecisions.DecisionSpec
import scholarchain.er.exact.{
  ConflictReport,
  ExactIdRules,
  ExactNamespace,
  ExactOutcome,
  ExactPolicy
}
import scholarchain.er.features.{FeatureVector, Features, Views}
import scholarchain.er.input.CuratedIndex
import scholarchain.er.scoring.{KindPolicy, PipelineRules, ScoringPolicy}

/**
 * The ER-B decision pipeline (ER.md section 10). One public entry point, [[Pipeline.decideAll]].
 *
 * Order (decision O1, ER.md section 10.1): every `WORK_WORK` candidate first, then every mention
 * candidate, each group in `candidateId` order, so that mention rules can use accepted work links.
 * Per pair: `exact-id` first (ACCEPTED or CONFLICT stops there; a CONFLICT is never re-decided by a
 * later path), then `deterministic-bibliographic`, then `probabilistic`. Every decision is built by
 * the shared [[ExactDecisions.buildRecord]] and so validated by the core validator.
 */
object Pipeline {

  /** Version of the deterministic-bibliographic rule set; part of every rule ID below. */
  val DeterministicVersion: String = "er-deterministic-v1"

  val PathDeterministic: String = ExactDecisions.PathDeterministic
  val PathProbabilistic: String = "path:probabilistic"

  /** Documented rule IDs of the deterministic-bibliographic path (ER.md section 10.2). */
  object Rules {

    /**
     * DB-W1: titles equal, years equal, author sequences equal, no authoritative DIFFERENT, and the
     * O9 Q3 guard (specific title, at least two authors on both works; [[PipelineRules]]).
     */
    val WorkAccept: String = s"$DeterministicVersion:DB-W1-work-bibliographic-equal"

    /** DB-M1: mentions on works linked by a verified work ACCEPTED, same position, same name. */
    val MentionAccept: String = s"$DeterministicVersion:DB-M1-mention-on-linked-work"

    /** DB-M2: two distinct author positions of one source work are two different people. */
    val SameWorkReject: String = s"$DeterministicVersion:DB-M2-same-work-distinct-positions"

    /** DB-A1 (decision O8): researcher ORCID DIFFERENT. */
    val OrcidDifferentReject: String = s"$DeterministicVersion:DB-A1-orcid-different"
  }

  /** Reason codes added by the pipeline (ER.md section 10.3). */
  object Reasons {
    val WorkBibliographicEqual: String = "DETERMINISTIC_WORK_BIBLIOGRAPHIC_EQUAL"
    val MentionLinkedWork: String = "DETERMINISTIC_MENTION_LINKED_WORK"
    val SameWorkCoauthors: String = "DETERMINISTIC_SAME_WORK_COAUTHORS"
    val AuthoritativeDifferent: String = "AUTHORITATIVE_DIFFERENT"
    val SplitCaveat: String = "AUTHORITATIVE_DIFFERENT_SPLIT_CAVEAT"
    val DoiVersionCaveat: String = "AUTHORITATIVE_DIFFERENT_DOI_VERSION_CAVEAT"
    val InsufficientEvidence: String = "INSUFFICIENT_EVIDENCE"
    val PersonRecordDeferred: String = "MENTION_PERSON_RECORD_DEFERRED"

    /** O9 Q4: researcher pair without coauthor, affiliation or exact-ID SAME evidence. */
    val NameOnlyEvidence: String = "NAME_ONLY_EVIDENCE"

    /** MINOR-2: the score crossed accept, but a cap made the outcome UNRESOLVED. */
    val ScoreAcceptCapped: String = "SCORE_ACCEPT_CAPPED"

    /** MINOR-2 (O9 Q8): the score is in the LLM band, but an authoritative-DIFFERENT cap holds. */
    val LlmBandCapped: String = "SCORE_LLM_BAND_CAPPED"

    /** O9 Q3: DB-W1 held except the title guard (short or generic title). */
    val WorkGuardTitle: String = "DETERMINISTIC_WORK_GUARD_TITLE"

    /** O9 Q3: DB-W1 held except the author-count guard (a work with fewer than two authors). */
    val WorkGuardAuthors: String = "DETERMINISTIC_WORK_GUARD_AUTHOR_COUNT"

    /**
     * O9 Q3 extended (ER-B1R3a item 1): a work pair with a short or generic title, or a work with
     * fewer than two authors, is capped at UNRESOLVED on the probabilistic path.
     */
    val GenericWorkEvidence: String = "GENERIC_OR_SHORT_WORK_EVIDENCE"
  }

  /** The probabilistic rule entry of a kind: `<policy version>:<kind>-score`. */
  def scoreRule(policy: ScoringPolicy, kind: String): String = s"${policy.version}:$kind-score"

  /** The rule entry written when an authoritative DIFFERENT capped an ACCEPTED score. */
  def capRule(policy: ScoringPolicy): String = s"${policy.version}:authoritative-different-cap"

  /**
   * The rule entry written when the O9 Q4 name-only cap turned an ACCEPTED score into UNRESOLVED.
   */
  def nameOnlyCapRule(policy: ScoringPolicy): String = s"${policy.version}:name-only-cap"

  /** The rule entry written when the generic-work cap turned an ACCEPTED score into UNRESOLVED. */
  def genericWorkCapRule(policy: ScoringPolicy): String = s"${policy.version}:generic-work-cap"

  /**
   * A cap that turns an ACCEPTED score into UNRESOLVED but leaves an in-band score LLM_ELIGIBLE (O9
   * Q4 name-only; O9 Q3 extended generic work): its reason code and rule entry.
   */
  private final case class SoftCap(reason: String, rule: String)

  /** Researcher namespaces whose DIFFERENT only caps at UNRESOLVED (O8: algorithmic splits). */
  val SplitNamespaces: Set[ExactNamespace] = PipelineRules.SplitNamespaces

  /** Unordered key of a pair of entity IDs (byte-wise UTF-8 order). */
  def pairKey(a: String, b: String): (String, String) =
    if (IdEncoding.compareUtf8(a, b) <= 0) (a, b) else (b, a)

  /**
   * Decides every candidate of `index` and returns the decisions sorted by `decisionId` (byte-wise
   * UTF-8). `conflicts` is the K1 report over the same input. A candidate whose decision cannot be
   * built or fails validation makes the whole call a Left listing every such candidate; nothing
   * invalid is ever returned.
   */
  def decideAll(
      index: CuratedIndex,
      conflicts: ConflictReport,
      policy: ScoringPolicy,
      ctx: DecisionContext
  ): Either[String, Vector[MatchDecision]] = {
    val (works, mentions) =
      index.candidates.partition(_.candidateKind == MatchCandidateKind.WorkWork)
    for {
      workDecisions <- collect(works.map(c => decideWork(index, c, conflicts, policy, ctx)))
      links = verifiedLinks(workDecisions)
      mentionDecisions <- collect(
        mentions.map(c => decideMention(index, c, conflicts, policy, links, ctx))
      )
    } yield (workDecisions ++ mentionDecisions)
      .sortWith((a, b) => IdEncoding.compareUtf8(a.decisionId, b.decisionId) < 0)
  }

  private def collect(
      results: Vector[(MatchCandidate, Either[String, MatchDecision])]
  ): Either[String, Vector[MatchDecision]] = {
    val errors = results.collect { case (c, Left(e)) => s"${c.candidateId}: $e" }
    if (errors.nonEmpty) Left(errors.mkString("\n"))
    else Right(results.collect { case (_, Right(d)) => d })
  }

  /**
   * Work pairs ACCEPTED on a verified path (`exact-id` or `deterministic-bibliographic`), to the
   * `md1:` ID of that decision. Probabilistic ACCEPTED links are not used (they are candidates).
   */
  def verifiedLinks(decisions: Vector[MatchDecision]): Map[(String, String), String] =
    decisions.collect {
      case d
          if d.decision == MatchOutcome.Accepted &&
            d.rulesFired.contains(ExactDecisions.StateVerified) =>
        pairKey(d.sourceId, d.targetId) -> d.decisionId
    }.toMap

  private def record(
      c: MatchCandidate,
      decision: MatchOutcome,
      fv: FeatureVector,
      rules: Vector[String],
      codes: Vector[String],
      confidence: Double,
      policy: ScoringPolicy,
      evidence: Vector[String],
      ctx: DecisionContext
  ): Either[String, MatchDecision] =
    ExactDecisions.buildRecord(
      c,
      DecisionSpec(
        decision = decision,
        features = fv.values,
        rulesFired = rules,
        reasonCodes = codes.distinct,
        confidence = confidence,
        policyVersion = policy.version,
        evidence = evidence
      ),
      ctx
    )

  /**
   * The probabilistic path: `logistic` score and the interim boundary convention.
   *   - `cap` (an authoritative DIFFERENT the policy only caps, O8): an ACCEPTED score becomes
   *     UNRESOLVED, and a score in the LLM band is **not** `LLM_ELIGIBLE` (O9 Q8):
   *     `SCORE_LLM_BAND_CAPPED` instead.
   *   - `softCap` (O9 Q4 name-only evidence; O9 Q3 extended generic or short work evidence): an
   *     ACCEPTED score becomes UNRESOLVED; a score in the band stays `LLM_ELIGIBLE`.
   *   - A capped ACCEPTED is written `SCORE_ACCEPT_CAPPED`, never `SCORE_ACCEPT` (MINOR-2), with
   *     the rule entry of each cap that applied. Every non-REJECTED outcome carries the cap
   *     reasons.
   *   - Without name (researcher) or title (work) evidence the outcome is UNRESOLVED
   *     `INSUFFICIENT_EVIDENCE`, never a REJECT on the bias alone.
   */
  private def probabilistic(
      c: MatchCandidate,
      kind: String,
      kp: KindPolicy,
      fv: FeatureVector,
      cap: Option[String],
      softCap: Option[SoftCap],
      sufficient: Boolean,
      base: Vector[String],
      evidence: Vector[String],
      policy: ScoringPolicy,
      ctx: DecisionContext
  ): Either[String, MatchDecision] = {
    val s = ScoringPolicy.score(kp, fv.values)
    val o = ScoringPolicy.outcome(kp.thresholds, s)
    val soft = softCap.filter(_ => sufficient)
    val capReasons = cap.toVector ++ soft.map(_.reason).toVector
    val scored = if (sufficient) o.decision else MatchOutcome.Unresolved
    val capped = capReasons.nonEmpty && scored == MatchOutcome.Accepted
    val decision = if (capped) MatchOutcome.Unresolved else scored
    val scoreCode =
      if (!sufficient) Reasons.InsufficientEvidence
      else if (capped) Reasons.ScoreAcceptCapped
      else if (cap.isDefined && o.llmEligible) Reasons.LlmBandCapped
      else o.reasonCode
    val codes =
      scoreCode +: (capReasons.filter(_ => decision != MatchOutcome.Rejected) ++ base)
    val capRules =
      (if (capped && cap.isDefined) Vector(capRule(policy)) else Vector.empty) ++
        (if (capped) soft.map(_.rule).toVector else Vector.empty)
    val rules =
      Vector(PathProbabilistic, PipelineRules.Version, scoreRule(policy, kind)) ++ capRules
    record(c, decision, fv, rules, codes, s, policy, evidence ++ fv.sources, ctx)
  }

  private def deterministic(
      c: MatchCandidate,
      decision: MatchOutcome,
      fv: FeatureVector,
      rules: Vector[String],
      codes: Vector[String],
      evidence: Vector[String],
      policy: ScoringPolicy,
      ctx: DecisionContext
  ): Either[String, MatchDecision] =
    record(
      c,
      decision,
      fv,
      Vector(PathDeterministic, PipelineRules.Version) ++ rules,
      codes,
      ExactDecisions.ExactConfidence,
      policy,
      evidence ++ fv.sources,
      ctx
    )

  private def exactFirst(
      index: CuratedIndex,
      c: MatchCandidate,
      conflicts: ConflictReport,
      ctx: DecisionContext
  )(rest: ExactOutcome => Either[String, MatchDecision]): Either[String, MatchDecision] =
    ExactDecisions
      .decide(c, index.identifiersOf(c.leftId), index.identifiersOf(c.rightId), conflicts, ctx)
      .flatMap {
        case (_, Some(d)) => Right(d) // ACCEPTED or CONFLICT: final, never re-decided.
        case (outcome, None) => rest(outcome)
      }

  /** One work pair (ER.md section 10.2, DB-W1; section 10.5, DOI-versions cap). */
  def decideWork(
      index: CuratedIndex,
      c: MatchCandidate,
      conflicts: ConflictReport,
      policy: ScoringPolicy,
      ctx: DecisionContext
  ): (MatchCandidate, Either[String, MatchDecision]) =
    c -> exactFirst(index, c, conflicts, ctx) { outcome =>
      val lw = Views.work(index, c.leftId)
      val rw = Views.work(index, c.rightId)
      val fv = Features.work(lw, rw, policy.workSourcePriors)
      val v = fv.values
      val authDiff = outcome.different.nonEmpty
      val evidence = ExactDecisions.evidenceSources(outcome, fv.comparisons)
      val bibliographicEqual = PipelineRules.allHold(v, PipelineRules.DbW1Features)
      // O9 Q3 guard: a specific title and at least two authors on both works.
      val titleOk = lw.title.exists(PipelineRules.titleSpecific)
      val authorsOk =
        Seq(lw, rw).forall(_.authors.exists(_.size >= PipelineRules.MinAuthors))
      val guardMisses =
        if (authDiff || !bibliographicEqual) Vector.empty
        else
          (if (titleOk) Vector.empty else Vector(Reasons.WorkGuardTitle)) ++
            (if (authorsOk) Vector.empty else Vector(Reasons.WorkGuardAuthors))
      val base = guardMisses ++ outcome.reasonCodes ++ fv.missingCodes
      if (!authDiff && bibliographicEqual && titleOk && authorsOk)
        deterministic(
          c,
          MatchOutcome.Accepted,
          fv,
          Vector(Rules.WorkAccept),
          Reasons.WorkBibliographicEqual +: base,
          evidence,
          policy,
          ctx
        )
      else
        probabilistic(
          c,
          "work",
          policy.work,
          fv,
          Option.when(authDiff)(Reasons.DoiVersionCaveat),
          Option.when(
            PipelineRules.genericWorkPair(
              lw.title,
              rw.title,
              lw.authors.map(_.size),
              rw.authors.map(_.size)
            )
          )(SoftCap(Reasons.GenericWorkEvidence, genericWorkCapRule(policy))),
          v.contains(PipelineRules.WorkSufficient),
          base,
          evidence,
          policy,
          ctx
        )
    }

  /**
   * One mention pair (ER.md section 10.2, DB-M1, DB-M2, DB-A1; section 10.5, decision O8). `links`
   * are the verified work links ([[verifiedLinks]]). `MENTION_PERSON_RECORD` candidates are
   * deferred (X2): exact path only, otherwise UNRESOLVED `MENTION_PERSON_RECORD_DEFERRED`.
   */
  def decideMention(
      index: CuratedIndex,
      c: MatchCandidate,
      conflicts: ConflictReport,
      policy: ScoringPolicy,
      links: Map[(String, String), String],
      ctx: DecisionContext
  ): (MatchCandidate, Either[String, MatchDecision]) =
    c -> exactFirst(index, c, conflicts, ctx) { outcome =>
      if (c.candidateKind == MatchCandidateKind.MentionPersonRecord)
        ExactDecisions.buildRecord(
          c,
          DecisionSpec(
            decision = MatchOutcome.Unresolved,
            features = ExactDecisions.features(
              outcome,
              ExactIdRules.compareLevel(
                outcome.level,
                index.identifiersOf(c.leftId),
                index.identifiersOf(c.rightId)
              )
            ),
            rulesFired = Vector(ExactPolicy.PathRule, PipelineRules.Version),
            reasonCodes = (Reasons.PersonRecordDeferred +: outcome.reasonCodes).distinct,
            confidence = ExactDecisions.ExactConfidence,
            policyVersion = ExactPolicy.Version,
            evidence = Vector.empty
          ),
          ctx
        )
      else {
        val lv = Views.mention(index, c.leftId)
        val rv = Views.mention(index, c.rightId)
        val fv = Features.researcher(lv, rv, policy.researcherSourcePriors)
        val v = fv.values
        val diffs = outcome.different
        val evidence = ExactDecisions.evidenceSources(outcome, fv.comparisons) ++
          lv.sourceWorkId.toVector ++ rv.sourceWorkId.toVector
        val base = outcome.reasonCodes ++ fv.missingCodes
        val sameWork = lv.sourceWorkId.isDefined && lv.sourceWorkId == rv.sourceWorkId &&
          (for { p <- lv.position; q <- rv.position } yield p != q).contains(true)
        val rejects =
          (if (sameWork) Vector(Rules.SameWorkReject -> Reasons.SameWorkCoauthors)
           else Vector.empty) ++
            (if (diffs.contains(ExactNamespace.Orcid))
               Vector(Rules.OrcidDifferentReject -> Reasons.AuthoritativeDifferent)
             else Vector.empty)
        lazy val link = for {
          a <- lv.sourceWorkId
          b <- rv.sourceWorkId
          md <- links.get(pairKey(a, b))
        } yield md
        // DB-M1 feature conditions (compatible names, equal positions) from PipelineRules.
        val dbM1Features = PipelineRules.allHold(v, PipelineRules.DbM1Features) &&
          !PipelineRules.anyHolds(v, PipelineRules.DbM1Blocking)
        if (rejects.nonEmpty)
          deterministic(
            c,
            MatchOutcome.Rejected,
            fv,
            rejects.map(_._1),
            rejects.map(_._2) ++ base,
            evidence,
            policy,
            ctx
          )
        else if (diffs.isEmpty && dbM1Features && link.isDefined)
          deterministic(
            c,
            MatchOutcome.Accepted,
            fv,
            Vector(Rules.MentionAccept),
            Reasons.MentionLinkedWork +: base,
            evidence ++ link.toVector,
            policy,
            ctx
          )
        else
          probabilistic(
            c,
            "researcher",
            policy.researcher,
            fv,
            Option.when(diffs.exists(SplitNamespaces.contains))(Reasons.SplitCaveat),
            Option.when(!PipelineRules.hasNonNameEvidence(v))(
              SoftCap(Reasons.NameOnlyEvidence, nameOnlyCapRule(policy))
            ),
            v.contains(PipelineRules.ResearcherSufficient),
            base,
            evidence,
            policy,
            ctx
          )
      }
    }
}
