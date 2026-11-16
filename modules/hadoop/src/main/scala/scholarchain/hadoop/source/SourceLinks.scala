package scholarchain.hadoop.source

import scholarchain.core.ids.{ExternalIds, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validators}

/**
 * Work order HP2 (D1 items (c) and (g), approved 2026-11-12): the `SourceWorkTopic` and
 * `SourceMentionAttributes` records of one OpenAlex or Crossref work (CONTRACTS.md sections 5.10,
 * 5.11; mapping documented in `modules/hadoop/HADOOP.md`, "Work-topic links and source mention
 * attributes"). Every record carries the source's own provenance and is checked by core's
 * validator; a value core refuses is left out with an `INVALID_ATTRIBUTE` field diagnostic (as for
 * `SourceWorkAttributes`), a value of an unexpected JSON shape with `UNEXPECTED_SHAPE`. No ID
 * formula: `sw1:`, `am1:` and `tp1:` are the approved IDs.
 */
private[source] object SourceLinks {
  import Validators.given

  private def invalid(c: Collector, field: String, raw: String, what: String): Unit =
    c.issue(
      SourceDiagnosticCodes.InvalidAttribute,
      field,
      raw,
      s"$field value refused by core's $what rule; left out"
    )

  private def shape(c: Collector, field: String, v: ujson.Value, expected: String): Unit =
    c.issue(SourceDiagnosticCodes.UnexpectedShape, field, J.raw(v), s"expected $expected; left out")

  /**
   * The topic link at `field` with an optional topic ID, a label and a score, if core accepts it.
   */
  private def link(
      work: WorkRecord,
      prov: Provenance,
      field: String,
      topicId: Option[String],
      label: String,
      score: Option[Double],
      c: Collector
  ): Option[SourceWorkTopic] =
    // `sourceWork` cannot fail here: the work was built from the same source and record ID and
    // already passed core's validator (review U1-NIT-3); None would only drop the link
    StableIds.sourceWork(work.source, work.sourceRecordId).toOption.flatMap { sw =>
      val t = SourceWorkTopic(
        sourceWorkId = sw,
        schemaVersion = SchemaVersions.Current,
        source = work.source,
        sourceRecordId = work.sourceRecordId,
        workId = work.workId,
        fieldPath = field,
        topicId = topicId,
        label = label,
        sourceScore = score,
        provenance = prov
      )
      if (Validation.errors(t).isEmpty) Some(t)
      else {
        invalid(c, field, label, "SourceWorkTopic")
        None
      }
    }

  /**
   * OpenAlex `topics[i]` and `primary_topic`: one link per object that has a `display_name` label
   * (a topic without a name already has an `ENTITY_WITHOUT_NAME` diagnostic); `topicId` the `tp1:`
   * ID of a valid `T` ID in `id`, else null (an invalid `id` is preserved as an unsupported
   * identifier by the normalizer); `sourceScore` the numeric `score` (any other JSON value is
   * `UNEXPECTED_SHAPE` and left out). A `primary_topic` that repeats a `topics[]` entry is its own
   * record: the field paths differ, so the file keys `<sourceWorkId> <fieldPath>` stay unique.
   */
  def openAlexTopics(
      o: ujson.Obj,
      work: WorkRecord,
      prov: Provenance,
      c: Collector
  ): Vector[SourceWorkTopic] = {
    def one(field: String, t: ujson.Obj): Option[SourceWorkTopic] =
      J.text(t, "display_name").flatMap { label =>
        val topicId = J
          .get(t, "id")
          .collect { case ujson.Str(s) => s }
          .flatMap(s => ExternalIds.normalizeOpenAlex(s, Some('T')).toOption)
          .flatMap(StableIds.topic(_).toOption)
        // `J.get` already maps JSON null to None (HP3 item 0, review U1-NIT-3)
        val score = J.get(t, "score").flatMap {
          case ujson.Num(d) if java.lang.Double.isFinite(d) => Some(d)
          case other =>
            shape(c, s"$field.score", other, "a finite number")
            None
        }
        link(work, prov, field, topicId, label, score, c)
      }
    // the normalizer already reported a non-list `topics` or a non-object entry (`c.objects`), so
    // the shapes are read here without a second diagnostic
    val listed = J.get(o, "topics") match {
      case Some(ujson.Arr(xs)) =>
        xs.toVector.zipWithIndex.flatMap((x, i) => J.obj(x).flatMap(one(s"topics[$i]", _)))
      case _ => Vector.empty
    }
    val primary = J.get(o, "primary_topic").flatMap(J.obj).flatMap(one("primary_topic", _))
    listed ++ primary.toVector
  }

  /**
   * Crossref `subject[i]`: one link per text element, `topicId` null (no core rule derives a topic
   * ID from a subject label), `sourceScore` null. A blank element is left out with
   * `INVALID_ATTRIBUTE`; a non-text element, or a `subject` that is not a list, is
   * `UNEXPECTED_SHAPE`.
   */
  def crossrefSubjects(
      o: ujson.Obj,
      work: WorkRecord,
      prov: Provenance,
      c: Collector
  ): Vector[SourceWorkTopic] =
    J.get(o, "subject") match {
      case None => Vector.empty // `J.get` maps JSON null to None
      case Some(ujson.Arr(xs)) =>
        xs.toVector.zipWithIndex.flatMap { (x, i) =>
          val f = s"subject[$i]"
          x match {
            case ujson.Str(s) if s.strip().nonEmpty => link(work, prov, f, None, s, None, c)
            case ujson.Str(s) =>
              invalid(c, f, s, "SourceWorkTopic")
              None
            case ujson.Null => None
            case other =>
              shape(c, f, other, "a text label")
              None
          }
        }
      case Some(other) =>
        shape(c, "subject", other, "a list of text labels")
        Vector.empty
    }

  /**
   * One `SourceMentionAttributes` per author mention: the base record (no optional value), then
   * each optional value kept only when core accepts the record with it (else `INVALID_ATTRIBUTE`).
   */
  private def attributes(
      m: AuthorMention,
      work: WorkRecord,
      prov: Provenance,
      field: String,
      givenName: Option[String],
      familyName: Option[String],
      displayName: Option[String],
      positionLabel: Option[String],
      affiliations: Vector[(String, String)],
      authenticated: Option[Boolean],
      c: Collector
  ): SourceMentionAttributes = {
    val base = SourceMentionAttributes(
      mentionId = m.mentionId,
      schemaVersion = SchemaVersions.Current,
      source = work.source,
      sourceRecordId = work.sourceRecordId,
      position = m.position,
      workId = work.workId,
      givenName = None,
      familyName = None,
      sourceDisplayName = None,
      positionLabel = None,
      affiliationTexts = Vector.empty,
      orcidAuthenticated = authenticated,
      provenance = prov
    )
    def keep(f: String, raw: String, candidate: SourceMentionAttributes): Boolean =
      Validation.errors(candidate).isEmpty || {
        invalid(c, f, raw, "SourceMentionAttributes")
        false
      }
    def opt(
        name: String,
        v: Option[String],
        set: String => SourceMentionAttributes
    ): Option[String] =
      v.filter(x => keep(s"$field.$name", x, set(x)))
    base.copy(
      givenName = opt("given", givenName, x => base.copy(givenName = Some(x))),
      familyName = opt("family", familyName, x => base.copy(familyName = Some(x))),
      sourceDisplayName =
        opt("author.display_name", displayName, x => base.copy(sourceDisplayName = Some(x))),
      positionLabel = opt(
        if (work.source == SourceType.Crossref) "sequence" else "author_position",
        positionLabel,
        x => base.copy(positionLabel = Some(x))
      ),
      affiliationTexts = affiliations.collect {
        case (f, a) if keep(f, a, base.copy(affiliationTexts = Vector(a))) => a
      }
    )
  }

  /** A text value at `field` (verbatim when it has text), `UNEXPECTED_SHAPE` for a non-text one. */
  private def text(c: Collector, field: String, v: Option[ujson.Value]): Option[String] =
    v match {
      case None | Some(ujson.Null) => None
      case Some(ujson.Str(s)) if s.strip().nonEmpty => Some(s)
      case Some(ujson.Str(_)) => None
      case Some(other) =>
        shape(c, field, other, "text")
        None
    }

  /**
   * OpenAlex `authorships[i]`: `sourceDisplayName` = `author.display_name` when `raw_author_name`
   * gave the mention's raw name (the second name; kept verbatim even when it equals the raw name),
   * else null (then `author.display_name` is the raw name itself); `positionLabel` =
   * `author_position`; `affiliationTexts` = the text elements of `raw_affiliation_strings[]` in
   * order (duplicates kept); `givenName`, `familyName`, `orcidAuthenticated` null (OpenAlex gives
   * no name split and no authentication flag).
   */
  def openAlexMentions(
      authorships: Vector[ujson.Obj],
      work: WorkRecord,
      prov: Provenance,
      c: Collector
  ): Vector[SourceMentionAttributes] =
    work.authors.zip(authorships).zipWithIndex.map { case ((m, a), i) =>
      val f = s"authorships[$i]"
      // HP3 item 0 (review U1-NIT-2): a non-text display name is UNEXPECTED_SHAPE, not dropped
      // silently
      val display =
        if (J.text(a, "raw_author_name").isDefined)
          J.get(a, "author")
            .flatMap(J.obj)
            .flatMap(au => text(c, s"$f.author.display_name", J.get(au, "display_name")))
        else None
      val affiliations = J.get(a, "raw_affiliation_strings") match {
        case None => Vector.empty // `J.get` maps JSON null to None
        case Some(ujson.Arr(xs)) =>
          xs.toVector.zipWithIndex.flatMap { (x, k) =>
            text(c, s"$f.raw_affiliation_strings[$k]", Some(x))
              .map(s"$f.raw_affiliation_strings[$k]" -> _)
          }
        case Some(other) =>
          shape(c, s"$f.raw_affiliation_strings", other, "a list of text")
          Vector.empty
      }
      attributes(
        m,
        work,
        prov,
        f,
        None,
        None,
        display,
        text(c, s"$f.author_position", J.get(a, "author_position")),
        affiliations,
        None,
        c
      )
    }

  /**
   * Crossref `author[i]`: `givenName` = `given`, `familyName` = `family` (verbatim);
   * `positionLabel` = `sequence`; `affiliationTexts` = the text `name` of each `affiliation[j]`
   * object, in order; `orcidAuthenticated` = the boolean `authenticated-orcid` (any other JSON
   * value is `UNEXPECTED_SHAPE` and null); `sourceDisplayName` null.
   */
  def crossrefMentions(
      authors: Vector[ujson.Obj],
      work: WorkRecord,
      prov: Provenance,
      c: Collector
  ): Vector[SourceMentionAttributes] =
    work.authors.zip(authors).zipWithIndex.map { case ((m, a), i) =>
      val f = s"author[$i]"
      val affiliations = J.get(a, "affiliation") match {
        case Some(ujson.Arr(xs)) =>
          xs.toVector.zipWithIndex.flatMap { (x, j) =>
            J.obj(x)
              .flatMap(ao =>
                text(c, s"$f.affiliation[$j].name", J.get(ao, "name"))
                  .map(s"$f.affiliation[$j].name" -> _)
              )
          }
        case _ => Vector.empty
      }
      val authenticated = J.get(a, "authenticated-orcid") match {
        case Some(ujson.Bool(b)) => Some(b)
        case None => None // `J.get` maps JSON null to None
        case Some(other) =>
          shape(c, s"$f.authenticated-orcid", other, "a boolean")
          None
      }
      attributes(
        m,
        work,
        prov,
        f,
        text(c, s"$f.given", J.get(a, "given")),
        text(c, s"$f.family", J.get(a, "family")),
        None,
        text(c, s"$f.sequence", J.get(a, "sequence")),
        affiliations,
        authenticated,
        c
      )
    }
}
