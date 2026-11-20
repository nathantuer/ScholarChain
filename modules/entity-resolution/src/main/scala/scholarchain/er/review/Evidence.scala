package scholarchain.er.review

import scholarchain.core.model.{AuthorMention, MatchCandidate, MatchCandidateKind, SourceType}
import scholarchain.core.model.WorkRecord
import scholarchain.er.exact.IdentifierSet
import scholarchain.er.input.{Bibliography, CuratedIndex}

/**
 * The blinded, human-readable evidence of one queue item (ER.md section 15.4). A row holds source
 * data only: never a score, outcome, path, state, confidence, rule, reason code or feature.
 */
object Evidence {

  /** Per-side keys, in row and CSV order. */
  val SideKeys: Vector[String] = Vector(
    "entityId",
    "entityType",
    "source",
    "sourceRecordIds",
    "namesAsWritten",
    "urls",
    "title",
    "year",
    "venue",
    "coauthors",
    "affiliations",
    "identifiers",
    "mentionWork",
    "mentionPosition",
    "mentionTeamSize"
  )

  /**
   * Top-level row keys, in order. No `split` (O21 Q2): the labeler does not see it; it is kept in
   * the sealed files and recomputed from the candidate ID by ER-E2. No `candidateId` and no
   * `candidateSourceRecordIds` (review R-ER-E1-2 MINOR-A, O22 Q1): with the published formulas the
   * candidate ID would let a labeler recompute the hidden split and the sampling hash, so both go
   * to `sealed/strata.jsonl` only. Residual risk (ER.md section 15.4): the per-side entity IDs stay
   * visible, and the `mc1:` formula over them is public in core, so a determined labeler could
   * still recompute the candidate ID; the protocol forbids it.
   */
  val RowKeys: Vector[String] = Vector(
    "itemId",
    "queueVersion",
    "kind",
    "candidateKind",
    "left",
    "right"
  )

  private val OrcidPattern = "[0-9]{4}-[0-9]{4}-[0-9]{4}-[0-9]{3}[0-9X]".r

  private def arr(xs: Vector[String]): ujson.Arr =
    ujson.Arr(xs.map(x => ujson.Str(x): ujson.Value)*)
  private def optS(o: Option[String]): ujson.Value = o.map(ujson.Str(_)).getOrElse(ujson.Null)
  private def optI(o: Option[Int]): ujson.Value =
    o.map(i => ujson.Num(i.toDouble)).getOrElse(ujson.Null)
  private def distinct(xs: Vector[String]): Vector[String] = xs.filter(_.strip().nonEmpty).distinct

  def workUrls(w: WorkRecord): Vector[String] =
    (if (w.source == SourceType.Dblp) Vector(s"https://dblp.org/rec/${w.sourceRecordId}")
     else Vector.empty) ++
      (if (w.source == SourceType.OpenAlex && w.sourceRecordId.startsWith("W"))
         Vector(s"https://openalex.org/${w.sourceRecordId}")
       else Vector.empty) ++
      w.doi.map(doiUrl).toVector ++
      w.arxivId.map(a => s"https://arxiv.org/abs/$a").toVector

  /**
   * A DOI resolver URL with the DOI percent-encoded (review R-ER-E1 NIT-2): every UTF-8 byte other
   * than an ASCII letter, digit, `-`, `.`, `_`, `~` or `/` is written as `%XX`.
   */
  def doiUrl(doi: String): String = {
    val safe = (c: Int) =>
      (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') ||
        "-._~/".indexOf(c) >= 0
    val enc = doi
      .getBytes(java.nio.charset.StandardCharsets.UTF_8)
      .map(b => b & 0xff)
      .map(b => if (safe(b)) b.toChar.toString else f"%%$b%02X")
      .mkString
    s"https://doi.org/$enc"
  }

  def identifierUrls(ids: Vector[String]): Vector[String] = ids.flatMap { s =>
    val (ns, v) = (s.takeWhile(_ != ':'), s.dropWhile(_ != ':').drop(1))
    if (OrcidPattern.matches(v) && ns.contains("orcid")) Vector(s"https://orcid.org/$v")
    else if (ns.contains("openalex") && (v.startsWith("A") || v.startsWith("W")))
      Vector(s"https://openalex.org/$v")
    else if (ns == "doi") Vector(doiUrl(v))
    else Vector.empty
  }

  private def idStrings(s: IdentifierSet): Vector[String] =
    s.values.toVector.flatMap((ns, vs) => vs.map(v => s"${ns.key}:$v")).sorted

  private def venueOf(bib: Bibliography, sw: Option[String], w: Option[WorkRecord]) =
    sw.flatMap(bib.workAttributes.get)
      .flatMap(_.venueText)
      .orElse(w.flatMap(_.venueId).flatMap(bib.venues.get).map(_.name))

  private def side(
      id: String,
      entityType: String,
      source: Option[String],
      recordIds: Vector[String],
      names: Vector[String],
      ids: Vector[String],
      work: Option[WorkRecord],
      venue: Option[String],
      coauthors: Vector[String],
      affiliations: Vector[String],
      year: Option[Int],
      mentionWork: Option[String],
      position: Option[Int],
      teamSize: Option[Int] = None
  ): ujson.Obj = ujson.Obj(
    "entityId" -> id,
    "entityType" -> entityType,
    "source" -> optS(source),
    "sourceRecordIds" -> arr(distinct(recordIds)),
    "namesAsWritten" -> arr(distinct(names)),
    "urls" -> arr(distinct(work.toVector.flatMap(workUrls) ++ identifierUrls(ids))),
    "title" -> optS(work.map(_.title)),
    "year" -> optI(year),
    "venue" -> optS(venue),
    "coauthors" -> arr(distinct(coauthors)),
    "affiliations" -> arr(distinct(affiliations)),
    "identifiers" -> arr(distinct(ids)),
    "mentionWork" -> optS(mentionWork),
    "mentionPosition" -> optI(position),
    "mentionTeamSize" -> optI(teamSize)
  )

  private def mentionSide(id: String, idx: CuratedIndex): ujson.Obj = {
    val bib = idx.bibliography
    val m: Option[AuthorMention] = bib.mentions.get(id)
    val auth = bib.authorships.get(id)
    val sw = auth.map(_.sourceWorkId)
    val work = sw.flatMap(bib.works.get)
    val attrs = bib.mentionAttributes.get(id)
    val team = sw.flatMap(bib.teams.get).map(_.mentionIds).getOrElse(Vector.empty)
    val coauthors =
      if (team.nonEmpty) team.filterNot(_ == id).flatMap(bib.mentions.get).map(_.rawName)
      else work.toVector.flatMap(_.authors).filterNot(_.mentionId == id).map(_.rawName)
    val ids = idStrings(idx.identifiersOf(id)) ++ m.flatMap(_.orcid).map(o => s"orcid:$o").toVector
    side(
      id,
      "mention",
      m.map(_.provenance.sourceType.wire).orElse(auth.map(_.source.wire)),
      m.toVector.flatMap(_.provenance.sourceRecordIds) ++ auth.map(_.sourceRecordId).toVector,
      m.map(_.rawName).toVector ++ attrs.flatMap(_.sourceDisplayName).toVector,
      distinct(ids).sorted,
      work,
      venueOf(bib, sw, work),
      coauthors,
      attrs.toVector.flatMap(_.affiliationTexts) ++
        m.toVector.flatMap(_.institutionIds).flatMap(bib.institutions.get).map(_.name),
      work.flatMap(_.year).orElse(auth.flatMap(_.year)),
      sw,
      // 1-based author position, with the team size beside it (review R-ER-E1 NIT-3). The team
      // size is the authorship's `authorCount` where present (R-ER-E1-2 NIT-g), else the team's,
      // else the number of mention IDs or work authors.
      auth.map(_.position).orElse(m.map(_.position)),
      auth
        .map(_.authorCount)
        .filter(_ > 0)
        .orElse(sw.flatMap(bib.teams.get).map(_.authorCount).filter(_ > 0))
        .orElse(Option.when(team.nonEmpty)(team.size))
        .orElse(work.map(_.authors.size).filter(_ > 0))
    )
  }

  private def workSide(id: String, idx: CuratedIndex): ujson.Obj = {
    val bib = idx.bibliography
    val w = bib.works.get(id)
    side(
      id,
      "work",
      w.map(_.source.wire),
      w.map(_.sourceRecordId).toVector,
      w.toVector.flatMap(_.authors).map(_.rawName),
      idStrings(idx.identifiersOf(id)),
      w,
      venueOf(bib, Some(id), w),
      Vector.empty,
      Vector.empty,
      w.flatMap(_.year),
      None,
      None
    )
  }

  private def personSide(id: String, idx: CuratedIndex): ujson.Obj = {
    val ids = idStrings(idx.personIdentifiers.getOrElse(id, idx.identifiersOf(id)))
    val withSelf = if (OrcidPattern.matches(id)) (s"orcid:$id" +: ids).distinct.sorted else ids
    side(
      id,
      "person-record",
      Some(SourceType.Orcid.wire),
      Vector(id),
      Vector.empty,
      withSelf,
      None,
      None,
      Vector.empty,
      Vector.empty,
      None,
      None,
      None
    )
  }

  /** The blinded row of a candidate. */
  def row(c: MatchCandidate, idx: CuratedIndex): ujson.Obj = {
    val (l, r) = c.candidateKind match {
      case MatchCandidateKind.WorkWork => (workSide(c.leftId, idx), workSide(c.rightId, idx))
      case MatchCandidateKind.MentionPersonRecord =>
        (mentionSide(c.leftId, idx), personSide(c.rightId, idx))
      case _ => (mentionSide(c.leftId, idx), mentionSide(c.rightId, idx))
    }
    ujson.Obj(
      "itemId" -> ReviewQueue.itemIdOf(c.candidateId),
      "queueVersion" -> ReviewQueue.Version,
      "kind" -> ReviewQueue.kindOf(c),
      "candidateKind" -> c.candidateKind.wire,
      "left" -> l,
      "right" -> r
    )
  }

  /** CSV header: the top-level scalar keys, then `left.<key>` and `right.<key>`. */
  val CsvHeader: Vector[String] =
    RowKeys.filterNot(k => k == "left" || k == "right") ++
      Vector("left", "right").flatMap(s => SideKeys.map(k => s"$s.$k"))

  /** Renders one JSON value as a CSV cell: arrays joined with ` | `, null as empty. */
  def cell(v: ujson.Value): String = v match {
    case ujson.Null => ""
    case ujson.Str(s) => s
    case ujson.Num(n) if n.isWhole => n.toLong.toString
    case ujson.Num(n) => n.toString
    case ujson.Arr(xs) => xs.map(cell).mkString(" | ")
    case other => ujson.write(other)
  }

  def csvRow(row: ujson.Obj): Vector[String] =
    CsvHeader.map { h =>
      h.split('.') match {
        case Array(s, k) => cell(row(s)(k))
        case _ => cell(row(h))
      }
    }
}
