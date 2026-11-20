package scholarchain.er.scoring

import scholarchain.core.ids.IdEncoding
import scholarchain.er.exact.ExactNamespace
import scholarchain.er.features.Features

/**
 * The versioned rule set of the decision pipeline, `er-pipeline-v1` (ER.md section 10.8; review
 * R-ER-B1 MINOR-3). These rules change outcomes without being weights or thresholds, so every
 * parameter is listed in [[canonicalLines]] and is part of [[ScoringPolicy.digest]]. Interim
 * conservative answers of decision O9: each rule only removes ACCEPTED outcomes.
 */
object PipelineRules {

  /**
   * Version entry written into `rulesFired` after the path entry of every deterministic and
   * probabilistic decision and of the person-record deferral; not of exact-path ACCEPTED or
   * CONFLICT decisions (ER.md section 10.8).
   */
  val Version: String = "er-pipeline-v1"

  /** DB-W1 guard (O9 Q3): minimum non-stopword tokens of the comparison title. */
  val MinTitleTokens: Int = 4

  /** DB-W1 guard (O9 Q3): minimum author count of both works. */
  val MinAuthors: Int = 2

  /** Words not counted as title tokens for the DB-W1 guard. */
  val TitleStopwords: Set[String] = Set(
    "a",
    "an",
    "the",
    "of",
    "and",
    "or",
    "in",
    "on",
    "for",
    "to",
    "with",
    "by",
    "at",
    "from",
    "as",
    "is",
    "are",
    "its",
    "into",
    "via",
    "de",
    "la",
    "le",
    "der",
    "die",
    "und"
  )

  /**
   * Generic-title words (O9 Q3). A comparison title whose first non-stopword token is one of these
   * is generic: front matter, editorials, errata and similar records that unrelated works share.
   */
  val GenericTitleWords: Set[String] = Set(
    "abstracts",
    "acknowledgements",
    "acknowledgments",
    "announcement",
    "announcements",
    "backmatter",
    "committee",
    "committees",
    "contents",
    "correction",
    "corrigendum",
    "editorial",
    "editorials",
    "epilogue",
    "errata",
    "erratum",
    "foreword",
    "front",
    "frontmatter",
    "guest",
    "index",
    "introduction",
    "invited",
    "keynote",
    "letter",
    "message",
    "news",
    "obituary",
    "panel",
    "preface",
    "proceedings",
    "prologue",
    "retraction",
    "reviewers",
    "welcome"
  )

  /** Non-stopword tokens of a comparison title, in order. */
  def titleTokens(title: String): Vector[String] =
    title.split(' ').toVector.filter(t => t.nonEmpty && !TitleStopwords.contains(t))

  /** True when the comparison title is in the generic-title list. */
  def isGenericTitle(title: String): Boolean =
    titleTokens(title).headOption.exists(GenericTitleWords.contains)

  /** True when the comparison title is specific enough for DB-W1 (length and generic list). */
  def titleSpecific(title: String): Boolean =
    titleTokens(title).size >= MinTitleTokens && !isGenericTitle(title)

  /**
   * Generic-work cap on the probabilistic path (O9 Q3, extended; interim, ER-B1R3a item 1). A work
   * pair is generic when either title fails [[titleSpecific]] (or is missing), or either work has
   * fewer than [[MinAuthors]] authors (or an unknown author list). A generic pair is never ACCEPTED
   * on the probabilistic path; inside the LLM band it may still be LLM_ELIGIBLE.
   */
  def genericWorkPair(
      leftTitle: Option[String],
      rightTitle: Option[String],
      leftAuthors: Option[Int],
      rightAuthors: Option[Int]
  ): Boolean =
    !Seq(leftTitle, rightTitle).forall(_.exists(titleSpecific)) ||
      !Seq(leftAuthors, rightAuthors).forall(_.exists(_ >= MinAuthors))

  /**
   * DB-W1 feature conditions (ER.md section 10.2): each feature is present with exactly this value.
   * Used by `Pipeline.decideWork`, so the digest covers the values the rule tests (R-ER-B1-2
   * MINOR-E).
   */
  val DbW1Features: Vector[(String, Double)] =
    Vector(Features.W.TitleEqual -> 1.0, Features.W.Year -> 0.0, Features.W.AuthorSurnames -> 1.0)

  /** DB-M1 feature conditions: each feature is present with exactly this value. */
  val DbM1Features: Vector[(String, Double)] = Vector(
    Features.R.NameSurname -> 1.0,
    Features.R.NameGiven -> 1.0,
    Features.R.OrderPosition -> 1.0
  )

  /** DB-M1 blocking values: a feature present with this value blocks DB-M1. */
  val DbM1Blocking: Vector[(String, Double)] = Vector(Features.R.NameSuffix -> -1.0)

  /** True when every condition holds: the feature is present with exactly the value. */
  def allHold(values: Map[String, Double], conditions: Vector[(String, Double)]): Boolean =
    conditions.forall((f, x) => values.get(f).contains(x))

  /** True when any condition holds. */
  def anyHolds(values: Map[String, Double], conditions: Vector[(String, Double)]): Boolean =
    conditions.exists((f, x) => values.get(f).contains(x))

  /** Researcher namespaces whose DIFFERENT only caps at UNRESOLVED (O8: algorithmic splits). */
  val SplitNamespaces: Set[ExactNamespace] =
    Set(ExactNamespace.OpenAlexAuthor, ExactNamespace.S2Author)

  /**
   * Researcher features that count as positive evidence beyond the name (O9 Q4) when their value is
   * above 0. Any `exactId.*` SAME (value 1) also counts. Name, suffix, order, source prior, venue
   * and year never count.
   */
  val NonNameEvidence: Vector[String] = Vector(
    Features.R.CoauthorJaccard,
    Features.R.CoauthorShared,
    Features.R.AffInstitution,
    Features.R.AffText
  )

  /** O9 Q4: true when the researcher features hold positive evidence beyond the name. */
  def hasNonNameEvidence(values: Map[String, Double]): Boolean =
    NonNameEvidence.exists(f => values.get(f).exists(_ > 0.0)) ||
      values.exists((k, v) => k.startsWith("exactId.") && v == 1.0)

  /** The feature whose presence makes a researcher pair scoreable (else INSUFFICIENT_EVIDENCE). */
  val ResearcherSufficient: String = Features.R.NameForm

  /** The feature whose presence makes a work pair scoreable (else INSUFFICIENT_EVIDENCE). */
  val WorkSufficient: String = Features.W.TitleEqual

  /** Canonical lines of every rule parameter, sorted; part of the policy digest. */
  def canonicalLines: Vector[String] = {
    def set(name: String, xs: Iterable[String]) =
      s"pipeline.$name=${IdEncoding.sortedDistinct(xs).mkString(",")}"
    def conds(name: String, cs: Vector[(String, Double)]) =
      set(name, cs.map((f, x) => s"$f=$x"))
    IdEncoding.sortedDistinct(
      Vector(
        s"pipeline.version=$Version",
        conds("dbW1.features", DbW1Features),
        "pipeline.dbW1.conditions=" +
          "features-equal,no-authoritative-different,title-specific,both-works-minAuthors",
        conds("dbM1.features", DbM1Features),
        conds("dbM1.blockingFeatures", DbM1Blocking),
        "pipeline.dbM1.conditions=" +
          "no-dbM2-or-dbA1-reject,no-authoritative-different,features-equal," +
          "no-blocking-feature,verified-work-link(exact-id-or-dbW1-accepted)",
        "pipeline.dbM2.conditions=same-source-work,both-positions-known,positions-differ",
        "pipeline.mentionPersonRecord=exact-path-only,otherwise-unresolved-deferred",
        s"pipeline.features.sharedCoauthorCap=${Features.SharedCoauthorCap}",
        s"pipeline.features.yearDistanceCap=${Features.YearDistanceCap}",
        set("features.affiliationStopwords", Features.AffiliationStopwords),
        s"pipeline.dbW1.minTitleTokens=$MinTitleTokens",
        s"pipeline.dbW1.minAuthors=$MinAuthors",
        set("dbW1.titleStopwords", TitleStopwords),
        set("dbW1.genericTitleWords", GenericTitleWords),
        set("cap.splitNamespaces", SplitNamespaces.map(_.key)),
        "pipeline.cap.workAuthoritativeDifferent=all-work-namespaces",
        "pipeline.cap.llmEligible=never",
        "pipeline.cap.genericWork=either-title-fails-dbW1-guard-or-either-work-below-minAuthors",
        "pipeline.cap.genericWork.llmEligible=allowed",
        set("nameOnly.nonNameEvidence", NonNameEvidence :+ "exactId.*=1"),
        s"pipeline.insufficient.researcher=$ResearcherSufficient",
        s"pipeline.insufficient.work=$WorkSufficient",
        "pipeline.dbA1=orcid-different-reject",
        "pipeline.exactId.multiValued=" +
          "omit-when-either-side-has-more-than-one-distinct-normalized-valid-value,all-namespaces"
      )
    )
  }
}
