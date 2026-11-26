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
      unaccountedWords: Vector[String] = Vector.empty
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
        "maximum\\s+coauthors|largest\\s+author\\s+teams?|largest\\s+number\\s+of\\s+authors"),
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
        "how\\s+many\\s+(publications|papers)|most\\s+prolific|published\\s+the\\s+most"),
    CollaborationMetric.Coreness -> "coreness|k-core|kcore|core\\s+number|densely\\s+embedded",
    CollaborationMetric.BridgeScore ->
      ("bridg|connecting\\s+(otherwise\\s+)?separate|broker|structural(ly)?\\s+important|" +
        "connect(ing|s)?\\s+(different\\s+|separate\\s+)?communities|participation\\s+coefficient|" +
        "cross-community\\s+degree|communities\\s+connected")
  )

  private def metricsIn(lower: String): Vector[CollaborationMetric] =
    MetricPatterns
      .flatMap((m, p) => p.r.findFirstMatchIn(lower).map(x => (x.start, m)))
      .sortBy(_._1)
      .map(_._2)
      .distinct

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
    "would",
    "will",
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
   * is returned: the planner refuses the question with fixed text, so a qualifier is applied as a
   * filter or refused, never dropped, whatever the noun.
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
    MetricPatterns.flatMap((_, p) =>
      s"(?i)(?:$p)".r.findAllMatchIn(q).map(m => (wordStart(m.start), wordEnd(m.end)))
    )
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

  /** The lexicon of known words (R9-10): every word class of the grammar, minus negations. */
  private lazy val Lexicon: Set[String] =
    (Stop ++ BadTopicStart ++ PreNominalStructural ++ SubjectLead ++ PopulationNouns ++
      NotTopicWords ++ RankingVocabulary -- NumberWords.keySet + "one") -- NeverAccounted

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
   * fixed text (`QueryPlanner.UnaccountedWordsMessage`), so no question word is ever dropped.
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
    val qj = withoutJsonLike(Normalizer.normalize(question, Normalizer.Form.NFC))
    val filterSpans = filtersIn(qj, postNominal = true)._2 ++
      (if (llmReading) filtersIn(qj, cutAtConnectors = true, postNominal = true)._2
       else Vector.empty)
    val q = withoutQuoted(qj)
    val spans = filterSpans ++ metricSpansIn(q) ++ planValues.flatMap(valueSpansIn(q, _))
    val toks = Token.r.findAllIn(blankMarked(q, spans)).toVector
    val lower = toks.map(_.toLowerCase(Locale.ROOT))
    def wordAt(i: Int): Option[String] = lower.lift(i).filter(t => isWordToken(t))
    val sentenceEnds = Set(".", "?", "!")
    // On the LLM path only the clauses that name the ranked population are read (see above).
    val clauseOf = toks.scanLeft(0)((c, t) => if (ClauseEnds.contains(t)) c + 1 else c).tail
    val populationClauses = toks.indices
      .filter(i => isWordToken(toks(i)) && PopulationNouns.contains(nounForm(toks(i))))
      .map(clauseOf)
      .toSet
    var sentence = 0
    val left = Vector.newBuilder[String]
    toks.indices.foreach { i =>
      val t = toks(i)
      if (sentenceEnds.contains(t)) sentence += 1
      else if (llmReading && !populationClauses.contains(clauseOf(i))) ()
      else if (isWordToken(t)) {
        val l = nounForm(t)
        val numeric = t.head.isDigit || (NumberWords.contains(l) && l != "one")
        val limitPosition =
          i > 0 && lower(i - 1) == "top" || wordAt(i + 1).exists(n => PopulationNouns(nounForm(n)))
        def linksToFilter: Boolean = {
          val j = toks.indexWhere(x => !FilterLinkWords.contains(x.toLowerCase(Locale.ROOT)), i)
          j >= 0 && toks(j) == "|"
        }
        val known =
          if (numeric) t.matches("\\d{4}(-\\d{4})?") || limitPosition
          else
            Lexicon.contains(l) || l.matches(WindowLabel) ||
            (sentence > 0 && OutputRequestWords.contains(l)) ||
            (FilterLinkWords.contains(l) && linksToFilter)
        if (!known) left += t
      }
    }
    val unreadFrom = postNominalFrom(q).collect { case (phrase, _, _, false) =>
      phrase.split("\\s+").toVector.filterNot(w => w.head.isDigit || w.matches(WindowLabel))
    }.flatten
    (left.result() ++ unreadFrom).distinct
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
    val out = Map.newBuilder[String, String]
    val spans = Vector.newBuilder[(Int, Int)]
    val venue = find(
      "(?i)\\b(?:published\\s+(?:in|at)|at\\s+the\\s+venue|in\\s+the\\s+venue|venue)\\s+\"?([^\",.?;!]+?)\"?" +
        FilterEnd,
      q
    )
    venue.foreach { (v, s, e) => cleanText(v).foreach(out += K.Venue -> _); spans += ((s, e)) }
    val inst = find(
      "\\b(?:affiliated\\s+with|at\\s+the\\s+institution|at)\\s+(?:the\\s+)?" +
        "([A-Z][\\p{L}&'’.-]*(?:\\s+(?:of|for|and|[A-Z][\\p{L}&'’.-]*))*)" + FilterEnd,
      q
    ).filter((_, s, _) => !venue.exists((_, vs, ve) => s >= vs && s < ve))
    inst.foreach { (v, s, e) => cleanText(v).foreach(out += K.Institution -> _); spans += ((s, e)) }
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
      spans += ((s, e)); cleanText(v)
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
            out += K.Topic -> v; spans += ((s, e)); Some(v)
          case Some(v) if seen.exists(_.equalsIgnoreCase(v)) =>
            spans += ((s, e)); seen
          case Some(v) => conflicts += s"${K.Topic}=$v"; spans += ((s, e)); seen
          case None => seen
        }
      }
    (out.result(), spans.result(), conflicts.result())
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

  private def limitIn(lower: String): Option[Int] =
    "\\btop\\s+(\\d{1,4})\\b".r
      .findFirstMatchIn(lower)
      .orElse(
        "\\b(\\d{1,4})\\s+(?:researchers|people|authors|scientists)\\b".r.findFirstMatchIn(lower)
      )
      .map(_.group(1).toInt)
      .orElse(
        NumberWords.collectFirst {
          case (w, n)
              if s"\\b(?:top\\s+)?$w\\s+(?:researchers|people|authors|scientists)\\b".r
                .findFirstIn(lower)
                .isDefined || s"\\btop\\s+$w\\b".r.findFirstIn(lower).isDefined =>
            n
        }
      )

  private def hopsIn(lower: String): Option[Int] =
    "\\bwithin\\s+(\\d)\\s+hops?\\b".r.findFirstMatchIn(lower).map(_.group(1).toInt)

  private def has(lower: String, re: String): Boolean = re.r.findFirstIn(lower).isDefined

  /** Wording that asks for a metric restricted to a filter (decision S3, limitation L9-1). */
  private val RestrictedWording: String =
    "only\\s+(counting|including)|counting\\s+only|restricted\\s+to|limited\\s+to|" +
      "(papers|publications|works)\\s+(in|on|about)\\s+(the\\s+)?(topic|venue|field)"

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
      val limit = limitIn(lower).getOrElse(defaultLimit)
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
      val semantic =
        has(lower, "\\b(explain|describe|summari[sz]e|summary|tell\\s+me\\s+about|known\\s+for)\\b")
      val steps: Vector[QueryStep] =
        if (names.isEmpty) {
          if (isRanking) {
            val primary = metrics.head
            val filterParams = withFilters.toVector.sortBy(_._1).take(1)
            val rankStep = step(
              Op.ResearcherRanking,
              (Vector(K.Metric -> primary.wire, K.Limit -> limit.toString) ++ filterParams ++
                Option.when(primary == CollaborationMetric.BridgeScore)(
                  K.BridgeMeasureKey -> measure.wire
                ))*
            )
            val extra = metrics.drop(1).map {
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
            else Vector.empty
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
 */
final class QueryPlanner(
    windows: Vector[String],
    budgets: RuntimeBudgets,
    llm: Option[LlmPlanner] = None
) {

  private val parsedWindows: Vector[TimeWindow] =
    windows
      .flatMap(w => TimeWindow.parse(w).toOption)
      .sortBy(w => (w.startYear, -w.endYear, w.label))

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
          if (s > e) Left(s"the requested years $s-$e are empty")
          else
            parsedWindows.find(w => w.startYear == s && w.endYear == e) match {
              case Some(w) => Right((w, None))
              case None =>
                parsedWindows
                  .filter(w => w.startYear <= s && w.endYear >= e)
                  .minByOption(w => (w.endYear - w.startYear, w.startYear))
                  .toRight(
                    s"no computed window covers $s-$e (computed: ${parsedWindows.map(_.label).mkString(", ")})"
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

  def plan(
      question: String,
      runtimeRunId: String,
      prov: RuntimeProvenance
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
          // would otherwise be an unfiltered result presented as if it were filtered.
          refuse(
            "UNSUPPORTED_OPERATION",
            s"the filter phrase '${uninterpretable.head}' cannot be interpreted as a topic, " +
              "venue or institution",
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
          assemble(q, runtimeRunId, prov, p, version, qid).map(_.copy(llmPlanner = usage))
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
    if (p.ungroundedMentions > 0)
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
        s"only one topic, venue or institution filter is supported; not applied: " +
          p.unappliedFilters.mkString(", "),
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
        s"a ranking of ${tooBig.get} exceeds the limit of ${PlanParameters.MaxLimit}",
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
              id <- StableIds.queryPlan(runtimeRunId, q)
              pv <- prov.of(Vector(prov.graphRunId))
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
              _ <- Validation.validate(plan).left.map(_.map(_.toString).mkString("; "))
            } yield RuntimePlan(plan, w.label, p.requiresFilterRestrictedMetric, note)
            built.left
              .map(m =>
                RuntimeError("PLAN_INVALID", m, Some(AnswerReasonCode.UnsupportedOperation), qid)
              )
              .flatMap(rp =>
                // R9-10 (G9-10): the last gate for a ranking plan, after every other check: a
                // question word that no known element consumes refuses the ranking (fixed text).
                if (p.unaccountedWords.nonEmpty)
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

  /** Allowlisted plan parameters the workflow never reads; a plan holding one is refused (n3). */
  val UnusedIdParameters: Set[String] = Set(
    PlanParameters.ResearcherId,
    PlanParameters.SecondResearcherId,
    PlanParameters.CommunityId
  )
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
 */
final class LlmPlanner(transport: ModelTransport, maxRetries: Int, maxTokens: Int) {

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
