package scholarchain.hadoop.source

import scholarchain.core.ids.{AbstractRefs, ExternalIds, Namespace, StableIds}
import scholarchain.core.model.*
import scholarchain.core.normalize.TextNormalization
import scholarchain.hadoop.common.RejectReasons

/**
 * README Phase 4 job 2, OpenAlex works (mapping `openalex-works-v1`, documented in
 * `modules/hadoop/HADOOP.md`, "Job 2"). One JSON Lines line (one OpenAlex work object) becomes a
 * [[NormalizedWork]] or a [[SourceReject]]. Checks, in this order (the first failure decides the
 * reject code):
 *
 *   1. JSON (`MALFORMED_JSON`), an object (`NOT_AN_OBJECT`);
 *   2. `id`: absent, null or not a string is `MISSING_KEY`; not an OpenAlex `W` ID (CONTRACTS.md
 *      section 2.1) is `MALFORMED_KEY`. `sourceRecordId` is the bare `W…` ID;
 *   3. `doi` (else `ids.doi`): present but failing core's DOI rule is `MALFORMED_DOI` (the DOI
 *      decides the work ID, section 3.5, so the record is not kept under another ID);
 *   4. `authorships`: present but not a list of objects is `MALFORMED_AUTHORS`; an authorship
 *      without a name (`raw_author_name`, else `author.display_name`) is `EMPTY_AUTHOR`;
 *   5. title: `title`, else `display_name`; none is `MISSING_TITLE`; one that `title-norm-v1`
 *      refuses is `UNNORMALIZABLE_TITLE`;
 *   6. `publication_year` present but not an integer in 1000..9999 is `MALFORMED_YEAR`;
 *   7. `type` missing is `MISSING_RECORD_TYPE`;
 *   8. every record must pass core validation, else `SCHEMA_FAILURE`.
 *
 * Values that never reject the work: invalid identifiers are preserved as `UnsupportedIdentifier`
 * or reported as field diagnostics ([[Collector]]), exactly as job 1 treats an invalid DBLP ORCID.
 */
object OpenAlexNormalizer {

  val MappingVersion = "openalex-works-v1"

  /** The abstract field named by `abstractTextRef` (CONTRACTS.md section 5.4). */
  val AbstractField = "abstract_inverted_index"

  /** `ids` keys handled as the record's own identifiers; every other key is preserved (§5.6). */
  private val OwnIdKeys = Set("openalex", "doi")

  /** A location `id` with a source label: `<label>:<value>`, not a URL (`https://…`). */
  private val LocationIdPrefix = "^([A-Za-z][A-Za-z0-9_-]*):(?!//).+$".r

  /**
   * The members of a `funders[]` or `awards[]` entry read as identifiers (R5-MAJOR-1): `id`, any
   * key ending in `_id` or `_ids`, `ror`, `wikidata`, `issn`, `issn_l`, and any core namespace key
   * (ASCII-case-insensitive). Names, counts and amounts are not identifiers.
   */
  private[source] def isIdMember(k: String): Boolean = {
    val l = k.strip().toLowerCase(java.util.Locale.ROOT)
    l == "id" || l.endsWith("_id") || l.endsWith("_ids") ||
    Set("ror", "wikidata", "issn", "issn_l").contains(l) || Namespace.fromKey(l).isDefined
  }

  /** OpenAlex source `type` to core `VenueType` (an unknown or absent type is `OTHER`). */
  def venueType(t: Option[String]): VenueType = t match {
    case Some("journal") => VenueType.Journal
    case Some("conference") => VenueType.Conference
    case Some("repository") => VenueType.Repository
    case Some("book series") | Some("ebook platform") => VenueType.Book
    case _ => VenueType.Other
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
          case None =>
            reject(RejectReasons.NotAnObject, "a work must be a JSON object", None)
          case Some(o) => fromObject(o, inputUri, snapshot, runId)
        }
    }

  private def fromObject(
      o: ujson.Obj,
      inputUri: String,
      snapshot: String,
      runId: String
  ): Either[SourceReject, NormalizedWork] =
    J.get(o, "id") match {
      case Some(ujson.Str(rawId)) =>
        ExternalIds.normalizeOpenAlex(rawId, Some('W')) match {
          case Left(m) => reject(RejectReasons.MalformedKey, m, Some(rawId))
          case Right(id) => keyed(o, id, inputUri, snapshot, runId)
        }
      case _ => reject(RejectReasons.MissingKey, "the work has no string 'id'", None)
    }

  private def keyed(
      o: ujson.Obj,
      id: String,
      inputUri: String,
      snapshot: String,
      runId: String
  ): Either[SourceReject, NormalizedWork] = {
    val key = Some(id)
    val source = SourceType.OpenAlex
    val prov = SourceSupport.provenance(source, snapshot, id, runId)
    val c = new Collector(source, id, prov)
    val ids = J.get(o, "ids").flatMap(J.obj)
    val idsDoi = ids.flatMap(J.get(_, "doi"))
    val doiField = J.get(o, "doi").map("doi" -> _).orElse(idsDoi.map("ids.doi" -> _))
    for {
      doi <- doiField match {
        case None => Right(None)
        case Some((f, ujson.Str(d))) =>
          ExternalIds
            .normalizeDoi(d)
            .left
            .map(m => SourceReject(RejectReasons.MalformedDoi, s"$f: $m", key))
            .map(Some(_))
        case Some((f, other)) =>
          reject(RejectReasons.MalformedDoi, s"$f is not a string: ${J.json(other).take(80)}", key)
      }
      authorships <- J.get(o, "authorships") match {
        case None => Right(Vector.empty)
        case Some(ujson.Arr(xs)) if xs.forall(J.obj(_).isDefined) =>
          Right(xs.toVector.flatMap(J.obj))
        case Some(other) =>
          reject(
            RejectReasons.MalformedAuthors,
            s"authorships must be a list of objects, got ${J.json(other).take(80)}",
            key
          )
      }
      names <- authorships.zipWithIndex.foldLeft[Either[SourceReject, Vector[String]]](
        Right(Vector.empty)
      ) { case (acc, (a, i)) =>
        acc.flatMap { ns =>
          J.text(a, "raw_author_name")
            .orElse(J.get(a, "author").flatMap(J.obj).flatMap(J.text(_, "display_name"))) match {
            case Some(n) => Right(ns :+ n.strip())
            case None =>
              reject(
                RejectReasons.EmptyAuthor,
                s"authorships[$i] has neither raw_author_name nor author.display_name",
                key
              )
          }
        }
      }
      title <- J
        .text(o, "title")
        .orElse(J.text(o, "display_name"))
        .toRight(SourceReject(RejectReasons.MissingTitle, "no title or display_name text", key))
      normalizedTitle <- TextNormalization
        .title(title)
        .left
        .map(m => SourceReject(RejectReasons.UnnormalizableTitle, m, key))
      year <- J
        .year(J.get(o, "publication_year"))
        .left
        .map(m => SourceReject(RejectReasons.MalformedYear, m, key))
      recordType <- SourceSupport.recordType(o, key)
      built <- build(
        o,
        id,
        doi,
        ids,
        authorships,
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
      withIds <- SourceOccurrences.openAlex(o, ok)
    } yield withIds
  }

  private def build(
      o: ujson.Obj,
      id: String,
      doi: Option[String],
      ids: Option[ujson.Obj],
      authorships: Vector[ujson.Obj],
      names: Vector[String],
      title: String,
      normalizedTitle: String,
      year: Option[Int],
      recordType: String,
      inputUri: String,
      prov: Provenance,
      c: Collector
  ): Either[String, NormalizedWork] = {
    val source = SourceType.OpenAlex
    // ids: the record's own IDs are checked against `id` and `doi`; every other key is preserved
    ids.foreach { m =>
      m.value.toVector.sortBy(_._1).foreach { (k, v) =>
        // a key is a path segment in `path-segment-v1` (C5, NIT-1: no whitespace in a fieldPath)
        val field = s"ids.${Collector.seg(k)}"
        if (v != ujson.Null) k match {
          case "openalex" =>
            c.openAlex(field, J.raw(v), 'W').filter(_ != id).foreach { other =>
              c.issue(
                SourceDiagnosticCodes.IdentifierDiffers,
                field,
                J.raw(v),
                s"ids.openalex '$other' differs from id '$id'"
              )
            }
          case "doi" =>
            if (J.get(o, "doi").isDefined)
              c.required(field, J.raw(v), Namespace.Doi)
                .filter(n => !doi.contains(n))
                .foreach { n =>
                  c.issue(
                    SourceDiagnosticCodes.IdentifierDiffers,
                    field,
                    J.raw(v),
                    s"ids.doi '$n' differs from doi"
                  )
                }
          case other if !OwnIdKeys.contains(other) =>
            c.labelled(field, k, J.raw(v), SourceDiagnosticCodes.SupportedIdNotPreserved)
          case _ => ()
        }
      }
    }
    J.get(o, "ids")
      .filter(J.obj(_).isEmpty)
      .foreach(v =>
        c.issue(SourceDiagnosticCodes.UnexpectedShape, "ids", J.raw(v), "expected an object")
      )
    // other works' IDs (R4-MAJOR-1): invalid ones are preserved, valid ones reported and counted
    Vector("referenced_works", "related_works").foreach { f =>
      c.list(f, J.get(o, f)) { (p, x) =>
        c.openAlex(p, J.raw(x), 'W')
          .foreach(_ =>
            c.notPreserved(SourceDiagnosticCodes.RelatedWorkIdNotPreserved, p, J.raw(x), None)
          )
      }
    }
    val workIdE: Either[String, String] =
      doi.fold(StableIds.work(Namespace.OpenAlex, id))(StableIds.work(Namespace.Doi, _))

    // venue: primary_location.source
    val primary = J.get(o, "primary_location").flatMap(J.obj)
    J.get(o, "primary_location")
      .filter(J.obj(_).isEmpty)
      .foreach(v =>
        c.issue(
          SourceDiagnosticCodes.UnexpectedShape,
          "primary_location",
          J.raw(v),
          "expected an object"
        )
      )
    val venueObj = primary.flatMap(J.get(_, "source")).flatMap(J.obj)
    val venueField = "primary_location.source"
    val venueS = venueObj.flatMap(v =>
      J.get(v, "id").map(x => c.openAlex(s"$venueField.id", J.raw(x), 'S')).flatten
    )
    val Supported = SourceDiagnosticCodes.SupportedIdNotPreserved
    // the other identifiers of a location's source (R5-MAJOR-1): ISSNs have no core namespace
    // (UNSUPPORTED_NAMESPACE, label = the field name); host_organization and its lineage hold
    // publisher `P` IDs (no core namespace) or institution `I` IDs (valid OpenAlex, not held)
    def sourceIds(p: String, s: ujson.Obj): Unit = {
      c.scalars(s"$p.issn_l", J.get(s, "issn_l"))((f, x) => c.unlabelled(f, x, Supported))
      c.scalars(s"$p.issn", J.get(s, "issn"))((f, x) => c.unlabelled(f, x, Supported))
      Vector("host_organization", "host_organization_lineage").foreach { k =>
        c.scalars(s"$p.$k", J.get(s, k))((f, x) =>
          c.openAlexOrOther(f, x, Supported, Some(NotPreservedCounters.HostOrganization))
        )
      }
    }
    // a location's own identifiers (R5-MAJOR-1): `doi` (a DOI other than the work's is not held)
    // and `id`, OpenAlex's `<prefix>:<value>` (`doi:10.…`, `pmh:oai:…`); the prefix is the source's
    // label, else the field name; a value equal to the work's DOI is held
    // `countAs`: the counted pattern prefix (`best_oa_location` is counted as a `locations[]` entry)
    def locationIds(p: String, l: ujson.Obj, countAs: Option[String] = None): Unit = {
      val held: String => Boolean = n => doi.contains(n)
      val doiCount = countAs.map(x => s"$x.doi")
      val idCount = countAs.map(x => s"$x.id")
      c.scalars(s"$p.doi", J.get(l, "doi"))((f, x) => c.unlabelled(f, x, Supported, doiCount, held))
      c.scalars(s"$p.id", J.get(l, "id")) { (f, x) =>
        x.strip() match {
          case LocationIdPrefix(label) => c.labelled(f, label, x, Supported, idCount, held)
          case _ if ExternalIds.normalizeDoi(x).isRight =>
            c.inNamespace(f, Collector.fieldName(f), x, Namespace.Doi, Supported, idCount, held)
          case _ => c.unlabelled(f, x, Supported, idCount, held)
        }
      }
    }
    primary.foreach(locationIds("primary_location", _))
    venueObj.foreach(sourceIds(venueField, _))
    // best_oa_location (C5, R6-MAJOR-1): read like a `locations[]` entry and counted with them
    J.get(o, "best_oa_location") match {
      case Some(b: ujson.Obj) =>
        locationIds("best_oa_location", b, Some("locations[]"))
        J.get(b, "source").flatMap(J.obj).foreach { s =>
          J.get(s, "id").foreach { x =>
            val f = "best_oa_location.source.id"
            c.openAlex(f, J.raw(x), 'S')
              .filterNot(venueS.contains)
              .foreach(_ => c.notPreserved(Supported, f, J.raw(x), Some("locations[].source.id")))
          }
          sourceIds("best_oa_location.source", s)
        }
      case Some(other) =>
        c.issue(
          SourceDiagnosticCodes.UnexpectedShape,
          "best_oa_location",
          J.raw(other),
          "expected an object"
        )
      case None => ()
    }
    // volume.id (C5, R6-MAJOR-1): the parent work's W ID, another work's identity
    J.get(o, "volume") match {
      case Some(v: ujson.Obj) =>
        c.scalars("volume.id", J.get(v, "id")) { (f, x) =>
          c.openAlex(f, x, 'W')
            .filter(_ != id)
            .foreach(_ =>
              c.notPreserved(SourceDiagnosticCodes.RelatedWorkIdNotPreserved, f, x, None)
            )
        }
      case Some(other) =>
        c.issue(SourceDiagnosticCodes.UnexpectedShape, "volume", J.raw(other), "expected an object")
      case None => ()
    }
    val venueName = venueObj.flatMap(J.text(_, "display_name"))
    val venues: Vector[Venue] = venueS.toVector.flatMap { s =>
      venueName match {
        case None =>
          c.issue(
            SourceDiagnosticCodes.EntityWithoutName,
            s"$venueField.display_name",
            s,
            "venue without a name: venueId kept, no Venue record"
          )
          Vector.empty
        case Some(n) =>
          StableIds.venue(Namespace.OpenAlex, s).toOption.toVector.map { vid =>
            Venue(
              venueId = vid,
              schemaVersion = SchemaVersions.Current,
              name = n,
              venueType = venueType(venueObj.flatMap(J.text(_, "type"))),
              externalIds = Vector(ExternalId(Namespace.OpenAlex.key, s)),
              provenance = SourceSupport.provenance(source, prov.snapshot, s, prov.runId)
            )
          }
      }
    }
    val venueId = venueS.flatMap(s => StableIds.venue(Namespace.OpenAlex, s).toOption)
    // sources of the other locations: an S ID other than the venue's is held by no record
    c.objects("locations", J.get(o, "locations")).foreach { (p, l) =>
      J.get(l, "source").flatMap(J.obj).flatMap(J.get(_, "id")).foreach { x =>
        c.openAlex(s"$p.source.id", J.raw(x), 'S')
          .filterNot(venueS.contains)
          .foreach(_ =>
            c.notPreserved(
              SourceDiagnosticCodes.SupportedIdNotPreserved,
              s"$p.source.id",
              J.raw(x),
              None
            )
          )
      }
      J.get(l, "source").flatMap(J.obj).foreach(sourceIds(s"$p.source", _))
      locationIds(p, l)
    }
    // funders and awards (R5-MAJOR-1): every ID member of an entry (see `isIdMember`); a key that is
    // a core namespace key is that namespace's label, any other value is a valid core OpenAlex ID
    // (not held) or UNSUPPORTED_NAMESPACE (funder `F` IDs, ROR, wikidata, award numbers)
    Vector(
      "funders" -> NotPreservedCounters.Funders,
      "awards" -> NotPreservedCounters.Awards
    ).foreach { (field, counted) =>
      c.objects(field, J.get(o, field)).foreach { (p, e) =>
        e.value.toVector.sortBy(_._1).filter((k, _) => isIdMember(k)).foreach { (k, v) =>
          c.scalars(s"$p.${Collector.seg(k)}", Some(v)) { (f, x) =>
            if (Namespace.fromKey(k.strip().toLowerCase(java.util.Locale.ROOT)).isDefined)
              c.labelled(f, k, x, Supported, Some(counted))
            else c.openAlexOrOther(f, x, Supported, Some(counted))
          }
        }
      }
    }
    // concepts (R5-MAJOR-1): `C` IDs and wikidata URLs have no core namespace
    c.objects("concepts", J.get(o, "concepts")).foreach { (p, x) =>
      c.scalars(s"$p.id", J.get(x, "id"))((f, v) => c.openAlexOrOther(f, v, Supported))
      c.scalars(s"$p.wikidata", J.get(x, "wikidata"))((f, v) => c.unlabelled(f, v, Supported))
    }

    // topics: topics[] and primary_topic; hierarchy IDs (subfield, field, domain) are not T IDs
    def topicOf(t: ujson.Obj, field: String): Option[Topic] = {
      Vector("subfield", "field", "domain").foreach { h =>
        J.get(t, h).flatMap(J.obj).flatMap(J.get(_, "id")).foreach { x =>
          // no source label: rawNamespace is the field name `id` (section 5.6, R5-MINOR-3)
          c.unlabelled(s"$field.$h.id", J.raw(x), SourceDiagnosticCodes.SupportedIdNotPreserved)
        }
      }
      J.get(t, "id").flatMap(x => c.openAlex(s"$field.id", J.raw(x), 'T')).flatMap { tid =>
        J.text(t, "display_name") match {
          case None =>
            c.issue(
              SourceDiagnosticCodes.EntityWithoutName,
              s"$field.display_name",
              tid,
              "topic without a name: no Topic record"
            )
            None
          case Some(n) =>
            StableIds.topic(tid).toOption.map { id =>
              Topic(
                topicId = id,
                schemaVersion = SchemaVersions.Current,
                name = n,
                parentTopicId = None,
                externalIds = Vector(ExternalId(Namespace.OpenAlex.key, tid)),
                provenance = SourceSupport.provenance(source, prov.snapshot, tid, prov.runId)
              )
            }
        }
      }
    }
    val listed = c.objects("topics", J.get(o, "topics")).flatMap((p, t) => topicOf(t, p))
    val primaryTopic = J.get(o, "primary_topic").flatMap(J.obj).flatMap(topicOf(_, "primary_topic"))
    val topics = SourceSupport.distinctBy(listed ++ primaryTopic.toVector, _.topicId)

    for {
      workId <- workIdE
      mentionsAndInstitutions <- authorships.zipWithIndex
        .foldLeft[Either[String, Vector[(AuthorMention, Vector[Institution])]]](
          Right(Vector.empty)
        ) { case (acc, (a, i)) =>
          for {
            ms <- acc
            mid <- StableIds.authorMention(source, id, i + 1)
            nn <- TextNormalization.name(names(i))
          } yield {
            val f = s"authorships[$i]"
            val author = J.get(a, "author").flatMap(J.obj)
            val authorId = author
              .flatMap(J.get(_, "id"))
              .flatMap(x => c.openAlex(s"$f.author.id", J.raw(x), 'A'))
            val orcid = author
              .flatMap(J.get(_, "orcid"))
              .flatMap(x => c.required(s"$f.author.orcid", J.raw(x), Namespace.Orcid))
            val rawOrcid = J
              .get(a, "raw_orcid")
              .flatMap(x => c.required(s"$f.raw_orcid", J.raw(x), Namespace.Orcid))
            (orcid, rawOrcid) match {
              case (Some(x), Some(y)) if x != y =>
                c.issue(
                  SourceDiagnosticCodes.IdentifierDiffers,
                  s"$f.raw_orcid",
                  y,
                  s"raw_orcid differs from author.orcid '$x'"
                )
              case _ => ()
            }
            val instObjs = c.objects(s"$f.institutions", J.get(a, "institutions"))
            val insts = instObjs.flatMap { (g, io) =>
              J.get(io, "ror")
                .foreach(r =>
                  c.labelled(
                    s"$g.ror",
                    "ror",
                    J.raw(r),
                    SourceDiagnosticCodes.SupportedIdNotPreserved
                  )
                )
              J.get(io, "id").flatMap(r => c.openAlex(s"$g.id", J.raw(r), 'I')).toVector.map {
                iid =>
                  val country = J.get(io, "country_code").flatMap {
                    case ujson.Str(cc) if cc.matches("^[A-Z]{2}$") => Some(cc)
                    case other =>
                      c.issue(
                        SourceDiagnosticCodes.InvalidCountryCode,
                        s"$g.country_code",
                        J.raw(other),
                        "not ISO 3166-1 alpha-2 upper case; left out"
                      )
                      None
                  }
                  (iid, J.text(io, "display_name"), country, g)
              }
            }
            val institutionIds = insts.flatMap(x => StableIds.institution(x._1).toOption).distinct
            // institution IDs not held by the mention (R4-MAJOR-1): `lineage` (the institution's
            // ancestors) and `affiliations[].institution_ids`; an ID already in institutionIds is
            // held, so it is not reported
            val held = insts.map(_._1).toSet
            def otherInstitution(p: String, x: ujson.Value): Unit =
              c.openAlex(p, J.raw(x), 'I')
                .filterNot(held)
                .foreach(_ =>
                  c.notPreserved(SourceDiagnosticCodes.SupportedIdNotPreserved, p, J.raw(x), None)
                )
            instObjs.foreach((g, io) =>
              c.list(s"$g.lineage", J.get(io, "lineage"))(otherInstitution)
            )
            c.objects(s"$f.affiliations", J.get(a, "affiliations")).foreach { (g, ao) =>
              c.list(s"$g.institution_ids", J.get(ao, "institution_ids"))(otherInstitution)
            }
            // ORCIDs OpenAlex observed for the author: one other than the mention's is not held
            val chosenOrcid = orcid.orElse(rawOrcid)
            author.foreach { au =>
              c.list(s"$f.author.observed_orcids", J.get(au, "observed_orcids")) { (p, x) =>
                c.required(p, J.raw(x), Namespace.Orcid)
                  .filterNot(chosenOrcid.contains)
                  .foreach(_ =>
                    c.notPreserved(SourceDiagnosticCodes.SupportedIdNotPreserved, p, J.raw(x), None)
                  )
              }
            }
            val institutions = insts.flatMap { (iid, name, country, g) =>
              name match {
                case None =>
                  c.issue(
                    SourceDiagnosticCodes.EntityWithoutName,
                    s"$g.display_name",
                    iid,
                    "institution without a name: ID kept on the mention, no Institution record"
                  )
                  None
                case Some(n) =>
                  StableIds.institution(iid).toOption.map { inst =>
                    Institution(
                      institutionId = inst,
                      schemaVersion = SchemaVersions.Current,
                      name = n,
                      countryCode = country,
                      externalIds = Vector(ExternalId(Namespace.OpenAlex.key, iid)),
                      provenance = SourceSupport.provenance(source, prov.snapshot, iid, prov.runId)
                    )
                  }
              }
            }
            ms :+ (AuthorMention(
              mentionId = mid,
              schemaVersion = SchemaVersions.Current,
              workId = workId,
              position = i + 1,
              rawName = names(i),
              normalizedName = nn,
              orcid = orcid.orElse(rawOrcid),
              sourceAuthorIds = authorId.toVector.map(ExternalId(Namespace.OpenAlex.key, _)),
              institutionIds = institutionIds,
              provenance = prov
            ) -> institutions)
          }
        }
      // corresponding authors and institutions (R5-MAJOR-1): an ID a mention holds is held; any
      // other valid one is reported and counted, an invalid one preserved
      _ = {
        val ms = mentionsAndInstitutions.map(_._1)
        val heldAuthors = ms.flatMap(_.sourceAuthorIds.map(_.id)).toSet
        val heldInsts = ms.flatMap(_.institutionIds).toSet
        def corresponding(field: String, letter: Char, held: String => Boolean): Unit =
          c.list(field, J.get(o, field)) { (p, x) =>
            c.openAlex(p, J.raw(x), letter)
              .filterNot(held)
              .foreach(_ =>
                c.notPreserved(SourceDiagnosticCodes.SupportedIdNotPreserved, p, J.raw(x), None)
              )
          }
        corresponding("corresponding_author_ids", 'A', heldAuthors)
        corresponding(
          "corresponding_institution_ids",
          'I',
          n => StableIds.institution(n).toOption.exists(heldInsts)
        )
        // work-level institutions[] (C5, R6-MAJOR-1): `id` and `lineage[]` like a mention's
        // institutions (an I ID a mention holds is held), `ror` an unsupported identifier
        val heldInst: String => Boolean = n => StableIds.institution(n).toOption.exists(heldInsts)
        def institution(p: String, x: ujson.Value): Unit =
          c.openAlex(p, J.raw(x), 'I')
            .filterNot(heldInst)
            .foreach(_ =>
              c.notPreserved(
                SourceDiagnosticCodes.SupportedIdNotPreserved,
                p,
                J.raw(x),
                Some(NotPreservedCounters.Institutions)
              )
            )
        c.objects("institutions", J.get(o, "institutions")).foreach { (g, io) =>
          J.get(io, "id").foreach(institution(s"$g.id", _))
          c.list(s"$g.lineage", J.get(io, "lineage"))(institution)
          c.scalars(s"$g.ror", J.get(io, "ror"))((f, x) =>
            c.labelled(f, "ror", x, SourceDiagnosticCodes.SupportedIdNotPreserved)
          )
        }
      }
      abstractRef <- J.get(o, AbstractField) match {
        case Some(ujson.Obj(m)) if m.nonEmpty =>
          AbstractRefs.render(inputUri, source, id, AbstractField).map(Some(_))
        case _ => Right(None)
      }
      work = WorkRecord(
        workId = workId,
        schemaVersion = SchemaVersions.Current,
        source = source,
        sourceRecordId = id,
        title = title,
        normalizedTitle = normalizedTitle,
        year = year,
        venueId = venueId,
        doi = doi,
        arxivId = None,
        authors = mentionsAndInstitutions.map(_._1),
        abstractTextRef = abstractRef,
        provenance = prov
      )
      links = {
        val locs = J.get(o, "locations") match {
          case Some(ujson.Arr(xs)) =>
            xs.toVector.zipWithIndex.flatMap((x, i) => J.obj(x).map(_ -> s"locations[$i]"))
          case _ => primary.toVector.map(_ -> "primary_location")
        }
        locs.flatMap { (l, f) =>
          Vector("landing_page_url", "pdf_url").flatMap(k =>
            J.text(l, k).map(u => s"$f.$k" -> u.strip())
          )
        }
      }
      modified = J.text(o, "updated_date").flatMap { d =>
        val r = J.isoDate(d)
        if (r.isEmpty)
          c.issue(
            SourceDiagnosticCodes.MalformedSourceDate,
            "updated_date",
            d,
            "not a YYYY-MM-DD date; sourceModified unset"
          )
        r
      }
      attrs <- SourceSupport.attributes(
        source,
        id,
        work,
        recordType,
        links,
        J.text(o, "id").map("id" -> _.strip()),
        venueName.map(s"$venueField.display_name" -> _),
        modified,
        prov,
        c
      )
      // HP2 (D1 (c), (g)): work-topic links and mention attributes, before the backstop
      workTopics = SourceLinks.openAlexTopics(o, work, prov, c)
      mentionAttributes = SourceLinks.openAlexMentions(authorships, work, prov, c)
      // the generic backstop (C5): identifier-shaped or identifier-keyed members no rule read
      backstop = UnroutedIdentifiers.scan(source, o, c.consumed)
    } yield NormalizedWork(
      work = work,
      attributes = attrs,
      unsupported = c.unsupportedResult,
      venues = venues,
      institutions =
        SourceSupport.distinctBy(mentionsAndInstitutions.flatMap(_._2), _.institutionId),
      topics = topics,
      issues = c.issuesResult ++ backstop.issues,
      notPreserved = c.notPreservedCounts,
      unrouted = backstop.counts,
      unroutedExcluded = backstop.excluded.map(_.pattern).distinct,
      workTopics = workTopics,
      mentionAttributes = mentionAttributes
    )
  }
}
