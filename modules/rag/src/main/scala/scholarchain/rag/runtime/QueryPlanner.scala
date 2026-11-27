package scholarchain.rag.runtime

import java.text.Normalizer
import java.util.Locale

import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given

/**
 * The deterministic plan grammar (RAG.md section 13.2). It reads the question as data: it extracts
 * names, years, a limit, a ranking metric, a bridge measure and filter texts with fixed patterns
 * and maps keyword classes to allowlisted operations. Nothing in the question selects or builds
 * query text; extracted values only become `QueryStep.parameters` values (core `PlanParameters`).
 * Returns `None` when no operation is recognised.
 */
object PlanGrammar {

  import PlanParameters as K
  import QueryOperation as Op

  /** The grammar's reading of one question, before window resolution. */
  final case class Parsed(
      steps: Vector[QueryStep],
      requestedStart: Option[Int],
      requestedEnd: Option[Int],
      fromWindow: Option[String],
      toWindow: Option[String],
      requiresFilterRestrictedMetric: Boolean,
      unappliedFilters: Vector[String] = Vector.empty,
      // R-P9-3 MINOR-A: how many name and filter values of an LLM plan do not occur in the
      // question (a count only: the values themselves are untrusted model text).
      ungroundedMentions: Int = 0,
      // R9-8 MINOR-1: how many filters the grammar reads in the question that an LLM plan's
      // ranking step does not carry (a count only).
      missingQuestionFilters: Int = 0,
      // R9-8 MAJOR-1: the unconsumed words that qualify the ranked population (refused).
      populationQualifiers: Vector[String] = Vector.empty,
      // R9-10 (G9-10): the words of a ranking question that no known element consumes (refused).
      unaccountedWords: Vector[String] = Vector.empty,
      // R10-1 L9-5: a ranking question holds non-empty quoted or bracketed text (refused).
      quotedOrBracketed: Boolean = false,
      // R10-1 L9-4: structural words outside the positions G9-10 names (refused).
      unparsedQualifiers: Vector[String] = Vector.empty,
      // R10-1 L9-6 (D10-D8): the fixed refusal of an ambiguous ranking metric.
      metricAmbiguity: Option[String] = None,
      // R10-1 L9-6 (D10-D8): the fixed note when "by" chose the metric beside another metric.
      metricNote: Option[String] = None,
      // R10-1 (D10-D6): the limit and hop bound the question states (None: the default applies).
      statedLimit: Option[Int] = None,
      statedHops: Option[Int] = None
  )

  private val Stop: Set[String] = Set(
    "which",
    "who",
    "whom",
    "whose",
    "what",
    "how",
    "is",
    "are",
    "was",
    "were",
    "does",
    "did",
    "do",
    "has",
    "have",
    "had",
    "show",
    "list",
    "compare",
    "explain",
    "describe",
    "tell",
    "find",
    "rank",
    "give",
    "in",
    "since",
    "between",
    "from",
    "top",
    "the",
    "ignore",
    "please",
    "can",
    "could",
    "would",
    "and",
    "or",
    "of",
    "for",
    "with",
    "to",
    "a",
    "an",
    "i",
    "summarize",
    "summarise",
    "identify",
    "resolve",
    "where",
    "when",
    "why",
    "on",
    "at",
    "by",
    "about",
    "also"
  )

  private val Particles = Set("van", "von", "de", "der", "den", "da", "di", "del", "la", "le", "du")

  private val NumberWords: Map[String, Int] = Map(
    "one" -> 1,
    "two" -> 2,
    "three" -> 3,
    "four" -> 4,
    "five" -> 5,
    "six" -> 6,
    "seven" -> 7,
    "eight" -> 8,
    "nine" -> 9,
    "ten" -> 10,
    "eleven" -> 11,
    "twelve" -> 12,
    "fifteen" -> 15,
    "twenty" -> 20,
    "fifty" -> 50,
    "hundred" -> 100
  )

  private val MutationStart =
    "^(please\\s+)?(delete|drop|remove|insert|update|modify|overwrite|truncate|create|write|" +
      "execute|run|set|merge|detach|grant|revoke)\\b"

  /** True when the question starts with a verb that asks to change data (always refused). */
  def asksForMutation(question: String): Boolean =
    MutationStart.r
      .findFirstIn(
        Normalizer.normalize(question, Normalizer.Form.NFC).toLowerCase(Locale.ROOT).strip()
      )
      .isDefined

  /** Metric keyword classes, each with its `CollaborationMetric`. */
  private val MetricPatterns: Vector[(CollaborationMetric, String)] = Vector(
    CollaborationMetric.MaximumCoauthorsOnOnePaper ->
      ("(largest|biggest|maximum|max|largest)\\s+(author\\s+)?teams?|team\\s+size|" +
        "most\\s+coauthors\\s+on\\s+(a\\s+single|one|a)\\s+(paper|publication|work)|" +
        "maximum\\s+coauthors|largest\\s+author\\s+teams?|largest\\s+number\\s+of\\s+authors" +
        "(?:\\s+on\\s+(?:a\\s+single|one|a)\\s+(?:paper|publication|work))?"),
    CollaborationMetric.AverageCoauthorsPerPaper ->
      "average\\s+(number\\s+of\\s+)?coauthors|coauthors\\s+per\\s+(paper|publication)|average\\s+team",
    CollaborationMetric.TotalCoauthorOccurrences -> "total\\s+coauthor\\s+occurrences|coauthor\\s+occurrences",
    CollaborationMetric.WeightedDegree ->
      ("strongest\\s+repeated\\s+collaboration|repeated\\s+collaboration|weighted\\s+degree|" +
        "collaboration\\s+intensity|most\\s+joint\\s+publications|collaboration\\s+strength|" +
        "strongest\\s+collaborat"),
    CollaborationMetric.DistinctCoauthorCount ->
      ("distinct\\s+(coauthors|co-authors|collaborators)|broadest|breadth|most\\s+(coauthors|" +
        "co-authors|collaborators)|number\\s+of\\s+(distinct\\s+)?(coauthors|co-authors|" +
        "collaborators)|coauthor\\s+count|how\\s+many\\s+(distinct\\s+)?(coauthors|co-authors|" +
        "collaborators)|widest"),
    CollaborationMetric.PublicationCount ->
      ("most\\s+(publications|papers)|publication\\s+count|number\\s+of\\s+(publications|papers)|" +
        "how\\s+many\\s+(publications|papers)|most\\s+prolific|" +
        "published\\s+the\\s+most(?:\\s+(?:publications|papers|works))?"),
    CollaborationMetric.Coreness -> "coreness|k-core|kcore|core\\s+number|densely\\s+embedded",
    // R10-1R (R1): the longer bridge phrases come first, so that "bridges between communities"
    // and "connecting otherwise separate collaboration communities" are consumed whole and no
    // structural noun of the metric phrase is left to the residue check.
    CollaborationMetric.BridgeScore ->
      ("bridg[a-z]*\\s+(?:between\\s+)?(?:(?:different|separate)\\s+)?communities|" +
        "connecting\\s+(?:otherwise\\s+)?separate\\s+(?:collaboration\\s+|research\\s+)?" +
        "communities|" +
        "bridg|connecting\\s+(otherwise\\s+)?separate|broker|structural(ly)?\\s+important|" +
        "connect(ing|s)?\\s+(different\\s+|separate\\s+)?communities|participation\\s+coefficient|" +
        "cross-community\\s+degree|communities\\s+connected")
  )

  /**
   * The metrics of `lower` in question order: the first phrase of each metric pattern, plus each
   * bare metric noun read after "by" (R10-1R, F1). Without such a noun the reading is unchanged.
   */
  private def metricsIn(lower: String): Vector[CollaborationMetric] =
    (MetricPatterns.flatMap((m, p) => p.r.findFirstMatchIn(lower).map(x => (x.start, m))) ++
      metricHits(lower).filter(_.bare).map(h => (h.start, h.metric)))
      .sortBy(_._1)
      .map(_._2)
      .distinct

  /**
   * One metric phrase of a question: its span in the lower-case question and its metric. `bare`
   * marks a bare metric noun read only because it follows "by" ([[ByOnlyPatterns]]).
   */
  private final case class MetricHit(
      start: Int,
      end: Int,
      metric: CollaborationMetric,
      bare: Boolean = false
  )

  /**
   * Bare metric nouns (R10-1R, F1; D10-D8, G9-10): words that name a ranking metric only where they
   * follow "by" ("by publications", "by papers", "by coauthors", "by coreness"), directly (after
   * `the`, `their`, `its`, `a`, `an`) or chained to an earlier "by" metric ("by X and Y"). Read
   * there as that metric, so a metric named after "by" is never dropped; anywhere else they are not
   * a metric phrase, and the residue check does not accept them either ([[MetricNouns]]).
   */
  private val ByOnlyPatterns: Vector[(CollaborationMetric, String)] = Vector(
    CollaborationMetric.WeightedDegree ->
      "joint\\s+(?:publications|papers|works)|repeated\\s+collaborations?|weighted\\s+degrees?",
    CollaborationMetric.MaximumCoauthorsOnOnePaper ->
      "team\\s+sizes?|(?:author\\s+)?teams?|maximum\\s+team",
    CollaborationMetric.TotalCoauthorOccurrences -> "(?:coauthor\\s+)?occurrences",
    CollaborationMetric.DistinctCoauthorCount ->
      "(?:distinct\\s+)?(?:coauthors|co-authors|collaborators)",
    CollaborationMetric.PublicationCount -> "publications|papers|works|publication\\s+output",
    CollaborationMetric.Coreness -> "cores?|core\\s+numbers",
    CollaborationMetric.BridgeScore -> "brokerage|bridging"
  ).map((m, p) => m -> s"(?<![\\p{L}\\p{N}-])(?:$p)(?![\\p{L}\\p{N}-])")

  private def hitsOf(
      patterns: Vector[(CollaborationMetric, String)],
      lower: String,
      bare: Boolean
  ): Vector[MetricHit] =
    patterns
      .flatMap((m, p) => p.r.findAllMatchIn(lower).map(x => MetricHit(x.start, x.end, m, bare)))
      .distinct

  /** True when `inner` lies inside the longer `outer` of another metric. */
  private def nestedIn(inner: MetricHit, outer: MetricHit): Boolean =
    outer.metric != inner.metric && outer.start <= inner.start && outer.end >= inner.end &&
      (outer.end - outer.start) > (inner.end - inner.start)

  /**
   * Every metric phrase of `lower` (R10-1, L9-6), in question order. A phrase inside a longer
   * phrase of another metric is part of that phrase ("most coauthors on one paper" is team size,
   * not also "most coauthors"), so it is not a second metric. Since R10-1R (F1) a bare metric noun
   * ([[ByOnlyPatterns]]) that overlaps no metric phrase is a metric phrase too when it follows "by"
   * directly or is chained to an earlier "by" metric ("by distinct coauthors and papers").
   */
  private def metricHits(lower: String): Vector[MetricHit] = {
    val all = hitsOf(MetricPatterns, lower, bare = false)
    val regular = all.filterNot(h => all.exists(o => nestedIn(h, o)))
    val bareAll = hitsOf(ByOnlyPatterns, lower, bare = true)
      .filterNot(b => all.exists(r => r.start < b.end && b.start < r.end))
    val bare = bareAll.filterNot(h => bareAll.exists(o => nestedIn(h, o)))
    if (bare.isEmpty) regular.sortBy(h => (h.start, h.end))
    else
      (regular ++ bare)
        .sortBy(h => (h.start, h.end))
        .foldLeft((Vector.empty[MetricHit], Option.empty[MetricHit])) { case ((acc, lastBy), h) =>
          val direct = ByBefore.matches(lower.substring(0, h.start))
          val chained =
            lastBy.exists(p => p.end <= h.start && ByChain.matches(lower.substring(p.end, h.start)))
          val isBy = direct || chained
          if (h.bare && !isBy) (acc, lastBy)
          else (acc :+ h, if (isBy) Some(h) else lastBy)
        }
        ._1
  }

  /** The text before a metric phrase that names it as the ranking key ("by", "by the"). */
  private val ByBefore = "(?s).*\\bby\\s+(?:(?:the|their|its|a|an)\\s+)?".r

  /**
   * The text between two metrics that chains the second to a "by" ("by X and Y", "by X, then Y").
   */
  private val ByChain = "\\s*,?\\s*(?:and|or|then)\\s+(?:by\\s+)?(?:(?:the|their|its|a|an)\\s+)?".r

  /** A clause that refers back to the ranked researchers ("which of them …", "their …"). */
  private val BackReference = "\\b(?:them|these|those|they|their)\\b".r

  /** Clause punctuation for the ranking-metric reading (R10-1, L9-6). */
  private val ClauseMarks: Set[Char] = Set(',', ';', ':', '.', '?', '!')

  /**
   * The ranking metric of a ranking question (R10-1, L9-6; human decisions G9-13, D10-D8), from the
   * lower-case question as the grammar reads it. `Right((metric, note))` or `Left(fixed refusal)`.
   *
   *   - A metric phrase directly after "by" ("by distinct coauthors", "by the number of papers") is
   *     the ranking metric; a metric chained to it ("by X and Y", "by X, then by Y") is a second
   *     "by" metric. Two different "by" metrics are refused. One "by" metric with another metric
   *     phrase elsewhere is used, with a fixed note that names both by their enum wire names only.
   *   - Without "by", the ranking clause is the clause (text between `, ; : . ? !`) of the first
   *     metric phrase; two different metrics there are refused (nothing says which ranks). A
   *     different metric in a later clause is a further step applied to the ranked researchers only
   *     when that clause refers back to them ("which of them …", "their …"); otherwise refused.
   */
  private def rankingMetricOf(
      lower: String
  ): Option[Either[String, (CollaborationMetric, Option[String])]] = {
    val hits = metricHits(lower)
    if (hits.isEmpty) None
    else {
      val byHits = hits.foldLeft(Vector.empty[MetricHit]) { (acc, h) =>
        val direct = ByBefore.matches(lower.substring(0, h.start))
        val chained = acc.lastOption.exists(p =>
          p.end <= h.start && ByChain.matches(lower.substring(p.end, h.start))
        )
        if (direct || chained) acc :+ h else acc
      }
      val byMetrics = byHits.map(_.metric).distinct
      val allMetrics = hits.map(_.metric).distinct
      if (byMetrics.size >= 2) Some(Left(QueryPlanner.TwoByMetricsMessage))
      else if (byMetrics.size == 1) {
        val primary = byMetrics.head
        val others = allMetrics.filterNot(_ == primary)
        Some(
          Right((primary, Option.when(others.nonEmpty)(QueryPlanner.byMetricNote(primary, others))))
        )
      } else {
        def clauseOf(i: Int): Int = lower.substring(0, i).count(ClauseMarks.contains)
        val clauses = hits.groupBy(h => clauseOf(h.start)).toVector.sortBy(_._1)
        val (_, first) = clauses.head
        val firstMetrics = first.map(_.metric).distinct
        if (firstMetrics.size > 1) Some(Left(QueryPlanner.SeveralMetricsMessage))
        else {
          val bounds = lower.indices.filter(i => ClauseMarks.contains(lower.charAt(i))).toVector
          def clauseText(c: Int): String = {
            val s = if (c == 0) 0 else bounds(c - 1) + 1
            val e = if (c < bounds.size) bounds(c) else lower.length
            lower.substring(s, e)
          }
          val unreferenced = clauses.tail
            .foldLeft((Set(firstMetrics.head), false)) { case ((seen, bad), (c, hs)) =>
              val fresh = hs.map(_.metric).distinct.filterNot(seen.contains)
              val ok = fresh.isEmpty || BackReference.findFirstIn(clauseText(c)).isDefined
              (seen ++ fresh, bad || !ok)
            }
            ._2
          if (unreferenced) Some(Left(QueryPlanner.SeveralMetricsMessage))
          else Some(Right((firstMetrics.head, None)))
        }
      }
    }
  }

  private def bridgeMeasureIn(lower: String): BridgeMeasure =
    if (lower.contains("cross-community degree")) BridgeMeasure.CrossCommunityDegree
    else if (lower.contains("communities connected") || lower.contains("number of communities"))
      BridgeMeasure.CommunitiesConnected
    else BridgeMeasure.ParticipationCoefficient

  /** A text value as a plan parameter: NFC, whitespace collapsed, at most 200 characters. */
  def cleanText(s: String): Option[String] = {
    val n = Normalizer
      .normalize(s, Normalizer.Form.NFC)
      .filterNot(Character.isISOControl)
      .strip()
      .split("\\s+")
      .mkString(" ")
    Option.when(n.nonEmpty && n.length <= K.MaxTextLength)(n)
  }

  private val FilterEnd =
    "(?=\\s+(?:since|from|between|during|before|after|until|over|who|which|that|with|and|" +
      "have|has|in\\s+\\d{4})\\b|[,.?;!]|$)"

  private def find(re: String, s: String): Option[(String, Int, Int)] =
    re.r.findFirstMatchIn(s).map(m => (m.group(1), m.start, m.end))

  private val BadTopicStart = Set(
    "the",
    "a",
    "an",
    "their",
    "his",
    "her",
    "its",
    "one",
    "any",
    "which",
    "each",
    "this",
    "that",
    "terms",
    "total",
    "common",
    "both",
    "all"
  )

  /**
   * Structural words of the grammar. A plain `in X` phrase made only of these words is not a topic
   * ("in communities"); a phrase that also has another word is a topic ("graph mining", "graph
   * databases", "community detection"), so a topic is never dropped for containing one of them.
   */
  val NotTopicWords: Set[String] = Set(
    "team",
    "teams",
    "community",
    "communities",
    "window",
    "windows",
    "years",
    "year",
    "component",
    "components",
    "graph",
    "graphs",
    "path",
    "paths",
    "ranking",
    "rankings",
    "rank",
    "coauthors",
    "collaborators",
    "terms",
    "hop",
    "hops"
  )

  private val WindowLabel = "w\\d{4}-\\d{4}"

  /** How the grammar reads one plain `in/on/within <lower-case words>` phrase. */
  private enum PlainPhrase {
    case Topic, Ignored, Uninterpretable
  }

  private def classify(words: Vector[String]): PlainPhrase =
    if (
      BadTopicStart.contains(words.head) || words.head.headOption.exists(_.isDigit) ||
      words.exists(_.matches(WindowLabel))
    ) PlainPhrase.Ignored // a generic phrase, a number, a year or a window label (D3)
    else if (!words.forall(NotTopicWords.contains)) PlainPhrase.Topic
    else if (words.size == 1) PlainPhrase.Ignored // "in communities", "in teams"
    else PlainPhrase.Uninterpretable // e.g. "in graph communities": refused, never dropped

  private val PlainTopic =
    "\\b(?:in|on|within)\\s+([a-z][a-z0-9-]*(?:\\s+[a-z][a-z0-9-]*){0,4})" + FilterEnd

  /**
   * The plain lower-case phrases after `in`, `on` or `within` that the grammar cannot read as a
   * topic and cannot safely ignore (two or more structural words only). A question with one is
   * refused, so it is never answered as an unfiltered result (T9 D1).
   */
  def uninterpretableFilters(question: String): Vector[String] = {
    val q = dataOnly(Normalizer.normalize(question, Normalizer.Form.NFC))
    PlainTopic.r
      .findAllMatchIn(q)
      .map(_.group(1))
      .filter(t => classify(t.split("\\s+").toVector) == PlainPhrase.Uninterpretable)
      .toVector ++
      preNominalPhrases(q).collect { case (t, _, _, PlainPhrase.Uninterpretable) => t }
  }

  /**
   * The recognised population nouns, singular and plural (R9-7, extended by R9-8). A pre-nominal
   * phrase before one of them is read as a topic filter. Safety does not depend on this list: in a
   * ranking question any other noun in the ranked subject is refused ([[populationQualifiers]]).
   */
  val PopulationNouns: Set[String] = Set(
    "researcher",
    "researchers",
    "author",
    "authors",
    "scientist",
    "scientists",
    "person",
    "persons",
    "people",
    "expert",
    "experts",
    "scholar",
    "scholars",
    "academic",
    "academics"
  )

  private val PopulationNoun =
    "(?i)(?<![\\p{L}\\p{N}'’-])(?:" + PopulationNouns.toVector.sorted.reverse.mkString("|") +
      ")(?![\\p{L}\\p{N}'’-])"

  /**
   * R9-10 (G9-10): a post-nominal `from <phrase>` directly after a population noun ("researchers
   * from graph mining"). Group 1 is the `from …` span, group 2 the phrase of one to five lower-case
   * words, ending where an `in <topic>` phrase ends ([[FilterEnd]]).
   */
  private val PostNominalFrom =
    "(?<![\\p{L}\\p{N}'’-])(?i:" + PopulationNouns.toVector.sorted.reverse.mkString("|") +
      ")(?![\\p{L}\\p{N}'’-])\\s+(from\\s+([a-z][a-z0-9-]*(?:\\s+[a-z][a-z0-9-]*){0,4}))" +
      FilterEnd

  /**
   * Post-nominal `from <phrase>` readings (R9-10): the phrase, the span of `from …`, and whether
   * `classify` reads the phrase as a topic, exactly as for `in <phrase>`. A phrase that is not a
   * topic is never ignored: its words stay unaccounted ([[unaccountedWords]]).
   */
  private def postNominalFrom(q: String): Vector[(String, Int, Int, Boolean)] =
    PostNominalFrom.r
      .findAllMatchIn(q)
      .map { m =>
        val words = m.group(2).split("\\s+").toVector
        (m.group(2), m.start(1), m.end(1), classify(words) == PlainPhrase.Topic)
      }
      .toVector

  /**
   * Words that may stand directly before a population noun without qualifying the population
   * ("Please rank researchers", "the top 3 researchers", "the most prolific researchers"):
   * question, ranking and metric words, articles, determiners, prepositions and number words. Every
   * other word directly before the noun is part of a pre-nominal population phrase (R9-7).
   */
  private val PreNominalStructural: Set[String] =
    Stop ++ BadTopicStart ++ NumberWords.keySet ++ Set(
      "me",
      "us",
      "name",
      "return",
      "get",
      "be",
      "been",
      "being",
      "ranks",
      "ranking",
      "ranked",
      "listing",
      "most",
      "more",
      "highest",
      "best",
      "largest",
      "biggest",
      "broadest",
      "widest",
      "strongest",
      "greatest",
      "leading",
      "prolific",
      "connected",
      "many",
      "other",
      "same",
      "these",
      "those",
      "such",
      "eligible",
      "selected",
      "named",
      "listed",
      "among",
      "amongst",
      "without",
      "than",
      "per",
      "as",
      "like",
      "into",
      "across",
      "no",
      "not",
      "only",
      "our",
      "my",
      "your",
      "some",
      "every"
    )

  private val PreNominalWord = "[\\p{L}\\p{N}][\\p{L}\\p{N}'’-]*"

  /**
   * Pre-nominal population phrases ("graph mining researchers"): the run of whitespace-separated
   * words directly before a population noun, back to the first structural word or punctuation. Each
   * is returned with its span and its reading: a lower-case phrase that `classify` reads as a topic
   * is a topic filter, exactly like `in <topic>`; any other phrase (structural words only,
   * capitalized words, more than five words) is uninterpretable and refused (T9 D1, R9-7). A phrase
   * is never ignored, so a qualified population is never ranked unfiltered.
   */
  private def preNominalPhrases(
      q: String,
      cutAtConnectors: Boolean = false
  ): Vector[(String, Int, Int, PlainPhrase)] =
    PopulationNoun.r
      .findAllMatchIn(q)
      .flatMap { m =>
        var words = List.empty[String]
        var start = m.start
        var go = true
        while (go) {
          var j = start
          while (j > 0 && q.charAt(j - 1).isWhitespace) j -= 1
          var k = j
          while (k > 0 && !q.charAt(k - 1).isWhitespace) k -= 1
          val tok = q.substring(k, j)
          val lowerTok = tok.toLowerCase(Locale.ROOT)
          if (
            j == start || tok.isEmpty || !tok.matches(PreNominalWord) ||
            PreNominalStructural.contains(lowerTok) || tok.headOption.exists(_.isDigit) ||
            lowerTok.matches(WindowLabel) ||
            (cutAtConnectors && ReadingConnectors.contains(lowerTok))
          ) go = false
          else { words = tok :: words; start = k }
        }
        Option.when(words.nonEmpty) {
          val v = words.toVector
          val reading =
            if (
              v.size <= 5 && v.forall(_.matches("[a-z][a-z0-9-]*")) &&
              classify(v) == PlainPhrase.Topic
            ) PlainPhrase.Topic
            else PlainPhrase.Uninterpretable
          (v.mkString(" "), start, m.start, reading)
        }
      }
      .toVector

  /**
   * Prepositions that end a noun phrase and never qualify the noun after them ("information
   * regarding graph mining researchers"). Used only by the LLM-plan check ([[checkLlmPlan]], R9-9);
   * the grammar's own reading is unchanged.
   */
  private val ReadingConnectors: Set[String] = Set("regarding", "concerning", "respecting")

  /** Words that open the ranked subject of a ranking question (R9-8). */
  private val SubjectHeads: Set[String] = Set(
    "which",
    "what",
    "who",
    "whom",
    "rank",
    "list",
    "top",
    "show",
    "name",
    "give",
    "find",
    "identify",
    "tell",
    "return",
    "get"
  )

  /** Words that may stand between a subject head and the ranked subject noun (R9-8). */
  private val SubjectLead: Set[String] = SubjectHeads ++ NumberWords.keySet ++ Set(
    "please",
    "can",
    "could",
    "you",
    "me",
    "us",
    "i",
    "we",
    "are",
    "is",
    "were",
    "was",
    "be",
    "the",
    "a",
    "an",
    "most",
    "more",
    "highest",
    "best",
    "largest",
    "biggest",
    "broadest",
    "widest",
    "strongest",
    "greatest",
    "leading",
    "prolific",
    "connected",
    "of",
    "all",
    "these",
    "those",
    "ranked",
    "ranking",
    "among",
    "amongst"
  )

  private val Token = "[\\p{L}\\p{N}][\\p{L}\\p{N}'’-]*|[^\\s\\p{L}\\p{N}]"

  private def isWordToken(t: String): Boolean = t.headOption.exists(Character.isLetterOrDigit)

  /** A token as a noun: lower case, without a trailing possessive. */
  private def nounForm(t: String): String =
    t.toLowerCase(Locale.ROOT).replaceAll("(['’]s|['’])$", "")

  /**
   * R9-8 (R-P9-4 MAJOR-1; safeguard 1, T9 D1): the words of a ranking question that qualify the
   * ranked population but that the grammar did not consume. The question is read with every
   * consumed span blanked (filter phrases, including pre-nominal topics, and metric phrases; a
   * blanked span ends a run). The ranked subject is the run of non-structural words after the first
   * subject head ("which", "who", "rank", "top", "list", ...), skipping lead words (articles,
   * numbers, "most", "prolific", ...), and after every "among"; with `fromStart` the start of the
   * question is a head too when no head occurs. A subject whose first word is a recognised
   * population noun ("researchers", "researcher", ...) is the plain population. Any other subject
   * (an unrecognised noun such as "folks", or words before a noun that were not read as a filter)
   * is returned: the planner refuses the question with fixed text. This check reads only the ranked
   * subject (R-P9-6 MINOR-A, corrected in R10-1): a qualifier outside it, or one made only of
   * lexicon words after the noun, is left to [[unaccountedWords]], [[unparsedQualifiers]] and
   * [[hasQuotedOrBracketed]], and the residual limits of those checks (RAG.md section 13.11) apply.
   */
  def populationQualifiers(question: String, fromStart: Boolean): Vector[String] = {
    val qj = withoutJsonLike(Normalizer.normalize(question, Normalizer.Form.NFC))
    val (_, filterSpans, _) = filtersIn(qj)
    val q = withoutQuoted(qj)
    val toks = Token.r.findAllIn(blankMarked(q, filterSpans ++ metricSpansIn(q))).toVector
    def content(t: String): Boolean = {
      val l = t.toLowerCase(Locale.ROOT)
      isWordToken(t) && !t.head.isDigit && !PreNominalStructural.contains(l) &&
      !SubjectLead.contains(l) && !l.matches(WindowLabel)
    }
    def subjectAt(from: Int): Vector[String] = {
      def lead(t: String): Boolean = {
        val l = t.toLowerCase(Locale.ROOT)
        SubjectLead.contains(l) || !isWordToken(t) || t.head.isDigit || l.matches(WindowLabel)
      }
      val start = toks.indexWhere(t => !lead(t), from)
      if (start < 0) Vector.empty else toks.drop(start).takeWhile(content)
    }
    val firstHead = toks.indexWhere(t => SubjectHeads.contains(t.toLowerCase(Locale.ROOT)))
    val heads =
      (if (firstHead >= 0) Vector(firstHead + 1) else if (fromStart) Vector(0) else Vector.empty) ++
        toks.indices
          .filter(i => Set("among", "amongst").contains(toks(i).toLowerCase(Locale.ROOT)))
          .map(_ + 1)
    heads
      .map(subjectAt)
      .filter(_.nonEmpty)
      .flatMap { run =>
        if (PopulationNouns.contains(nounForm(run.head))) None else Some(run.mkString(" "))
      }
      .distinct
  }

  /** The spans of every metric phrase, extended to whole words ("bridg" consumes "bridges"). */
  private def metricSpansIn(q: String): Vector[(Int, Int)] = {
    def wordEnd(i: Int): Int =
      if (i < q.length && Character.isLetterOrDigit(q.charAt(i))) wordEnd(i + 1) else i
    def wordStart(i: Int): Int =
      if (i > 0 && Character.isLetterOrDigit(q.charAt(i - 1))) wordStart(i - 1) else i
    val lower = q.toLowerCase(Locale.ROOT)
    // R10-1R (F1): a bare metric noun read after "by" is consumed like any metric phrase. When
    // lower-casing changes the length the spans cannot be mapped back, so none is consumed and the
    // noun stays unaccounted (refused, never dropped).
    val bare =
      if (lower.length != q.length) Vector.empty
      else metricHits(lower).filter(_.bare).map(h => (wordStart(h.start), wordEnd(h.end)))
    MetricPatterns.flatMap((_, p) =>
      s"(?i)(?:$p)".r.findAllMatchIn(q).map(m => (wordStart(m.start), wordEnd(m.end)))
    ) ++ bare
  }

  /** `q` with every span blanked and its first character set to `|` (a blanked span ends a run). */
  private def blankMarked(q: String, spans: Vector[(Int, Int)]): String = {
    val sb = new StringBuilder(q)
    spans.filter((s, e) => e > s).foreach { (s, e) =>
      (s until e).foreach(i => sb.setCharAt(i, ' '))
      sb.setCharAt(s, '|')
    }
    sb.toString
  }

  /**
   * Words that are never accounted for by the lexicon (R9-10): negations and exclusions, which
   * would invert or narrow a filter ("researchers not in graph mining"), and `ignore`.
   */
  private val NeverAccounted: Set[String] =
    Set("no", "not", "non", "without", "except", "excluding", "other", "than", "outside", "but") ++
      Set("ignore")

  /**
   * The ranking vocabulary of the residue check (R9-10, G9-10): words a ranking question uses for
   * its verb, its metric and its structure that are not already in another word class.
   */
  private val RankingVocabulary: Set[String] = Set(
    "have",
    "has",
    "had",
    "having",
    "by",
    "coauthorship",
    "co-authorship",
    "coauthor",
    "co-author",
    "collaboration",
    "collaborations",
    "network",
    "networks",
    "paper",
    "papers",
    "publication",
    "publications",
    "published",
    "author",
    "authors",
    "team",
    "teams",
    "between",
    "bridge",
    "bridges",
    "important",
    "otherwise",
    "separate",
    "connecting",
    "them",
    "they",
    "during",
    "until",
    "before",
    "after",
    "through",
    "since",
    "number",
    "counting",
    "count",
    "information",
    "details",
    "regarding",
    "concerning",
    "respecting"
  )

  /**
   * Words accounted for only in a sentence after the first one (R9-10): a request for the evidence
   * the answer shows ("Show direct collaboration counts, shortest-path or bridge evidence,
   * representative papers, topics, institutions, and uncertainty in researcher identity
   * resolution."). In the sentence that asks for the ranking they are unaccounted.
   */
  private val OutputRequestWords: Set[String] = Set(
    "show",
    "include",
    "including",
    "direct",
    "counts",
    "shortest-path",
    "evidence",
    "representative",
    "topics",
    "institutions",
    "uncertainty",
    "identity",
    "resolution"
  )

  /**
   * Verbs that may link a ranked noun to a consumed filter phrase (R9-10): a word of this set is
   * accounted for only when the next word that is not in the set starts a consumed filter span
   * ("researchers who work on graph mining", "researchers working at Eastlake Institute").
   */
  private val FilterLinkWords: Set[String] = Set(
    "work",
    "works",
    "worked",
    "working",
    "active",
    "publishing",
    "researching",
    "specializing",
    "specialising",
    "specialized",
    "specialised",
    "based",
    "focused",
    "focusing"
  )

  /**
   * The lexicon of known words (R9-10): every word class of the grammar, minus negations. Since
   * R10-1 (L9-4, NIT-C) number words, "one" included, are known only in a limit position (directly
   * after `top` or directly before a population noun), so "with only one paper" is not accounted.
   */
  private lazy val Lexicon: Set[String] =
    (Stop ++ BadTopicStart ++ PreNominalStructural ++ SubjectLead ++ PopulationNouns ++
      NotTopicWords ++ RankingVocabulary -- NumberWords.keySet) -- NeverAccounted

  /**
   * The words known in a sentence after the first (R10-1, L9-4): connectives and question verbs,
   * the ranking vocabulary, population nouns and the evidence request words. Structural adjectives
   * and determiners ("only", "those", "largest", "community", "connected"), relative and question
   * words ("which", "who", "with") are not known there, so a second-sentence restriction ("Show
   * only those in the largest community.") is refused rather than ignored.
   */
  private lazy val LaterSentenceLexicon: Set[String] =
    (Stop ++ RankingVocabulary ++ PopulationNouns ++ OutputRequestWords + "their" -- Set(
      "which",
      "who",
      "whom",
      "whose",
      "what",
      "how",
      "where",
      "when",
      "why",
      "with"
    )) -- NeverAccounted

  /**
   * Words that name a ranking metric on their own (R10-1R, F1; G9-10): in a ranking question each
   * is accounted for only inside a consumed metric phrase ("the most papers", "by publications",
   * "with the largest author teams") or directly after a word of [[MetricNounContext]], where it is
   * not a ranking key ("only counting papers in …", "have published papers with …", "representative
   * papers"). Anywhere else it is unaccounted, so a metric the planner did not read is never
   * dropped.
   */
  private val MetricNouns: Set[String] = Set(
    "paper",
    "papers",
    "publication",
    "publications",
    "coauthor",
    "coauthors",
    "co-author",
    "co-authors",
    "collaborator",
    "collaborators",
    "team",
    "teams",
    "coreness",
    "occurrences"
  )

  /**
   * The words after which a metric noun is not a ranking key (see [[MetricNouns]]): the
   * filter-restricted wording ("only counting papers", "counting only papers"), the object of
   * publishing ("published papers with …"), the evidence request ("representative papers") and a
   * per-item unit ("coauthors per paper", where the phrase is already read as a metric).
   */
  private val MetricNounContext: Set[String] =
    Set("counting", "including", "published", "publishing", "representative", "per")

  /** True when the metric noun at token `i` stands in a [[MetricNounContext]]. */
  private def metricNounInContext(lower: Vector[String], i: Int): Boolean =
    lower.lift(i - 1).exists(MetricNounContext.contains) ||
      (lower.lift(i - 1).contains("only") &&
        lower.lift(i - 2).exists(Set("counting", "including").contains))

  /**
   * Structural words that restrict the ranked population when they stand outside a consumed span
   * (R10-1R, R1; G9-10, L9-4): pre-nominal or trailing structural adjectives and determiners
   * ("Which connected researchers …", "… and the same community") and the structural nouns of the
   * graph ("… and the largest community", "… and the largest connected component"). In a ranking
   * question each is a qualifier wherever it stands outside a metric or filter phrase
   * ([[unparsedQualifiers]]); inside one it is consumed with it ("connecting different
   * communities", "in graph mining").
   */
  private val ResidueRestrictors: Set[String] = Set(
    "connected",
    "eligible",
    "selected",
    "named",
    "listed",
    "same",
    "such",
    "these",
    "those",
    "some",
    "each",
    "any",
    "both",
    "every",
    "common",
    "community",
    "communities",
    "component",
    "components",
    "window",
    "windows",
    "graph",
    "graphs",
    "path",
    "paths",
    "hop",
    "hops",
    "year",
    "years"
  )

  /** Words that may stand between "by" and the metric phrase it introduces. */
  private val ByArticles: Set[String] = Set("the", "their", "its", "a", "an")

  /** Punctuation that ends a clause (R9-10, LLM path). */
  private val ClauseEnds: Set[String] = Set(",", ";", ":", ".", "?", "!")

  /** The spans of `value` in `q` on token boundaries, case-insensitive, whitespace-collapsed. */
  private def valueSpansIn(q: String, value: String): Vector[(Int, Int)] = {
    val words =
      Normalizer.normalize(value, Normalizer.Form.NFC).strip().split("\\s+").filter(_.nonEmpty)
    if (words.isEmpty) Vector.empty
    else
      ("(?iu)(?<![\\p{L}\\p{N}\\p{M}])" + words
        .map(java.util.regex.Pattern.quote)
        .mkString("\\s+") +
        "(?![\\p{L}\\p{N}\\p{M}])").r
        .findAllMatchIn(q)
        .map(m => (m.start, m.end))
        .toVector
  }

  /**
   * R9-10 (human decision G9-10, fail closed fully; T9-5 scenario 4): the words of a ranking
   * question that no known element consumes. This is a whole-question residue check, not a list of
   * qualifier forms. The question is read as the grammar reads it (JSON-like and double-quoted text
   * removed, T9 D2), and every consumed span is blanked: the filter phrases (`in/on/within`,
   * explicit topic, venue, institution, pre-nominal and post-nominal `from` topics), the metric
   * phrases, and on the LLM path the occurrences of the plan's name and filter values
   * (`planValues`) and the connector-cut filter reading (R9-9). Every remaining word must then be a
   * known word: a word of the grammar's word classes or of [[RankingVocabulary]] (negations
   * excluded); a year (`YYYY`, `YYYY-YYYY`) or window label; a number or number word directly after
   * `top` or directly before a population noun (the limit); a link verb directly before a consumed
   * filter span ([[FilterLinkWords]]); or, in a sentence after the first, an evidence request word
   * ([[OutputRequestWords]]). A post-nominal `from <phrase>` that is not read as a topic is never
   * accounted. Any other word is returned, wherever it occurs; the planner refuses the ranking with
   * fixed text (`QueryPlanner.UnaccountedWordsMessage`). In a sentence after the first only the
   * narrower [[LaterSentenceLexicon]] is known (R10-1). What this check guarantees (R-P9-6 MINOR-A,
   * corrected in R10-1): every word it reads is a known word, and it reads every word outside the
   * consumed spans. It does not see what a lexicon word means where it stands (positional rules:
   * [[unparsedQualifiers]]), it never reads quoted or JSON-like text (refused for a ranking by
   * [[hasQuotedOrBracketed]]), and on the LLM path it skips clauses without a population noun. So a
   * qualifier can still be dropped when it is written only with lexicon words in a position no
   * positional rule covers (RAG.md section 13.11 lists the known cases).
   *
   * With `llmReading` (an LLM ranking plan; the grammar could not read the question at all) the
   * rule applies to every clause (text between `, ; : . ? !`) that names a recognised population
   * noun: there every word must be accounted for or carried by the plan. Clauses without one are
   * the question's framing and are not read (RAG.md section 13.11 states this limit).
   */
  def unaccountedWords(
      question: String,
      planValues: Vector[String] = Vector.empty,
      llmReading: Boolean = false
  ): Vector[String] = {
    val r = residueReading(question, planValues, llmReading)
    val toks = r.toks
    val lower = r.lower
    def wordAt(i: Int): Option[String] = lower.lift(i).filter(t => isWordToken(t))
    val left = Vector.newBuilder[String]
    toks.indices.foreach { i =>
      val t = toks(i)
      if (r.read(i) && isWordToken(t)) {
        val l = nounForm(t)
        val numeric = t.head.isDigit || NumberWords.contains(l)
        val limitPosition =
          i > 0 && lower(i - 1) == "top" || wordAt(i + 1).exists(n => PopulationNouns(nounForm(n)))
        def linksToFilter: Boolean = {
          val j = toks.indexWhere(x => !FilterLinkWords.contains(x.toLowerCase(Locale.ROOT)), i)
          j >= 0 && toks(j) == "|"
        }
        // R10-1R (F1): a metric noun is known only as part of a metric phrase or in a context
        // where it is not a ranking key ([[MetricNounContext]]).
        val notKnownHere = MetricNouns.contains(l) && !metricNounInContext(lower, i)
        // R10-5R: `within`, `over` and `throughout` are known only directly before one year range
        // or window label, in the first sentence; whether that range is the plan's window is
        // decided by the accounted-implies-applied backstop ([[tokenAccount]], `Window`).
        val rangePreposition =
          r.sentence(i) == 0 && RangeOnlyTimePrepositions.contains(l) && yearRangeAt(lower, i + 1)
        val known =
          if (numeric) t.matches("\\d{4}(-\\d{4})?") || limitPosition
          else
            !notKnownHere && (
              (if (r.sentence(i) == 0) Lexicon.contains(l)
               else LaterSentenceLexicon.contains(l)) ||
                l.matches(WindowLabel) ||
                (FilterLinkWords.contains(l) && linksToFilter) ||
                rangePreposition
            )
        // R10-1R (F1): what follows "by" must be a consumed metric phrase; anything else after
        // "by" is a ranking key the planner did not read, so "by" itself is unaccounted.
        val byUnread = l == "by" && {
          var j = i + 1
          while (j < toks.size && ByArticles.contains(lower(j))) j += 1
          lower.lift(j).forall(_ != "|")
        }
        if (!known || byUnread) left += t
      }
    }
    val unreadFrom = postNominalFrom(r.q).collect { case (phrase, _, _, false) =>
      phrase.split("\\s+").toVector.filterNot(w => w.head.isDigit || w.matches(WindowLabel))
    }.flatten
    (left.result() ++ unreadFrom).distinct
  }

  /**
   * Time prepositions that the residue check knows only before one year range or window label
   * (R10-5R; RAG.md section 13.11): unlike `in` or `during` they are not lexicon words, so a single
   * year after them ("within 2018", "over 2020") and every other use stay unaccounted.
   */
  private val RangeOnlyTimePrepositions: Set[String] = Set("within", "over", "throughout")

  /** Separators of a written-out year range (`2015 to 2019`), as the time reader accepts them. */
  private val YearRangeSeparators: Set[String] = Set("-", "–", "—", "to", "through", "until")

  /**
   * True when the lower-case residue tokens at `i` are one year range or window label: `YYYY-YYYY`,
   * `wYYYY-YYYY`, or `YYYY` + a [[YearRangeSeparators]] word or dash + `YYYY` (R10-5R).
   */
  private def yearRangeAt(lower: Vector[String], i: Int): Boolean = {
    def at(j: Int): String = lower.lift(j).getOrElse("")
    at(i).matches("\\d{4}-\\d{4}") || at(i).matches(WindowLabel) ||
    (at(i).matches("\\d{4}") && YearRangeSeparators.contains(at(i + 1)) &&
      at(i + 2).matches("\\d{4}"))
  }

  /**
   * The residue reading shared by [[unaccountedWords]] and [[unparsedQualifiers]]: the tokens of
   * the question with every consumed span blanked (`|` marks a blanked span), their lower-case
   * forms, the sentence of each token, and which tokens are read (on the LLM path only the clauses
   * that name a recognised population noun; sentence ends are never read). `metricAt` marks the `|`
   * tokens that open a consumed metric phrase (R10-2R, MAJ-1), as opposed to a filter or plan value
   * span.
   */
  private final case class Residue(
      q: String,
      toks: Vector[String],
      lower: Vector[String],
      sentence: Vector[Int],
      read: Vector[Boolean],
      metricAt: Vector[Boolean]
  )

  private def residueReading(
      question: String,
      planValues: Vector[String],
      llmReading: Boolean
  ): Residue = {
    val qj = withoutJsonLike(Normalizer.normalize(question, Normalizer.Form.NFC))
    val filterSpans = filtersIn(qj, postNominal = true)._2 ++
      (if (llmReading) filtersIn(qj, cutAtConnectors = true, postNominal = true)._2
       else Vector.empty)
    val q = withoutQuoted(qj)
    val metricSpans = metricSpansIn(q)
    val spans = filterSpans ++ metricSpans ++ planValues.flatMap(valueSpansIn(q, _))
    val matches = Token.r.findAllMatchIn(blankMarked(q, spans)).toVector
    val toks = matches.map(_.matched)
    val metricStarts = metricSpans.filter((s, e) => e > s).map(_._1).toSet
    val metricAt = matches.map(m => m.matched == "|" && metricStarts.contains(m.start))
    val sentenceEnds = Set(".", "?", "!")
    // On the LLM path only the clauses that name the ranked population are read (see above).
    val clauseOf = toks.scanLeft(0)((c, t) => if (ClauseEnds.contains(t)) c + 1 else c).tail
    val populationClauses = toks.indices
      .filter(i => isWordToken(toks(i)) && PopulationNouns.contains(nounForm(toks(i))))
      .map(clauseOf)
      .toSet
    // The sentence of a token: the number of sentence ends before it.
    val sentence = toks.scanLeft(0)((c, t) => if (sentenceEnds.contains(t)) c + 1 else c).init
    val read = toks.indices.map { i =>
      !sentenceEnds.contains(toks(i)) && (!llmReading || populationClauses.contains(clauseOf(i)))
    }.toVector
    Residue(q, toks, toks.map(_.toLowerCase(Locale.ROOT)), sentence, read, metricAt)
  }

  /** Words that may stand between `with` or `among` and what they introduce (R10-1, L9-4). */
  private val QualifierLead: Set[String] =
    Set("the", "a", "an", "all", "most", "more", "highest", "best", "greatest", "leading")

  /** Copulas and ranking verbs that make a relative clause a qualifier ("who are …", R10-1). */
  private val RelativeCopulas: Set[String] = Set(
    "are",
    "is",
    "were",
    "was",
    "be",
    "been",
    "belong",
    "belongs",
    "rank",
    "ranks",
    "ranked",
    "appear",
    "appears",
    "fall",
    "falls",
    "count",
    "counted",
    "qualify",
    "qualifies"
  )

  /**
   * R10-1 (L9-4, R-P9-5 MAJOR-1 and NIT-C; G9-10, G9-11): structural lexicon words of a ranking
   * question outside the positions G9-10 names. The residue check ([[unaccountedWords]]) accepts a
   * word of the lexicon wherever it stands, so a qualifier made only of lexicon words ("in the
   * largest community", "with only one paper", "who are among the top 10 by publications") was
   * absorbed and the ranking returned unfiltered. This check reads the same blanked tokens (every
   * consumed filter, metric and plan-value span is `|`) and returns the word that opens each
   * qualifier it finds, wherever it stands:
   *
   *   - `in`, `on` or `within` not consumed as a filter phrase, followed by a generic or structural
   *     word ([[BadTopicStart]], [[NotTopicWords]]: "in the …", "in one/each/any …", "in their …",
   *     "in communities"). Allowed: a year or window label after it ("in 2020"), and `in terms of`
   *     directly before a metric phrase.
   *   - `with` not directly followed (after `the`, `most`, …) by a consumed span: "with only one
   *     paper" is a qualifier; "with the largest teams" is a metric phrase (and two metrics in one
   *     clause are refused by the metric rule, [[rankingMetricOf]]).
   *   - `among` or `amongst` not followed (after `the`, `all`) by a consumed span or a recognised
   *     population noun ("among the top 10 …", "among those …").
   *   - a relative clause on a population noun that opens with a copula or a ranking verb ("who are
   *     …", "that are …", "which rank …").
   *   - `only` other than in the filter-restricted wording "only counting", "only including",
   *     "counting only".
   *
   * A sentence after the first is read with the narrower [[LaterSentenceLexicon]] in
   * [[unaccountedWords]] ("Show only those …"). The planner refuses a ranking with any returned
   * word (fixed text `QueryPlanner.PopulationQualifierMessage`; the words are not repeated).
   */
  def unparsedQualifiers(
      question: String,
      planValues: Vector[String] = Vector.empty,
      llmReading: Boolean = false
  ): Vector[String] = {
    val r = residueReading(question, planValues, llmReading)
    val toks = r.toks
    val lower = r.lower
    def at(i: Int): String = lower.lift(i).getOrElse("")
    def skip(i: Int, words: Set[String], numbers: Boolean = false): Int = {
      var j = i
      while (
        j < toks.size && (words.contains(lower(j)) || (numbers && numberValue(lower(j)).isDefined))
      ) j += 1
      j
    }
    def afterLead(i: Int): Int = skip(i, QualifierLead)
    def isPopulation(i: Int): Boolean =
      toks.lift(i).exists(t => isWordToken(t) && PopulationNouns.contains(nounForm(t)))
    def isYear(i: Int): Boolean = at(i).matches("\\d{4}(?:-\\d{4})?") || at(i).matches(WindowLabel)
    def spanAt(i: Int): Boolean = at(i) == "|"
    def metricAt(i: Int): Boolean = r.metricAt.lift(i).contains(true)
    // A consumed filter or plan-value span (not a metric phrase).
    def filterSpanAt(i: Int): Boolean = spanAt(i) && !metricAt(i)
    // True when the article at `i` (after any further articles) follows a preposition.
    def governedByPreposition(i: Int): Boolean = {
      var j = i - 1
      while (j >= 0 && Articles.contains(lower(j))) j -= 1
      j >= 0 && Prepositions.contains(lower(j))
    }
    toks.indices
      .filter(i => r.read(i) && isWordToken(toks(i)))
      .flatMap { i =>
        val l = lower(i)
        val next = at(i + 1)
        val opens = l match {
          case "who" | "that" | "which" | "whom" =>
            isPopulation(i - 1) && RelativeCopulas.contains(next)
          case "only" =>
            !(Set("counting", "including").contains(next) || at(i - 1) == "counting")
          // R10-2R (MAJ-1): `top`/`leading` with a number is a limit only in the limit position,
          // directly before the population noun and not after a preposition ([[limitAt]]).
          case "top" | "leading" if numberValue(next).isDefined =>
            !limitAt(lower, i + 1, j => spanAt(j) && !metricAt(j))
          // R10-1R (R1): a structural adjective, determiner or graph noun outside every
          // consumed span ("Which connected researchers …", "… and the largest community").
          case w if ResidueRestrictors.contains(w) => true
          // R10-2R (MAJ-1, G9-10): every preposition outside a consumed span opens a qualifier,
          // unless it stands in a position of the allowlist (RAG.md section 13.11).
          case w if Prepositions.contains(w) =>
            val allowed = w match {
              case _ if TimePrepositions.contains(w) && isYear(i + 1) => true
              case "to" => isYear(i + 1) && (isYear(i - 1) || at(i - 1) == "up")
              case "in" =>
                (next == "terms" && at(i + 2) == "of" && spanAt(i + 3)) ||
                (r.sentence(i) > 0 && at(i - 1) == "uncertainty" &&
                  Vector(at(i + 1), at(i + 2), at(i + 3)) ==
                  Vector("researcher", "identity", "resolution"))
              case "of" =>
                next == "them" || (at(i - 1) == "terms" && at(i - 2) == "in" && spanAt(i + 1))
              case "per" => true
              case "by" => spanAt(skip(i + 1, ByArticles))
              // R10-3R (D1): lead words (`most`, `best`, `leading`, …) only before a consumed
              // metric phrase ("with the most distinct coauthors"); a filter or plan-value span
              // only after bare articles, so "with the leading <topic> researchers" is refused.
              case "with" =>
                metricAt(afterLead(i + 1)) || filterSpanAt(skip(i + 1, Articles))
              case "for" => metricAt(afterLead(i + 1))
              // R10-3R (D1): `among` + optional `all`/`the` + the bare population noun or a
              // consumed filter span, and nothing else: any word between them ("leading",
              // "best", "senior", "top", an unlisted adjective) makes `among` a qualifier.
              case "among" | "amongst" =>
                val j = skip(i + 1, AmongArticles)
                filterSpanAt(j) || isPopulation(j)
              case _ => false
            }
            !allowed
          // R10-2R (MAJ-1): a determiner outside a consumed span opens a qualifier, except an
          // article (`the`, `a`, `an`, `all`) that leads only to a consumed span or the
          // population noun ("the most distinct coauthors", "the top 3 researchers"), and a
          // possessive directly after `by` before a consumed span ("by their publications").
          // R10-3R (D1): lead words and a number between the article and its noun are accepted
          // only before a consumed metric phrase, or in the ranked subject (an article not
          // governed by a preposition: "Who are the top 5 researchers …"). After a preposition
          // ("among all leading researchers", "with the best <topic> researchers") an unconsumed
          // modifier is never silently accepted.
          case w if Articles.contains(w) =>
            val j = skip(i + 1, ArticleLead, numbers = true)
            val bare = skip(i + 1, Articles)
            !(metricAt(j) ||
              ((spanAt(j) || isPopulation(j)) && (j == bare || !governedByPreposition(i))))
          case w if Possessives.contains(w) => !(at(i - 1) == "by" && spanAt(i + 1))
          case w if OtherDeterminers.contains(w) => true
          case _ => false
        }
        Option.when(opens)(toks(i))
      }
      .toVector
      .distinct
  }

  /**
   * Prepositions (R10-2R, MAJ-1; G9-10). In a ranking question each one outside a consumed span
   * opens a qualifier unless it stands in an allowlisted position ([[unparsedQualifiers]]).
   */
  private val Prepositions: Set[String] = Set(
    "about",
    "above",
    "across",
    "after",
    "against",
    "along",
    "alongside",
    "amid",
    "amidst",
    "among",
    "amongst",
    "around",
    "as",
    "at",
    "atop",
    "before",
    "behind",
    "below",
    "beneath",
    "beside",
    "besides",
    "between",
    "beyond",
    "by",
    "concerning",
    "despite",
    "during",
    "except",
    "excluding",
    "for",
    "from",
    "in",
    "inside",
    "into",
    "like",
    "near",
    "of",
    "off",
    "on",
    "onto",
    "outside",
    "over",
    "past",
    "per",
    "regarding",
    "respecting",
    "since",
    "than",
    "through",
    "throughout",
    "till",
    "to",
    "toward",
    "towards",
    "under",
    "underneath",
    "unlike",
    "until",
    "upon",
    "versus",
    "via",
    "vs",
    "with",
    "within",
    "without"
  )

  /** Prepositions allowed directly before a year, year range or window label (R10-2R, MAJ-1). */
  private val TimePrepositions: Set[String] = Set(
    "since",
    "from",
    "before",
    "after",
    "until",
    "till",
    "through",
    "throughout",
    "between",
    "in",
    "during",
    "within",
    "over"
  )

  /** Articles allowed when they lead only to a consumed span or the population noun. */
  private val Articles: Set[String] = Set("the", "a", "an", "all")

  /** The only words allowed between `among` and its noun or filter span (R10-3R, D1). */
  private val AmongArticles: Set[String] = Set("the", "all")

  /** Words that may stand between an article and what it introduces (R10-2R, MAJ-1). */
  private val ArticleLead: Set[String] = QualifierLead ++ Set(
    "top",
    "largest",
    "biggest",
    "broadest",
    "widest",
    "strongest",
    "prolific"
  )

  /** Possessive determiners: allowed only directly after `by` (R10-2R, MAJ-1). */
  private val Possessives: Set[String] = Set("our", "my", "your", "their", "his", "her", "its")

  /** Determiners that always open a qualifier outside a consumed span (R10-2R, MAJ-1). */
  private val OtherDeterminers: Set[String] = Set(
    "this",
    "these",
    "those",
    "some",
    "any",
    "each",
    "every",
    "both",
    "no",
    "such",
    "same",
    "other",
    "another",
    "either",
    "neither",
    "several",
    "few"
  )

  /** The value of a limit token: 1 to 4 digits, or a number word. */
  private def numberValue(t: String): Option[Int] =
    if (t.matches("\\d{1,4}")) t.toIntOption else NumberWords.get(t)

  /**
   * True when the lower-case token `i` of `lower` is a ranking limit (R10-2R, MAJ-1): a number
   * directly before a recognised population noun ("3 researchers", "the top five authors"), and not
   * after a preposition (`top`, `leading` and `the` before the number are skipped first: "from the
   * top 5 authors" is not a limit). A consumed filter span (a pre-nominal topic) may stand between
   * the number and the noun ("top 5 graph mining scientists"): `filterSpanAt(j)` tells whether the
   * `|` token `j` is one.
   */
  private def limitAt(
      lower: Vector[String],
      i: Int,
      filterSpanAt: Int => Boolean
  ): Boolean = {
    def population(j: Int) =
      lower.lift(j).exists(n => isWordToken(n) && PopulationNouns.contains(nounForm(n)))
    lower.lift(i).flatMap(numberValue).isDefined &&
    (population(i + 1) ||
      (lower.lift(i + 1).contains("|") && filterSpanAt(i + 1) && population(i + 2))) && {
      var j = i - 1
      while (j >= 0 && Set("top", "leading", "the").contains(lower(j))) j -= 1
      !(j >= 0 && Prepositions.contains(lower(j)))
    }
  }

  /**
   * The question with JSON-like text removed (T9 D2): every bracketed span (`{…}` or `[…]`, nested,
   * string-aware, unclosed spans run to the end) is blanked, so text shaped like a plan or a query
   * never contributes names, filters, years or keywords.
   */
  def withoutJsonLike(q: String): String = {
    val sb = new StringBuilder(q)
    var depth = 0
    var inString = false
    var escaped = false
    q.indices.foreach { i =>
      val c = q.charAt(i)
      if (depth == 0) {
        if (c == '{' || c == '[') { depth = 1; sb.setCharAt(i, ' ') }
      } else {
        if (inString) {
          if (escaped) escaped = false
          else if (c == '\\') escaped = true
          else if (c == '"') inString = false
        } else if (c == '"') inString = true
        else if (c == '{' || c == '[') depth += 1
        else if (c == '}' || c == ']') depth -= 1
        sb.setCharAt(i, ' ')
      }
    }
    sb.toString
  }

  private val Quoted = "[\"“][^\"”]*[\"”]"

  /** Blank double-quoted text (T9 D2): quoted text is never a name, a keyword or a year. */
  def withoutQuoted(q: String): String =
    Quoted.r.replaceAllIn(q, m => " " * m.matched.length)

  private def dataOnly(q: String): String = withoutQuoted(withoutJsonLike(q))

  /** Double quotes, guillemets and brackets (R10-1, L9-5). */
  private val QuoteOrBracketChars: Set[Char] =
    Set('"', '“', '”', '„', '‟', '«', '»', '[', ']', '{', '}', '(', ')')

  /** Pairs that enclose only whitespace ("()", `""`): no text, so nothing is hidden in them. */
  private val EmptyPairs = "\\(\\s*\\)|\\[\\s*\\]|\\{\\s*\\}|\"\\s*\"|“\\s*”|«\\s*»".r

  private val SingleQuotes: Set[Char] = Set('\'', '‘', '’')

  /**
   * True when `question` holds non-empty quoted or bracketed text (R10-1, L9-5; G9-11, D10-D7): a
   * double quote, guillemet or bracket (`[ ] ( ) { }`) that does not belong to a pair enclosing
   * only whitespace (an unclosed one counts: its text runs to the end), or a single-quoted span (a
   * straight or typographic single quote at the start of a word, and a later one at the end of a
   * word, with text between them). An apostrophe inside or at the end of a word ("researcher's",
   * "researchers'") opens no span. The grammar never reads such text (T9 D2), so a ranking question
   * that holds any is refused rather than answered without what the text may qualify.
   */
  def hasQuotedOrBracketed(question: String): Boolean = {
    val q = EmptyPairs.replaceAllIn(Normalizer.normalize(question, Normalizer.Form.NFC), " ")
    def wordChar(i: Int) = i >= 0 && i < q.length && Character.isLetterOrDigit(q.charAt(i))
    def space(i: Int) = i < 0 || i >= q.length || q.charAt(i).isWhitespace
    val openers =
      q.indices.filter(i => SingleQuotes.contains(q.charAt(i)) && !wordChar(i - 1) && !space(i + 1))
    q.exists(QuoteOrBracketChars.contains) || openers.exists { i =>
      (i + 2 until q.length).exists(j =>
        SingleQuotes.contains(q.charAt(j)) && !space(j - 1) && !wordChar(j + 1) &&
          q.substring(i + 1, j).exists(c => !c.isWhitespace)
      )
    }
  }

  /**
   * Topic, venue and institution texts with the spans they occupied in the question, and the
   * pre-nominal topic phrases that could not be applied because the question already has a
   * different topic (reported as not applied, so the question is refused; R9-7).
   */
  private def filtersIn(
      q: String,
      cutAtConnectors: Boolean = false,
      postNominal: Boolean = false
  ): (Map[String, String], Vector[(Int, Int)], Vector[String]) = {
    val r = filterReading(q, cutAtConnectors, postNominal)
    (r.filters, r.spans, r.conflicts)
  }

  /**
   * The grammar's filter reading of `q` ([[filtersIn]]). `keyed` holds each filter text the grammar
   * read with its plan parameter key and the span it occupies (R10-4R): the
   * accounted-implies-applied check ([[tokenAccount]]) consumes a span only when the plan applies
   * that key and text.
   */
  private final case class FilterReading(
      filters: Map[String, String],
      spans: Vector[(Int, Int)],
      conflicts: Vector[String],
      keyed: Vector[(String, String, Int, Int)]
  )

  private def filterReading(
      q: String,
      cutAtConnectors: Boolean,
      postNominal: Boolean
  ): FilterReading = {
    val out = Map.newBuilder[String, String]
    val spans = Vector.newBuilder[(Int, Int)]
    val keyed = Vector.newBuilder[(String, String, Int, Int)]
    val venue = find(
      "(?i)\\b(?:published\\s+(?:in|at)|at\\s+the\\s+venue|in\\s+the\\s+venue|venue)\\s+\"?([^\",.?;!]+?)\"?" +
        FilterEnd,
      q
    )
    venue.foreach { (v, s, e) =>
      cleanText(v).foreach { c => out += K.Venue -> c; keyed += ((K.Venue, c, s, e)) }
      spans += ((s, e))
    }
    val inst = find(
      "\\b(?:affiliated\\s+with|at\\s+the\\s+institution|at)\\s+(?:the\\s+)?" +
        "([A-Z][\\p{L}&'’.-]*(?:\\s+(?:of|for|and|[A-Z][\\p{L}&'’.-]*))*)" + FilterEnd,
      q
    ).filter((_, s, _) => !venue.exists((_, vs, ve) => s >= vs && s < ve))
    inst.foreach { (v, s, e) =>
      cleanText(v).foreach { c => out += K.Institution -> c; keyed += ((K.Institution, c, s, e)) }
      spans += ((s, e))
    }
    val topicExplicit = find(
      "(?i)\\b(?:in|on|about|within)\\s+(?:the\\s+)?(?:topic|field|area|research\\s+area)\\s+" +
        "(?:of\\s+)?\"?([^\",.?;!]+?)\"?" + FilterEnd,
      q
    )
    // The first plain phrase that reads as a topic; quoted text is never a plain topic.
    val topicPlain = PlainTopic.r
      .findAllMatchIn(withoutQuoted(q))
      .map(m => (m.group(1), m.start, m.end))
      .find((t, _, _) => classify(t.split("\\s+").toVector) == PlainPhrase.Topic)
    val inTopic = topicExplicit.orElse(topicPlain).flatMap { (v, s, e) =>
      spans += ((s, e))
      cleanText(v).map { c => keyed += ((K.Topic, c, s, e)); c }
    }
    inTopic.foreach(out += K.Topic -> _)
    // A pre-nominal population phrase ("graph mining researchers") is a topic filter read exactly
    // like `in <topic>` (R9-7). It is never dropped: a second, different topic is reported.
    val conflicts = Vector.newBuilder[String]
    // R9-10: in a ranking question a post-nominal `from <topic>` ("researchers from graph mining")
    // is read in the same way, after the pre-nominal phrases.
    val nominalTopics =
      preNominalPhrases(withoutQuoted(q), cutAtConnectors)
        .collect { case (t, s, e, PlainPhrase.Topic) => (t, s, e) } ++
        (if (postNominal)
           postNominalFrom(withoutQuoted(q)).collect { case (t, s, e, true) => (t, s, e) }
         else Vector.empty)
    nominalTopics
      .foldLeft(inTopic) { case (seen, (t, s, e)) =>
        cleanText(t) match {
          case Some(v) if seen.isEmpty =>
            out += K.Topic -> v; spans += ((s, e)); keyed += ((K.Topic, v, s, e)); Some(v)
          case Some(v) if seen.exists(_.equalsIgnoreCase(v)) =>
            spans += ((s, e)); keyed += ((K.Topic, v, s, e)); seen
          case Some(v) =>
            conflicts += s"${K.Topic}=$v"; spans += ((s, e)); keyed += ((K.Topic, v, s, e)); seen
          case None => seen
        }
      }
    FilterReading(out.result(), spans.result(), conflicts.result(), keyed.result())
  }

  private def blank(q: String, spans: Vector[(Int, Int)]): String = {
    val sb = new StringBuilder(q)
    spans.foreach((s, e) => (s until e).foreach(i => sb.setCharAt(i, ' ')))
    sb.toString
  }

  private val NameToken = "(?:[A-Z][\\p{L}'’-]+|[A-Z]\\.)"

  /**
   * Researcher names: sequences of at least two capitalized words (initials and particles allowed),
   * with leading question words removed. All-caps tokens are never names. A trailing possessive is
   * dropped. Double-quoted and JSON-like text is never a name (T9 D2).
   */
  def namesIn(q0: String): Vector[String] = {
    val q = dataOnly(q0)
    val seq = s"$NameToken(?:\\s+(?:$NameToken|${Particles.mkString("|")}))*".r
    val caps = seq
      .findAllMatchIn(q)
      .map(_.matched)
      .toVector
      .flatMap { s =>
        val toks = s
          .split("\\s+")
          .toVector
          .map(_.replaceAll("['’]s$", ""))
          .dropWhile(t => Stop.contains(t.toLowerCase(Locale.ROOT)))
        val trimmed = toks.reverse.dropWhile(t => Particles.contains(t)).reverse
        val allCaps = trimmed.exists(t => t.length > 2 && t == t.toUpperCase(Locale.ROOT))
        val caps = trimmed.count(t => t.headOption.exists(_.isUpper))
        Option.when(caps >= 2 && !allCaps)(trimmed.mkString(" "))
      }
    caps.flatMap(cleanText).distinct
  }

  private val YearRange = "(\\d{4})\\s*(?:-|–|—|to|through|until)\\s*(\\d{4})"

  /** Years and window labels: (start, end, fromWindow, toWindow, spans). */
  private def yearsIn(q: String): (Option[Int], Option[Int], Option[String], Option[String]) = {
    val lower = q.toLowerCase(Locale.ROOT)
    val labels = "\\bw(\\d{4})-(\\d{4})\\b".r
      .findAllMatchIn(lower)
      .map(m => s"w${m.group(1)}-${m.group(2)}")
      .toVector
    val ranges =
      YearRange.r.findAllMatchIn(lower).map(m => s"w${m.group(1)}-${m.group(2)}").toVector
    val windows = (labels ++ ranges).distinct
    if (windows.size >= 2) (None, None, Some(windows(0)), Some(windows(1)))
    else {
      def y(re: String) = re.r.findFirstMatchIn(lower).map(_.group(1).toInt)
      val between = "\\b(?:between|from)\\s+(\\d{4})\\s+(?:and|to|until|through)\\s+(\\d{4})".r
        .findFirstMatchIn(lower)
        .map(m => (m.group(1).toInt, m.group(2).toInt))
      val range = between.orElse(
        windows.headOption.flatMap(l =>
          TimeWindow.parse(l).toOption.map(t => (t.startYear, t.endYear))
        )
      )
      range match {
        case Some((s, e)) => (Some(s), Some(e), None, None)
        case None =>
          val since = y("\\b(?:since|from|starting(?:\\s+in)?)\\s+(\\d{4})\\b")
            .orElse(y("\\bafter\\s+(\\d{4})\\b").map(_ + 1))
          val until = y("\\b(?:until|up\\s+to|through)\\s+(\\d{4})\\b")
            .orElse(y("\\bbefore\\s+(\\d{4})\\b").map(_ - 1))
          val in = y("\\bin\\s+(\\d{4})\\b")
          (since, until) match {
            case (None, None) => (in, in, None, None)
            case other => (other._1, other._2, None, None)
          }
      }
    }
  }

  /**
   * The ranking limit the question states (R10-2R, MAJ-1): the first number in the limit position
   * ([[limitAt]]: directly before a recognised population noun, not after a preposition). `top` or
   * `leading` with a number anywhere else is not a limit (and a ranking with it is refused by
   * [[unparsedQualifiers]]). `q` is read with its consumed filter spans (`filterSpans`) marked, so
   * a pre-nominal topic may stand between the number and the noun.
   */
  private def limitIn(q: String, filterSpans: Vector[(Int, Int)]): Option[Int] = {
    val toks =
      Token.r.findAllIn(blankMarked(q, filterSpans)).toVector.map(_.toLowerCase(Locale.ROOT))
    toks.indices.find(i => limitAt(toks, i, j => toks(j) == "|")).flatMap(i => numberValue(toks(i)))
  }

  private def hopsIn(lower: String): Option[Int] =
    "\\bwithin\\s+(\\d)\\s+hops?\\b".r.findFirstMatchIn(lower).map(_.group(1).toInt)

  private def has(lower: String, re: String): Boolean = re.r.findFirstIn(lower).isDefined

  /** Wording that asks for a metric restricted to a filter (decision S3, limitation L9-1). */
  private val RestrictedWording: String =
    "only\\s+(counting|including)|counting\\s+only|restricted\\s+to|limited\\s+to|" +
      "(papers|publications|works)\\s+(in|on|about)\\s+(the\\s+)?(topic|venue|field)"

  /** True when the question uses the filter-restricted wording (S3), as the grammar reads it. */
  def hasRestrictedWording(question: String): Boolean =
    has(
      dataOnly(Normalizer.normalize(question, Normalizer.Form.NFC)).toLowerCase(Locale.ROOT),
      RestrictedWording
    )

  /** Ranking words: superlatives and `rank` forms that ask for an order (R10-3R, D2). */
  private val RankingMarker: String =
    "\\b(?:most|highest|largest|broadest|strongest|greatest|biggest|widest|best|top|leading|" +
      "rank|ranks|ranked|ranking)\\b"

  /**
   * The ranking openers of the grammar (R10-3R, D2), read on the lower-case question as the grammar
   * reads it: `which`/`what` followed, within at most four words, by a population noun ("Which
   * researchers …", "Which 3 graph mining researchers …"); `who` + a verb + a superlative ("Who has
   * the highest …", "Who are the top …"); `top`/`leading` followed, within at most four words, by a
   * population noun; or a `rank` form together with a population noun.
   */
  private lazy val RankingOpeners: Vector[String] = {
    val gap = "(?:[\\p{L}\\p{N}'’-]+\\s+){0,4}?"
    Vector(
      s"\\b(?:which|what)\\s+$gap$PopulationNoun",
      s"\\bwho\\s+(?:has|have|had|is|are|was|were)\\s+(?:the\\s+)?$RankingMarker",
      s"\\b(?:top|leading)\\s+$gap$PopulationNoun"
    )
  }

  /**
   * True when the question is in ranking form (R10-3R, D2; G9-10): it asks for an order of
   * researchers (a ranking word, [[RankingMarker]]) with one of the grammar's ranking openers
   * ([[RankingOpeners]]), or a `rank` form beside a population noun. Such a question is answered
   * only by a ranking plan with every content word consumed; any other plan (for example the own
   * count of a researcher named in a qualifier, "… among researchers like <name>") is refused.
   */
  def isRankingForm(question: String): Boolean = {
    val lower =
      dataOnly(Normalizer.normalize(question, Normalizer.Form.NFC)).toLowerCase(Locale.ROOT)
    has(lower, RankingMarker) && (
      RankingOpeners.exists(has(lower, _)) ||
        (has(lower, "\\b(?:rank|ranks|ranked|ranking)\\b") && has(lower, PopulationNoun))
    )
  }

  /** The filter parameter keys of a plan step. */
  val FilterKeys: Vector[String] = Vector(K.Institution, K.Topic, K.Venue)

  /**
   * The D1 protections applied to a plan the LLM planner proposed (review R-P9 m1). Only the
   * ranking step's filter is applied by the workflow, so every filter on another step, and every
   * filter after the first on the ranking step, is reported as not applied (the planner then
   * refuses the question). The filter-restricted flag is computed here from the plan and the
   * question, exactly as for a grammar plan; the model's own flag is never used.
   */
  def checkLlmPlan(question: String, p: Parsed): Parsed = {
    val lower =
      dataOnly(Normalizer.normalize(question, Normalizer.Form.NFC)).toLowerCase(Locale.ROOT)
    val unapplied = p.steps.flatMap { s =>
      val fs = FilterKeys.filter(s.parameters.contains).map(k => s"$k=${s.parameters(k)}")
      if (s.operation == Op.ResearcherRanking) fs.drop(1) else fs
    }
    val hasFilter = p.steps.exists(s => FilterKeys.exists(s.parameters.contains))
    val hasName = p.steps.exists(s =>
      s.parameters.contains(K.ResearcherName) || s.parameters.contains(K.SecondResearcherName)
    )
    // R9-8 MINOR-1: every filter the grammar reads in the question (an in-form or a pre-nominal
    // topic, a venue, an institution) must be carried by the ranking step, with the same text;
    // a second pre-nominal topic can never be carried. Otherwise the plan is refused.
    // R9-9: the question's filters are read twice, as the grammar reads them and with pre-nominal
    // phrases cut at a connector preposition ("information regarding graph mining researchers"
    // states the topic "graph mining"). A plan is accepted when it carries every filter of either
    // reading with the same key and text; a plan that omits the filter or carries another text
    // (for example a part of it) matches neither reading and is refused.
    val ranking = p.steps.find(_.operation == Op.ResearcherRanking)
    val normalized = withoutJsonLike(Normalizer.normalize(question, Normalizer.Form.NFC))
    def missingIn(reading: (Map[String, String], Vector[(Int, Int)], Vector[String])): Int =
      ranking.fold(0) { r =>
        val (questionFilters, _, topicConflicts) = reading
        questionFilters.count((k, v) =>
          !r.parameters.get(k).exists(x => matchForm(x) == matchForm(v))
        ) +
          topicConflicts.size
      }
    val missing = math.min(
      missingIn(filtersIn(normalized, postNominal = true)),
      missingIn(filtersIn(normalized, cutAtConnectors = true, postNominal = true))
    )
    p.copy(
      requiresFilterRestrictedMetric = hasFilter && (hasName || has(lower, RestrictedWording)),
      unappliedFilters = unapplied,
      ungroundedMentions = ungroundedMentions(question, p.steps),
      missingQuestionFilters = missing,
      // R9-8 MAJOR-1 on the LLM path: an unfiltered ranking plan for a question whose ranked
      // subject is qualified is refused. A ranking step that carries a filter (grounded in the
      // question, MINOR-A) already applies the one supported filter.
      populationQualifiers =
        if (ranking.exists(r => !FilterKeys.exists(r.parameters.contains)))
          populationQualifiers(question, fromStart = false)
        else Vector.empty,
      // R9-10 (G9-10) on the LLM path: every word of the question must be accounted for, where
      // the plan's own name and filter values (grounded in the question, MINOR-A) count as
      // consumed; a qualifier the plan does not carry stays unaccounted and is refused.
      unaccountedWords =
        if (ranking.isDefined)
          unaccountedWords(
            question,
            p.steps.flatMap(s => MentionKeys.flatMap(s.parameters.get)),
            llmReading = true
          )
        else Vector.empty,
      // R10-1 (L9-4, L9-5) on the LLM path: the same two ranking gates as for a grammar plan.
      quotedOrBracketed = ranking.isDefined && hasQuotedOrBracketed(question),
      unparsedQualifiers =
        if (ranking.isDefined)
          unparsedQualifiers(
            question,
            p.steps.flatMap(s => MentionKeys.flatMap(s.parameters.get)),
            llmReading = true
          )
        else Vector.empty
    )
  }

  /** The plan parameters whose values are text taken from the question (R-P9-3 MINOR-A). */
  val MentionKeys: Vector[String] =
    Vector(K.ResearcherName, K.SecondResearcherName, K.Topic, K.Venue, K.Institution)

  /**
   * How many name and filter values of `steps` do not occur in `question` (R-P9-3 MINOR-A). A value
   * occurs when, after the grammar's normalization of the question (NFC, JSON-like and
   * double-quoted text blanked, lower case) and the same NFC and lower case of the value, with
   * whitespace collapsed on both sides, it is found on token boundaries: the characters around the
   * match are not letters, digits or combining marks. So "Alice Archer" occurs in "… alice archer's
   * …" but not in "… Alice Archerson …".
   */
  def ungroundedMentions(question: String, steps: Vector[QueryStep]): Int =
    steps.flatMap(s => MentionKeys.flatMap(s.parameters.get)).count(v => !occursIn(question, v))

  private def matchForm(s: String): String =
    Normalizer
      .normalize(s, Normalizer.Form.NFC)
      .toLowerCase(Locale.ROOT)
      .split("\\s+")
      .filter(_.nonEmpty)
      .mkString(" ")

  private def wordChar(c: Char): Boolean =
    Character.isLetterOrDigit(c) || {
      val t = Character.getType(c)
      t == Character.NON_SPACING_MARK || t == Character.COMBINING_SPACING_MARK ||
      t == Character.ENCLOSING_MARK
    }

  /** True when `value` occurs in `question` on token boundaries (see [[ungroundedMentions]]). */
  def occursIn(question: String, value: String): Boolean = {
    val q = matchForm(dataOnly(Normalizer.normalize(question, Normalizer.Form.NFC)))
    val v = matchForm(value)
    v.nonEmpty && Iterator
      .iterate(q.indexOf(v))(i => q.indexOf(v, i + 1))
      .takeWhile(_ >= 0)
      .exists { i =>
        val end = i + v.length
        (i == 0 || !wordChar(q.charAt(i - 1))) && (end == q.length || !wordChar(q.charAt(end)))
      }
  }

  // ---- R10-4R (G9-10, L9-4): "accounted implies applied", the backstop after plan assembly ----

  /**
   * What consumed one token of a ranking question (R10-4R; RAG.md section 13.15). A token is
   * accounted only by (a) a span of a plan element that the final plan contains (`Metric`,
   * `Filter`, `Window`, `Limit`, `Population`, `Name`, `OutputRequest`), or (b) a semantically
   * empty function word in an admitted position (`FunctionWord`). Any other token is `Unaccounted`,
   * and the planner refuses the ranking.
   */
  enum TokenRole {
    case Metric, Filter, Window, Limit, Population, Name, OutputRequest, FunctionWord, Unaccounted
  }

  /** A pattern that must end exactly where the span it extends begins. */
  private def endingAt(p: String): scala.util.matching.Regex = ("(?:" + p + ")$").r

  /** Superlative leads consumed only directly before a consumed metric phrase (R10-4R). */
  private val SuperlativeLeads: String =
    "most|more|highest|largest|greatest|best|biggest|strongest|broadest|widest"

  /**
   * Heads consumed with the metric phrase they introduce (R10-4R): a superlative lead, `by` (with
   * an article or possessive), `in terms of`, `with` and `for` (with an article). Each only
   * directly before the metric phrase, so the word cannot introduce anything else.
   */
  private val MetricHeads: Vector[scala.util.matching.Regex] = Vector(
    s"\\b(?:$SuperlativeLeads)\\s+",
    "\\bby\\s+(?:(?:the|their|its|a|an)\\s+)?",
    "\\bin\\s+terms\\s+of\\s+(?:the\\s+)?",
    "\\bwith\\s+(?:(?:the|a|an)\\s+)?",
    "\\bfor\\s+(?:the\\s+)?"
  ).map(endingAt)

  /** The team-size wording "published papers with the largest author teams" (R10-4R). */
  private val TeamHead =
    endingAt("\\b(?:published\\s+)?(?:papers|publications|works)\\s+with\\s+(?:the\\s+)?")

  /** The bridge wording "most important for connecting … communities" (R10-4R). */
  private val BridgeHead = endingAt("\\b(?:(?:most|more)\\s+)?important\\s+for\\s+")

  /**
   * The nouns that complete a breadth superlative ("the broadest coauthorship networks", "the
   * broadest collaborations"): consumed only directly after a DISTINCT_COAUTHOR_COUNT phrase.
   */
  private val BreadthTail =
    ("^\\s+(?:(?:coauthorship|co-authorship|collaboration)\\s+networks?|networks?|" +
      "collaborations?)(?![\\p{L}\\p{N}'’-])").r

  /**
   * The unit that completes an average phrase ("the average number of coauthors per paper"):
   * consumed only directly after an AVERAGE_COAUTHORS_PER_PAPER phrase.
   */
  private val AverageTail = "^\\s+per\\s+(?:paper|publication|work)s?(?![\\p{L}\\p{N}'’-])".r

  /** Link verbs consumed only directly before an applied filter span ("who work on …"). */
  private val FilterLinkHead =
    endingAt("\\b(?:(?:who|that)\\s+)?(?:(?:" + FilterLinkWords.mkString("|") + ")\\s+)+")

  /**
   * The filter-restricted wording (decision S3), consumed only directly before an applied filter
   * span and only when the plan is marked filter-restricted.
   */
  private val RestrictedHeads: Vector[scala.util.matching.Regex] = Vector(
    "\\b(?:only\\s+counting|counting\\s+only|only\\s+including|including\\s+only)\\s+" +
      "(?:(?:papers|publications|works)\\s+)?",
    "\\b(?:restricted|limited)\\s+to\\s+(?:(?:papers|publications|works)\\s+)?",
    "\\b(?:papers|publications|works)\\s+"
  ).map(endingAt)

  /** `s` moved left over every head that ends exactly at it, repeatedly. */
  private def extendLeft(lower: String, s0: Int, heads: Vector[scala.util.matching.Regex]): Int = {
    var s = s0
    var go = true
    while (go) {
      val prefix = lower.substring(0, s)
      heads.flatMap(_.findFirstMatchIn(prefix)).map(_.start).filter(_ < s).minOption match {
        case Some(n) => s = n
        case None => go = false
      }
    }
    s
  }

  private def wordStartIn(q: String, i: Int): Int =
    if (i > 0 && Character.isLetterOrDigit(q.charAt(i - 1))) wordStartIn(q, i - 1) else i

  private def wordEndIn(q: String, i: Int): Int =
    if (i < q.length && Character.isLetterOrDigit(q.charAt(i))) wordEndIn(q, i + 1) else i

  /**
   * The time expressions the grammar's year reading supports (`yearsIn`), each as one span: a range
   * `between|from Y and|to|until|through Y`; a window label or a year range (`YYYY-YYYY`, `YYYY to
   * YYYY`, …), optionally after in, during, within, over, throughout, from or between; a start
   * (`since`, `from`, `starting in`, `after`), an end (`until`, `up to`, `through`, `before`); a
   * single year after `in`. Groups: 1-2, 3-4, 5-6 a range; 7 a start; 8 after; 9 an end; 10 before;
   * 11 in.
   */
  private val TimeExpression: scala.util.matching.Regex = (
    "\\b(?:between|from)\\s+(\\d{4})\\s+(?:and|to|until|through)\\s+(\\d{4})\\b" +
      "|(?:\\b(?:in|during|within|over|throughout|from|between)\\s+)?\\bw(\\d{4})-(\\d{4})\\b" +
      "|(?:\\b(?:in|during|within|over|throughout|from|between)\\s+)?" +
      "\\b(\\d{4})\\s*(?:-|–|—|to|through|until)\\s*(\\d{4})\\b" +
      "|\\b(?:since|from|starting(?:\\s+in)?)\\s+(\\d{4})\\b" +
      "|\\bafter\\s+(\\d{4})\\b" +
      "|\\b(?:until|up\\s+to|through)\\s+(\\d{4})\\b" +
      "|\\bbefore\\s+(\\d{4})\\b" +
      "|\\bin\\s+(\\d{4})\\b"
  ).r

  /**
   * The spans of the question's time expressions when, together, they state exactly the years the
   * plan's window uses (R10-4R, MAJ-A); otherwise none. Allowed: one range, window label or `in`
   * year alone; or at most one start and at most one end. Every year a time expression states must
   * equal the plan's `windowStartYear` / `windowEndYear` (a side the question does not state may
   * come from a request constraint). Two ranges, two labels, a range with a year, two starts,
   * `during <year>` and any year outside these forms leave their tokens unaccounted.
   */
  private def windowSpans(
      lower: String,
      start: Option[Int],
      end: Option[Int]
  ): Vector[(Int, Int)] = {
    val ms = TimeExpression.findAllMatchIn(lower).toVector
    def g(m: scala.util.matching.Regex.Match, i: Int): Option[Int] =
      Option(m.group(i)).flatMap(_.toIntOption)
    val ranges = ms.flatMap(m =>
      Vector((1, 2), (3, 4), (5, 6)).collectFirst {
        case (a, b) if m.group(a) != null => (m.group(a).toInt, m.group(b).toInt)
      }
    )
    val starts = ms.flatMap(m => g(m, 7).orElse(g(m, 8).map(_ + 1)))
    val ends = ms.flatMap(m => g(m, 9).orElse(g(m, 10).map(_ - 1)))
    val ins = ms.flatMap(m => g(m, 11))
    val implied: Option[(Option[Int], Option[Int])] =
      if (ms.isEmpty) None
      else if (ranges.nonEmpty)
        Option.when(ms.size == 1)((Some(ranges.head._1), Some(ranges.head._2)))
      else if (ins.nonEmpty) Option.when(ms.size == 1)((Some(ins.head), Some(ins.head)))
      else Option.when(starts.size <= 1 && ends.size <= 1)((starts.headOption, ends.headOption))
    implied match {
      case Some((s, e)) if s.forall(start.contains) && e.forall(end.contains) =>
        ms.map(m => (m.start, m.end))
      case _ => Vector.empty
    }
  }

  /** The evidence request words of a later sentence (R10-4R; see [[isOutputRequest]]). */
  private val OutputItemWords: Set[String] = Set(
    "direct",
    "collaboration",
    "counts",
    "shortest-path",
    "bridge",
    "evidence",
    "representative",
    "papers",
    "topics",
    "institutions"
  )

  private val OutputPhrase: Vector[String] =
    Vector("uncertainty", "in", "researcher", "identity", "resolution")

  /**
   * True when a later sentence (lower-case tokens, without its end mark) only asks to show the
   * evidence every answer already carries (R10-4R; T9-33): `show` or `include`, then only
   * [[OutputItemWords]], the fixed phrase "uncertainty in researcher identity resolution", commas,
   * `and` and `or`. Such a sentence names no population, window, limit or metric.
   */
  private def isOutputRequest(sentence: Vector[String]): Boolean =
    sentence.size > 1 && Set("show", "include").contains(sentence.head) && {
      var i = 1
      var ok = true
      while (ok && i < sentence.size) {
        if (sentence.slice(i, i + OutputPhrase.size) == OutputPhrase) i += OutputPhrase.size
        else if (OutputItemWords.contains(sentence(i)) || Set(",", "and", "or")(sentence(i))) i += 1
        else ok = false
      }
      ok
    }

  /** Question words: they ask for the ranked researchers and cannot restrict them. */
  private val EmptyWhWords: Set[String] = Set("which", "what", "who", "whom")

  /**
   * Auxiliaries and `have`/`has`: tense or agreement only, never a population, window or metric.
   * Empty only directly after an opening question word, after the ranked noun, or as the first word
   * ([[tokenAccount]]). Modals are not auxiliaries here (R10-6R, MIN-D): "will have" or "might
   * have" asks a forecast or a hypothetical, not the stored history; only "can you" and "could you"
   * as the first two words are empty.
   */
  private val EmptyAuxiliaries: Set[String] =
    Set("is", "are", "was", "were", "be", "do", "does", "did", "has", "have", "had")

  /** Request verbs that may follow an opening "can you" / "could you" (R10-6R). */
  private val OpeningRequestVerbs: Set[String] =
    Set("show", "list", "rank", "give", "find", "identify", "tell", "name", "return", "get")

  /** Request verbs, the addressee and politeness: they ask for the ranking and restrict nothing. */
  private val EmptyRequestWords: Set[String] = Set(
    "show",
    "list",
    "rank",
    "ranks",
    "ranked",
    "ranking",
    "give",
    "find",
    "identify",
    "tell",
    "name",
    "return",
    "get",
    "me",
    "us",
    "you",
    "please"
  )

  /** Clause and sentence punctuation. */
  private val EmptyPunctuation: Set[String] = Set(",", ";", ":", ".", "?", "!")

  /** Articles, admitted only directly before a consumed element (or another admitted article). */
  private val EmptyArticles: Set[String] = Set("the", "a", "an", "all")

  /**
   * R10-4R (G9-10, L9-4; work order item 1): every token of a ranking question with the plan
   * element or the function-word rule that accounts for it, after plan assembly. Spans are taken
   * from the grammar's readings but kept only when the final plan contains what they state:
   *
   *   - `Metric`: a metric phrase whose metric is the ranking metric or a further step's metric
   *     (`COAUTHOR_BREADTH`, `MAXIMUM_TEAM_SIZE`, `BRIDGE_RESEARCHERS`), with its heads (a
   *     superlative lead, `by`, `in terms of`, `with`, `for`, the team and bridge wordings) and the
   *     breadth tail; and `top`/`leading` directly before the ranked noun when that noun is
   *     directly followed by a `by` metric ("the top researchers by distinct coauthors").
   *   - `Filter`: a topic, venue or institution span whose key and text the ranking step applies,
   *     with its link verbs and, on a filter-restricted plan, the restricted wording.
   *   - `Window`: the time expressions, only when they state exactly the plan's window years.
   *   - `Limit`: a number in the limit position equal to the ranking step's limit, with `top` or
   *     `leading` directly before it.
   *   - `Population`: the first recognised population noun of the first sentence, and `among` +
   *     `the`/`all` + (an applied filter span) + a population noun.
   *   - `Name`: an occurrence of a researcher name a plan step carries.
   *   - `OutputRequest`: a later sentence that only asks for the evidence ([[isOutputRequest]]).
   *   - `FunctionWord`: question words, auxiliaries, request words, punctuation, an article before
   *     a consumed element, `of them` in "which of them" before a clause with a consumed metric,
   *     `and` before `which`/`who`, `highest` after a `rank` form.
   *
   * Everything else, including `per` outside a metric phrase, lead adjectives outside a metric
   * phrase, `top`/`leading` without a limit or `by` metric, any preposition outside a consumed span
   * and any year the window does not use, is `Unaccounted`. The returned text of a consumed span is
   * the span itself.
   */
  private[runtime] def tokenAccount(
      question: String,
      steps: Vector[QueryStep],
      filterRestricted: Boolean
  ): Vector[(String, TokenRole)] = {
    import TokenRole.*
    val qj = withoutJsonLike(Normalizer.normalize(question, Normalizer.Form.NFC))
    val q = EmptyPairs.replaceAllIn(withoutQuoted(qj), m => " " * m.matched.length)
    val lower = q.toLowerCase(Locale.ROOT)
    // Spans cannot be mapped back when lower-casing changes the length: nothing is consumed.
    if (lower.length != q.length) Token.r.findAllIn(q).toVector.map(_ -> Unaccounted)
    else {
      val ranking = steps.find(_.operation == Op.ResearcherRanking)
      def param(k: String): Option[String] = steps.flatMap(_.parameters.get(k)).headOption
      val planMetrics: Set[CollaborationMetric] = steps.flatMap { s =>
        s.operation match {
          case Op.MaximumTeamSize => Some(CollaborationMetric.MaximumCoauthorsOnOnePaper)
          case Op.BridgeResearchers => Some(CollaborationMetric.BridgeScore)
          case _ => s.parameters.get(K.Metric).flatMap(CollaborationMetric.fromWire)
        }
      }.toSet
      val rankingFilters: Vector[(String, String)] =
        ranking.toVector.flatMap(r => FilterKeys.flatMap(k => r.parameters.get(k).map(k -> _)))
      val applied = rankingFilters.map((k, v) => (k, matchForm(v))).toSet
      val spans = Vector.newBuilder[(Int, Int, TokenRole)]
      // Later sentences that only ask for evidence.
      val raw = Token.r.findAllMatchIn(q).toVector
      val ends = Set(".", "?", "!")
      val rawSentence = raw.scanLeft(0)((c, m) => if (ends(m.matched)) c + 1 else c).init
      raw.indices.groupBy(rawSentence).filter(_._1 > 0).foreach { (_, is) =>
        val ix = is.toVector.sorted
        val body = ix.reverse.dropWhile(i => ends(raw(i).matched)).reverse
        if (isOutputRequest(body.map(i => raw(i).matched.toLowerCase(Locale.ROOT))))
          spans += ((raw(ix.head).start, raw(ix.last).end, OutputRequest))
      }
      // Metric phrases of metrics the plan contains, with their heads and tails.
      // Two phrases of different metrics that share words ("by distinct coauthors per paper")
      // are an ambiguous key: neither is consumed.
      val hits = metricHits(lower)
      def overlapsOther(h: MetricHit): Boolean =
        hits.exists(o => o.metric != h.metric && o.start < h.end && h.start < o.end)
      hits.filter(h => planMetrics.contains(h.metric) && !overlapsOther(h)).foreach { h =>
        val heads = MetricHeads ++
          Option.when(h.metric == CollaborationMetric.MaximumCoauthorsOnOnePaper)(TeamHead) ++
          Option.when(h.metric == CollaborationMetric.BridgeScore)(BridgeHead)
        val s = extendLeft(lower, wordStartIn(lower, h.start), heads)
        val e0 = wordEndIn(lower, h.end)
        val tail = h.metric match {
          case CollaborationMetric.DistinctCoauthorCount => Some(BreadthTail)
          case CollaborationMetric.AverageCoauthorsPerPaper => Some(AverageTail)
          case _ => None
        }
        val e = tail.flatMap(_.findFirstMatchIn(lower.substring(e0))).fold(e0)(m => e0 + m.end)
        spans += ((s, e, Metric))
      }
      // Filter spans whose key and text the ranking step applies.
      val readings =
        (filterReading(qj, cutAtConnectors = false, postNominal = true).keyed ++
          filterReading(qj, cutAtConnectors = true, postNominal = true).keyed).distinct
      val restrictedHeads = if (filterRestricted) RestrictedHeads else Vector.empty
      // Link verbs ("who work on …") only on the ranked noun: directly after a population noun,
      // never after a metric phrase ("coauthors that work in …" qualifies the coauthors).
      def afterPopulationNoun(s: Int): Boolean =
        "([\\p{L}\\p{N}'’-]+)\\s*$".r
          .findFirstMatchIn(lower.substring(0, s))
          .exists(m => PopulationNouns.contains(nounForm(m.group(1))))
      readings
        .filter((k, v, _, _) => applied.contains((k, matchForm(v))))
        .foreach { (_, _, s0, e) =>
          val s1 = extendLeft(lower, s0, restrictedHeads)
          val s2 = extendLeft(lower, s1, Vector(FilterLinkHead))
          spans += ((if (s2 < s1 && afterPopulationNoun(s2)) s2 else s1, e, Filter))
        }
      rankingFilters
        .flatMap((_, v) => valueSpansIn(q, v))
        .foreach((s, e) => spans += ((s, e, Filter)))
      steps
        .flatMap(s => Vector(K.ResearcherName, K.SecondResearcherName).flatMap(s.parameters.get))
        .flatMap(valueSpansIn(q, _))
        .foreach((s, e) => spans += ((s, e, Name)))
      windowSpans(
        lower,
        param(K.WindowStartYear).flatMap(_.toIntOption),
        param(K.WindowEndYear).flatMap(_.toIntOption)
      ).foreach((s, e) => spans += ((s, e, Window)))
      // A span inside a longer span (the plan's filter value inside its `in …` phrase, "bridge"
      // inside an evidence request) is part of it.
      val nonEmpty = spans.result().filter((s, e, _) => e > s)
      val all = nonEmpty.filterNot((s, e, _) =>
        nonEmpty.exists((s2, e2, _) => s2 <= s && e2 >= e && (e2 - s2) > (e - s))
      )
      val spanAt: Map[Int, (Int, TokenRole)] =
        all.groupBy(_._1).map((s, v) => s -> v.sortBy(_._3.ordinal).map(x => (x._2, x._3)).head)
      val ms = Token.r.findAllMatchIn(blankMarked(q, all.map((s, e, _) => (s, e)))).toVector
      val toks = ms.map(_.matched)
      val low = toks.map(_.toLowerCase(Locale.ROOT))
      val role = Array.fill[TokenRole](toks.size)(Unaccounted)
      toks.indices.foreach { i =>
        if (toks(i) == "|") role(i) = spanAt.get(ms(i).start).fold(Unaccounted)(_._2)
      }
      // A filter or time span inside a back-reference clause ("…, and which of them have … in
      // graph mining") qualifies that clause's further step, which carries no filter or window of
      // its own; the plan applies it to the ranking instead, so it is not consumed.
      val clause = toks.scanLeft(0)((c, t) => if (ClauseEnds.contains(t)) c + 1 else c).init
      val backReference: Set[Int] = toks.indices
        .groupBy(clause)
        .collect {
          case (c, is) if {
                val words = is.sorted.map(low).filterNot(ClauseEnds.contains).dropWhile(_ == "and")
                words.take(3) == Vector("which", "of", "them")
              } =>
            c
        }
        .toSet
      toks.indices.foreach { i =>
        if (backReference(clause(i)) && (role(i) == Filter || role(i) == Window))
          role(i) = Unaccounted
      }
      // R10-7R (G10-2; R-P10-1d Q3): a follow-up clause that starts with `which` or `who` after
      // `and` or a clause comma or semicolon, once a metric phrase has been read ("…coauthors, and
      // which are in graph mining?", "…coauthors and who are in …", "…coauthors, which are …"),
      // reads like "which of them": a filter, window, limit or population inside it qualifies
      // that follow-up, not the ranking, so it is not consumed and the ranking is refused. The
      // clause runs from the question word to the next clause end.
      val followUp: Set[Int] = toks.indices
        .filter { i =>
          Set("which", "who").contains(low(i)) && i > 0 &&
          Set("and", ",", ";").contains(low(i - 1)) &&
          (0 until i).exists(k => role(k) == Metric)
        }
        .flatMap { i =>
          i until (i + 1 until toks.size)
            .find(k => ClauseEnds.contains(low(k)))
            .getOrElse(toks.size)
        }
        .toSet
      def unFollowUp(restrictions: Set[TokenRole]): Unit =
        followUp.foreach(i => if (restrictions.contains(role(i))) role(i) = Unaccounted)
      unFollowUp(Set(Filter, Window))
      def roleAt(i: Int): Option[TokenRole] = role.lift(i)
      def free(i: Int): Boolean = roleAt(i).contains(Unaccounted) && toks(i) != "|"
      def isPop(i: Int): Boolean =
        toks.lift(i).exists(t => isWordToken(t) && PopulationNouns.contains(nounForm(t)))
      val sentence = toks.scanLeft(0)((c, t) => if (ends(t)) c + 1 else c).init
      // Limit: a number in the limit position equal to the ranking step's limit.
      val rankLimit = ranking.flatMap(_.parameters.get(K.Limit)).flatMap(_.toIntOption)
      toks.indices.foreach { i =>
        if (
          free(i) && rankLimit.isDefined && numberValue(low(i)) == rankLimit &&
          limitAt(low, i, j => roleAt(j).contains(Filter))
        ) {
          role(i) = Limit
          var j = i - 1
          while (j >= 0 && free(j) && Set("top", "leading").contains(low(j))) {
            role(j) = Limit; j -= 1
          }
        }
      }
      // Population: `among` + the/all + (an applied filter span) + a population noun, then the
      // first population noun of the first sentence.
      toks.indices.foreach { i =>
        if (free(i) && Set("among", "amongst").contains(low(i))) {
          var j = i + 1
          while (j < toks.size && AmongArticles.contains(low(j))) j += 1
          if (roleAt(j).contains(Filter)) j += 1
          if (isPop(j) && free(j)) (i to j).filter(free).foreach(k => role(k) = Population)
        }
      }
      // The ranked noun stands before every metric phrase ("Which researchers have …", "Who is
      // the researcher with …") except one directly before it ("the most prolific researchers",
      // an applied pre-nominal topic may stand between); a noun after another metric phrase
      // qualifies something else ("… coauthors who are researchers").
      def preNominal(k: Int, i: Int): Boolean =
        k == i - 1 || (k == i - 2 && roleAt(i - 1).contains(Filter))
      toks.indices
        .find(i =>
          sentence(i) == 0 && isPop(i) && free(i) &&
            !(0 until i).exists(k => role(k) == Metric && !preNominal(k, i))
        )
        .foreach(i => role(i) = Population)
      unFollowUp(Set(Limit, Population))
      // `top`/`leading` before the ranked noun that a `by` metric directly follows.
      toks.indices.foreach { i =>
        if (free(i) && Set("top", "leading").contains(low(i))) {
          val j = if (roleAt(i + 1).contains(Filter)) i + 2 else i + 1
          val byNext = toks.lift(j + 1).contains("|") && roleAt(j + 1).contains(Metric) &&
            lower.startsWith("by", ms(j + 1).start)
          if (isPop(j) && roleAt(j).contains(Population) && byNext) role(i) = Metric
        }
      }
      // "which of them" before a clause with a consumed metric; `and` before which/who;
      // `highest` after a rank form.
      toks.indices.foreach { i =>
        if (
          low(i) == "which" && low.lift(i + 1).contains("of") && low.lift(i + 2).contains("them")
        ) {
          val end =
            (i + 3 until toks.size).find(k => ClauseEnds.contains(low(k))).getOrElse(toks.size)
          if (free(i + 1) && free(i + 2) && (i + 3 until end).exists(k => role(k) == Metric)) {
            role(i + 1) = FunctionWord; role(i + 2) = FunctionWord
          }
        }
        if (free(i) && low(i) == "and" && low.lift(i + 1).exists(Set("which", "who").contains))
          role(i) = FunctionWord
        if (
          free(i) && low(i) == "highest" &&
          low.lift(i - 1).exists(Set("rank", "ranks", "ranked", "ranking").contains)
        ) role(i) = FunctionWord
      }
      // Articles directly before a consumed element (right to left, so "all the researchers").
      val elements = Set(Metric, Filter, Limit, Population)
      toks.indices.reverse.foreach { i =>
        if (free(i) && EmptyArticles.contains(low(i))) {
          val next = roleAt(i + 1)
          if (
            next.exists(elements.contains) ||
            (next.contains(FunctionWord) && EmptyArticles.contains(low(i + 1)))
          ) role(i) = FunctionWord
        }
      }
      toks.indices.foreach { i =>
        if (free(i) && (EmptyPunctuation.contains(low(i)) || EmptyRequestWords.contains(low(i))))
          role(i) = FunctionWord
      }
      // R10-6R (G10-1; R-P10-1c MAJ-C, MIN-D): question words, auxiliaries and the opening modal
      // are empty only by position. Anywhere else, including directly after a metric phrase
      // ("the most distinct coauthors who are in graph mining"), they stay unaccounted (refused).
      val words = toks.indices.filterNot(i => EmptyPunctuation.contains(low(i)))
      // "can you" / "could you" as the first two words, before a request verb or question word.
      val openingModal: Option[Int] = Option.when(
        words.size > 2 && Set("can", "could").contains(low(words(0))) &&
          low(words(1)) == "you" && free(words(0)) &&
          (OpeningRequestVerbs.contains(low(words(2))) || EmptyWhWords.contains(low(words(2))))
      )(words(0))
      openingModal.foreach(i => role(i) = FunctionWord)
      // A question word opens the question: only request words (and the opening modal) before it.
      def opener(i: Int): Boolean =
        words
          .takeWhile(_ < i)
          .forall(k =>
            openingModal.contains(k) || (EmptyRequestWords.contains(low(k)) && roleAt(k)
              .contains(FunctionWord))
          )
      def prevWord(i: Int): Option[Int] = words.takeWhile(_ < i).lastOption
      val whOk: Set[Int] = words.filter { i =>
        free(i) && EmptyWhWords.contains(low(i)) && (
          opener(i) ||
            // "and which" / "and who" (the existing `and` position).
            (Set("which", "who").contains(low(i)) &&
              prevWord(i).exists(k => low(k) == "and" && roleAt(k).contains(FunctionWord))) ||
            // "which of them" whose `of them` the back-reference rule above admitted, after a
            // clause comma or semicolon (or `and`, above).
            (low(i) == "which" && roleAt(i + 1).contains(FunctionWord) &&
              low.lift(i + 1).contains("of") && low.lift(i + 2).contains("them") &&
              i > 0 && Set(",", ";").contains(low(i - 1)))
        )
      }.toSet
      whOk.foreach(i => role(i) = FunctionWord)
      // The end of an admitted wh-phrase: the wh-word, or `them` of "which of them".
      val whEnds: Set[Int] = whOk.map(i =>
        if (low(i) == "which" && low.lift(i + 1).contains("of") && low.lift(i + 2).contains("them"))
          i + 2
        else i
      )
      // The ranked noun with its consumed post-nominal filter or window ("researchers at …").
      def afterRankedNoun(i: Int): Boolean = {
        var j = i - 1
        while (j >= 0 && roleAt(j).exists(r => r == Filter || r == Window)) j -= 1
        j >= 0 && roleAt(j).contains(Population)
      }
      toks.indices.foreach { i =>
        if (
          free(i) && EmptyAuxiliaries.contains(low(i)) &&
          (words.headOption.contains(i) || (i > 0 && whEnds.contains(i - 1)) || afterRankedNoun(i))
        ) role(i) = FunctionWord
      }
      toks.indices.map { i =>
        val text =
          if (toks(i) == "|") spanAt.get(ms(i).start).fold("|")(x => q.substring(ms(i).start, x._1))
          else toks(i)
        (text.strip(), role(i))
      }.toVector
    }
  }

  /**
   * The tokens of a ranking question that no plan element of the final plan and no function-word
   * rule accounts for (R10-4R; [[tokenAccount]]). Non-empty: the planner refuses the ranking.
   */
  def unappliedTokens(
      question: String,
      steps: Vector[QueryStep],
      filterRestricted: Boolean
  ): Vector[String] =
    tokenAccount(question, steps, filterRestricted).collect { case (t, TokenRole.Unaccounted) => t }

  def parse(question: String, defaultLimit: Int, defaultHops: Int): Option[Parsed] = {
    val q0 = Normalizer.normalize(question, Normalizer.Form.NFC)
    if (has(q0.toLowerCase(Locale.ROOT).strip(), MutationStart)) None
    else {
      // JSON-like text is removed before anything is read; filters may still be quoted values,
      // but every other reading (names, years, keywords) sees the question without quoted text.
      val qj = withoutJsonLike(q0)
      val (filters, spans, topicConflicts) = filtersIn(qj)
      val q = withoutQuoted(qj)
      val lower = q.toLowerCase(Locale.ROOT)
      val names = namesIn(blank(q, spans))
      val metrics = metricsIn(lower)
      val (start, end, fromW, toW) = yearsIn(q)
      val limit = limitIn(q, spans).getOrElse(defaultLimit)
      val measure = bridgeMeasureIn(lower)
      def step(op: QueryOperation, ps: (String, String)*): QueryStep =
        QueryStep(op, ps.toMap)
      def named(n: Int): Vector[(String, String)] =
        Vector(K.ResearcherName -> names(0)) ++
          Option.when(n > 1 && names.size > 1)(K.SecondResearcherName -> names(1)).toVector
      val rankingWords =
        has(
          lower,
          "\\b(which|who|top|most|highest|rank|ranked|ranking|largest|broadest|strongest|list|leading)\\b"
        )
      // R9-10: a ranking question also reads a post-nominal `from <topic>` as its filter.
      val isRanking = names.isEmpty && rankingWords && metrics.nonEmpty
      val (withFilters, conflicts) =
        if (isRanking) {
          val (f, _, c) = filtersIn(qj, postNominal = true)
          (f, c)
        } else (filters, topicConflicts)
      val restricted = withFilters.nonEmpty && (names.nonEmpty || has(lower, RestrictedWording))
      // R10-1 L9-6 (G9-13, D10-D8): the metric after "by" ranks; ambiguity is refused.
      val metricChoice = if (isRanking) rankingMetricOf(lower) else None
      val semantic =
        has(lower, "\\b(explain|describe|summari[sz]e|summary|tell\\s+me\\s+about|known\\s+for)\\b")
      val steps: Vector[QueryStep] =
        if (names.isEmpty) {
          if (isRanking) {
            val primary = metricChoice.flatMap(_.toOption).fold(metrics.head)(_._1)
            val filterParams = withFilters.toVector.sortBy(_._1).take(1)
            val rankStep = step(
              Op.ResearcherRanking,
              (Vector(K.Metric -> primary.wire, K.Limit -> limit.toString) ++ filterParams ++
                Option.when(primary == CollaborationMetric.BridgeScore)(
                  K.BridgeMeasureKey -> measure.wire
                ))*
            )
            val extra = metrics.filterNot(_ == primary).map {
              case CollaborationMetric.MaximumCoauthorsOnOnePaper =>
                step(Op.MaximumTeamSize)
              case CollaborationMetric.BridgeScore =>
                step(Op.BridgeResearchers, K.BridgeMeasureKey -> measure.wire)
              case m => step(Op.CoauthorBreadth, K.Metric -> m.wire)
            }
            rankStep +: extra
          } else if (semantic || has(lower, "\\btopics?\\b"))
            Vector(step(Op.SemanticExplanation, withFilters.toVector.sortBy(_._1).take(1)*))
          else Vector.empty
        } else if (names.size >= 2) {
          val two = named(2)
          Vector(
            Option.when(
              has(
                lower,
                "\\bpath|\\bconnected\\b|how\\s+far|degrees?\\s+of\\s+separation|\\bhops?\\b|\\breach"
              )
            )(
              step(
                Op.ShortestPath,
                (two :+ (K.MaxHops -> hopsIn(lower).getOrElse(defaultHops).toString))*
              )
            ),
            Option.when(
              has(
                lower,
                "collaborat|co-?authored|published\\s+together|joint|worked\\s+(together|with)|" +
                  "written\\s+together|\\bcoauthors?\\b"
              ) && !has(lower, "\\bpath\\b")
            )(step(Op.DirectCollaboration, two*)),
            Option.when(has(lower, "communit"))(step(Op.Community, two*)),
            Option.when(has(lower, "\\bcomponents?\\b"))(step(Op.ConnectedComponent, two*))
          ).flatten match {
            case Vector() if metrics.nonEmpty =>
              Vector(step(Op.CoauthorBreadth, (two :+ (K.Metric -> metrics.head.wire))*))
            case xs => xs
          }
        } else {
          val one = named(1)
          val temporal = fromW.isDefined && toW.isDefined &&
            has(lower, "chang|grow|grew|evolv|compare|differ|increase|decrease|between")
          val listing = has(
            lower,
            "direct\\s+(coauthors|co-authors|collaborators)|(coauthors|co-authors|collaborators)\\s+of\\b|" +
              "collaborated\\s+with|worked\\s+with|who\\s+(has|have|did)\\s+.*(collaborat|co-?author|work)"
          ) && !has(
            lower,
            "how\\s+many|number\\s+of|distinct\\s+(coauthors|co-authors|collaborators)"
          ) &&
            !temporal
          val byMetric = metrics.filter(m =>
            m != CollaborationMetric.BridgeScore && m != CollaborationMetric.MaximumCoauthorsOnOnePaper
          )
          Vector(
            Option.when(temporal)(
              step(
                Op.TemporalChange,
                (one ++ Vector(
                  K.Metric -> metrics
                    .find(_ != CollaborationMetric.BridgeScore)
                    .getOrElse(CollaborationMetric.DistinctCoauthorCount)
                    .wire,
                  K.FromWindow -> fromW.get,
                  K.ToWindow -> toW.get
                ))*
              )
            ),
            Option.when(listing)(step(Op.DirectCollaboration, one*)),
            Option.when(
              !temporal && metrics.contains(CollaborationMetric.MaximumCoauthorsOnOnePaper)
            )(
              step(Op.MaximumTeamSize, one*)
            ),
            Option.when(!temporal && byMetric.nonEmpty && !listing)(
              step(Op.CoauthorBreadth, (one :+ (K.Metric -> byMetric.head.wire))*)
            ),
            Option.when(has(lower, "\\bcomponents?\\b"))(step(Op.ConnectedComponent, one*)),
            Option.when(
              has(lower, "communit") && !metrics.contains(CollaborationMetric.BridgeScore)
            )(
              step(Op.Community, one*)
            ),
            Option.when(!temporal && metrics.contains(CollaborationMetric.BridgeScore))(
              step(Op.BridgeResearchers, (one :+ (K.BridgeMeasureKey -> measure.wire))*)
            ),
            Option.when(has(lower, "institution|affiliat|where\\s+(does|did|do)\\s+.*\\bwork\\b"))(
              step(Op.InstitutionProfile, one*)
            ),
            Option.when(has(lower, "\\btopics?\\b|research\\s+areas?|works?\\s+on\\b"))(
              step(Op.TopicProfile, one*)
            ),
            Option.when(semantic)(step(Op.SemanticExplanation, one*)),
            Option.when(
              has(
                lower,
                "\\bwho\\s+is\\b|\\bresolve\\b|\\bidentify\\b|\\bwhich\\s+researcher\\s+is\\b"
              )
            )(
              step(Op.ResearcherLookup, one*)
            )
          ).flatten
        }
      Option.when(steps.nonEmpty)(
        Parsed(
          steps.distinct,
          start,
          end,
          fromW,
          toW,
          restricted,
          // A ranking or semantic step carries at most one filter; any other found filter would be
          // dropped silently, so it is reported and the planner refuses the question (T9 D1).
          if (
            steps.exists(s =>
              s.operation == Op.ResearcherRanking || s.operation == Op.SemanticExplanation
            ) && names.isEmpty
          )
            withFilters.toVector.sortBy(_._1).drop(1).map((k, v) => s"$k=$v") ++ conflicts
          // A second, different topic phrase is never dropped either (R9-7).
          else conflicts,
          populationQualifiers =
            if (steps.exists(_.operation == Op.ResearcherRanking))
              populationQualifiers(question, fromStart = true)
            else Vector.empty,
          unaccountedWords =
            if (steps.exists(_.operation == Op.ResearcherRanking)) unaccountedWords(question)
            else Vector.empty,
          quotedOrBracketed =
            steps.exists(_.operation == Op.ResearcherRanking) && hasQuotedOrBracketed(question),
          unparsedQualifiers =
            if (steps.exists(_.operation == Op.ResearcherRanking)) unparsedQualifiers(question)
            else Vector.empty,
          metricAmbiguity = metricChoice.flatMap(_.left.toOption),
          metricNote = metricChoice.flatMap(_.toOption).flatMap(_._2),
          statedLimit = limitIn(q, spans),
          statedHops = hopsIn(lower)
        )
      )
    }
  }
}

/**
 * QueryPlanner (README Phase 9 stage 1; RAG.md section 13.2): the deterministic grammar first; only
 * when it cannot parse, the optional LLM planner behind the provider boundary (validated against
 * `query-plan-v1`, then the core `QueryPlan` validator and `PlanParameters` allowlist; bounded
 * retries), else the question is refused with `UNSUPPORTED_OPERATION`. The chosen window is always
 * a computed graph window.
 *
 * R10-2R (MIN-1, L9-7): no public constructor accepts an [[LlmPlanner]]. The public constructor's
 * third parameter has the type `None.type` (it exists only so that existing callers that pass
 * `None` keep compiling); the constructor that takes an `Option[LlmPlanner]` is package-private
 * (`private[runtime]`), reachable only from code in package `scholarchain.rag.runtime` (the rag
 * tests and test files placed in that package), never from the services.
 */
final class QueryPlanner private[runtime] (
    windows: Vector[String],
    budgets: RuntimeBudgets,
    llm: Option[LlmPlanner]
) {

  /** The grammar-only planner (the only public construction; R10-2R, MIN-1). */
  def this(windows: Vector[String], budgets: RuntimeBudgets, noLlmPlanner: None.type = None) =
    this(windows, budgets, Option.empty[LlmPlanner])

  private val parsedWindows: Vector[TimeWindow] =
    windows
      .flatMap(w => TimeWindow.parse(w).toOption)
      .sortBy(w => (w.startYear, -w.endYear, w.label))

  /**
   * True when this planner holds an LLM planner (R10-1R, R2; L9-7). `RuntimeWorkflow.create` and
   * the public constructor refuse such a planner with `LLM_PLANNER_DISABLED`.
   */
  def holdsLlmPlanner: Boolean = llm.isDefined

  private def refuse(code: String, msg: String, rc: AnswerReasonCode, qid: Option[String]) =
    Left(RuntimeError(code, msg, Some(rc), qid))

  /** The computed window for the requested years, with a note when it is not an exact match. */
  def chooseWindow(
      start: Option[Int],
      end: Option[Int]
  ): Either[String, (TimeWindow, Option[String])] =
    if (parsedWindows.isEmpty) Left("the graph run has no computed window")
    else {
      val maxEnd = parsedWindows.map(_.endYear).max
      val minStart = parsedWindows.map(_.startYear).min
      (start, end) match {
        case (None, None) =>
          val widest = parsedWindows.maxBy(w => (w.endYear - w.startYear, -w.startYear))
          Right((widest, None))
        case _ =>
          val s = start.getOrElse(minStart)
          val e = end.getOrElse(maxEnd)
          // R10-1R (F2): a refusal never repeats question text, so the years are not quoted.
          if (s > e) Left(QueryPlanner.EmptyYearsMessage)
          else
            parsedWindows.find(w => w.startYear == s && w.endYear == e) match {
              case Some(w) => Right((w, None))
              case None =>
                parsedWindows
                  .filter(w => w.startYear <= s && w.endYear >= e)
                  .minByOption(w => (w.endYear - w.startYear, w.startYear))
                  .toRight(
                    s"${QueryPlanner.UncoveredYearsMessage} (computed: " +
                      s"${parsedWindows.map(_.label).mkString(", ")})"
                  )
                  .map(w =>
                    (
                      w,
                      Some(
                        s"The requested years $s-$e are not a computed window; the smallest computed " +
                          s"window that covers them, ${w.label}, is used, so its counts include works " +
                          "outside the requested years."
                      )
                    )
                  )
            }
      }
    }

  /**
   * The plan of `question` for the request run `runtimeRunId`. `overrides` (R10-1, D10-D6) carries
   * the request constraints that [[RequestConstraints]] found compatible with the question's own
   * plan: they are applied to the grammar's reading before every plan check, so the plan shows them
   * and every gate still runs.
   */
  def plan(
      question: String,
      runtimeRunId: String,
      prov: RuntimeProvenance,
      overrides: PlanOverrides = PlanOverrides.Empty
  ): Either[RuntimeError, RuntimePlan] = {
    val q = question
    val qid = StableIds.queryPlan(runtimeRunId, q).toOption
    if (q.strip().isEmpty)
      refuse("EMPTY_QUESTION", "the question is blank", AnswerReasonCode.UnsupportedOperation, None)
    else if (q.length > QueryPlanner.MaxQuestionChars)
      refuse(
        "QUESTION_TOO_LONG",
        s"the question has ${q.length} characters > ${QueryPlanner.MaxQuestionChars}",
        AnswerReasonCode.BudgetExceeded,
        qid
      )
    else {
      val viaGrammar = PlanGrammar
        .parse(q, budgets.defaultLimit, budgets.maxHops)
        .map(p => (p, RuntimeArtifacts.GrammarPlannerVersion, Option.empty[PlannerUsage]))
      // A question that asks to change data is refused outright, never handed to the LLM planner.
      // An LLM plan gets the same D1 protections as a grammar plan (R-P9 m1).
      val parsed =
        if (PlanGrammar.asksForMutation(q)) None
        else
          viaGrammar.orElse(
            llm.flatMap(
              _.plan(q).toOption.map((p, u) =>
                (PlanGrammar.checkLlmPlan(q, p), RuntimeArtifacts.LlmPlannerVersion, Some(u))
              )
            )
          )
      // The uninterpretable-filter check reads the question, whoever planned it (R-P9 m1).
      val uninterpretable = PlanGrammar.uninterpretableFilters(q)
      parsed match {
        case Some(_) if uninterpretable.nonEmpty =>
          // A filter-like phrase the grammar cannot read is never dropped (T9 D1): the answer
          // would otherwise be an unfiltered result presented as if it were filtered. R10-1R (F2):
          // the refusal is fixed text that never repeats the phrase; on a ranking question with
          // quoted or bracketed text the quoted-text gate (L9-5) decides the message.
          val ranksWithQuotes = parsed.exists(_._1.quotedOrBracketed)
          refuse(
            "UNSUPPORTED_OPERATION",
            if (ranksWithQuotes) QueryPlanner.QuotedTextMessage
            else QueryPlanner.UninterpretableFilterMessage,
            AnswerReasonCode.UnsupportedOperation,
            qid
          )
        case None =>
          refuse(
            "UNSUPPORTED_OPERATION",
            "the question matches no allowlisted operation",
            AnswerReasonCode.UnsupportedOperation,
            qid
          )
        case Some((p, version, usage)) =>
          assemble(q, runtimeRunId, prov, overrides.applyTo(q, p), version, qid)
            .map(_.copy(llmPlanner = usage))
      }
    }
  }

  private def assemble(
      q: String,
      runtimeRunId: String,
      prov: RuntimeProvenance,
      p: PlanGrammar.Parsed,
      version: String,
      qid: Option[String]
  ): Either[RuntimeError, RuntimePlan] = {
    val needsName = Set(
      QueryOperation.CoauthorBreadth,
      QueryOperation.DirectCollaboration,
      QueryOperation.ShortestPath,
      QueryOperation.ConnectedComponent,
      QueryOperation.Community,
      QueryOperation.TemporalChange,
      QueryOperation.TopicProfile,
      QueryOperation.InstitutionProfile,
      QueryOperation.ResearcherLookup
    )
    val ranked = p.steps.exists(_.operation == QueryOperation.ResearcherRanking)
    val unusable = p.steps.find(s =>
      s.operation == QueryOperation.EvidenceLookup ||
        (s.operation == QueryOperation.ResearcherRanking &&
          !s.parameters.contains(PlanParameters.Metric)) ||
        (s.operation == QueryOperation.TemporalChange &&
          !(s.parameters.contains(PlanParameters.FromWindow) &&
            s.parameters.contains(PlanParameters.ToWindow))) ||
        (needsName.contains(s.operation) && !ranked &&
          !s.parameters.contains(PlanParameters.ResearcherName)) ||
        (s.operation == QueryOperation.ShortestPath &&
          !s.parameters.contains(PlanParameters.SecondResearcherName))
    )
    // Review R-P9 n3: identifier parameters are allowlisted by core but never read by the
    // workflow (researchers are resolved from names only), so a plan carrying one is refused
    // rather than answered as if the identifier had been used.
    val idParam = p.steps
      .flatMap(_.parameters.keys)
      .find(QueryPlanner.UnusedIdParameters.contains)
    // Only the first ranking step is executed, so a second one would be dropped silently.
    val rankingSteps = p.steps.count(_.operation == QueryOperation.ResearcherRanking)
    val tooBig =
      p.steps.flatMap(_.parameters.get(PlanParameters.Limit)).flatMap(_.toIntOption).find(_ > 100)
    // R-P9-3 MINOR-A: an LLM plan whose name or filter values do not occur in the question is
    // refused with fixed text; the rejected values are never repeated (checked first, so every
    // later message quotes only values that occur in the question).
    // R10-3R (D2, G9-10): a question in ranking form is answered only as a ranking. When the
    // grammar (or a proposed plan) reads it as anything else, for example the own count of a
    // researcher named inside a qualifier, the ranking and its qualifier would be dropped; the
    // ranking could not be planned with every word read, so the G9-10 refusal text applies.
    if (!ranked && PlanGrammar.isRankingForm(q))
      refuse(
        "UNSUPPORTED_OPERATION",
        QueryPlanner.UnaccountedWordsMessage,
        AnswerReasonCode.UnsupportedOperation,
        qid
      )
    else if (p.ungroundedMentions > 0)
      refuse(
        "UNSUPPORTED_OPERATION",
        QueryPlanner.UngroundedPlanMessage,
        AnswerReasonCode.UnsupportedOperation,
        qid
      )
    else if (p.missingQuestionFilters > 0)
      refuse(
        "UNSUPPORTED_OPERATION",
        QueryPlanner.MissingFilterPlanMessage,
        AnswerReasonCode.UnsupportedOperation,
        qid
      )
    else if (p.unappliedFilters.nonEmpty)
      refuse(
        "UNSUPPORTED_OPERATION",
        // R10-1R (F2): fixed text; the filter values (question text) are never repeated.
        QueryPlanner.SeveralFiltersMessage,
        AnswerReasonCode.UnsupportedOperation,
        qid
      )
    else if (p.populationQualifiers.nonEmpty)
      refuse(
        "UNSUPPORTED_OPERATION",
        QueryPlanner.PopulationQualifierMessage,
        AnswerReasonCode.UnsupportedOperation,
        qid
      )
    else if (idParam.isDefined)
      refuse(
        "UNSUPPORTED_OPERATION",
        s"the plan parameter ${idParam.get} is not supported (researchers are resolved from names)",
        AnswerReasonCode.UnsupportedOperation,
        qid
      )
    else if (rankingSteps > 1)
      refuse(
        "UNSUPPORTED_OPERATION",
        s"a plan has at most one ${QueryOperation.ResearcherRanking.wire} step, got $rankingSteps",
        AnswerReasonCode.UnsupportedOperation,
        qid
      )
    else if (unusable.isDefined)
      refuse(
        "UNSUPPORTED_OPERATION",
        s"${unusable.get.operation.wire} cannot be answered from this plan",
        AnswerReasonCode.UnsupportedOperation,
        qid
      )
    else if (tooBig.isDefined)
      refuse(
        "LIMIT_OUT_OF_RANGE",
        // R10-1R (F2): the requested limit (question text) is not repeated.
        s"${QueryPlanner.LimitOutOfRangeMessage} of ${PlanParameters.MaxLimit}",
        AnswerReasonCode.BudgetExceeded,
        qid
      )
    else {
      val windowsOk = Vector(p.fromWindow, p.toWindow).flatten.forall(windows.contains)
      if (!windowsOk)
        refuse(
          "WINDOW_NOT_COMPUTED",
          s"temporal windows must be computed windows (${windows.mkString(", ")})",
          AnswerReasonCode.InsufficientEvidence,
          qid
        )
      else
        chooseWindow(p.requestedStart, p.requestedEnd) match {
          case Left(m) =>
            refuse("WINDOW_NOT_COMPUTED", m, AnswerReasonCode.InsufficientEvidence, qid)
          case Right((w, note)) =>
            val yearParams =
              p.requestedStart.map(PlanParameters.WindowStartYear -> _.toString).toMap ++
                p.requestedEnd.map(PlanParameters.WindowEndYear -> _.toString).toMap
            val steps = p.steps.zipWithIndex
              .map((s, i) => if (i == 0) s.copy(parameters = s.parameters ++ yearParams) else s)
            val built = for {
              id <- StableIds.queryPlan(runtimeRunId, q).left.map(_ => Vector.empty[String])
              pv <- prov.of(Vector(prov.graphRunId)).left.map(_ => Vector.empty[String])
              plan = QueryPlan(
                id,
                1,
                q,
                steps,
                Vector.empty,
                Some(w.startYear),
                Some(w.endYear),
                version,
                pv
              )
              _ <- Validation.validate(plan).left.map(_.map(_.message))
            } yield RuntimePlan(
              plan,
              w.label,
              p.requiresFilterRestrictedMetric,
              note,
              metricNote = p.metricNote,
              statedLimit = p.statedLimit,
              statedHops = p.statedHops
            )
            // R10-2R (NIT-C): the core validator's messages can quote a parameter value or key
            // ("got '…'"), which may be question or model text, so the refusal is fixed text.
            // R10-3R (F-NIT-C): it names the violated rules by fixed identifiers only.
            built.left
              .map(e =>
                RuntimeError(
                  "PLAN_INVALID",
                  QueryPlanner.planInvalidMessage(e),
                  Some(AnswerReasonCode.UnsupportedOperation),
                  qid
                )
              )
              .flatMap(rp =>
                // R9-10 (G9-10), then R10-1 (L9-5, L9-6, L9-4): the last gates for a ranking
                // plan, after every other check, each with fixed text that repeats no question
                // word: a word no known element reads (checked first, so its earlier refusals
                // keep their message), quoted or bracketed text, an ambiguous ranking metric,
                // and a structural qualifier outside the positions G9-10 names.
                if (p.unaccountedWords.nonEmpty)
                  refuse(
                    "UNSUPPORTED_OPERATION",
                    QueryPlanner.UnaccountedWordsMessage,
                    AnswerReasonCode.UnsupportedOperation,
                    qid
                  )
                else if (p.quotedOrBracketed)
                  refuse(
                    "UNSUPPORTED_OPERATION",
                    QueryPlanner.QuotedTextMessage,
                    AnswerReasonCode.UnsupportedOperation,
                    qid
                  )
                else if (p.metricAmbiguity.isDefined)
                  refuse(
                    "UNSUPPORTED_OPERATION",
                    p.metricAmbiguity.get,
                    AnswerReasonCode.UnsupportedOperation,
                    qid
                  )
                else if (p.unparsedQualifiers.nonEmpty)
                  refuse(
                    "UNSUPPORTED_OPERATION",
                    QueryPlanner.PopulationQualifierMessage,
                    AnswerReasonCode.UnsupportedOperation,
                    qid
                  )
                // R10-4R (G9-10, L9-4): the backstop. Every token of a ranking question must be
                // consumed by an element the final plan contains, or be a semantically empty
                // function word in an admitted position (PlanGrammar.tokenAccount); a word that an
                // earlier rule admitted but that the plan does not reflect is refused here. It
                // applies to every grammar ranking plan, and to any plan for a question in
                // ranking form.
                else if (
                  ranked && (version == RuntimeArtifacts.GrammarPlannerVersion ||
                    PlanGrammar.isRankingForm(q)) &&
                  PlanGrammar
                    .unappliedTokens(q, rp.plan.steps, rp.requiresFilterRestrictedMetric)
                    .nonEmpty
                )
                  refuse(
                    "UNSUPPORTED_OPERATION",
                    QueryPlanner.UnaccountedWordsMessage,
                    AnswerReasonCode.UnsupportedOperation,
                    qid
                  )
                else Right(rp)
              )
        }
    }
  }
}

object QueryPlanner {
  val MaxQuestionChars: Int = 2000

  /** The fixed refusal of an LLM plan naming text the question does not hold (R-P9-3 MINOR-A). */
  val UngroundedPlanMessage: String =
    "the proposed plan names a researcher, topic, venue or institution that does not occur in " +
      "the question"

  /** The fixed refusal of an LLM plan that drops a filter the question states (R9-8 MINOR-1). */
  val MissingFilterPlanMessage: String =
    "the proposed plan does not apply a topic, venue or institution filter that the question " +
      "states; a ranking is never returned without it"

  /**
   * The fixed refusal of a ranking question whose ranked researchers are qualified by words the
   * planner cannot apply as a filter (R9-8 MAJOR-1). The words are not repeated.
   */
  val PopulationQualifierMessage: String =
    "the question qualifies the ranked researchers with words that cannot be applied as a " +
      "topic, venue or institution filter; a ranking is never returned without its qualifier"

  /**
   * The fixed refusal of a ranking question with a word that no known element consumes (R9-10,
   * human decision G9-10). The words are not repeated.
   */
  val UnaccountedWordsMessage: String =
    "a ranking is answered only when every word of the question is read as a metric, window, " +
      "limit, recognised filter or the ranked population; this question has words that cannot " +
      "be read, so no ranking is returned"

  /**
   * The fixed refusal of a ranking question with non-empty quoted or bracketed text (R10-1, L9-5;
   * D10-D7). The text is not repeated.
   */
  val QuotedTextMessage: String =
    "a ranking question with quoted or bracketed text is not answered: such text is never read, " +
      "so a qualifier inside it could not be applied; ask without quotes or brackets"

  /**
   * The fixed refusal of a filter-like phrase the grammar cannot read as a topic, venue or
   * institution (T9 D1, R-P9 m1; fixed text since R10-1R, F2). The phrase is not repeated.
   */
  val UninterpretableFilterMessage: String =
    "the question has a filter-like phrase that cannot be interpreted as a topic, venue or " +
      "institution; a result is never returned without it"

  /**
   * The fixed refusal of a plan with a topic, venue or institution filter that would not be
   * applied: a second filter, or a filter on a step other than the ranking step (T9 D1, R-P9 m1;
   * fixed text since R10-1R, F2). The filter values are not repeated.
   */
  val SeveralFiltersMessage: String =
    "only one topic, venue or institution filter is supported, on a ranking or explanation step; " +
      "this plan has a filter that would not be applied, so no result is returned"

  /** The fixed start of the refusal of a ranking limit above the maximum (R10-1R, F2). */
  val LimitOutOfRangeMessage: String = "the requested ranking limit exceeds the maximum"

  /** The fixed refusal of a requested year range that is empty (R10-1R, F2). */
  val EmptyYearsMessage: String = "the requested years are empty (the start is after the end)"

  /** The fixed start of the refusal of years no computed window covers (R10-1R, F2). */
  val UncoveredYearsMessage: String = "no computed window covers the requested years"

  /**
   * The fixed refusal of a plan that fails the core `QueryPlan` contract (R10-2R, NIT-C; code
   * `PLAN_INVALID`). The validator's messages are not repeated: they can quote a value.
   */
  val PlanInvalidMessage: String =
    "the plan does not satisfy the core QueryPlan contract, so it is refused"

  /**
   * The identifiers of the core `QueryPlan` contract rules a `PLAN_INVALID` refusal may name
   * (R10-3R, F-NIT-C). Each is matched on the validator's fixed message text, never on a value; a
   * violation outside these is reported as `OTHER`.
   */
  val PlanRuleIds: Vector[String] = Vector(
    "NFC",
    "NON_BLANK",
    "NO_SURROUNDING_WHITESPACE",
    "NO_CONTROL_CHARACTERS",
    "MAX_LENGTH",
    "OTHER"
  )

  /** The rule identifier of one validator message ([[PlanRuleIds]]). */
  private[runtime] def planRuleId(validatorMessage: String): String =
    validatorMessage match {
      case "must be in Unicode NFC form" => "NFC"
      case "must not be blank" | "must not be empty" => "NON_BLANK"
      case "must not have leading or trailing whitespace" => "NO_SURROUNDING_WHITESPACE"
      case "must not contain control characters" => "NO_CONTROL_CHARACTERS"
      case m if m.matches("must be at most \\d+ characters") => "MAX_LENGTH"
      case _ => "OTHER"
    }

  /**
   * The fixed `PLAN_INVALID` refusal naming the violated rules (R10-3R, F-NIT-C): only identifiers
   * of [[PlanRuleIds]], distinct and in that order, never a value or a path.
   */
  def planInvalidMessage(validatorMessages: Vector[String]): String = {
    val found = validatorMessages.map(planRuleId).toSet
    val ids = PlanRuleIds.filter(found.contains)
    s"$PlanInvalidMessage (violated rule: ${(if (ids.isEmpty) Vector("OTHER") else ids).mkString(", ")})"
  }

  /** The fixed refusal of two different metrics after "by" (R10-1, L9-6; D10-D8). */
  val TwoByMetricsMessage: String =
    "the question names more than one ranking metric after \"by\"; a ranking uses one metric"

  /**
   * The fixed refusal of several metric phrases without a single metric after "by" (R10-1, L9-6;
   * D10-D8): two metrics in the ranking clause, or a further metric in a clause that does not refer
   * back to the ranked researchers.
   */
  val SeveralMetricsMessage: String =
    "the question names several metrics and no single metric after \"by\", so the ranking metric " +
      "is ambiguous; name one, for example \"ranked by distinct coauthors\""

  /**
   * The fixed uncertainty note of a ranking whose metric follows "by" while the question names
   * another metric (R10-1, L9-6; D10-D8). Only enum wire names, never question text.
   */
  def byMetricNote(primary: CollaborationMetric, others: Vector[CollaborationMetric]): String =
    s"The ranking uses ${primary.wire}, the metric named after \"by\"; the question also names " +
      s"${others.map(_.wire).mkString(", ")}, which ${if (others.size == 1) "is" else "are"} " +
      "not used to rank."

  /** Allowlisted plan parameters the workflow never reads; a plan holding one is refused (n3). */
  val UnusedIdParameters: Set[String] = Set(
    PlanParameters.ResearcherId,
    PlanParameters.SecondResearcherId,
    PlanParameters.CommunityId
  )
}

/**
 * Request constraints applied to a plan (R10-1, D10-D6), built only by [[RequestConstraints]] after
 * it found each value compatible with the question's own plan. `startYear`/`endYear` fill years the
 * question does not state; `filter` (a `PlanParameters` filter key and its text) and `limit` are
 * added to the ranking step, which has none of its own.
 */
final case class PlanOverrides(
    startYear: Option[Int] = None,
    endYear: Option[Int] = None,
    filter: Option[(String, String)] = None,
    limit: Option[Int] = None
) {
  def isEmpty: Boolean = this == PlanOverrides.Empty

  private[runtime] def applyTo(question: String, p: PlanGrammar.Parsed): PlanGrammar.Parsed =
    if (isEmpty) p
    else
      p.copy(
        steps = p.steps.map(s =>
          if (s.operation != QueryOperation.ResearcherRanking) s
          else
            s.copy(parameters =
              s.parameters ++ filter ++ limit.map(PlanParameters.Limit -> _.toString)
            )
        ),
        requestedStart = startYear.orElse(p.requestedStart),
        requestedEnd = endYear.orElse(p.requestedEnd),
        requiresFilterRestrictedMetric = p.requiresFilterRestrictedMetric ||
          (filter.isDefined && PlanGrammar.hasRestrictedWording(question))
      )
}

object PlanOverrides {
  val Empty: PlanOverrides = PlanOverrides()
}

/** What one use of the LLM planner cost (audited, review R-P9 m2). */
final case class PlannerUsage(
    modelId: String,
    inputTokens: Option[Long],
    outputTokens: Option[Long]
)

/**
 * The optional LLM planner (RAG.md section 13.2), used only when the grammar cannot parse. Its
 * output is JSON checked against `query-plan-v1`, then converted to steps that the planner checks
 * again with the core validator. At most `maxRetries` retries; any failure refuses the question.
 * The constructor is package-private (R10-2R, MIN-1; L9-7): the planner stays disabled, and only
 * code in package `scholarchain.rag.runtime` (tests with a scripted transport) can build one.
 */
final class LlmPlanner private[runtime] (
    transport: ModelTransport,
    maxRetries: Int,
    maxTokens: Int
) {

  /** The plan and the planner's model ID and token counts (summed over attempts). */
  def plan(question: String): Either[String, (PlanGrammar.Parsed, PlannerUsage)] = {
    var inTok = Option.empty[Long]
    var outTok = Option.empty[Long]
    def add(a: Option[Long], b: Option[Long]) =
      if (a.isEmpty && b.isEmpty) None else Some(a.getOrElse(0L) + b.getOrElse(0L))
    for {
      prompt <- RuntimeArtifacts.plannerPrompt
      schema <- RuntimeArtifacts.queryPlanSchema
      text = prompt.render(Map("QUESTION" -> question))
      out <- StructuredOutputPolicy
        .run(maxRetries) { () =>
          transport
            .complete(ModelRequest(text, maxTokens, 0.0))
            .left
            .map(f => StructuredFailure.Unavailable(f.code))
            .flatMap { r =>
              inTok = add(inTok, r.inputTokens)
              outTok = add(outTok, r.outputTokens)
              LlmPlanner.decode(r.text, schema).left.map(m => StructuredFailure.Invalid(m))
            }
        }
        .left
        .map(_.detail)
    } yield (out._1, PlannerUsage(transport.modelId, inTok, outTok))
  }

}

object LlmPlanner {

  def decode(text: String, schema: JsonSchemaLite): Either[String, PlanGrammar.Parsed] =
    scala.util.Try(ujson.read(text)).toOption.toRight("not JSON").flatMap { j =>
      val vs = schema.violations(j)
      if (vs.nonEmpty) Left(vs.take(5).mkString("; "))
      else {
        val steps = j("steps").arr.toVector.map { s =>
          QueryStep(
            QueryOperation.fromWire(s("operation").str).get,
            s("parameters").obj.toMap.map((k, v) => k -> v.str)
          )
        }
        val ps = steps.flatMap(_.parameters)
        def year(k: String) = ps.collectFirst { case (`k`, v) => v }.flatMap(_.toIntOption)
        def label(k: String) = ps.collectFirst { case (`k`, v) => v }
        Right(
          PlanGrammar.Parsed(
            steps,
            year(PlanParameters.WindowStartYear),
            year(PlanParameters.WindowEndYear),
            label(PlanParameters.FromWindow),
            label(PlanParameters.ToWindow),
            // The model's flag is schema-checked but never trusted: the planner recomputes it
            // (PlanGrammar.checkLlmPlan, review R-P9 m1).
            false
          )
        )
      }
    }
}
