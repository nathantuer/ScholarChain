package scholarchain.core

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.layout.{CuratedLayout, RecordKeys}
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, ValidationError}
import scholarchain.core.validation.Validators.given

/**
 * D1 item (a), approved 2026-11-12 with K1: `ExactIdentifierOccurrence` (CONTRACTS.md sections 5.8,
 * 6.1, 6.2 and 7.1). Keyed by an identifier, partitioned by its `<namespace>:<value>` prefix; no
 * group or conflict record (K1) and no new stable-ID formula. Values are synthetic.
 */
class ExactIdentifierSuite extends munit.FunSuite {

  private val O = Phase4Samples.exactIdentifierOccurrence
  private val neg = Contracts.Dir + "negative/"
  private val Doi = Samples.Doi
  private val Orcid = Samples.Orcid
  private val dblpSw = Phase4Samples.sourceWorkId

  /** A work-level occurrence on the DBLP sample work (no author position). */
  private def work(rel: IdentifierRelation, ns: String, v: String) =
    O.copy(namespace = ns, value = v, relation = rel, position = None, mentionId = None)

  /** The ORCID person record's own iD, as a RECORD_ID occurrence. */
  private val orcidRecord = O.copy(
    namespace = "orcid",
    value = Orcid,
    relation = IdentifierRelation.RecordId,
    source = SourceType.Orcid,
    sourceRecordId = Orcid,
    sourceWorkId = None,
    position = None,
    mentionId = None,
    fieldPath = "orcid-identifier.path",
    provenance = Phase4Samples.orcidProvenance
  )

  private def errs(o: ExactIdentifierOccurrence): Vector[String] =
    Validation.errors(o).map(_.toString)
  private def assertError(o: ExactIdentifierOccurrence, path: String, text: String)(using
      munit.Location
  ): Unit = {
    val es = Validation.errors(o)
    assert(es.exists(e => e.path == path && e.message.contains(text)), es.mkString("\n"))
  }

  test("the frozen example validates; its keys are the approved sw1: and am1: IDs") {
    assertEquals(errs(O), Vector.empty)
    assertEquals(O.sourceWorkId, Some(dblpSw))
    assertEquals(Right(dblpSw), StableIds.sourceWork(SourceType.Dblp, Samples.DblpKey))
    assertEquals(
      StableIds.authorMention(SourceType.Dblp, Samples.DblpKey, 1).toOption,
      O.mentionId
    )
    // The same value the sample work's first author mention carries.
    assertEquals(Samples.workRecord.authors.head.orcid, Some(O.value))
    assertEquals(Samples.workRecord.authors.head.mentionId, O.mentionId.get)
  }

  test("JSON: round trip; IdentifierRelation wire values; Option fields are required keys") {
    assertEquals(Json.parse[ExactIdentifierOccurrence](Json.compact(O)), Right(O))
    assertEquals(Json.parse[ExactIdentifierOccurrence](Json.canonicalLine(O)), Right(O))
    assertEquals(
      IdentifierRelation.values.map(_.wire).toVector,
      Vector("RECORD_ID", "WORK_ID", "RELATED_WORK_ID", "AUTHOR_ID", "CLAIMED_WORK_ID")
    )
    val js = ujson.read(Json.compact(O))
    js("relation") = "SAME_AS"
    val bad = Json.parse[ExactIdentifierOccurrence](ujson.write(js))
    assert(bad.left.exists(_.contains("unknown IdentifierRelation value 'SAME_AS'")), bad)
    val w = work(IdentifierRelation.WorkId, "doi", Doi)
    assert(Json.compact(w).contains("\"position\":null"), Json.compact(w))
    val js2 = ujson.read(Json.compact(w))
    js2.obj.remove("mentionId")
    val r = Json.parse[ExactIdentifierOccurrence](ujson.write(js2))
    assert(r.left.exists(_.contains("mentionId")), r)
  }

  test("K1: no score, verdict, conflict or group field, and no group or conflict record type") {
    val fields = O.productElementNames.toVector
    Vector("score", "verdict", "conflict", "decision", "confidence", "group").foreach(w =>
      assert(!fields.exists(_.toLowerCase(java.util.Locale.ROOT).contains(w)), s"$w in $fields")
    )
    assert(
      !CuratedLayout.RecordTypes.All.exists(t => t.contains("conflict") || t.contains("group")),
      CuratedLayout.RecordTypes.All
    )
  }

  test("namespace and value: a section 2 key, and the value in its normal form") {
    assertError(work(IdentifierRelation.WorkId, "isbn", "978-0"), "$.namespace", "unknown")
    assertError(
      work(IdentifierRelation.WorkId, "doi", "https://doi.org/10.5555/12345678"),
      "$.value",
      "not in normalized form (expected '10.5555/12345678')"
    )
    assertError(work(IdentifierRelation.WorkId, "doi", "10.5555/ABC"), "$.value", "expected")
    assertError(work(IdentifierRelation.WorkId, "doi", "not-a-doi"), "$.value", "malformed DOI")
    assertError(
      O.copy(value = "0000-0002-1694-233x"),
      "$.value",
      "not in normalized form (expected '0000-0002-1694-233X')"
    )
  }

  test("RECORD_ID: the record's own ID, in the namespace of its source") {
    assertEquals(errs(work(IdentifierRelation.RecordId, "dblp", Samples.DblpKey)), Vector.empty)
    assertEquals(errs(orcidRecord), Vector.empty)
    assertError(
      work(IdentifierRelation.RecordId, "dblp", Samples.DblpKey2),
      "$.value",
      "a RECORD_ID must equal the record's own ID 'conf/example/CarberryS24'"
    )
    // A DBLP key is also a syntactically valid dblp-pid; the record's own ID is in `dblp`.
    assertError(
      work(IdentifierRelation.RecordId, "dblp-pid", Samples.DblpKey),
      "$.namespace",
      "a RECORD_ID of a DBLP record is in namespace 'dblp', got 'dblp-pid'"
    )
    val crossref = O.copy(
      namespace = "doi",
      value = Phase4Samples.CrossrefDoi,
      relation = IdentifierRelation.RecordId,
      source = SourceType.Crossref,
      sourceRecordId = Phase4Samples.CrossrefDoi,
      sourceWorkId = StableIds.sourceWork(SourceType.Crossref, Phase4Samples.CrossrefDoi).toOption,
      position = None,
      mentionId = None,
      fieldPath = "DOI",
      provenance = Phase4Samples.crossrefProvenance
    )
    assertEquals(errs(crossref), Vector.empty)
  }

  test("RECORD_ID: OPENALEX in openalex and ARXIV in arxiv; wrong namespace; versioned arXiv") {
    // R11b2-MINOR-1: the two sources not covered above.
    val openAlex = O.copy(
      namespace = "openalex",
      value = Phase4Samples.OpenAlexWork,
      relation = IdentifierRelation.RecordId,
      source = SourceType.OpenAlex,
      sourceRecordId = Phase4Samples.OpenAlexWork,
      sourceWorkId = Some(Phase4Samples.openAlexSourceWorkId),
      position = None,
      mentionId = None,
      fieldPath = "id",
      provenance = Phase4Samples.openAlexProvenance
    )
    assertEquals(errs(openAlex), Vector.empty)
    assertEquals(
      Validation.errors(openAlex.copy(namespace = "doi", value = Doi)),
      Vector(
        ValidationError(
          "$.namespace",
          "a RECORD_ID of a OPENALEX record is in namespace " +
            "'openalex', got 'doi'"
        ),
        ValidationError("$.value", "a RECORD_ID must equal the record's own ID 'W1000000001'")
      )
    )
    val ArxivId = "2401.01234"
    val arxiv = O.copy(
      namespace = "arxiv",
      value = ArxivId,
      relation = IdentifierRelation.RecordId,
      source = SourceType.Arxiv,
      sourceRecordId = ArxivId,
      sourceWorkId = StableIds.sourceWork(SourceType.Arxiv, ArxivId).toOption,
      position = None,
      mentionId = None,
      fieldPath = "id",
      provenance = Phase4Samples.openAlexProvenance.copy(
        sourceType = SourceType.Arxiv,
        sourceRecordIds = Vector(ArxivId)
      )
    )
    assertEquals(errs(arxiv), Vector.empty)
    // An ARXIV record's own ID is in arxiv, never in another namespace.
    assertEquals(
      Validation.errors(arxiv.copy(namespace = "doi", value = Doi)),
      Vector(
        ValidationError(
          "$.namespace",
          "a RECORD_ID of a ARXIV record is in namespace 'arxiv', got 'doi'"
        ),
        ValidationError("$.value", s"a RECORD_ID must equal the record's own ID '$ArxivId'")
      )
    )
    // A versioned arXiv value is not in normal form (core drops the version), as a value and as
    // the record ID.
    assertEquals(
      Validation.errors(arxiv.copy(value = s"${ArxivId}v2")),
      Vector(
        ValidationError("$.value", s"not in normalized form (expected '$ArxivId')"),
        ValidationError("$.value", s"a RECORD_ID must equal the record's own ID '$ArxivId'")
      )
    )
    val versioned = Validation.errors(arxiv.copy(sourceRecordId = s"${ArxivId}v2"))
    assert(
      versioned.exists(e =>
        e.path == "$.sourceRecordId" && e.message.contains(s"(expected '$ArxivId')")
      ),
      versioned.mkString("\n")
    )
  }

  test("AUTHOR_ID: orcid, openalex A and dblp-pid only") {
    assertEquals(errs(O.copy(namespace = "dblp-pid", value = Samples.DblpPid)), Vector.empty)
    assertEquals(errs(O.copy(namespace = "openalex", value = "A1000000001")), Vector.empty)
    assertError(
      O.copy(namespace = "doi", value = Doi),
      "$.namespace",
      "AUTHOR_ID allows only orcid, openalex, dblp-pid (openalex: A IDs), got 'doi'"
    )
    assertError(
      O.copy(namespace = "openalex", value = "W1000000001"),
      "$.value",
      "AUTHOR_ID in openalex must have the entity letter 'A', got 'W1000000001'"
    )
  }

  test("WORK_ID, RELATED_WORK_ID, CLAIMED_WORK_ID: doi, arxiv, dblp and openalex W only") {
    Vector(IdentifierRelation.WorkId, IdentifierRelation.RelatedWorkId).foreach { r =>
      Vector("doi" -> Doi, "arxiv" -> "2401.01234", "dblp" -> Samples.DblpKey2)
        .foreach((ns, v) => assertEquals(errs(work(r, ns, v)), Vector.empty, s"$r $ns"))
      assertEquals(errs(work(r, "openalex", "W1000000001")), Vector.empty)
      assertError(
        work(r, "orcid", Orcid),
        "$.namespace",
        s"${r.wire} allows only doi, arxiv, dblp, openalex (openalex: W IDs), got 'orcid'"
      )
      assertError(work(r, "dblp-pid", Samples.DblpPid), "$.namespace", "allows only")
      assertError(
        work(r, "openalex", "A1000000001"),
        "$.value",
        s"${r.wire} in openalex must have the entity letter 'W', got 'A1000000001'"
      )
    }
    val claimed = orcidRecord.copy(
      namespace = "doi",
      value = Doi,
      relation = IdentifierRelation.ClaimedWorkId,
      fieldPath = "activities-summary.works.group[0].work-summary[0].external-ids.external-id[0]"
    )
    assertEquals(errs(claimed), Vector.empty)
    assertError(claimed.copy(namespace = "orcid", value = Orcid), "$.namespace", "allows only")
    assertEquals(
      errs(claimed.copy(relation = IdentifierRelation.RelatedWorkId)),
      Vector.empty,
      "ORCID non-self relationships are RELATED_WORK_ID"
    )
  }

  test("CLAIMED_WORK_ID only on person-record sources; WORK_ID and AUTHOR_ID only on works") {
    assertError(
      work(IdentifierRelation.ClaimedWorkId, "doi", Doi),
      "$.relation",
      "CLAIMED_WORK_ID is only for person-record sources (v1: ORCID), got DBLP"
    )
    assertError(
      orcidRecord.copy(namespace = "doi", value = Doi, relation = IdentifierRelation.WorkId),
      "$.relation",
      "WORK_ID names the carrying work or one of its author positions"
    )
    val am = StableIds.authorMention(SourceType.Orcid, Orcid, 1).toOption
    assertError(
      orcidRecord.copy(relation = IdentifierRelation.AuthorId, position = Some(1), mentionId = am),
      "$.relation",
      "AUTHOR_ID names the carrying work or one of its author positions"
    )
  }

  test("sourceWorkId: null exactly for person records, otherwise the recomputed sw1:") {
    assertError(O.copy(sourceWorkId = None), "$.sourceWorkId", "must be set for a work record")
    assertError(
      orcidRecord.copy(sourceWorkId = StableIds.sourceWork(SourceType.Orcid, Orcid).toOption),
      "$.sourceWorkId",
      "must be null for a person record (ORCID)"
    )
    val other = StableIds.sourceWork(SourceType.Dblp, Samples.DblpKey2).toOption
    assertError(O.copy(sourceWorkId = other), "$.sourceWorkId", "does not match its formula")
  }

  test("position and mentionId: set exactly for AUTHOR_ID, mentionId the recomputed am1:") {
    assertError(O.copy(position = None), "$.position", "must be set for AUTHOR_ID")
    assertError(O.copy(mentionId = None), "$.mentionId", "must be set for AUTHOR_ID")
    assertError(O.copy(position = Some(0)), "$.position", "must be at least 1, got 0")
    assertError(O.copy(mentionId = Some(Samples.mention2)), "$.mentionId", "does not match")
    assertError(O.copy(position = Some(2)), "$.mentionId", "does not match")
    val w = work(IdentifierRelation.WorkId, "doi", Doi)
    assertError(
      w.copy(position = Some(1)),
      "$.position",
      "must be null for WORK_ID (set only for AUTHOR_ID)"
    )
    assertError(
      w.copy(mentionId = O.mentionId),
      "$.mentionId",
      "must be null for WORK_ID (set only for AUTHOR_ID)"
    )
  }

  test("fieldPath: section 5.6 convention (path-segment-v1 output has no whitespace)") {
    Vector("ids.doi", "ids.pm%20id", "relation.is-preprint-of[0].id", "author[12].ORCID")
      .foreach(p => assertEquals(errs(O.copy(fieldPath = p)), Vector.empty, p))
    assertError(O.copy(fieldPath = ""), "$.fieldPath", "must not be empty")
    Vector("ids.pm id", "ids.a b", "ids.\t", "author[0].orcid\u0000")
      .foreach(p => assertError(O.copy(fieldPath = p), "$.fieldPath", "whitespace or control"))
    assertError(O.copy(fieldPath = "/author/0"), "$.fieldPath", "must not start with '/'")
  }

  test("fieldPath: a Unicode space separator is rejected with its message (interpretation 4)") {
    // R11b-1 MINOR-A: U+00A0, U+2007, U+202F and U+3000 are Unicode space separators; the first
    // three are not Java `Character.isWhitespace`. The D1 check also uses `isSpaceChar`.
    Vector(" ", " ", " ", "　").foreach { c =>
      assertEquals(
        Validation.errors(O.copy(fieldPath = s"ids.pm${c}id")),
        Vector(
          ValidationError("$.fieldPath", "must not contain whitespace or control characters")
        ),
        f"U+${c.head.toInt}%04X"
      )
    }
  }

  test("source, record ID and provenance: a dataset source and its own provenance") {
    assertError(O.copy(source = SourceType.ScholarChain), "$.source", "must be a dataset source")
    assertError(
      O.copy(sourceRecordId = "https://dblp.org/rec/conf/example/CarberryS24"),
      "$.sourceRecordId",
      "DBLP source record ID"
    )
    assertError(
      O.copy(provenance =
        Phase4Samples.hadoopProvenance(Vector(dblpSw), Phase4Samples.dblpUpstream)
      ),
      "$.provenance.sourceType",
      "an identifier occurrence is read from its source: provenance must be DBLP"
    )
    assertError(
      O.copy(provenance = O.provenance.copy(sourceRecordIds = Vector(Samples.DblpKey2))),
      "$.provenance.sourceRecordIds",
      s"must contain the record '${Samples.DblpKey}'"
    )
  }

  test("file key and partition key: <namespace>:<value> <sourceRecordId> <fieldPath>") {
    assertEquals(
      RecordKeys.exactIdentifier(O),
      s"orcid:$Orcid ${Samples.DblpKey} author[0].orcid"
    )
    assertEquals(RecordKeys.exactIdentifierPartition(O), s"orcid:$Orcid")
    assertEquals(RecordKeys.exactIdentifierPartition("doi", Doi), s"doi:$Doi")
    assertEquals(
      RecordKeys.exactIdentifierPartitionOfKey(RecordKeys.exactIdentifier(O)),
      RecordKeys.exactIdentifierPartition(O)
    )
    assertEquals(RecordKeys.exactIdentifierPartitionOfKey("doi:10.5555/x"), "doi:10.5555/x")
  }

  test("sorted byte-wise by key, the occurrences of one identifier are contiguous") {
    val values = Vector("10.5555/a", "10.5555/a-b", "10.5555/a!", "10.5555/a/b", "10.5555/ab")
    val occurrences = for {
      v <- values
      fp <- Vector("ee[0]", "ee[1]", "ee[10]")
    } yield work(IdentifierRelation.WorkId, "doi", v).copy(fieldPath = fp)
    occurrences.foreach(o => assertEquals(errs(o), Vector.empty, o.value))
    val sorted = scala.util
      .Random(7)
      .shuffle(occurrences)
      .map(RecordKeys.exactIdentifier)
      .sortWith((a, b) => IdEncoding.compareUtf8(a, b) < 0)
    val prefixes = sorted.map(RecordKeys.exactIdentifierPartitionOfKey)
    val runs = prefixes.zip(prefixes.drop(1)).count((a, b) => a != b) + 1
    assertEquals(runs, values.size, sorted.mkString("\n"))
    assertEquals(sorted.distinct.size, sorted.size)
  }

  test("layout: a source-normalized directory exact-identifiers") {
    assertEquals(CuratedLayout.RecordTypes.ExactIdentifiers, "exact-identifiers")
    assert(CuratedLayout.RecordTypes.All.contains("exact-identifiers"))
    // R11b-1 NIT-3: the four D1 record types are appended after the earlier ones.
    assertEquals(
      CuratedLayout.RecordTypes.All.takeRight(4),
      Vector("exact-identifiers", "person-records", "work-topics", "source-mention-attributes")
    )
    assertEquals(
      CuratedLayout.RecordTypes.All.distinct,
      CuratedLayout.RecordTypes.All
    )
    assertEquals(
      CuratedLayout.sourceNormalized(
        "file:///tmp/sc-out",
        CuratedLayout.RecordTypes.ExactIdentifiers,
        SourceType.Orcid,
        Phase4Samples.OrcidSnapshot,
        Samples.BatchRunId
      ),
      Right(
        "file:///tmp/sc-out/curated/exact-identifiers/source=orcid/" +
          s"snapshot=${Phase4Samples.OrcidSnapshot}/run=${Samples.BatchRunSnapshot}/"
      )
    )
  }

  test("negative fixtures: each carries one logical defect, reported at its paths with messages") {
    def read(f: String): ExactIdentifierOccurrence =
      Json.parse[ExactIdentifierOccurrence](Contracts.resource(neg + f)).toOption.get
    val cases = Vector(
      "exact-identifier-occurrence-author-id-wrong-namespace.json" ->
        Vector("$.namespace" -> "AUTHOR_ID allows only orcid, openalex, dblp-pid"),
      "exact-identifier-occurrence-claimed-on-work-source.json" ->
        Vector("$.relation" -> "CLAIMED_WORK_ID is only for person-record sources"),
      "exact-identifier-occurrence-non-normalized-value.json" ->
        Vector("$.value" -> "not in normalized form (expected '10.5555/abcdefgh')"),
      "exact-identifier-occurrence-record-id-mismatch.json" ->
        Vector("$.value" -> "a RECORD_ID must equal the record's own ID"),
      "exact-identifier-occurrence-person-with-source-work-id.json" ->
        Vector("$.sourceWorkId" -> "must be null for a person record (ORCID)"),
      "exact-identifier-occurrence-position-without-author-id.json" ->
        Vector(
          "$.position" -> "must be null for WORK_ID",
          "$.mentionId" -> "must be null for WORK_ID"
        )
    )
    cases.foreach { (f, expected) =>
      val es = Validation.errors(read(f))
      assertEquals(es.map(_.path), expected.map(_._1), f)
      es.zip(expected).foreach((e, x) => assert(e.message.contains(x._2), s"$f: $e"))
      assert(Json.parseValidated[ExactIdentifierOccurrence](Contracts.resource(neg + f)).isLeft, f)
    }
  }
}
