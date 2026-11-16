package scholarchain.hadoop

import java.nio.file.{Files, Path}

import scholarchain.core.ids.Namespace
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.hadoop.common.{Occurrences, RejectReasons, RejectRecord}
import scholarchain.hadoop.dblp.RecordStatus
import scholarchain.hadoop.jobs.{
  ExactIdentifierGroup,
  ExactIdentifiersJob,
  IdentifierGroupTracker,
  JobSupport
}
import scholarchain.hadoop.orcid.OrcidNormalizer
import scholarchain.hadoop.pipeline.HadoopPipeline
import scholarchain.hadoop.source.{
  CrossrefNormalizer,
  NormalizedWork,
  OpenAlexNormalizer,
  SourceReject
}

/**
 * Work order HP1b (R15 review fixes), SYNTHETIC crafted records only:
 *
 *   - item 1 (R15b finding 1): OpenAlex and Crossref author occurrences point at the right source
 *     element when an earlier authorship gives no occurrence; an authorship is never dropped;
 *   - items 2 and 3 (R15b MINOR-2, MINOR-3): job 3's per-identifier tracking cap and the conflict
 *     report line cap, with the local runner;
 *   - item 4 (R15b MINOR-4): an OpenAlex DOI at `doi` and `ids.doi` gives two occurrences;
 *   - item 5 (human decision HP1-2): ORCID reject excerpts mask names and other free text;
 *   - item 7 (R15a NIT-3): the `unspecified` token and the `self` match.
 */
class HP1bSuite extends munit.FunSuite {
  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(10, "min")

  private val runId = TestSupport.runId(1511L)
  private val snap = TestSupport.SyntheticSnapshot
  private val inUri = "file:///synthetic/hp1b/input.jsonl"

  private def oa(o: ujson.Value): Either[SourceReject, NormalizedWork] =
    OpenAlexNormalizer.normalize(ujson.write(o), inUri, snap, runId)
  private def cr(o: ujson.Value): Either[SourceReject, NormalizedWork] =
    CrossrefNormalizer.normalize(ujson.write(o), inUri, snap, runId)
  private def ok(e: Either[SourceReject, NormalizedWork]): NormalizedWork =
    e.fold(r => fail(r.toString), identity)
  private def code(e: Either[SourceReject, NormalizedWork]): String =
    e.fold(_.reasonCode, n => fail(s"expected a reject, got ${n.work.sourceRecordId}"))

  /**
   * A valid ORCID iD written bare (core accepts it; non-canonical where a URL carrier is expected).
   */
  private val Bare = "0000-0002-1825-0097"

  private def oaWork(authorships: ujson.Value*): ujson.Obj = ujson.Obj(
    "id" -> "https://openalex.org/W1511",
    "doi" -> "https://doi.org/10.5555/scholarchain-synthetic-hp1b-0001",
    "title" -> "Synthetic HP1b Title",
    "type" -> "article",
    "publication_year" -> 2021,
    "authorships" -> ujson.Arr.from(authorships)
  )

  private def crWork(authors: ujson.Value*): ujson.Obj = ujson.Obj(
    "DOI" -> "10.5555/scholarchain-synthetic-hp1b-0002",
    "type" -> "journal-article",
    "title" -> ujson.Arr("Synthetic HP1b"),
    "author" -> ujson.Arr.from(authors)
  )

  // ------------------------------------------------------------------ item 1

  test("HP1b item 1: OpenAlex author occurrences name the right authorship after one without IDs") {
    val n = ok(
      oa(
        oaWork(
          // authorship 0: no ORCID and no author ID, so no occurrence (still a mention)
          ujson.Obj("raw_author_name" -> "First Synthetic"),
          // authorship 1: a non-canonical (bare) ORCID and an author ID
          ujson.Obj(
            "raw_author_name" -> "Second Synthetic",
            "author" -> ujson.Obj("id" -> "https://openalex.org/A1511", "orcid" -> Bare)
          )
        )
      )
    )
    assertEquals(n.work.authors.map(_.position), Vector(1, 2))
    val authorOcc = n.occurrences.filter(_.relation == IdentifierRelation.AuthorId)
    assertEquals(
      authorOcc.map(o => (o.namespace, o.fieldPath, o.position, o.mentionId)),
      // file-key order: `openalex:…` before `orcid:…`
      Vector(
        ("openalex", "authorships[1].author.id", Some(2), Some(n.work.authors(1).mentionId)),
        ("orcid", "authorships[1].author.orcid", Some(2), Some(n.work.authors(1).mentionId))
      )
    )
    assertEquals(n.noncanonical, Vector("orcid" -> "authorships[1].author.orcid"))
    // an authorship is never dropped: a nameless or non-object first authorship rejects the work
    assertEquals(
      code(oa(oaWork(ujson.Obj("author" -> ujson.Obj()), ujson.Obj("raw_author_name" -> "Kept")))),
      RejectReasons.EmptyAuthor
    )
    assertEquals(
      code(oa(oaWork(ujson.Str("x"), ujson.Obj("raw_author_name" -> "Kept")))),
      RejectReasons.MalformedAuthors
    )
  }

  test("HP1b item 1: Crossref author occurrences name the right author after one without ORCID") {
    val n = ok(
      cr(
        crWork(
          ujson.Obj("given" -> "First", "family" -> "Synthetic"),
          ujson.Obj("family" -> "Second", "ORCID" -> Bare)
        )
      )
    )
    assertEquals(n.work.authors.map(_.position), Vector(1, 2))
    assertEquals(
      n.occurrences
        .filter(_.relation == IdentifierRelation.AuthorId)
        .map(o => (o.fieldPath, o.position, o.mentionId, o.value)),
      Vector(("author[1].ORCID", Some(2), Some(n.work.authors(1).mentionId), Bare))
    )
    assertEquals(n.work.authors(1).orcid, Some(Bare))
    assert(n.noncanonical.contains("orcid" -> "author[1].ORCID"), n.noncanonical.toString)
    assertEquals(
      code(cr(crWork(ujson.Obj("ORCID" -> Bare), ujson.Obj("family" -> "Kept")))),
      RejectReasons.EmptyAuthor
    )
    assertEquals(
      code(cr(crWork(ujson.Num(1), ujson.Obj("family" -> "Kept")))),
      RejectReasons.MalformedAuthors
    )
  }

  // ------------------------------------------------------------------ item 4

  test("HP1b item 4: an OpenAlex DOI at doi and ids.doi gives one occurrence per location") {
    val d = "10.5555/scholarchain-synthetic-hp1b-0001"
    val both = ok(oa(oaWork().plus(ujson.Obj("ids" -> ujson.Obj("doi" -> s"https://doi.org/$d")))))
    def workIds(n: NormalizedWork) =
      n.occurrences.filter(_.relation == IdentifierRelation.WorkId).map(o => (o.value, o.fieldPath))
    assertEquals(workIds(both), Vector(d -> "doi", d -> "ids.doi"))
    // only `doi`, only `ids.doi`, and an `ids.doi` that differs (not the work DOI: no occurrence)
    assertEquals(workIds(ok(oa(oaWork()))), Vector(d -> "doi"))
    val idsOnly = oaWork()
    idsOnly.value.remove("doi")
    idsOnly("ids") = ujson.Obj("doi" -> s"https://doi.org/$d")
    assertEquals(workIds(ok(oa(idsOnly))), Vector(d -> "ids.doi"))
    val differs =
      oaWork().plus(ujson.Obj("ids" -> ujson.Obj("doi" -> "https://doi.org/10.5555/other")))
    assertEquals(workIds(ok(oa(differs))), Vector(d -> "doi"))
  }

  extension (o: ujson.Obj)
    private def plus(p: ujson.Obj): ujson.Obj = {
      val c = ujson.Obj.from(o.value)
      p.value.foreach((k, v) => c(k) = v)
      c
    }

  // ------------------------------------------------------------------ items 2 and 3

  private def prov(id: String): Provenance = Provenance(
    sourceType = SourceType.Dblp,
    snapshot = snap,
    sourceRecordIds = Vector(id),
    runId = runId,
    schemaVersion = SchemaVersions.Current,
    upstreamSnapshots = Vector.empty,
    policyVersion = None
  )

  private def occ(
      ns: Namespace,
      v: String,
      rel: IdentifierRelation,
      id: String,
      pos: Option[Int],
      f: String
  ): ExactIdentifierOccurrence =
    Occurrences
      .of(
        ns,
        v,
        rel,
        SourceType.Dblp,
        id,
        pos,
        f,
        prov(id)
      )
      .fold(m => fail(m), identity)

  test("HP1b item 2: IdentifierGroupTracker caps tracked records; conflicts exact up to the cap") {
    val t = new IdentifierGroupTracker(3)
    val ws = (1 to 5).map(i =>
      occ(
        Namespace.Doi,
        "10.5555/hp1b-cap",
        IdentifierRelation.WorkId,
        s"conf/h/R$i",
        None,
        "ee[0]"
      )
    )
    assertEquals(ws.map(t.add), Vector(true, true, true, false, false))
    assertEquals(t.records, 3)
    assert(t.capped)
    assertEquals(t.recordIds, Vector("DBLP:conf/h/R1", "DBLP:conf/h/R2", "DBLP:conf/h/R3"))
    assertEquals(t.conflicts, Vector(ExactIdentifiersJob.WorkIdShared))
    // an occurrence of an already tracked record is still tracked after the cap
    assert(t.add(ws(0)))
    // AUTHOR_ID_REPEATED: one record, two positions; a record beyond the cap is not seen
    val a = new IdentifierGroupTracker(2)
    def au(id: String, p: Int) =
      occ(
        Namespace.Orcid,
        Bare,
        IdentifierRelation.AuthorId,
        id,
        Some(p),
        s"author[${p - 1}].orcid"
      )
    assert(a.add(au("conf/h/A", 1)))
    assert(a.add(au("conf/h/B", 1)))
    assert(!a.add(au("conf/h/C", 1)))
    assert(!a.add(au("conf/h/C", 2)))
    assertEquals(a.conflicts, Vector.empty)
    assert(a.add(au("conf/h/A", 2)))
    assertEquals(a.conflicts, Vector(ExactIdentifiersJob.AuthorIdRepeated))
    intercept[IllegalArgumentException](new IdentifierGroupTracker(1))
  }

  test("HP1b items 2 and 3: job 3 with tracking cap 3 and conflict report cap 1 (local runner)") {
    val dir = TestSupport.tempDir("scholarchain-hp1b-job3")
    try {
      // one DOI held by five records (beyond the cap of 3) and three DOIs held by two records each:
      // four WORK_ID_SHARED keys
      val big = (1 to 5).map(i =>
        occ(
          Namespace.Doi,
          "10.5555/hp1b-big",
          IdentifierRelation.WorkId,
          s"conf/h/B$i",
          None,
          "ee[0]"
        )
      )
      val small = for {
        k <- 1 to 3
        i <- 1 to 2
      } yield occ(
        Namespace.Doi,
        s"10.5555/hp1b-s$k",
        IdentifierRelation.WorkId,
        s"conf/h/S$k$i",
        None,
        "ee[0]"
      )
      val in = dir.resolve("in.jsonl")
      Files.writeString(in, (big ++ small).map(Json.canonicalLine(_)).mkString("", "\n", "\n"))
      val conf = TestSupport.localConf(dir.resolve("conf"))
      conf.setInt(ExactIdentifiersJob.MaxTrackedRecordsKey, 3)
      conf.setInt(ExactIdentifiersJob.MaxConflictLinesKey, 1)
      val hc = TestSupport.hadoopConfig(TestSupport.rootUri(dir.resolve("out")))
      val staging = dir.resolve("staging")
      val r = HadoopPipeline.exactIdentifiers(
        conf,
        hc,
        runId,
        Vector(JobSupport.qualified(JobSupport.path(in.toUri.toString), conf)),
        JobSupport.path(staging.toUri.toString)
      )
      def x(n: String) = r.counter(ExactIdentifiersJob.Group, n)
      // every occurrence is still written and counted
      assertEquals(x(ExactIdentifiersJob.Occurrences), 11L)
      assertEquals(
        TestSupport
          .partFiles(staging.resolve(s"${ExactIdentifiersJob.partBase(SourceType.Dblp, snap)}"))
          .flatMap(TestSupport.readGzLines)
          .size,
        11
      )
      assertEquals(x(ExactIdentifiersJob.TrackingCappedKeys), 1L)
      assertEquals(x(ExactIdentifiersJob.UntrackedOccurrences), 2L)
      assertEquals(x(ExactIdentifiersJob.WorkIdConflictKeys), 4L)
      assertEquals(x(ExactIdentifiersJob.ConflictKeys), 4L)
      def report(name: String) =
        TestSupport
          .partFiles(staging.resolve(name))
          .flatMap(TestSupport.readGzLines)
          .map(upickle.default.read[ExactIdentifierGroup](_))
      val conflicts = report("exact-identifier-conflicts")
      assert(conflicts.nonEmpty)
      assert(conflicts.size <= r.reduceTasks, conflicts.toString)
      assertEquals(x(ExactIdentifiersJob.ConflictReportOmitted), 4L - conflicts.size)
      val g = report("exact-identifier-groups").find(_.key == "doi:10.5555/hp1b-big").get
      assertEquals(g.records, 3L)
      assertEquals(g.occurrences, 5L)
      assert(g.recordsCapped)
      assertEquals(g.conflicts, Vector(ExactIdentifiersJob.WorkIdShared))
      assertEquals(g.recordIds, Vector("DBLP:conf/h/B1", "DBLP:conf/h/B2", "DBLP:conf/h/B3"))
      assert(report("exact-identifier-groups").filter(_.key != g.key).forall(!_.recordsCapped))
    } finally TestSupport.deleteTree(dir)
  }

  // ------------------------------------------------------------------ item 5

  private val Names = Vector("Zelphinora", "Quorvathy", "Zq Credit Name", "Altnamius", "Biographia")

  /**
   * Fixture style: no namespace declarations of its own (they sit on a wrapper in the fixtures).
   */
  private def orcidRecord(id: String, works: String): String =
    s"""<record:record path="/$id"><common:orcid-identifier><common:path>$id</common:path>""" +
      "</common:orcid-identifier><person:person><person:name visibility=\"public\">" +
      "<personal-details:given-names>Zelphinora</personal-details:given-names>" +
      "<personal-details:family-name>Quorvathy</personal-details:family-name>" +
      "<personal-details:credit-name>Zq Credit Name</personal-details:credit-name></person:name>" +
      "<other-name:other-names><other-name:other-name><other-name:content>Altnamius</other-name:content>" +
      "</other-name:other-name></other-name:other-names><person:biography note=\"Biographia\">" +
      "<![CDATA[Biographia]]><!-- Zelphinora --></person:biography></person:person>" + works +
      "</record:record>"

  private def doiWork(v: String) =
    "<activities:activities-summary><activities:works><activities:group><common:external-ids>" +
      s"<common:external-id><common:external-id-type>doi</common:external-id-type><common:external-id-value>$v" +
      "</common:external-id-value></common:external-id></common:external-ids></activities:group>" +
      "</activities:works></activities:activities-summary>"

  test("HP1b item 5: ORCID reject excerpts mask personal-details and all other free text") {
    val id = "0000-0000-0001-1042"
    val rec = orcidRecord(id, doiWork("11.5555/not-a-doi"))
    // the record is refused (MALFORMED_DOI); its raw text starts with the names
    assertEquals(
      OrcidNormalizer.normalize(rec, RecordStatus.Complete, snap, runId).left.map(_.reasonCode),
      Left(RejectReasons.MalformedDoi)
    )
    assert(RejectRecord.excerptOf(rec)._1.contains("Zelphinora"))
    val (ex, cut) = OrcidNormalizer.maskedExcerpt(rec)
    assert(cut)
    assert(ex.codePointCount(0, ex.length) <= RejectRecord.ExcerptChars)
    Names.foreach(nm => assert(!ex.contains(nm), s"$nm in $ex"))
    assert(
      ex.startsWith(
        s"""<record:record path="/$id"><common:orcid-identifier><common:path>$id</common:path>"""
      ),
      ex
    )
    assert(ex.contains("<personal-details:given-names>[masked]"), ex)
    assert(ex.contains("visibility=\"public\""), ex)
    // the whole record, masked without the length cut: identifiers kept, no free text anywhere
    val (full, all) = OrcidNormalizer.mask(rec)
    assert(
      full.contains("<personal-details:family-name>[masked]</personal-details:family-name>"),
      full
    )
    assert(all)
    Names.foreach(nm => assert(!full.contains(nm), s"$nm in $full"))
    assert(
      full.contains("<common:external-id-value>11.5555/not-a-doi</common:external-id-value>"),
      full
    )
    assert(full.contains("<!--[masked]-->") && full.contains("<![CDATA[[masked]]]>"), full)
    assert(full.contains("note=\"[masked]\""), full)
    // a malformed record (unclosed element, stray `<`, unqualified tag-like text) leaks nothing
    val bad =
      s"""<record:record path="/$id"><personal-details:given-names>Zelphinora < Quorvathy""" +
        "<Altnamius>Biographia</record:record"
    val badEx = OrcidNormalizer.maskedExcerpt(bad)._1
    Names.foreach(nm => assert(!badEx.contains(nm), s"$nm in $badEx"))
    assertEquals(OrcidNormalizer.maskedExcerpt("")._1, "")
  }

  // ------------------------------------------------------------------ item 7

  test("HP1b item 7: absent relationship versus a literal 'unspecified'; 'self' matched exactly") {
    val id = "0000-0000-0001-1042"
    def rec(rels: Option[String]*): String = {
      val exts = rels.zipWithIndex.map { (r, i) =>
        s"<common:external-id><common:external-id-type>DOI</common:external-id-type>" +
          s"<common:external-id-value>10.5555/scholarchain-synthetic-hp1b-r$i</common:external-id-value>" +
          r.fold("")(x =>
            s"<common:external-id-relationship>$x</common:external-id-relationship>"
          ) +
          "</common:external-id>"
      }
      s"""<record:record path="/$id"><common:orcid-identifier><common:path>$id</common:path></common:orcid-identifier>""" +
        "<person:person><person:name><personal-details:family-name>Synthetic</personal-details:family-name>" +
        "</person:name></person:person><activities:activities-summary><activities:works><activities:group>" +
        s"<common:external-ids>${exts.mkString}</common:external-ids></activities:group></activities:works>" +
        "</activities:activities-summary></record:record>"
    }
    val n = OrcidNormalizer
      .normalize(
        rec(None, Some(OrcidNormalizer.Unspecified), Some("self"), Some("SELF"), Some(" self ")),
        RecordStatus.Complete,
        snap,
        runId
      )
      .fold(r => fail(r.toString), identity)
    // the type `DOI` is matched case-insensitively (HP1-3); stored relationships are stripped
    assertEquals(n.person.claimedWorks.head.externalIds.map(_.namespace), Vector.fill(5)("doi"))
    assertEquals(
      n.person.claimedWorks.head.relationships,
      Vector("unspecified", "unspecified", "self", "SELF", "self")
    )
    // the stored token collides (documented); the occurrence decision does not
    assertEquals(n.withoutRelationship, 1)
    assertEquals(
      n.occurrences
        .filter(_.relation != IdentifierRelation.RecordId)
        .map(o => (o.value.takeRight(2), o.relation)),
      Vector(
        "r1" -> IdentifierRelation.RelatedWorkId,
        "r2" -> IdentifierRelation.ClaimedWorkId,
        "r3" -> IdentifierRelation.RelatedWorkId,
        "r4" -> IdentifierRelation.ClaimedWorkId
      )
    )
  }
}
