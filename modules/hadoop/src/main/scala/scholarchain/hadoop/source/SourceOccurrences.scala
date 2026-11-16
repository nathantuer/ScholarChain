package scholarchain.hadoop.source

import java.util.Locale

import scholarchain.core.ids.{ExternalIds, Namespace}
import scholarchain.core.model.*
import scholarchain.hadoop.common.{NonCanonicalIds, Occurrences, RejectReasons}

/**
 * README job 3 inputs from README job 2 (work order HP1): the exact identifier occurrences of one
 * normalized OpenAlex or Crossref work, with the exact source field path of each value, and the
 * values that are non-canonical under the dataset rule (`NonCanonicalIds`). Only values the
 * normalized records hold are emitted, plus Crossref `relation` work IDs (`RELATED_WORK_ID`, D1 gap
 * h), which no curated work record holds. An occurrence that core refuses rejects the record with
 * `SCHEMA_FAILURE` (as any other invalid record of the work).
 */
private[hadoop] object SourceOccurrences {

  private def str(v: Option[ujson.Value]): Option[String] = v.collect { case ujson.Str(s) => s }

  private def arr(v: Option[ujson.Value]): Vector[ujson.Value] = v match {
    case Some(ujson.Arr(xs)) => xs.toVector
    case _ => Vector.empty
  }

  private def done(
      n: NormalizedWork,
      xs: Vector[Either[String, ExactIdentifierOccurrence]],
      nc: Vector[(String, String)]
  ): Either[SourceReject, NormalizedWork] =
    Occurrences
      .all(xs)
      .left
      .map(m =>
        SourceReject(
          RejectReasons.SchemaFailure,
          s"identifier occurrence: $m",
          Some(n.work.sourceRecordId)
        )
      )
      .map(os => n.copy(occurrences = Occurrences.sorted(os), noncanonical = nc))

  /**
   * OpenAlex: `RECORD_ID` at `id`, and at `ids.openalex` when that field normalizes to the record's
   * own W ID (R16 S3-NIT-1); the work DOI as `WORK_ID` at `doi` and at `ids.doi`, one occurrence
   * per field whose value normalizes to the work DOI (R15b MINOR-4); per authorship `i` (position
   * `i + 1`) the ORCID as `AUTHOR_ID` at `authorships[i].author.orcid` (or
   * `authorships[i].raw_orcid` when that is the value used) and the author `A` ID at
   * `authorships[i].author.id`. Non-canonical: the `doi` field and each `author.orcid` that is not
   * one lower-case URL carrier followed by the normal form.
   */
  def openAlex(o: ujson.Obj, n: NormalizedWork): Either[SourceReject, NormalizedWork] = {
    val w = n.work
    val src = SourceType.OpenAlex
    def occ(ns: Namespace, v: String, r: IdentifierRelation, pos: Option[Int], f: String) =
      Occurrences.of(ns, v, r, src, w.sourceRecordId, pos, f, w.provenance)
    val nc = Vector.newBuilder[(String, String)]
    val own = occ(Namespace.OpenAlex, w.sourceRecordId, IdentifierRelation.RecordId, None, "id")
    val doi = w.doi.toVector.flatMap { d =>
      def holds(s: String) = ExternalIds.normalizeDoi(s).toOption.contains(d)
      val atDoi = str(J.get(o, "doi")).filter(holds)
      val atIds = str(J.get(o, "ids").flatMap(J.obj).flatMap(J.get(_, "doi"))).filter(holds)
      atDoi.foreach { raw =>
        if (NonCanonicalIds.notInCarrier(raw, d, NonCanonicalIds.DoiUrlCarriers))
          nc += Namespace.Doi.key -> "doi"
      }
      // one occurrence per location holding the work DOI (R15b MINOR-4, §5.8: one line per
      // occurrence); the field paths differ, so the file keys stay unique
      val paths = atDoi.map(_ => "doi").toVector ++ atIds.map(_ => "ids.doi").toVector
      // the normalizer takes the work DOI from one of these two fields, so `paths` is never empty;
      // if it were, no field path would be true, so the record fails (`SCHEMA_FAILURE`) instead of
      // naming a wrong path (review R16 S3-NIT-2)
      if (paths.isEmpty)
        Vector(Left(s"work DOI '$d' is held by neither doi nor ids.doi (no field path)"))
      else paths.map(f => occ(Namespace.Doi, d, IdentifierRelation.WorkId, None, f))
    }
    // `ids.openalex` naming the record's own W ID is a second RECORD_ID occurrence at its own path
    // (review R16 S3-NIT-1; CONTRACTS.md section 5.8, one line per occurrence, as for `ids.doi`)
    val idsOpenAlex = str(J.get(o, "ids").flatMap(J.obj).flatMap(J.get(_, "openalex")))
      .filter(s => ExternalIds.normalize(Namespace.OpenAlex, s).toOption.contains(w.sourceRecordId))
      .toVector
      .map(_ =>
        occ(Namespace.OpenAlex, w.sourceRecordId, IdentifierRelation.RecordId, None, "ids.openalex")
      )
    val authorships = arr(J.get(o, "authorships"))
    // the source array index comes from the mention's position (`position = index + 1`, set by the
    // normalizer, which turns every authorship into exactly one mention, in order, or rejects the
    // whole work: R15b finding 1), so the field path, the position and the mention ID always name
    // the same source element
    val authors = w.authors.flatMap { m =>
      val i = m.position - 1
      val a = authorships.lift(i).flatMap(J.obj)
      val author = a.flatMap(J.get(_, "author")).flatMap(J.obj)
      val f = s"authorships[$i]"
      val orcid = m.orcid.toVector.map { id =>
        // read as the normalizer reads it (`J.raw`, review R16 S4-7): a JSON number that
        // normalizes to the iD is kept by job 2, so it is located and counted as non-canonical
        // here too (a number is never a URL carrier followed by the normal form)
        author
          .flatMap(J.get(_, "orcid"))
          .map(J.raw)
          .filter(s => ExternalIds.normalizeOrcid(s).toOption.contains(id)) match {
          case Some(raw) =>
            if (NonCanonicalIds.notInCarrier(raw, id, NonCanonicalIds.OrcidUrlCarriers))
              nc += Namespace.Orcid.key -> s"$f.author.orcid"
            occ(
              Namespace.Orcid,
              id,
              IdentifierRelation.AuthorId,
              Some(m.position),
              s"$f.author.orcid"
            )
          case None =>
            occ(Namespace.Orcid, id, IdentifierRelation.AuthorId, Some(m.position), s"$f.raw_orcid")
        }
      }
      val ids = m.sourceAuthorIds.flatMap { e =>
        Namespace
          .fromKey(e.namespace)
          .filter(_ == Namespace.OpenAlex)
          .map(ns => occ(ns, e.id, IdentifierRelation.AuthorId, Some(m.position), s"$f.author.id"))
      }
      orcid ++ ids
    }
    done(n, (own +: idsOpenAlex) ++ doi ++ authors, nc.result())
  }

  /**
   * Crossref: `RECORD_ID` at `DOI`; per author `i` the ORCID as `AUTHOR_ID` at `author[i].ORCID`;
   * every valid work ID (`doi`, `arxiv`, `dblp`, `openalex` W) in `relation.<type>[i].id` as
   * `RELATED_WORK_ID` (the label is the entry's non-blank text `id-type` and the value its `id` as
   * `J.raw`, a non-string value as its JSON text, both as job 2 reads them; the type key is a
   * `path-segment-v1` segment). Non-canonical: `DOI` as written, and each `author[].ORCID` that is
   * not one lower-case URL carrier followed by the normal form.
   */
  def crossref(o: ujson.Obj, n: NormalizedWork): Either[SourceReject, NormalizedWork] = {
    val w = n.work
    val src = SourceType.Crossref
    def occ(ns: Namespace, v: String, r: IdentifierRelation, pos: Option[Int], f: String) =
      Occurrences.of(ns, v, r, src, w.sourceRecordId, pos, f, w.provenance)
    val nc = Vector.newBuilder[(String, String)]
    str(J.get(o, "DOI")).foreach { raw =>
      if (NonCanonicalIds.notAsWritten(raw, w.sourceRecordId)) nc += Namespace.Doi.key -> "DOI"
    }
    val own = occ(Namespace.Doi, w.sourceRecordId, IdentifierRelation.RecordId, None, "DOI")
    val authorObjs = arr(J.get(o, "author"))
    // source index from the position, as for OpenAlex (R15b finding 1)
    val authors = w.authors.flatMap { m =>
      val i = m.position - 1
      m.orcid.toVector.map { id =>
        // `J.raw` as the normalizer reads it (R16 S4-7): a numeric ORCID is counted too
        authorObjs.lift(i).flatMap(J.obj).flatMap(J.get(_, "ORCID")).map(J.raw).foreach { raw =>
          if (NonCanonicalIds.notInCarrier(raw, id, NonCanonicalIds.OrcidUrlCarriers))
            nc += Namespace.Orcid.key -> s"author[$i].ORCID"
        }
        occ(Namespace.Orcid, id, IdentifierRelation.AuthorId, Some(m.position), s"author[$i].ORCID")
      }
    }
    val related = J.get(o, "relation").flatMap(J.obj).toVector.flatMap { rel =>
      rel.value.toVector.sortBy(_._1).flatMap { (rt, v) =>
        arr(Some(v)).zipWithIndex.flatMap { (x, i) =>
          J.obj(x).toVector.flatMap { r =>
            // read as job 2 reads the entry (review R16 S3-MINOR-1): a non-blank text `id-type`,
            // and the `id` as `J.raw` (a string as itself, a number or other value as its JSON
            // text), so a non-string ID that normalizes is an occurrence here too
            (J.text(r, "id-type"), J.get(r, "id").map(J.raw)) match {
              case (Some(label), Some(raw)) =>
                Namespace
                  .fromKey(label.strip().toLowerCase(Locale.ROOT))
                  .flatMap(ns => ExternalIds.normalize(ns, raw).toOption.map(ns -> _))
                  .filter((ns, v) => Occurrences.isWorkId(ns, v))
                  .toVector
                  .map((ns, v) =>
                    occ(
                      ns,
                      v,
                      IdentifierRelation.RelatedWorkId,
                      None,
                      s"relation.${Collector.seg(rt)}[$i].id"
                    )
                  )
              case _ => Vector.empty
            }
          }
        }
      }
    }
    done(n, own +: (authors ++ related), nc.result())
  }
}
