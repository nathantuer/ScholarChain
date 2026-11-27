package scholarchain.tests.hadoop

import scholarchain.core.normalize.{BlockingKeys, TextNormalization}
import scholarchain.hadoop.pipeline.HadoopPipeline

/**
 * Work order TE1 (README Phase 4 gate: "adversarial XML, Unicode, missing-field, duplicate-ID,
 * common-name, and giant-team cases"). Black-box tests through `HadoopPipeline.run` on the local
 * runner; inputs and expected outcomes are in [[AdversarialFixtures]]. Expectations cite
 * `modules/hadoop/HADOOP.md` ("Record boundaries", "DTD entities", duplicate-key policy, "Oversize
 * teams", "Counters", reject codes, job 2 checks, job 3, job 4 and `refine-then-chunk-v1` loss
 * accounting).
 */
class HadoopAdversarialSuite extends munit.FunSuite {
  import AdversarialFixtures.*
  import AdversarialSupport.*
  import Outcome.*

  override val munitTimeout = scala.concurrent.duration.Duration(600, "s")

  private val G = "ScholarChain"
  private val Reasons = "ScholarChain.RejectReason"

  private def counter(r: Run, job: String, group: String, name: String): Long =
    r.result.job(job).counter(group, name)

  private def dblpWorks(r: Run): Vector[ujson.Value] =
    linesWhere(r.root, "works/source=dblp/").map(json)

  private def works(r: Run, source: String): Vector[ujson.Value] =
    linesWhere(r.root, s"works/source=$source/").map(json)

  private def mentions(r: Run, source: String): Vector[ujson.Value] =
    linesWhere(r.root, s"author-mentions/source=$source/").map(json)

  private def snapshotOf(v: ujson.Value): String = v("provenance")("snapshot").str

  private def rejects(r: Run, job: String): Vector[ujson.Value] =
    linesWhere(r.root, s"rejects/$job/").map(json)

  private def derived(r: Run, recordType: String): Vector[ujson.Value] =
    partFilesUnder(r.root)
      .filter((rel, _) =>
        rel.contains(s"$recordType/") && !rel.startsWith("rejects/") && !rel.contains("_work/") &&
          !rel.contains("reports/")
      )
      .flatMap(p => readGzLines(p._2))
      .map(json)

  private def blocks(r: Run): Vector[ujson.Value] =
    (linesWhere(r.root, "_work/", "candidate-blocking/blocks/") ++
      linesWhere(r.root, "_work/", "candidate-refine/blocks/")).map(json)

  private def num(v: ujson.Value, k: String): Long =
    v.obj.get(k).filterNot(_.isNull).map(_.num.toLong).getOrElse(0L)

  private def byKey(v: ujson.Value): String = v("sourceRecordId").str

  // ---------------------------------------------------------------------------------------------
  // 1. Adversarial XML
  // ---------------------------------------------------------------------------------------------

  test("TE1 xml: every record of a 1 KiB-split file is accepted or rejected exactly once") {
    val r = runA
    val all = allDblp
    val job = "dblp-extract"
    assert(HadoopPipeline.JobNames.contains(job))
    // the main file really is cut into many splits under the run's configuration, and many
    // records straddle a split boundary. The local runner reports no launched-map counter, so the
    // split count is derived from the file size: the input format is a plain `FileInputFormat`
    // (only `isSplitable` is overridden), whose split size is max(minSize, min(maxSize,
    // blockSize)) = SplitMax for this configuration (min 1, max SplitMax, local block size 32 MiB),
    // and whose last split absorbs a remainder of up to 10 % (SPLIT_SLOP 1.1).
    val mainUri = inputs.inputs.head.uri
    val bytes =
      java.nio.file.Files.readAllBytes(java.nio.file.Path.of(java.net.URI.create(mainUri)))
    val expectedSplits = {
      var remaining = bytes.length.toLong
      var n = 0
      while (remaining.toDouble / SplitMax > 1.1) { n += 1; remaining -= SplitMax }
      if (remaining > 0) n + 1 else n
    }
    assert(expectedSplits > 10, clue(expectedSplits))
    // records are written back to back after the header, in file order, so each record's byte
    // range is known exactly (a duplicated text, such as Dup1's late copy, gets its own range)
    val headerLen = Header.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong
    val lens = mainRecords.map(_.text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length)
    val starts = lens.scanLeft(headerLen)(_ + _).init
    val ranges = starts.zip(lens).map((s, l) => (s, s + l))
    ranges.zip(mainRecords).foreach { case ((s, e), rec) =>
      assertEquals(
        new String(bytes.slice(s.toInt, e.toInt), java.nio.charset.StandardCharsets.UTF_8),
        rec.text,
        clue(rec.key)
      )
    }
    val straddling = ranges.count((s, e) => s / SplitMax != (e - 1) / SplitMax)
    assert(straddling > 10, clue(straddling))
    val accepted = all.filter(_.outcome == Accept)
    val rejected = all.collect { case x @ Rec(_, _, Reject(_), _) => x }
    val dups = all.filter(_.outcome == DupCopy)
    assertEquals(counter(r, job, G, "INPUT_RECORDS"), all.size.toLong)
    assertEquals(counter(r, job, G, "ACCEPTED_RECORDS"), accepted.size.toLong)
    assertEquals(counter(r, job, G, "REJECTED_RECORDS"), rejected.size.toLong)
    assertEquals(counter(r, job, G, "DUPLICATE_RECORDS"), dups.size.toLong)
    val expectedByCode = rejected
      .groupBy(_.outcome match { case Reject(c) => c; case _ => "" })
      .view
      .mapValues(_.size.toLong)
      .toMap
    expectedByCode.foreach { (code, n) =>
      assertEquals(counter(r, job, Reasons, code), n, clue(code))
    }
    // curated works: exactly the accepted (key, snapshot) pairs, each once
    val got = dblpWorks(r).map(w => (byKey(w), snapshotOf(w))).sorted
    val want = accepted.map(x => (x.key, x.snapshot)).sorted
    assertEquals(got, want)
    // reject lines: one per rejected record, with its documented code and provenance
    val rj = rejects(r, job)
    val gotRj = rj.map(x => (x("reasonCode").str, str(x, "recordId").getOrElse(""))).sorted
    val wantRj =
      rejected.map(x => (x.outcome match { case Reject(c) => c; case _ => "" }, x.key)).sorted
    assertEquals(gotRj, wantRj)
    rj.foreach { x =>
      assertEquals(x("format").str, "reject-v1")
      assertEquals(x("runId").str, r.runId)
      assert(x("locator").str.startsWith("byte-offset="), clue(x))
      assert(x("inputUri").str.startsWith("file:"), clue(x))
      assert(Set(SnapA, SnapB).contains(x("snapshot").str), clue(x))
    }
  }

  test("TE1 xml: nested and unknown elements, DTD entities, BOM and CRLF are read as text") {
    val ws = dblpWorks(runA).map(w => byKey(w) -> w).toMap
    assertEquals(ws(key("Nested"))("title").str, "Outer Inner Deep Title")
    assertEquals(ws(key("Entity"))("title").str, "Entity & Title")
    assertEquals(ws(key("Entity"))("authors")(0)("rawName").str, "René Entity-Person")
    val bom = ws(key("BomCrlf"))
    assertEquals(snapshotOf(bom), SnapB)
    assertEquals(bom("authors")(0)("rawName").str, "Ünïcode Crlf-Person")
    assert(!bom("title").str.contains("\r"), clue(bom("title").str))
    assert(!bom("title").str.contains("\uFEFF")) // U+FEFF as an escape (R-P11-1A F5)
    assertEquals(bom("normalizedTitle").str, "title across two lines")
    // the record before the cut of the truncated file is kept; the cut one is UNCLOSED_RECORD
    assert(ws.contains(key("TruncOk")))
    val rj = rejects(runA, "dblp-extract").map(x => str(x, "recordId").getOrElse("") -> x).toMap
    assertEquals(rj(key("Trunc"))("reasonCode").str, "UNCLOSED_RECORD")
    assertEquals(rj(key("Unclosed"))("reasonCode").str, "UNCLOSED_RECORD")
    assertEquals(rj(key("Oversize"))("reasonCode").str, "OVERSIZE_RECORD")
    assertEquals(rj(key("BogusEntity"))("reasonCode").str, "UNDEFINED_ENTITY")
  }

  test("TE1 xml: CDATA text is kept in the title and the normalized title") {
    val w = dblpWorks(runA).find(byKey(_) == key("CdataTitle")).get
    assertEquals(w("title").str, "Alpha & Beta Gamma")
    assertEquals(
      w("normalizedTitle").str,
      TextNormalization.title(w("title").str).toOption.get,
      clue(w("normalizedTitle").str)
    )
  }

  test("TE1 xml: comment and processing-instruction text stays out of the normalized title") {
    val w = dblpWorks(runA).find(byKey(_) == key("CommentTitle")).get
    assertEquals(w("title").str, "Visible Words Here")
    assertEquals(w("normalizedTitle").str, "visible words here", clue(w("normalizedTitle").str))
  }

  // ---------------------------------------------------------------------------------------------
  // 2. Unicode
  // ---------------------------------------------------------------------------------------------

  test(
    "TE1 unicode: normalized names agree with core; NFC and NFD forms share a name and a block"
  ) {
    val ms = mentions(runA, "dblp")
    assert(ms.nonEmpty)
    ms.foreach { m =>
      val raw = m("rawName").str
      assertEquals(m("normalizedName").str, TextNormalization.name(raw).toOption.get, clue(raw))
    }
    def mentionOf(k: String) =
      ms.find(_("provenance")("sourceRecordIds")(0).str == key(k)).get
    val nfc = mentionOf("UniNfc")
    val nfd = mentionOf("UniNfd")
    assertEquals(nfd("rawName").str, NfdName, "rawName is kept as read")
    assertEquals(nfc("normalizedName").str, nfd("normalizedName").str)
    Vector(
      "UniCombining" -> CombiningName,
      "UniSupp" -> SupplementaryName,
      "UniZero" -> ZeroWidthName,
      "UniBidi" -> BidiName,
      "UniMixed" -> MixedName
    ).foreach((k, raw) => assertEquals(mentionOf(k)("rawName").str, raw, clue(k)))
    val blockKey = BlockingKeys.surnameInitial(NfcName).toOption.get
    assertEquals(BlockingKeys.surnameInitial(NfdName).toOption.get, blockKey)
    val b = blocks(runA).filter(x =>
      x("candidateKind").str == "MENTION_MENTION" && x("blockKey").str == blockKey
    )
    val ids = b.flatMap(_("members").arr.map(_("id").str)).toSet
    assert(ids.contains(nfc("mentionId").str) && ids.contains(nfd("mentionId").str), clue(b))
  }

  test("TE1 unicode: normalized titles agree with core for every source") {
    val skip = Set(key("CdataTitle"), key("CommentTitle")) // separate tests above
    (dblpWorks(runA) ++ works(runA, "openalex") ++ works(runA, "crossref"))
      .filterNot(w => skip.contains(byKey(w)))
      .foreach { w =>
        val t = w("title").str
        assertEquals(w("normalizedTitle").str, TextNormalization.title(t).toOption.get, clue(t))
      }
  }

  test("TE1 unicode: every block key is section 2.3-valid and every member carries provenance") {
    val bs = blocks(runA) ++ blocks(runC)
    assert(bs.nonEmpty)
    bs.foreach { b =>
      val k = b("blockKey").str
      assertEquals(BlockingKeys.syntaxError(k), None, clue(k))
      b("members").arr.foreach { m =>
        assert(m("id").str.nonEmpty)
        assert(m("sourceRecordIds").arr.nonEmpty, clue(m))
        assert(m("snapshots").arr.nonEmpty, clue(m))
      }
    }
  }

  test("TE1 unicode: full-width digits in a year or an ID are rejected with the documented code") {
    val rj = rejects(runA, "dblp-extract").map(x => str(x, "recordId").getOrElse("") -> x).toMap
    assertEquals(rj(key("FullWidthYear"))("reasonCode").str, "MALFORMED_YEAR")
    assertEquals(rj("journals/te1/Ｆull１")("reasonCode").str, "MALFORMED_KEY")
    // the OpenAlex record with a full-width year: exactly one reject line, with MALFORMED_YEAR
    val wide = rejects(runA, "source-normalize")
      .filter(x => str(x, "recordId").exists(_.endsWith("W77770000000023")))
    assertEquals(wide.map(_("reasonCode").str), Vector("MALFORMED_YEAR"), clue(wide))
    assert(!works(runA, "openalex").exists(byKey(_) == "W77770000000023"))
  }

  // ---------------------------------------------------------------------------------------------
  // 3. Missing fields
  // ---------------------------------------------------------------------------------------------

  test(
    "TE1 missing fields: each source JSON check rejects with its code and leaves no partial record"
  ) {
    val src = oaFile1 ++ oaFile2 ++ oaFile3 ++ crFile
    val expected = src
      .collect { case Rec(_, _, Reject(c), _) => c }
      .groupBy(identity)
      .view
      .mapValues(_.size.toLong)
      .toMap
    expected.foreach { (code, n) =>
      assertEquals(counter(runA, "source-normalize", Reasons, code), n, clue(code))
    }
    val gotCodes = rejects(runA, "source-normalize").map(_("reasonCode").str).sorted
    assertEquals(gotCodes, expected.toVector.flatMap((c, n) => Vector.fill(n.toInt)(c)).sorted)
    // no partial curated record of a rejected key, in any source
    val rejectedKeys = (src ++ allDblp).collect {
      case Rec(k, _, Reject(_), _) if k.nonEmpty => k
    }.toSet -- (src ++ allDblp).filter(_.outcome == Accept).map(_.key).toSet
    Vector("works/", "author-mentions/", "source-work-attributes/").foreach { rt =>
      linesWhere(runA.root, rt).map(json).foreach { v =>
        val ids = v("provenance")("sourceRecordIds").arr.map(_.str).toSet
        assert((ids & rejectedKeys).isEmpty, clue((rt, ids)))
      }
    }
    derived(runA, "mention-teams").foreach { t =>
      assert(!rejectedKeys.contains(t("sourceRecordId").str), clue(t))
    }
  }

  test("TE1 missing fields: DBLP works without authors or year are kept as documented") {
    val ws = dblpWorks(runA).map(w => byKey(w) -> w).toMap
    assert(ws(key("NoYear"))("year").isNull)
    assertEquals(ws(key("NoAuthors"))("authors").arr.size, 0)
    val teams = derived(runA, "mention-teams").map(t => t("sourceRecordId").str -> t).toMap
    assertEquals(teams(key("NoAuthors"))("authorCount").num.toInt, 0)
    assert(teams(key("NoYear"))("year").isNull)
  }

  // ---------------------------------------------------------------------------------------------
  // 4. Duplicate IDs
  // ---------------------------------------------------------------------------------------------

  test(
    "TE1 duplicates: equal copies merge, conflicting copies are all rejected, across files and snapshots"
  ) {
    def code(c: String) = counter(runA, "dblp-extract", Reasons, c)
    assertEquals(counter(runA, "dblp-extract", G, "DUPLICATE_RECORDS"), 1L)
    assertEquals(code("DUPLICATE_KEY_CONFLICT"), 2L)
    assertEquals(code("SNAPSHOT_CONFLICT"), 2L)
    assertEquals(
      counter(runA, "dblp-extract", G, "CONFLICT_RECORDS"),
      code("DUPLICATE_KEY_CONFLICT") + code("SNAPSHOT_CONFLICT") + code("RECORD_CONFLICT")
    )
    def scode(c: String) = counter(runA, "source-normalize", Reasons, c)
    assertEquals(counter(runA, "source-normalize", G, "DUPLICATE_RECORDS"), 1L)
    assertEquals(scode("DUPLICATE_KEY_CONFLICT"), 4L)
    assertEquals(scode("SNAPSHOT_CONFLICT"), 2L)
    assertEquals(
      counter(runA, "source-normalize", G, "CONFLICT_RECORDS"),
      scode("DUPLICATE_KEY_CONFLICT") + scode("SNAPSHOT_CONFLICT") + scode("RECORD_CONFLICT")
    )
    assertEquals(works(runA, "openalex").count(byKey(_) == OaW2), 1)
    assertEquals(dblpWorks(runA).count(byKey(_) == key("Dup1")), 1)
    // a key agreeing across snapshots: one work per snapshot, one team with both snapshots
    assertEquals(
      dblpWorks(runA).filter(byKey(_) == key("SnapSame")).map(snapshotOf).sorted,
      Vector(SnapA, SnapB)
    )
    val team = derived(runA, "mention-teams").filter(_("sourceRecordId").str == key("SnapSame"))
    assertEquals(team.size, 1)
    val ups = team.head("provenance")("upstreamSnapshots").arr.map(_("snapshot").str).toSet
    assertEquals(ups, Set(SnapA, SnapB))
  }

  test("TE1 duplicates: one ORCID iD across records, sources, and twice in one record") {
    val occ = linesWhere(runA.root, "exact-identifiers/source=")
      .map(json)
      .filter(o => o("namespace").str == "orcid" && o("value").str == SharedOrcid)
    val bySource = occ.groupBy(_("source").str).view.mapValues(_.size).toMap
    assertEquals(bySource.getOrElse("DBLP", 0), 4, clue(bySource))
    assertEquals(bySource.getOrElse("OPENALEX", 0), 1, clue(bySource))
    val x = "ScholarChain.ExactIdentifiers"
    assertEquals(counter(runA, "exact-identifiers", x, "AUTHOR_ID_CONFLICT_KEYS"), 1L)
    // the shared ORCID iD is the only key of the fixtures on more than one (source, record) and
    // the only key in more than one source: every other identifier belongs to one record (W2's
    // copies, SnapSame's snapshots and Orcid3's repeat are one (source, record) each)
    assertEquals(counter(runA, "exact-identifiers", x, "CROSS_SOURCE_KEYS"), 1L)
    assertEquals(counter(runA, "exact-identifiers", x, "DUPLICATE_KEYS"), 1L)
    val held = mentions(runA, "dblp").filter(m => str(m, "orcid").contains(SharedOrcid))
    assertEquals(held.size, 4)
  }

  // ---------------------------------------------------------------------------------------------
  // 5. Common name
  // ---------------------------------------------------------------------------------------------

  private val CommonKey = BlockingKeys.surnameInitial(CommonName).toOption.get

  /**
   * The oversize blocks (more than [[MaxBlock]] distinct members) the fixtures imply, as
   * (candidateKind, blockKey). Mentions: only [[CommonName]] is shared by more than 10 mentions
   * (every other surname-initial key is held by at most 2). Works (title prefix of 3 words, title
   * tokens of at least 4 letters): the [[CommonCount]] common-name titles share their prefix and
   * the tokens `common`, `placeholder`, `topic`; with `withFillers`, the 30 filler titles share
   * `record`. Every other shared token is held by at most 6 works (`title`, `paper`).
   */
  private def expectedOversize(withFillers: Boolean): Set[(String, String)] = {
    val w = "WORK_WORK"
    Set(
      "MENTION_MENTION" -> CommonKey,
      w -> "title-prefix3-v1:common placeholder topic",
      w -> "title-token-v1:common",
      w -> "title-token-v1:placeholder",
      w -> "title-token-v1:topic"
    ) ++ (if (withFillers) Set(w -> "title-token-v1:record") else Set.empty)
  }

  private def blockingIdentity(r: Run, oversize: Set[(String, String)]): Unit = {
    val b = "ScholarChain.Blocking"
    def c(n: String) = counter(r, "candidate-blocking", b, n)
    assertEquals(
      c("CANDIDATE_PAIRS_IMPLIED"),
      c("CANDIDATE_PAIRS_EMITTED") + c("CANDIDATE_PAIRS_NOT_EMITTED_BY_POLICY") +
        c("CANDIDATE_PAIRS_DEFERRED_TO_REFINEMENT")
    )
    assertEquals(counter(r, "candidate-blocking", G, "EMITTED_PAIRS"), c("CANDIDATE_PAIRS_EMITTED"))
    assertEquals(counter(r, "candidate-blocking", G, "OVERSIZE_BLOCK"), oversize.size.toLong)
    val listed = linesWhere(r.root, "reports/", "oversize-blocks/")
      .map(json)
      .map(l => l("candidateKind").str -> l("blockKey").str)
    assertEquals(listed.sorted, oversize.toVector.sorted)
  }

  private def boundedAndNoSelfPairs(r: Run): Unit = {
    val bs = blocks(r)
    assert(bs.nonEmpty)
    bs.foreach { b =>
      assert(b("memberCount").num.toInt <= MaxBlock, clue(b("blockKey").str))
      assertEquals(b("members").arr.size, b("memberCount").num.toInt)
      val ids = b("members").arr.map(_("id").str)
      assertEquals(ids.distinct.size, ids.size, clue(b("blockKey").str))
    }
    val mc = derived(r, "match-candidates")
    assert(mc.nonEmpty)
    mc.foreach(m => assert(m("leftId").str != m("rightId").str, clue(m)))
    val ids = mc.map(_("candidateId").str)
    assertEquals(ids.distinct.size, ids.size)
  }

  test(
    "TE1 common name (refine-then-chunk-v1): no block over max, loss identities, no self-pairs"
  ) {
    val r = runA
    blockingIdentity(r, expectedOversize(withFillers = true))
    boundedAndNoSelfPairs(r)
    val over = linesWhere(r.root, "reports/", "oversize-blocks/").map(json)
    val common = over.find(_("blockKey").str == CommonKey).get
    assertEquals(common("blockSize").num.toLong, CommonCount.toLong)
    assertEquals(common("policy").str, RefinePolicy)
    assertEquals(num(common, "pairsDeferred"), CommonCount.toLong * (CommonCount - 1) / 2)
    val rf = "ScholarChain.Refine"
    def c(n: String) = counter(r, "candidate-refine", rf, n)
    assertEquals(
      c("PAIRS_IMPLIED"),
      counter(
        r,
        "candidate-blocking",
        "ScholarChain.Blocking",
        "CANDIDATE_PAIRS_DEFERRED_TO_REFINEMENT"
      )
    )
    assertEquals(
      c("PAIRS_IMPLIED"),
      Vector(
        "EMITTED_LEVEL1",
        "EMITTED_LEVEL2",
        "EMITTED_CHUNK",
        "NOT_EMITTED_LEVEL1",
        "NOT_EMITTED_LEVEL2",
        "NOT_EMITTED_CHUNK"
      ).map(s => c(s"PAIRS_$s")).sum
    )
    val refined = linesWhere(r.root, "reports/", "refined-blocks/").map(json)
    assert(refined.nonEmpty)
    refined.foreach { l =>
      val parts = Vector(
        "pairsEmittedLevel1",
        "pairsEmittedLevel2",
        "pairsEmittedChunk",
        "pairsNotEmittedLevel1",
        "pairsNotEmittedLevel2",
        "pairsNotEmittedChunk"
      ).map(num(l, _))
      assertEquals(num(l, "pairsImplied"), parts.sum, clue(l))
      assertEquals(
        num(l, "pairsEmitted") + num(l, "pairsNotEmitted"),
        num(l, "pairsImplied"),
        clue(l)
      )
    }
  }

  test("TE1 common name (chunk-sorted-v1): no block over max, the documented chunks and loss") {
    val r = runC
    blockingIdentity(r, expectedOversize(withFillers = false))
    assertEquals(
      counter(
        r,
        "candidate-blocking",
        "ScholarChain.Blocking",
        "CANDIDATE_PAIRS_DEFERRED_TO_REFINEMENT"
      ),
      0L
    )
    assert(r.result.job("candidate-refine").skipped)
    boundedAndNoSelfPairs(r)
    val over = linesWhere(r.root, "reports/", "oversize-blocks/").map(json)
    val common = over.find(_("blockKey").str == CommonKey).get
    val n = CommonCount.toLong
    // 25 members, max 10: sub-blocks of 10, 10 and 5 members
    assertEquals(common("subBlocksWritten").num.toInt, 3)
    assertEquals(num(common, "pairsImplied"), n * (n - 1) / 2)
    assertEquals(num(common, "pairsEmitted"), 45L + 45L + 10L)
    assertEquals(num(common, "pairsNotEmitted"), n * (n - 1) / 2 - 100L)
    val subs = blocks(r).filter(_("blockKey").str == CommonKey)
    assertEquals(subs.map(_("memberCount").num.toInt).sorted, Vector(5, 10, 10))
    // every member of the common-name block is in exactly one sub-block
    val ids = subs.flatMap(_("members").arr.map(_("id").str))
    assertEquals(ids.distinct.size, CommonCount)
  }

  private def sameOutput(a: Run, b: Run): Unit = {
    val fa = partFilesUnder(a.root)
    val fb = partFilesUnder(b.root)
    assertEquals(fa.map(_._1), fb.map(_._1))
    fa.zip(fb).foreach { case ((rel, pa), (_, pb)) =>
      assertEquals(readGzLines(pa), readGzLines(pb), clue(rel))
    }
  }

  test("TE1 determinism: a rerun of the same input gives the same logical output (both policies)") {
    assertEquals(runA.runId, runA2.runId)
    sameOutput(runA, runA2)
    sameOutput(runC, runC2)
  }

  // ---------------------------------------------------------------------------------------------
  // 6. Giant team
  // ---------------------------------------------------------------------------------------------

  test(
    "TE1 giant team: flagged, counted and reported, never dropped; n(n-1)/2 pairs with provenance"
  ) {
    val r = runA
    assertEquals(counter(r, "mention-teams", G, "OVERSIZE_AUTHOR_TEAM"), 1L)
    assertEquals(r.result.oversizeTeamCount, 1L)
    val rep = r.result.oversizeTeams.find(_.sourceRecordId == key("Giant")).get
    assertEquals(rep.teamSize, GiantSize)
    assertEquals(rep.pairCount, GiantSize.toLong * (GiantSize - 1) / 2)
    assertEquals(rep.threshold, TeamThreshold)
    val team = derived(r, "mention-teams").find(_("sourceRecordId").str == key("Giant")).get
    assertEquals(team("authorCount").num.toInt, GiantSize)
    val workId = dblpWorks(r).find(byKey(_) == key("Giant")).get("workId").str
    val pairs =
      derived(r, "mention-pair-candidates").filter(_("sourceRecordId").str == key("Giant"))
    assertEquals(pairs.size, GiantSize * (GiantSize - 1) / 2)
    pairs.foreach { p =>
      assertEquals(p("workId").str, workId)
      assertEquals(p("year").num.toInt, 2023)
      assertEquals(p("teamSize").num.toInt, GiantSize)
      val (pa, pb) = (p("positionA").num.toInt, p("positionB").num.toInt)
      assert(pa != pb && pa >= 1 && pb >= 1 && pa <= GiantSize && pb <= GiantSize, clue(p))
      assertEquals(p("provenance")("runId").str, r.runId)
      assert(p("provenance")("upstreamSnapshots").arr.exists(_("snapshot").str == SnapA), clue(p))
    }
    val positions = pairs.map(p => Set(p("positionA").num.toInt, p("positionB").num.toInt)).toSet
    assertEquals(positions.size, pairs.size, "every unordered position pair once")
  }

  test("TE1 giant team: hand-checkable pair counts for teams of 0, 1, 2, 3 and 40") {
    val pairs = derived(runA, "mention-pair-candidates").groupBy(_("sourceRecordId").str)
    def n(k: String) = pairs.get(key(k)).map(_.size).getOrElse(0)
    assertEquals(n("NoAuthors"), 0)
    assertEquals(n("Team1"), 0)
    assertEquals(n("Team2"), 1)
    assertEquals(n("Team3"), 3)
    assertEquals(n("Giant"), 780)
  }

  // ---------------------------------------------------------------------------------------------
  // Provenance on sample records
  // ---------------------------------------------------------------------------------------------

  test("TE1 provenance: curated records carry run ID, snapshot and source record IDs") {
    val r = runA
    (dblpWorks(r) ++ mentions(r, "dblp") ++ works(r, "openalex") ++ works(r, "crossref")).foreach {
      v =>
        val p = v("provenance")
        assertEquals(p("runId").str, r.runId)
        assert(Set(SnapA, SnapB).contains(p("snapshot").str), clue(p))
        assert(p("sourceRecordIds").arr.nonEmpty, clue(p))
    }
    (derived(r, "mention-teams") ++ derived(r, "mention-pair-candidates")).foreach { v =>
      val p = v("provenance")
      assertEquals(p("runId").str, r.runId)
      assert(p("upstreamSnapshots").arr.nonEmpty, clue(p))
      assert(p("sourceRecordIds").arr.nonEmpty, clue(p))
    }
  }
}
