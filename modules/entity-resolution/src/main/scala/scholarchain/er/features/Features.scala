package scholarchain.er.features

import scholarchain.core.ids.IdEncoding
import scholarchain.core.model.SourceType
import scholarchain.er.exact.{EntityLevel, ExactIdRules, IdentifierSet, NamespaceComparison}
import scholarchain.er.input.{Bibliography, CuratedIndex}
import scholarchain.er.normalize.{CompareNormalization, NameCompare, ParsedName}

/**
 * The feature values of one pair under `er-features-v1`. `values` holds only the features whose
 * evidence was present; `missing` lists, in declaration order, the features omitted for missing
 * evidence (reason codes `MISSING_<FEATURE>`). `comparisons` are the ER-A exact comparisons of the
 * pair's level. `sources` are the stable IDs through which every record the features read resolves
 * (review R-ER-B1 MINOR-5; ER.md section 8.2): the two compared IDs and, for mentions, their `sw1:`
 * source works. `omittedCodes` are reason codes of features omitted for a reason other than missing
 * evidence (`MISSING_EXACT_ID_MULTI_VALUED`, decision O9 Q8).
 */
final case class FeatureVector(
    values: Map[String, Double],
    missing: Vector[String],
    comparisons: Vector[NamespaceComparison],
    sources: Vector[String],
    omittedCodes: Vector[String] = Vector.empty
) {
  def missingCodes: Vector[String] = missing.map(Features.missingCode) ++ omittedCodes
}

/** Everything the researcher features read about one author mention (ER.md section 8.1). */
final case class MentionView(
    mentionId: String,
    source: Option[SourceType],
    sourceWorkId: Option[String],
    workId: Option[String],
    position: Option[Int],
    authorCount: Option[Int],
    year: Option[Int],
    name: Option[ParsedName],
    team: Option[Vector[(String, Option[ParsedName])]],
    institutionIds: Vector[String],
    affiliationTexts: Vector[String],
    venueId: Option[String],
    venueName: Option[String],
    identifiers: IdentifierSet
)

/** Everything the work features read about one source work record (ER.md section 8.1). */
final case class WorkView(
    sourceWorkId: String,
    source: Option[SourceType],
    title: Option[String],
    year: Option[Int],
    venueId: Option[String],
    venueName: Option[String],
    authors: Option[Vector[Option[ParsedName]]],
    identifiers: IdentifierSet
)

/** Builds views from a [[CuratedIndex]]; missing records give empty fields, never errors. */
object Views {

  private def parsed(raw: String): Option[ParsedName] =
    CompareNormalization.parseName(raw).toOption

  private def venueNameOf(b: Bibliography, sw: Option[String], venueId: Option[String]) =
    sw.flatMap(b.workAttributes.get)
      .flatMap(_.venueText)
      .orElse(venueId.flatMap(b.venues.get).map(_.name))

  /**
   * The view of mention `id`. Its source work (`sw1:`) is the `MentionAuthorship.sourceWorkId` when
   * an authorship record exists; otherwise (review R-ER-B1 MINOR-4, ER.md section 8.1) it is
   * derived from the mention's own provenance: `StableIds.sourceWork(sourceType, first
   * sourceRecordId)`. This **assumes** the first provenance record ID of a mention is its source
   * record key (unverified against the Hadoop contract; ER.md section 8.1). The DB-M1 and DB-M2
   * tests run both with and without authorships; an invalid key gives no source work, and the
   * features that need it are omitted.
   */
  def mention(index: CuratedIndex, id: String): MentionView = {
    val b = index.bibliography
    val m = b.mentions.get(id)
    val a = b.authorships.get(id)
    val sw = a.map(_.sourceWorkId).orElse {
      m.flatMap(mm =>
        mm.provenance.sourceRecordIds.headOption.flatMap(k =>
          scholarchain.core.ids.StableIds.sourceWork(mm.provenance.sourceType, k).toOption
        )
      )
    }
    val team = sw.flatMap(b.teams.get)
    val work = sw.flatMap(b.works.get)
    MentionView(
      mentionId = id,
      source = a.map(_.source).orElse(m.map(_.provenance.sourceType)),
      sourceWorkId = sw,
      workId = a.map(_.workId).orElse(m.map(_.workId)),
      position = a.map(_.position).orElse(m.map(_.position)),
      authorCount = a.map(_.authorCount).orElse(team.map(_.authorCount)),
      year = a.flatMap(_.year).orElse(team.flatMap(_.year)).orElse(work.flatMap(_.year)),
      name = m.flatMap(mm => parsed(mm.rawName)),
      team =
        team.map(_.mentionIds.map(t => (t, b.mentions.get(t).flatMap(x => parsed(x.rawName))))),
      institutionIds = m.map(_.institutionIds).getOrElse(Vector.empty),
      affiliationTexts =
        b.mentionAttributes.get(id).map(_.affiliationTexts).getOrElse(Vector.empty),
      venueId = work.flatMap(_.venueId),
      venueName = venueNameOf(b, sw, work.flatMap(_.venueId)),
      identifiers = index.identifiersOf(id)
    )
  }

  def work(index: CuratedIndex, sw: String): WorkView = {
    val b = index.bibliography
    val w = b.works.get(sw)
    val team = b.teams.get(sw)
    val authors = team
      .filter(_.authorCount > 0)
      .map(_.mentionIds.map(t => b.mentions.get(t).flatMap(x => parsed(x.rawName))))
      .orElse(
        w.map(_.authors).filter(_.nonEmpty).map(_.sortBy(_.position).map(x => parsed(x.rawName)))
      )
    WorkView(
      sourceWorkId = sw,
      source = w.map(_.source).orElse(team.map(_.source)),
      title = w.flatMap(x => CompareNormalization.title(x.title).toOption),
      year = w.flatMap(_.year).orElse(team.flatMap(_.year)),
      venueId = w.flatMap(_.venueId),
      venueName = venueNameOf(b, Some(sw), w.flatMap(_.venueId)),
      authors = authors,
      identifiers = index.identifiersOf(sw)
    )
  }
}

/**
 * Feature functions `er-features-v1` (ER.md section 8.2). Every function is pure; a feature whose
 * evidence is missing is omitted and listed in `missing`, never written as 0 or a negative value.
 * The `exactId.*` features keep the binding ER-A encoding (SAME 1, DIFFERENT -1, MISSING 0, INVALID
 * omitted with `EXACT_INVALID_<NS>`; ER.md section 4.3). No feature names DBLP-PID equality.
 */
object Features {

  val Version: String = "er-features-v1"

  /** Cap of `coauthor.sharedCount`. */
  val SharedCoauthorCap: Int = 5

  /** Cap of `year.distance` in years. */
  val YearDistanceCap: Int = 30

  /** Researcher features, in declaration order (ER.md section 8.2). */
  object R {
    val NameForm = "name.formJaroWinkler"
    val NameSurname = "name.surnameJaroWinkler"
    val NameGiven = "name.givenCompatible"
    val NameGivenFull = "name.givenFullEqual"
    val NameSuffix = "name.dblpSuffixRelation"
    val OrderPosition = "order.positionEqual"
    val OrderRelative = "order.relativePositionDistance"
    val CoauthorJaccard = "coauthor.jaccard"
    val CoauthorShared = "coauthor.sharedCount"
    val AffInstitution = "affiliation.institutionJaccard"
    val AffText = "affiliation.textTokenJaccard"
    val Year = "year.distance"
    val VenueId = "venue.idEqual"
    val VenueName = "venue.nameTokenJaccard"
    val Citation = "citation.neighbourhoodJaccard"
    val SourcePrior = "source.pairPrior"
    val All: Vector[String] = Vector(
      NameForm,
      NameSurname,
      NameGiven,
      NameGivenFull,
      NameSuffix,
      OrderPosition,
      OrderRelative,
      CoauthorJaccard,
      CoauthorShared,
      AffInstitution,
      AffText,
      Year,
      VenueId,
      VenueName,
      Citation,
      SourcePrior
    )
  }

  /** Work features, in declaration order (ER.md section 8.2). */
  object W {
    val TitleEqual = "title.normalizedEqual"
    val TitleJaccard = "title.tokenJaccard"
    val TitleChars = "title.levenshteinSimilarity"
    val Year = "year.distance"
    val VenueId = "venue.idEqual"
    val VenueName = "venue.nameTokenJaccard"
    val AuthorSurnames = "work.authorSurnameAgreement"
    val AuthorCount = "work.authorCountRatio"
    val SourcePrior = "source.pairPrior"
    val All: Vector[String] =
      Vector(TitleEqual, TitleJaccard, TitleChars, Year, VenueId, VenueName, AuthorSurnames)
        :+ AuthorCount :+ SourcePrior
  }

  /**
   * Words removed from affiliation texts before `affiliation.textTokenJaccard`: generic words that
   * almost every affiliation contains, which would make unrelated affiliations look similar.
   */
  val AffiliationStopwords: Set[String] = Set(
    "of",
    "the",
    "and",
    "for",
    "in",
    "at",
    "de",
    "la",
    "der",
    "und",
    "university",
    "univ",
    "universidad",
    "universite",
    "universitat",
    "department",
    "dept",
    "institute",
    "school",
    "college",
    "faculty",
    "laboratory",
    "lab",
    "center",
    "centre",
    "science",
    "sciences",
    "engineering",
    "technology",
    "computer"
  )

  /** `MISSING_<FEATURE>`: `name.formJaroWinkler` gives `MISSING_NAME_FORM_JARO_WINKLER`. */
  def missingCode(feature: String): String =
    "MISSING_" + feature
      .replaceAll("([a-z0-9])([A-Z])", "$1_$2")
      .replaceAll("[^A-Za-z0-9]+", "_")
      .toUpperCase(java.util.Locale.ROOT)

  /**
   * The order-free comparison text of a name: given parts (full or initial), then family tokens.
   */
  def formText(n: ParsedName): String =
    (n.givenParts.map(g => g.full.getOrElse(g.initial)) ++ n.familyTokens).mkString(" ")

  /** Coauthor key: surname and first initial, or the surname alone. */
  def coauthorKey(n: ParsedName): String =
    (n.surname +: n.initials.headOption.toVector).mkString(" ")

  /** Comparison-normalized words of texts, without `stop` words. */
  def words(texts: Iterable[String], stop: Set[String] = Set.empty): Set[String] =
    texts.flatMap(t => CompareNormalization.text(t).split(' ')).filter(_.nonEmpty).toSet -- stop

  /** The canonical key of a source pair (`DBLP|OPENALEX`, wire names sorted). */
  def sourcePairKey(a: SourceType, b: SourceType): String =
    IdEncoding.sortedDistinct(Vector(a.wire, b.wire)) match {
      case Vector(x) => s"$x|$x"
      case xs => xs.mkString("|")
    }

  private final class Acc(order: Vector[String]) {
    private var vs = Map.empty[String, Double]
    def put(name: String, v: Option[Double]): Unit = v.foreach(x => vs = vs.updated(name, x))
    def result(comparisons: Vector[NamespaceComparison], sources: Vector[String]): FeatureVector =
      FeatureVector(vs, order.filterNot(vs.contains), comparisons, sources)
  }

  private def both[A, B](a: Option[A], b: Option[A])(f: (A, A) => B): Option[B] =
    for { x <- a; y <- b } yield f(x, y)

  private def flag(b: Boolean): Double = if (b) 1.0 else 0.0

  private def yearDistance(a: Option[Int], b: Option[Int]): Option[Double] =
    both(a, b)((x, y) => math.min(math.abs(x - y), YearDistanceCap).toDouble)

  private def venueFeatures(
      acc: Acc,
      idName: String,
      textName: String,
      ids: (Option[String], Option[String]),
      names: (Option[String], Option[String])
  ): Unit = {
    acc.put(idName, both(ids._1, ids._2)((x, y) => flag(x == y)))
    acc.put(
      textName,
      both(names._1, names._2)((x, y) => Similarity.jaccard(words(Seq(x)), words(Seq(y)))).flatten
    )
  }

  private def prior(
      priors: Map[String, Double],
      a: Option[SourceType],
      b: Option[SourceType]
  ): Option[Double] = both(a, b)((x, y) => priors.getOrElse(sourcePairKey(x, y), 0.0))

  /** Reason code of an `exactId.*` feature omitted because a side is multi-valued (O9 Q8). */
  val MultiValuedCode: String = "MISSING_EXACT_ID_MULTI_VALUED"

  /**
   * `exactId.<ns>` values of the comparisons, except namespaces where either side holds more than
   * one distinct normalized valid value (O9 Q8: a multi-valued SAME is not the full single-valued
   * evidence; omitted with [[MultiValuedCode]]). As in `ExactPolicy` (review R-ER-B1-2 MINOR-C),
   * the count is over `NamespaceComparison.leftValues` and `rightValues`, so two spellings of one
   * value, or one valid plus one invalid value, are single-valued.
   */
  private def exactValues(
      cs: Vector[NamespaceComparison]
  ): (Map[String, Double], Vector[String]) = {
    val (multi, single) =
      cs.partition(c => c.leftValues.size > 1 || c.rightValues.size > 1)
    (
      single.flatMap(c => c.state.featureCode.map(s"exactId.${c.namespace.key}" -> _)).toMap,
      if (multi.nonEmpty) Vector(MultiValuedCode) else Vector.empty
    )
  }

  private def withExact(fv: FeatureVector, cs: Vector[NamespaceComparison]): FeatureVector = {
    val (vs, codes) = exactValues(cs)
    fv.copy(values = fv.values ++ vs, omittedCodes = fv.omittedCodes ++ codes)
  }

  /**
   * Researcher features of mention pair (`l`, `r`). `priors` is the source-pair prior table of the
   * scoring policy (`source.pairPrior`).
   */
  def researcher(l: MentionView, r: MentionView, priors: Map[String, Double]): FeatureVector = {
    val acc = new Acc(R.All)
    val names = both(l.name, r.name)((x, y) => (x, y))
    acc.put(R.NameForm, names.map((x, y) => Similarity.jaroWinkler(formText(x), formText(y))))
    acc.put(R.NameSurname, names.map((x, y) => Similarity.jaroWinkler(x.surname, y.surname)))
    acc.put(
      R.NameGiven,
      names.collect {
        case (x, y) if x.givenParts.nonEmpty && y.givenParts.nonEmpty =>
          if (NameCompare.givenCompatible(x, y)) 1.0 else -1.0
      }
    )
    acc.put(
      R.NameGivenFull,
      names.flatMap((x, y) =>
        both(x.givenParts.headOption.flatMap(_.full), y.givenParts.headOption.flatMap(_.full))(
          (p, q) => flag(p == q)
        )
      )
    )
    acc.put(
      R.NameSuffix,
      names.flatMap((x, y) => both(x.dblpSuffix, y.dblpSuffix)((p, q) => if (p == q) 1.0 else -1.0))
    )
    acc.put(R.OrderPosition, both(l.position, r.position)((p, q) => flag(p == q)))
    // NIT-4: a position outside 1..n is inconsistent evidence and is omitted, so the range holds.
    def relative(v: MentionView): Option[Double] =
      both(v.position, v.authorCount)((p, n) => (p, n)).collect {
        case (p, n) if p >= 1 && p <= n => if (n == 1) 0.0 else (p - 1).toDouble / (n - 1)
      }
    acc.put(R.OrderRelative, both(relative(l), relative(r))((p, q) => math.abs(p - q)))
    val pair = Set(l.mentionId, r.mentionId)
    def coauthors(v: MentionView): Option[Set[String]] =
      v.team
        .map(_.collect { case (id, Some(n)) if !pair.contains(id) => coauthorKey(n) }.toSet)
        .filter(_.nonEmpty)
    val co = both(coauthors(l), coauthors(r))((x, y) => (x, y))
    acc.put(R.CoauthorJaccard, co.flatMap((x, y) => Similarity.jaccard(x, y)))
    acc.put(
      R.CoauthorShared,
      co.map((x, y) => math.min((x intersect y).size, SharedCoauthorCap).toDouble)
    )
    def nonEmpty[A](v: Vector[A]) = Option(v).filter(_.nonEmpty)
    acc.put(
      R.AffInstitution,
      both(nonEmpty(l.institutionIds), nonEmpty(r.institutionIds))((x, y) =>
        Similarity.jaccard(x.toSet, y.toSet)
      ).flatten
    )
    acc.put(
      R.AffText,
      both(
        Option(words(l.affiliationTexts, AffiliationStopwords)).filter(_.nonEmpty),
        Option(words(r.affiliationTexts, AffiliationStopwords)).filter(_.nonEmpty)
      )(Similarity.jaccard).flatten
    )
    acc.put(R.Year, yearDistance(l.year, r.year))
    venueFeatures(acc, R.VenueId, R.VenueName, (l.venueId, r.venueId), (l.venueName, r.venueName))
    // R.Citation: defined, never computed: no v1 curated record type carries citations.
    acc.put(R.SourcePrior, prior(priors, l.source, r.source))
    val comparisons =
      ExactIdRules.compareLevel(EntityLevel.Researcher, l.identifiers, r.identifiers)
    val sources = IdEncoding.sortedDistinct(
      Vector(l.mentionId, r.mentionId) ++ l.sourceWorkId.toVector ++ r.sourceWorkId.toVector
    )
    withExact(acc.result(comparisons, sources), comparisons)
  }

  /**
   * Ordered surname agreement: positions (compared up to the shorter list) where both names parse
   * and the surnames are equal, divided by the **longer** list's length, so unequal team sizes
   * never reach 1.
   */
  private def surnameAgreement(
      a: Vector[Option[ParsedName]],
      b: Vector[Option[ParsedName]]
  ): Option[Double] = {
    val n = math.min(a.size, b.size)
    if (n == 0) None
    else {
      val agree = a.zip(b).count {
        case (Some(x), Some(y)) => x.surname == y.surname
        case _ => false
      }
      Some(agree.toDouble / math.max(a.size, b.size))
    }
  }

  /** Work features of source-work pair (`l`, `r`). */
  def work(l: WorkView, r: WorkView, priors: Map[String, Double]): FeatureVector = {
    val acc = new Acc(W.All)
    val titles = both(l.title, r.title)((x, y) => (x, y))
    acc.put(W.TitleEqual, titles.map((x, y) => flag(x == y)))
    acc.put(
      W.TitleJaccard,
      titles.flatMap((x, y) => Similarity.jaccard(x.split(' ').toSet, y.split(' ').toSet))
    )
    acc.put(W.TitleChars, titles.map((x, y) => Similarity.levenshteinSimilarity(x, y)))
    acc.put(W.Year, yearDistance(l.year, r.year))
    venueFeatures(acc, W.VenueId, W.VenueName, (l.venueId, r.venueId), (l.venueName, r.venueName))
    val authors = both(l.authors, r.authors)((x, y) => (x, y))
    acc.put(W.AuthorSurnames, authors.flatMap((x, y) => surnameAgreement(x, y)))
    acc.put(
      W.AuthorCount,
      authors.collect {
        case (x, y) if x.nonEmpty && y.nonEmpty =>
          math.min(x.size, y.size).toDouble / math.max(x.size, y.size)
      }
    )
    acc.put(W.SourcePrior, prior(priors, l.source, r.source))
    val comparisons = ExactIdRules.compareLevel(EntityLevel.Work, l.identifiers, r.identifiers)
    val sources = IdEncoding.sortedDistinct(Vector(l.sourceWorkId, r.sourceWorkId))
    withExact(acc.result(comparisons, sources), comparisons)
  }
}
