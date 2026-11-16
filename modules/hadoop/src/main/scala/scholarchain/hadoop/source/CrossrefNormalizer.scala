package scholarchain.hadoop.source

import scholarchain.core.ids.{AbstractRefs, Namespace, SourceRecordIds, StableIds}
import scholarchain.core.model.*
import scholarchain.core.normalize.TextNormalization
import scholarchain.hadoop.common.RejectReasons

/**
 * README Phase 4 job 2, Crossref works (mapping `crossref-works-v1`, documented in
 * `modules/hadoop/HADOOP.md`, "Job 2"). One JSON Lines line (one Crossref work `message` object)
 * becomes a [[NormalizedWork]] or a [[SourceReject]]. Checks, in this order:
 *
 *   1. JSON (`MALFORMED_JSON`), an object (`NOT_AN_OBJECT`);
 *   2. `DOI`: absent, null or not a string is `MISSING_KEY`; failing core's DOI rule (CONTRACTS.md
 *      section 2.1, for example a DOI with a space) is `MALFORMED_KEY`. `sourceRecordId` is the
 *      normalized (lower-cased) DOI, so case variants of one DOI share one key and fall under the
 *      duplicate-key policy;
 *   3. `author`: present but not a list of objects is `MALFORMED_AUTHORS`; an author whose name
 *      cannot be composed (below) is `EMPTY_AUTHOR`;
 *   4. `title`: present but not a list is `MALFORMED_TITLE`; no text in `title[0]` is
 *      `MISSING_TITLE`; refused by `title-norm-v1` is `UNNORMALIZABLE_TITLE`;
 *   5. year `issued.date-parts[0][0]` (else `published`) present but not an integer in 1000..9999
 *      is `MALFORMED_YEAR`;
 *   6. `type` missing is `MISSING_RECORD_TYPE`;
 *   7. core validation, else `SCHEMA_FAILURE`.
 *
 * `rawName` composition (rule `crossref-raw-name-v1`): `name` (organisational authors) when it has
 * text; otherwise `given` + one space + `family` when both have text (each stripped); otherwise
 * `family` alone. An author with only `given`, or with none of the three, is `EMPTY_AUTHOR`.
 *
 * The work ID is always `w1:doi:<DOI>` (section 3.5: a DOI is first in precedence). `arxivId` stays
 * null: a `relation` arXiv ID names a related work, never this one.
 */
object CrossrefNormalizer {

  val MappingVersion = "crossref-works-v1"
  val RawNameRule = "crossref-raw-name-v1"

  /** The counted field of every valid `relation.<type>[i].id` left out (one counter for all). */
  val RelationCounted = "relation.*[].id"

  /** The abstract field named by `abstractTextRef` (CONTRACTS.md section 5.4). */
  val AbstractField = "abstract"

  /** Contributor lists other than `author` whose ORCIDs and affiliation IDs are read. */
  val Contributors: Vector[String] = Vector("editor", "chair", "translator")

  /**
   * The identifiers of one contributor's `affiliation[]` (review R5-MAJOR-1). Crossref writes
   * `affiliation[j].id` as a list of `{"id": …, "id-type": "ROR", "asserted-by": …}` objects:
   * `id-type` is the source's label (`ROR` has no core namespace, so `UNSUPPORTED_NAMESPACE`); an
   * entry without `id-type`, a plain string entry or a single string `id` is labelled with the
   * field name `id`. A valid value in a core namespace is reported and counted under
   * `*[].affiliation[].id*`; an entry object without `id` is `UNEXPECTED_SHAPE`.
   */
  private def affiliationIds(p: String, person: ujson.Obj, c: Collector): Unit = {
    val code = SourceDiagnosticCodes.SupportedIdNotPreserved
    val counted = Some(NotPreservedCounters.Affiliations)
    c.objects(s"$p.affiliation", J.get(person, "affiliation")).foreach { (ap, a) =>
      J.get(a, "id") match {
        case Some(ujson.Arr(xs)) =>
          xs.zipWithIndex.foreach { (x, i) =>
            val f = s"$ap.id[$i]"
            x match {
              case ujson.Null => ()
              case xo: ujson.Obj =>
                J.get(xo, "id") match {
                  case Some(v) =>
                    c.scalars(s"$f.id", Some(v)) { (g, s) =>
                      J.text(xo, "id-type") match {
                        case Some(label) => c.labelled(g, label, s, code, counted)
                        case None => c.unlabelled(g, s, code, counted)
                      }
                    }
                  case None =>
                    c.issue(
                      SourceDiagnosticCodes.UnexpectedShape,
                      f,
                      J.raw(xo),
                      "affiliation id entry without an id; not read"
                    )
                }
              // a nested list is not an identifier (C5, review R6 NIT-3: the `scalars` contract)
              case nested: ujson.Arr =>
                c.issue(
                  SourceDiagnosticCodes.UnexpectedShape,
                  f,
                  J.raw(nested),
                  "expected an identifier or an id entry object; not read"
                )
              case other => c.scalars(f, Some(other))((g, s) => c.unlabelled(g, s, code, counted))
            }
          }
        case v => c.scalars(s"$ap.id", v)((g, s) => c.unlabelled(g, s, code, counted))
      }
    }
  }

  import SourceSupport.reject

  def normalize(
      line: String,
      inputUri: String,
      snapshot: String,
      runId: String
  ): Either[SourceReject, NormalizedWork] =
    scala.util.Try(ujson.read(line)).toEither match {
      case Left(e) =>
        reject(RejectReasons.MalformedJson, J.malformedJson(e), None)
      case Right(v) =>
        J.obj(v) match {
          case None => reject(RejectReasons.NotAnObject, "a work must be a JSON object", None)
          case Some(o) =>
            J.get(o, "DOI") match {
              case Some(ujson.Str(raw)) =>
                SourceRecordIds.normalize(SourceType.Crossref, raw) match {
                  case Left(m) => reject(RejectReasons.MalformedKey, m, Some(raw))
                  case Right(doi) => keyed(o, doi, inputUri, snapshot, runId)
                }
              case _ => reject(RejectReasons.MissingKey, "the work has no string 'DOI'", None)
            }
        }
    }

  /** The composed raw name of one Crossref author (`crossref-raw-name-v1`), if any. */
  def rawName(a: ujson.Obj): Option[String] =
    J.text(a, "name")
      .map(_.strip())
      .orElse((J.text(a, "given"), J.text(a, "family")) match {
        case (Some(g), Some(f)) => Some(s"${g.strip()} ${f.strip()}")
        case (None, Some(f)) => Some(f.strip())
        case _ => None
      })

  /** `<date field>.date-parts[0][0]`: the first of `issued`, `published` that is present. */
  private def yearValue(o: ujson.Obj): Option[ujson.Value] =
    Vector("issued", "published").view
      .flatMap(k => J.get(o, k).flatMap(J.obj))
      .flatMap(d => J.get(d, "date-parts"))
      .map {
        case ujson.Arr(parts) =>
          parts.headOption.flatMap {
            case ujson.Arr(ps) => ps.headOption.filter(_ != ujson.Null)
            case other => Some(other)
          }
        case other => Some(other)
      }
      .headOption
      .flatten

  private def keyed(
      o: ujson.Obj,
      doi: String,
      inputUri: String,
      snapshot: String,
      runId: String
  ): Either[SourceReject, NormalizedWork] = {
    val key = Some(doi)
    val source = SourceType.Crossref
    val prov = SourceSupport.provenance(source, snapshot, doi, runId)
    val c = new Collector(source, doi, prov)
    for {
      authors <- J.get(o, "author") match {
        case None => Right(Vector.empty)
        case Some(ujson.Arr(xs)) if xs.forall(J.obj(_).isDefined) =>
          Right(xs.toVector.flatMap(J.obj))
        case Some(other) =>
          reject(
            RejectReasons.MalformedAuthors,
            s"author must be a list of objects, got ${J.json(other).take(80)}",
            key
          )
      }
      names <- authors.zipWithIndex.foldLeft[Either[SourceReject, Vector[String]]](
        Right(Vector.empty)
      ) { case (acc, (a, i)) =>
        acc.flatMap(ns =>
          rawName(a)
            .map(ns :+ _)
            .toRight(
              SourceReject(
                RejectReasons.EmptyAuthor,
                s"author[$i] has no name, given and family, or family ($RawNameRule)",
                key
              )
            )
        )
      }
      title <- J.get(o, "title") match {
        case Some(ujson.Arr(ts)) =>
          ts.headOption
            .collect { case ujson.Str(t) if t.strip().nonEmpty => t }
            .toRight(SourceReject(RejectReasons.MissingTitle, "title[0] has no text", key))
        case None => reject(RejectReasons.MissingTitle, "no title", key)
        case Some(other) =>
          reject(
            RejectReasons.MalformedTitle,
            s"title must be a list, got ${J.json(other).take(80)}",
            key
          )
      }
      normalizedTitle <- TextNormalization
        .title(title)
        .left
        .map(m => SourceReject(RejectReasons.UnnormalizableTitle, m, key))
      year <- J.year(yearValue(o)).left.map(m => SourceReject(RejectReasons.MalformedYear, m, key))
      recordType <- SourceSupport.recordType(o, key)
      built <- build(
        o,
        doi,
        authors,
        names,
        title,
        normalizedTitle,
        year,
        recordType,
        inputUri,
        prov,
        c
      ).left
        .map(m => SourceReject(RejectReasons.SchemaFailure, m, key))
      ok <- SourceSupport.validated(built, key)
      withIds <- SourceOccurrences.crossref(o, ok)
    } yield withIds
  }

  private def build(
      o: ujson.Obj,
      doi: String,
      authors: Vector[ujson.Obj],
      names: Vector[String],
      title: String,
      normalizedTitle: String,
      year: Option[Int],
      recordType: String,
      inputUri: String,
      prov: Provenance,
      c: Collector
  ): Either[String, NormalizedWork] = {
    val source = SourceType.Crossref
    // identifiers outside the record's own DOI (CONTRACTS.md section 5.6)
    def list(field: String, label: String): Unit = J.get(o, field) match {
      case Some(ujson.Arr(xs)) =>
        xs.zipWithIndex.foreach((x, i) =>
          if (x != ujson.Null)
            c.labelled(
              s"$field[$i]",
              label,
              J.raw(x),
              SourceDiagnosticCodes.SupportedIdNotPreserved
            )
        )
      case Some(x) =>
        c.labelled(field, label, J.raw(x), SourceDiagnosticCodes.SupportedIdNotPreserved)
      case None => ()
    }
    list("alternative-id", "alternative-id")
    list("ISSN", "ISSN")
    list("ISBN", "ISBN")
    // relation: every related-work identifier names another work; a valid DOI or arXiv ID cannot be
    // an UnsupportedIdentifier (section 5.6) and is reported, pending contract gap (a)/(h); counted
    // under one field for every relation type (`relation.*[].id`), so the counters stay bounded
    J.get(o, "relation").foreach {
      case rel: ujson.Obj =>
        rel.value.toVector.sortBy(_._1).foreach { (rt, v) =>
          c.objects(s"relation.${Collector.seg(rt)}", Some(v)).foreach { (f, r) =>
            (J.text(r, "id-type"), J.get(r, "id")) match {
              case (Some(label), Some(idv)) =>
                c.labelled(
                  s"$f.id",
                  label,
                  J.raw(idv),
                  SourceDiagnosticCodes.RelatedWorkIdNotPreserved,
                  Some(RelationCounted)
                )
              case _ =>
                c.issue(
                  SourceDiagnosticCodes.UnexpectedShape,
                  f,
                  J.raw(r),
                  "relation entry without a text id-type and an id; not read"
                )
            }
          }
        }
      case other =>
        c.issue(
          SourceDiagnosticCodes.UnexpectedShape,
          "relation",
          J.raw(other),
          "expected an object"
        )
    }
    // DOIs in lists of objects (R4-MAJOR-1): cited works (`reference`), updated works
    // (`update-to`) and funders (`funder`); absent fields are optional, and a reference without a
    // DOI is normal (unstructured citation)
    Vector(
      "reference" -> SourceDiagnosticCodes.RelatedWorkIdNotPreserved,
      "update-to" -> SourceDiagnosticCodes.RelatedWorkIdNotPreserved,
      "funder" -> SourceDiagnosticCodes.SupportedIdNotPreserved
    ).foreach { (field, code) =>
      c.objects(field, J.get(o, field)).foreach { (p, x) =>
        J.get(x, "DOI").foreach(d => c.labelled(s"$p.DOI", "DOI", J.raw(d), code))
        // C5, R6-MAJOR-1 (optional): award numbers of a funder; ISSN and ISBN of a cited work
        // (no core namespace: UNSUPPORTED_NAMESPACE, label = the field name); R7-NIT-3: a value
        // in a core namespace (for example a DOI) is routed there and counted with the entry's DOIs
        val more = field match {
          case "funder" => Vector("award")
          case "reference" => Vector("ISSN", "ISBN")
          case _ => Vector.empty
        }
        more.foreach { k =>
          c.scalars(s"$p.$k", J.get(x, k))((f, v) =>
            c.shapedOrUnlabelled(f, v, code, Some(s"$field[].DOI"))
          )
        }
      }
    }
    // update-policy (C5, R6-MAJOR-1): the DOI of the publisher's update policy, not a work
    // identity; a valid one is counted as not preserved, an invalid one is INVALID_FOR_NAMESPACE
    c.scalars("update-policy", J.get(o, "update-policy")) { (f, x) =>
      c.inNamespace(
        f,
        Collector.fieldName(f),
        x,
        Namespace.Doi,
        SourceDiagnosticCodes.SupportedIdNotPreserved
      )
    }
    // assertion[] (C5, R6-MAJOR-1, optional): `value`, `URL` and `explanation.URL` are read; an
    // identifier-shaped one is routed (`Collector.shaped`), anything else is not an identifier
    c.objects("assertion", J.get(o, "assertion")).foreach { (p, a) =>
      def shaped(f: String, v: Option[ujson.Value]): Unit =
        c.scalars(f, v)((g, x) =>
          c.shaped(
            g,
            x,
            SourceDiagnosticCodes.SupportedIdNotPreserved,
            Some(NotPreservedCounters.Assertions)
          )
        )
      shaped(s"$p.value", J.get(a, "value"))
      shaped(s"$p.URL", J.get(a, "URL"))
      J.get(a, "explanation")
        .flatMap(J.obj)
        .foreach(e => shaped(s"$p.explanation.URL", J.get(e, "URL")))
    }
    // clinical-trial-number[] (C5, R6-MAJOR-1, optional): the trial number (no core namespace)
    // and the registry DOI (valid: counted as not preserved)
    c.objects("clinical-trial-number", J.get(o, "clinical-trial-number")).foreach { (p, t) =>
      c.scalars(s"$p.clinical-trial-number", J.get(t, "clinical-trial-number"))((f, x) =>
        c.shapedOrUnlabelled(
          f,
          x,
          SourceDiagnosticCodes.SupportedIdNotPreserved,
          Some(NotPreservedCounters.ClinicalTrials)
        )
      )
      c.scalars(s"$p.registry", J.get(t, "registry")) { (f, x) =>
        c.inNamespace(
          f,
          Collector.fieldName(f),
          x,
          Namespace.Doi,
          SourceDiagnosticCodes.SupportedIdNotPreserved,
          Some(NotPreservedCounters.ClinicalTrials)
        )
      }
    }
    for {
      workId <- StableIds.work(Namespace.Doi, doi)
      mentions <- authors.zipWithIndex.foldLeft[Either[String, Vector[AuthorMention]]](
        Right(Vector.empty)
      ) { case (acc, (a, i)) =>
        for {
          ms <- acc
          mid <- StableIds.authorMention(source, doi, i + 1)
          nn <- TextNormalization.name(names(i))
        } yield {
          val orcid = J
            .get(a, "ORCID")
            .flatMap(x => c.required(s"author[$i].ORCID", J.raw(x), Namespace.Orcid))
          ms :+ AuthorMention(
            mentionId = mid,
            schemaVersion = SchemaVersions.Current,
            workId = workId,
            position = i + 1,
            rawName = names(i),
            normalizedName = nn,
            orcid = orcid,
            sourceAuthorIds = Vector.empty,
            institutionIds = Vector.empty,
            provenance = prov
          )
        }
      }
      // contributors (R5-MAJOR-1; every field optional): `affiliation[].id` of authors, editors,
      // chairs and translators, and the ORCIDs of editors, chairs and translators (an ORCID that
      // an author mention holds is held)
      _ = {
        val heldOrcids = mentions.flatMap(_.orcid).toSet
        authors.zipWithIndex.foreach((a, i) => affiliationIds(s"author[$i]", a, c))
        Contributors.foreach { role =>
          c.objects(role, J.get(o, role)).foreach { (p, e) =>
            c.scalars(s"$p.ORCID", J.get(e, "ORCID"))((f, x) =>
              c.unlabelled(f, x, SourceDiagnosticCodes.SupportedIdNotPreserved, None, heldOrcids)
            )
            affiliationIds(p, e, c)
          }
        }
      }
      abstractRef <- J.text(o, AbstractField) match {
        case Some(_) => AbstractRefs.render(inputUri, source, doi, AbstractField).map(Some(_))
        case None => Right(None)
      }
      work = WorkRecord(
        workId = workId,
        schemaVersion = SchemaVersions.Current,
        source = source,
        sourceRecordId = doi,
        title = title,
        normalizedTitle = normalizedTitle,
        year = year,
        venueId = None,
        doi = Some(doi),
        arxivId = None,
        authors = mentions,
        abstractTextRef = abstractRef,
        provenance = prov
      )
      links = J.get(o, "link") match {
        case Some(ujson.Arr(xs)) =>
          xs.toVector.zipWithIndex.flatMap((x, i) =>
            J.obj(x).flatMap(J.text(_, "URL")).map(u => s"link[$i].URL" -> u.strip())
          )
        case _ => Vector.empty
      }
      venueText = J.get(o, "container-title") match {
        case Some(ujson.Arr(ts)) =>
          ts.headOption.collect {
            case ujson.Str(t) if t.strip().nonEmpty => "container-title[0]" -> t
          }
        case _ => None
      }
      modified = J.get(o, "deposited").flatMap(J.obj).flatMap(J.text(_, "date-time")).flatMap { d =>
        val r = J.isoDate(d)
        if (r.isEmpty)
          c.issue(
            SourceDiagnosticCodes.MalformedSourceDate,
            "deposited.date-time",
            d,
            "not a YYYY-MM-DD date; sourceModified unset"
          )
        r
      }
      attrs <- SourceSupport.attributes(
        source,
        doi,
        work,
        recordType,
        links,
        J.text(o, "URL").map("URL" -> _.strip()),
        venueText,
        modified,
        prov,
        c
      )
      // HP2 (D1 (c), (g)): work-topic links and mention attributes, before the backstop
      workTopics = SourceLinks.crossrefSubjects(o, work, prov, c)
      mentionAttributes = SourceLinks.crossrefMentions(authors, work, prov, c)
      // the generic backstop (C5): identifier-shaped or identifier-keyed members no rule read
      backstop = UnroutedIdentifiers.scan(source, o, c.consumed)
    } yield NormalizedWork(
      work = work,
      attributes = attrs,
      unsupported = c.unsupportedResult,
      venues = Vector.empty,
      institutions = Vector.empty,
      topics = Vector.empty,
      issues = c.issuesResult ++ backstop.issues,
      notPreserved = c.notPreservedCounts,
      unrouted = backstop.counts,
      unroutedExcluded = backstop.excluded.map(_.pattern).distinct,
      workTopics = workTopics,
      mentionAttributes = mentionAttributes
    )
  }
}
