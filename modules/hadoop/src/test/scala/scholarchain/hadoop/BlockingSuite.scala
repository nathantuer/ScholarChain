package scholarchain.hadoop

import java.nio.file.{Files, Path}
import java.time.Instant

import scala.concurrent.duration.Duration

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.normalize.BlockingKeys
import scholarchain.hadoop.common.Counters
import scholarchain.hadoop.jobs.{
  BlockMember,
  BlockPolicy,
  BlockSplitter,
  BlockingJob,
  CandidateBlock,
  CandidateJobs,
  GroupPrefix,
  JobSupport,
  OversizeBlockReport
}
import scholarchain.hadoop.pipeline.{HadoopPipeline, PipelineInput, PipelineResult}

/**
 * Work order PD1, README Phase 4 job 4 (`candidate-blocking`): unit tests of the key functions
 * used, the oversize-block policies (exactly at `max-block-size`, one over, very large) and the
 * group prefix; a local-runner pipeline test on the Phase 4 fixtures (common-name cluster, giant
 * team, OpenAlex and Crossref) checking block membership against an independent recomputation, the
 * counters, the reported loss and determinism (a second run of the job); an unknown policy name
 * fails at setup.
 */
class BlockingSuite extends munit.FunSuite {

  override val munitTimeout: Duration = Duration(15, "min")

  private val startedAt = Instant.parse("2026-11-07T00:00:00Z")
  private var dirs = Vector.empty[Path]
  override def afterAll(): Unit = dirs.foreach(TestSupport.deleteTree)

  private def member(i: Int): BlockMember =
    BlockMember(f"am1:x$i%06d", "DBLP", Vector(s"k/$i"), Vector("s1"))

  private def run(n: Int, max: Int, policy: BlockPolicy) = {
    val written = Vector.newBuilder[(Int, Boolean, Vector[BlockMember])]
    val s = BlockSplitter.split(Iterator.range(0, n).map(member), max, policy)((i, o, v) =>
      written += ((i, o, v))
    )
    (s, written.result())
  }

  // ---------------------------------------------------------------------- key functions (unit)

  test("job 4 keys: name-surname-initial-v1 groups the common-name variants; no key without one") {
    def mention(raw: String) = AuthorMention(
      "am1:x",
      1,
      "w1:dblp:x",
      1,
      raw,
      raw.toLowerCase,
      None,
      Vector.empty,
      Vector.empty,
      Provenance(SourceType.Dblp, "s", Vector("k"), "run-x", 1, Vector.empty, None)
    )
    Vector("Alex Placeholder", "Alex Placeholder 0001", "A. Placeholder", "Alexandra Placeholder")
      .foreach(n =>
        assertEquals(
          BlockingJob.mentionKeys(mention(n)),
          Vector("name-surname-initial-v1:placeholder a"),
          n
        )
      )
    assertEquals(
      BlockingJob.mentionKeys(mention("Giant Synthetic-Member0001")),
      Vector("name-surname-initial-v1:syntheticmember0001 g")
    )
    assertEquals(BlockingJob.mentionKeys(mention("...")), Vector.empty)
  }

  test("job 4 keys: title-prefix<n>-v1 and title-token-v1 of a work title; none for no word") {
    def work(t: String) = WorkRecord(
      "w1:dblp:x",
      1,
      SourceType.Dblp,
      "x",
      t,
      t,
      None,
      None,
      None,
      None,
      Vector.empty,
      None,
      Provenance(SourceType.Dblp, "s", Vector("x"), "run-x", 1, Vector.empty, None)
    )
    assertEquals(
      BlockingJob.workKeys(work("Synthetic Common Name Study, Part 1."), 3, 4),
      (
        Some("title-prefix3-v1:synthetic common name"),
        Vector(
          "title-token-v1:common",
          "title-token-v1:name",
          "title-token-v1:part",
          "title-token-v1:study",
          "title-token-v1:synthetic"
        )
      )
    )
    assertEquals(
      BlockingJob.workKeys(work("A b c"), 3, 4),
      (Some("title-prefix3-v1:a b c"), Vector())
    )
    assertEquals(BlockingJob.workKeys(work("́́"), 3, 4), (None, Vector()))
    assertEquals(BlockingJob.keyFunction("title-token-v1:a:b"), "title-token-v1")
  }

  test("job 4: the group prefix is the key without its last tab field") {
    def g(s: String) = {
      val b = s.getBytes("UTF-8")
      new String(b, 0, GroupPrefix.length(b, 0, b.length), "UTF-8")
    }
    assertEquals(
      g("B\tMENTION_MENTION\tname-surname-initial-v1:berg j\tam1:abc"),
      "B\tMENTION_MENTION\tname-surname-initial-v1:berg j"
    )
    assertEquals(g("R\tfile:/x\t00000000000000000001"), "R\tfile:/x")
    assertEquals(g("nofield"), "nofield")
  }

  // ---------------------------------------------------------------------- policies (unit)

  test("job 4 policy: names; an unknown name is rejected") {
    assertEquals(
      BlockPolicy.Names,
      Vector("chunk-sorted-v1", "skip-oversize-v1", "refine-then-chunk-v1")
    )
    assert(BlockPolicy.parse("example-oversize-block-policy").isLeft)
    assert(BlockPolicy.parse("").isLeft)
    assertEquals(BlockPolicy.parse("skip-oversize-v1"), Right(BlockPolicy.SkipOversize))
    assertEquals(BlockPolicy.pairs(0), 0L)
    assertEquals(BlockPolicy.pairs(1), 0L)
    assertEquals(BlockPolicy.pairs(1000), 499500L)
  }

  test("job 4 policy: exactly at max-block-size the block is written whole, not oversize") {
    BlockPolicy.values.foreach { p =>
      val (s, w) = run(5, 5, p)
      assertEquals(w.map(x => (x._1, x._2, x._3.size)), Vector((1, false, 5)), p.name)
      assertEquals((s.size, s.oversize, s.pairsEmitted, s.pairsNotEmitted), (5L, false, 10L, 0L))
    }
    // a singleton is never written
    assertEquals(run(1, 5, BlockPolicy.ChunkSorted)._2, Vector.empty)
  }

  test("job 4 policy: one over max-block-size (chunk-sorted-v1 and skip-oversize-v1)") {
    val (c, cw) = run(6, 5, BlockPolicy.ChunkSorted)
    // sub-blocks of 5 and 1; the singleton is not written; 15 implied, 10 emitted, 5 lost
    assertEquals(
      cw.map(x => (x._1, x._2, x._3.map(_.id))),
      Vector((1, true, (0 until 5).map(member(_).id).toVector))
    )
    assertEquals((c.size, c.oversize, c.subBlocks), (6L, true, 1))
    assertEquals((c.pairsImplied, c.pairsEmitted, c.pairsNotEmitted), (15L, 10L, 5L))
    val (k, kw) = run(6, 5, BlockPolicy.SkipOversize)
    assertEquals(kw, Vector.empty)
    assertEquals((k.size, k.oversize, k.pairsEmitted, k.pairsNotEmitted), (6L, true, 0L, 15L))
  }

  test("job 4 policy: a very large block is cut in sorted chunks with bounded memory") {
    val n = 200003
    val (c, cw) = run(n, 1000, BlockPolicy.ChunkSorted)
    assertEquals(cw.size, 201) // 200 full chunks, one of 3
    assert(cw.init.forall(_._3.size == 1000))
    assertEquals(cw.last._3.size, 3)
    assertEquals(cw.map(_._1), (1 to 201).toVector)
    assert(cw.forall(_._2))
    // chunks are consecutive in entity-ID order
    assertEquals(cw.flatMap(_._3.map(_.id)), (0 until n).map(member(_).id).toVector)
    assertEquals(c.pairsEmitted, 200L * 499500L + 3L)
    assertEquals(c.pairsImplied, n.toLong * (n - 1) / 2)
    assertEquals(c.pairsNotEmitted, c.pairsImplied - c.pairsEmitted)
    assert(c.maxHeld <= 1001, c.maxHeld.toString)
    val (k, kw) = run(n, 1000, BlockPolicy.SkipOversize)
    assertEquals(kw, Vector.empty)
    assertEquals(k.pairsNotEmitted, k.pairsImplied)
    assert(k.maxHeld <= 1001)
  }

  test("job 4 policy: adjacent copies of one entity are one member, provenance unioned") {
    val a = BlockMember("am1:a", "DBLP", Vector("k1"), Vector("s2"))
    val a2 = BlockMember("am1:a", "DBLP", Vector("k1"), Vector("s1"))
    val b = member(1)
    val w = Vector.newBuilder[Vector[BlockMember]]
    val s = BlockSplitter.split(Iterator(a, a2, b), 5, BlockPolicy.ChunkSorted)((_, _, v) => w += v)
    assertEquals((s.size, s.duplicates), (2L, 1L))
    assertEquals(
      w.result(),
      Vector(Vector(BlockMember("am1:a", "DBLP", Vector("k1"), Vector("s1", "s2")), b))
    )
  }

  // ---------------------------------------------------------------------- pipeline (local runner)

  private def inputs: Vector[PipelineInput] = SharedRuns.phase4Inputs

  private val MaxBlock = SharedRuns.MaxBlock
  private val CommonKey = "name-surname-initial-v1:placeholder a"

  /**
   * The shared Phase 4 run (R9-MINOR-4: run once for this suite and `MatchCandidateSuite`), its
   * output root, and this suite's own scratch directory for reruns.
   */
  private lazy val first: (PipelineResult, Path, Path) = {
    val (r, out, _) = SharedRuns.phase4
    val dir = TestSupport.tempDir("scholarchain-blocking-it")
    dirs :+= dir
    (r, out, dir)
  }

  private def blocksOf(dirUri: String): Vector[CandidateBlock] =
    TestSupport.linesOf(dirUri).map(l => Json.parse[CandidateBlock](l).fold(m => fail(m), identity))

  /**
   * Independent recomputation: every block key of the run's curated mentions and works, selected
   * here directly from core `BlockingKeys` (the raw name; the title with 3 prefix words and minimum
   * word length 4), not through `BlockingJob.mentionKeys`/`workKeys` (review R8-NIT-4).
   */
  private def expected(r: PipelineResult): Map[(String, String), Vector[String]] = {
    import scholarchain.core.normalize.BlockingKeys
    val b = Vector.newBuilder[((String, String), String)]
    r.outputs.toVector.sortBy(_._1).foreach { (k, d) =>
      if (k.startsWith("author-mentions/"))
        TestSupport.linesOf(d).foreach { l =>
          val m = Json.parse[AuthorMention](l).toOption.get
          BlockingKeys
            .surnameInitial(m.rawName)
            .foreach(x => b += ((MatchCandidateKind.MentionMention.wire, x) -> m.mentionId))
        }
      else if (k.startsWith("works/"))
        TestSupport.linesOf(d).foreach { l =>
          val w = Json.parse[WorkRecord](l).toOption.get
          val id = StableIds.sourceWork(w.source, w.sourceRecordId).toOption.get
          val keys = BlockingKeys.titlePrefix(w.title, 3).toOption.toVector ++
            BlockingKeys.titleTokens(w.title, 4).getOrElse(Vector.empty)
          keys.foreach(x => b += ((MatchCandidateKind.WorkWork.wire, x) -> id))
        }
    }
    b.result().groupMap(_._1)(_._2).view.mapValues(IdEncoding.sortedDistinct).toMap
  }

  test("job 4 pipeline: blocks equal an independent recomputation; counters and loss balance") {
    val (r, out, _) = first
    val j = r.job(BlockingJob.Name)
    assert(!j.skipped)
    val exp = expected(r)
    val blocks = blocksOf(r.outputs("work/candidate-blocks"))
    assert(blocks.forall(b => b.format == BlockingJob.BlockFormat && b.runId == r.runId))
    assert(blocks.forall(b => b.memberCount == b.members.size && b.members.size >= 2))
    assert(blocks.forall(_.members.forall(m => m.sourceRecordIds.nonEmpty && m.snapshots.nonEmpty)))
    // per block: written members (sub-blocks concatenated in order) = expected chunks of >= 2
    val written = blocks.groupBy(b => (b.candidateKind, b.blockKey))
    exp.foreach { case (k, ids) =>
      val want =
        if (ids.size <= MaxBlock) Vector(ids).filter(_.size >= 2)
        else ids.grouped(MaxBlock).toVector.filter(_.size >= 2)
      val got = written.getOrElse(k, Vector.empty).sortBy(_.subBlock)
      assertEquals(got.map(_.members.map(_.id)), want, k.toString)
      assertEquals(got.map(_.subBlock), want.indices.map(_ + 1).toVector, k.toString)
      assert(got.forall(_.oversize == (ids.size > MaxBlock)), k.toString)
    }
    assertEquals(written.keySet -- exp.keySet, Set.empty[(String, String)])
    // the common-name block is oversize; the giant team's mentions are singletons
    val common = exp((MatchCandidateKind.MentionMention.wire, CommonKey))
    assert(common.size > MaxBlock && common.size >= 60, common.size.toString)
    val giant = exp.collect {
      case ((_, k), ids) if k.startsWith("name-surname-initial-v1:syntheticmember") => ids.size
    }
    assertEquals(giant.size, 1000)
    assert(giant.forall(_ == 1))
    // counters
    def c(n: String) = j.counter(BlockingJob.Group, n)
    val sizes = exp.values.map(_.size.toLong).toVector
    val implied = sizes.map(BlockPolicy.pairs).sum
    val emitted = exp.values.toVector.map { ids =>
      if (ids.size <= MaxBlock) BlockPolicy.pairs(ids.size.toLong)
      else ids.grouped(MaxBlock).map(g => BlockPolicy.pairs(g.size.toLong)).sum
    }.sum
    assertEquals(c(BlockingJob.Blocks), exp.size.toLong)
    assertEquals(c(BlockingJob.SingletonBlocks), sizes.count(_ == 1).toLong)
    assertEquals(c(BlockingJob.OversizeBlocks), sizes.count(_ > MaxBlock).toLong)
    assertEquals(j.counter(Counters.OversizeBlock), sizes.count(_ > MaxBlock).toLong)
    assertEquals(c(BlockingJob.BlocksWritten), blocks.size.toLong)
    assertEquals(c(BlockingJob.PairsImplied), implied)
    assertEquals(c(BlockingJob.PairsEmitted), emitted)
    assertEquals(c(BlockingJob.PairsNotEmitted), implied - emitted)
    assert(implied - emitted > 0)
    assertEquals(c(BlockingJob.BlockKeys), sizes.sum)
    assertEquals(c(BlockingJob.LargestBlockSize), sizes.max)
    assertEquals(
      j.counter(Counters.Input),
      j.counter(Counters.Accepted) + j.counter(Counters.Rejected)
    )
    assertEquals(j.counter(Counters.Rejected), 0L)
    assertEquals(
      c(BlockingJob.MentionRecords) + c(BlockingJob.WorkRecords),
      j.counter(Counters.Accepted)
    )
    // reports: every oversize block with its loss (the full report directory); the largest blocks
    val over = TestSupport
      .linesOf(r.outputs("reports/oversize-blocks"))
      .map(l => Json.parse[OversizeBlockReport](l).fold(m => fail(m), identity))
    // the driver lists only the largest few (R8-MINOR-3) and counts them all
    assertEquals(r.oversizeBlockCount, over.size.toLong)
    assertEquals(
      r.oversizeBlocks,
      over.sorted(using OversizeBlockReport.ordering).take(BlockingJob.ListedOversizeBlocks)
    )
    assertEquals(
      over.map(o => (o.candidateKind, o.blockKey, o.blockSize)).toSet,
      exp.collect { case (k, ids) if ids.size > MaxBlock => (k._1, k._2, ids.size.toLong) }.toSet
    )
    over.foreach { o =>
      assertEquals(o.pairsImplied, BlockPolicy.pairs(o.blockSize))
      assertEquals(o.pairsNotEmitted, o.pairsImplied - o.pairsEmitted)
      assertEquals((o.maxBlockSize, o.policy), (MaxBlock, "chunk-sorted-v1"))
    }
    val commonReport = over.find(_.blockKey == CommonKey).get
    val n = common.size.toLong
    val emittedCommon = common.grouped(MaxBlock).map(g => BlockPolicy.pairs(g.size.toLong)).sum
    assertEquals(
      (commonReport.blockSize, commonReport.pairsEmitted, commonReport.pairsNotEmitted),
      (n, emittedCommon, BlockPolicy.pairs(n) - emittedCommon)
    )
    val top = exp.toVector
      .map((k, ids) => (k._1, k._2, ids.size.toLong))
      .sortWith((a, b) =>
        a._3 > b._3 || (a._3 == b._3 && (IdEncoding
          .compareUtf8(a._1, b._1) < 0 || (a._1 == b._1 && IdEncoding.compareUtf8(a._2, b._2) < 0)))
      )
      .take(BlockingJob.TopBlocks)
    assertEquals(r.largestBlocks.map(b => (b.candidateKind, b.blockKey, b.blockSize)), top)
    // counters.json carries the largest and oversize blocks
    val countersFile =
      TestSupport.localPath(r.outputs("reports/largest-blocks")).getParent.resolve("counters.json")
    assert(countersFile.startsWith(out))
    val reportJson = ujson.read(Files.readString(countersFile)) match {
      case o: ujson.Obj => o
      case _ => fail("counters.json is not an object")
    }
    assertEquals(reportJson("largestBlocks").arr.size, r.largestBlocks.size)
    assertEquals(reportJson("oversizeBlocks").arr.size, r.oversizeBlocks.size)
    assertEquals(reportJson("oversizeBlockCount").num.toLong, over.size.toLong)
    assertEquals(reportJson("oversizeBlocksReport").str, r.outputs("reports/oversize-blocks"))
  }

  test(
    "R8-MINOR-3: the driver's oversize-block list is bounded, largest first; the count is total"
  ) {
    def rep(kind: String, key: String, n: Long) =
      OversizeBlockReport("oversize-block-v1", "r", kind, key, n, 2, "chunk-sorted-v1", 1, 0, 0, 0)
    val xs = (1 to 1000).map(i => rep("WORK_WORK", f"title-token-v1:k$i%04d", (i % 37).toLong))
    val (n, top) = OversizeBlockReport.countAndTop(xs.iterator, 5)
    assertEquals(n, 1000L)
    assertEquals(top, xs.sorted(using OversizeBlockReport.ordering).take(5).toVector)
    assert(top.forall(_.blockSize == 36L))
    // ties are broken by kind, then key byte order
    assertEquals(top.map(_.blockKey), top.map(_.blockKey).sorted)
    assertEquals(OversizeBlockReport.countAndTop(Iterator.empty, 5), (0L, Vector.empty))
    // the pipeline holds at most ListedOversizeBlocks
    val (r, _, _) = first
    assert(r.oversizeBlocks.size <= BlockingJob.ListedOversizeBlocks)
    assert(r.oversizeBlockCount >= r.oversizeBlocks.size.toLong)
    assert(
      scholarchain.hadoop.pipeline.PipelineSummary
        .render(r)
        .contains(s"oversize blocks ${r.oversizeBlockCount} (the ${r.oversizeBlocks.size} largest")
    )
  }

  test("R8-MINOR-2: job 4 rejects an invalid line and a work without a source work ID") {
    import scholarchain.core.validation.{Validation, Validators}
    import Validators.given
    val dir = TestSupport.tempDir("scholarchain-blocking-reject")
    dirs :+= dir
    val runId = TestSupport.runId(4403L)
    val label = scholarchain.core.ids.RunIds.snapshotLabel(runId).toOption.get
    // a valid WorkRecord whose source is SCHOLARCHAIN: core validates it, but no sw1: ID exists
    val derived = WorkRecord(
      "w1:dblp:journals/x/y",
      1,
      SourceType.ScholarChain,
      "w1:dblp:journals/x/y",
      "Synthetic Derived Work",
      "synthetic derived work",
      None,
      None,
      None,
      None,
      Vector.empty,
      None,
      Provenance(
        SourceType.ScholarChain,
        label,
        Vector("w1:dblp:journals/x/y"),
        runId,
        1,
        Vector(SnapshotRef(SourceType.Dblp, "s1")),
        None
      )
    )
    assert(Validation.validate(derived).isRight, Validation.validate(derived).toString)
    assert(StableIds.sourceWork(derived.source, derived.sourceRecordId).isLeft)
    def gz(name: String, lines: Vector[String]): String = {
      val p = dir.resolve(name)
      val out = new java.util.zip.GZIPOutputStream(Files.newOutputStream(p))
      try lines.foreach(l => out.write((l + "\n").getBytes("UTF-8")))
      finally out.close()
      p.toUri.toString
    }
    val conf = TestSupport.localConf(dir)
    def q(u: String) = JobSupport.qualified(JobSupport.path(u), conf)
    val mentions = q(gz("mentions.jsonl.gz", Vector("""{"not":"a mention"}""")))
    // work order HX5 (R21 M2-NIT-2): one valid curated work of the shared run, in two input
    // files, so every block key of it reaches the reducer twice: job 4's merge guard and its
    // Counters.Duplicate wiring are exercised (the rejects below are unchanged)
    val (shared, _, _) = first
    val validWork = shared.outputs.toVector
      .sortBy(_._1)
      .filter(_._1.startsWith("works/"))
      .flatMap((_, d) => TestSupport.linesOf(d))
      .head
    val works = q(gz("works.jsonl.gz", Vector(Json.canonicalLine(derived), validWork)))
    val works2 = q(gz("works2.jsonl.gz", Vector(validWork)))
    val st = dir.resolve("st")
    val j = HadoopPipeline.blocking(
      conf,
      TestSupport.hadoopConfig(TestSupport.rootUri(dir.resolve("out"))),
      runId,
      Vector(
        mentions -> BlockingJob.MentionsRole,
        works -> BlockingJob.WorksRole,
        works2 -> BlockingJob.WorksRole
      ),
      JobSupport.path(st.toUri.toString)
    )
    val rejects = TestSupport
      .partFiles(st.resolve("rejects"))
      .flatMap(TestSupport.readGzLines)
      .map(l => Json.parse[scholarchain.hadoop.common.RejectRecord](l).fold(m => fail(m), identity))
      .sortBy(_.inputUri)
    assertEquals(
      rejects.map(x => (x.job, x.inputUri, x.locator, x.reasonCode)),
      Vector(
        (BlockingJob.Name, mentions, "line-offset=0", "SCHEMA_FAILURE"),
        (BlockingJob.Name, works, "line-offset=0", "SCHEMA_FAILURE")
      )
    )
    assert(rejects(1).reason.contains("SCHOLARCHAIN"), rejects(1).reason)
    assertEquals(j.counter(Counters.Input), 4L)
    assertEquals(j.counter(Counters.Rejected), 2L)
    assertEquals(j.counter(Counters.SchemaFailure), 2L)
    assertEquals(j.counter(Counters.Accepted), 2L)
    // each block key of the valid work is one singleton block after the merge, with one
    // duplicate each; no block holds the work twice
    val blocks = j.counter(BlockingJob.Group, BlockingJob.Blocks)
    assert(blocks > 0)
    assertEquals(j.counter(Counters.Duplicate), blocks)
    assertEquals(j.counter(BlockingJob.Group, BlockingJob.BlocksWritten), 0L)
  }

  test("R9-NIT-2: job 4 rejects of one input file are written in line-offset order") {
    val dir = TestSupport.tempDir("scholarchain-blocking-order")
    dirs :+= dir
    val runId = TestSupport.runId(4404L)
    // plain text, so the line offsets are byte offsets of the file; lines of different lengths,
    // and contents, so an order by line content or length would differ from offset order
    def file(name: String, lines: Vector[String]): (String, Vector[Long]) = {
      val p = dir.resolve(name)
      Files.write(p, lines.map(_ + "\n").mkString.getBytes(java.nio.charset.StandardCharsets.UTF_8))
      val offsets = lines.scanLeft(0L)((o, l) => o + l.getBytes("UTF-8").length + 1L).init
      (p.toUri.toString, offsets)
    }
    val conf = TestSupport.localConf(dir)
    def q(u: String) = JobSupport.qualified(JobSupport.path(u), conf)
    val (mu, mo) = file(
      "mentions.jsonl",
      Vector(
        """{"not":"a mention, first and long enough to sort last by length"}""",
        "x",
        """{"z":1}""",
        """{"a":"the last line"}""",
        "[]"
      )
    )
    val (wu, wo) = file("works.jsonl", Vector("""{"work":0}""", "w", """{"work":"two"}"""))
    val st = dir.resolve("st")
    val j = HadoopPipeline.blocking(
      conf,
      TestSupport.hadoopConfig(TestSupport.rootUri(dir.resolve("out"))),
      runId,
      Vector(q(mu) -> BlockingJob.MentionsRole, q(wu) -> BlockingJob.WorksRole),
      JobSupport.path(st.toUri.toString)
    )
    // read in part-file order, never re-sorted here
    val rejects = TestSupport
      .partFiles(st.resolve("rejects"))
      .flatMap(TestSupport.readGzLines)
      .map(l => Json.parse[scholarchain.hadoop.common.RejectRecord](l).fold(m => fail(m), identity))
    assertEquals(rejects.size, 8)
    Vector(q(mu) -> mo, q(wu) -> wo).foreach { (u, offsets) =>
      assertEquals(
        rejects.filter(_.inputUri == u).map(_.locator),
        offsets.map(o => s"line-offset=$o"),
        u
      )
    }
    assertEquals(j.counter(Counters.Rejected), 8L)
    assertEquals(j.counter(Counters.SchemaFailure), 8L)
  }

  test("R9-MINOR-2: job 4 EMITTED_PAIRS = CANDIDATE_PAIRS_EMITTED; CONFLICT_RECORDS is 0") {
    val (r, _, _) = first
    val j = r.job(BlockingJob.Name)
    val emitted = j.counter(BlockingJob.Group, BlockingJob.PairsEmitted)
    assert(emitted > 0)
    assertEquals(j.counter(Counters.EmittedPairs), emitted)
    assertEquals(j.counter(Counters.Conflict), 0L)
  }

  /** The curated inputs of the first run, as the driver lists them (qualified URI, role). */
  private def blockingInputs(r: PipelineResult, dir: Path): Vector[(String, String)] = {
    val conf = TestSupport.localConf(dir)
    r.outputs.toVector.sortBy(_._1).flatMap { (k, d) =>
      val role =
        if (k.startsWith("author-mentions/")) Some(BlockingJob.MentionsRole)
        else if (k.startsWith("works/")) Some(BlockingJob.WorksRole)
        else None
      role.toVector.flatMap(rl =>
        TestSupport
          .partFiles(TestSupport.localPath(d))
          .map(p => JobSupport.qualified(JobSupport.path(p.toUri.toString), conf) -> rl)
      )
    }
  }

  test("job 4 pipeline: determinism: a second run of the job gives byte-identical files") {
    val (r, _, dir) = first
    val again = dir.resolve("again")
    val hc =
      TestSupport.hadoopConfig(TestSupport.rootUri(dir.resolve("out2")), maxBlockSize = MaxBlock)
    val j2 = HadoopPipeline.blocking(
      TestSupport.localConf(dir.resolve("t2")),
      hc,
      r.runId,
      blockingInputs(r, dir),
      JobSupport.path(again.toUri.toString)
    )
    val j1 = r.job(BlockingJob.Name)
    assertEquals(
      j2.counters(BlockingJob.Group),
      j1.counters(BlockingJob.Group) - BlockingJob.LargestBlockSize
    )
    def bytes(p: Path) =
      TestSupport.partFiles(p).map(f => (f.getFileName.toString, Files.readAllBytes(f).toVector))
    val firstWork = TestSupport.localPath(r.outputs("work/candidate-blocks"))
    assertEquals(bytes(again.resolve("blocks")), bytes(firstWork))
    assert(bytes(firstWork).nonEmpty)
    assertEquals(
      bytes(again.resolve("oversize-blocks")),
      bytes(TestSupport.localPath(r.outputs("reports/oversize-blocks")))
    )
    assertEquals(
      bytes(again.resolve("largest-blocks")),
      bytes(TestSupport.localPath(r.outputs("reports/largest-blocks")))
    )
  }

  /**
   * Work order HX4 item 2: output pins of the two old policies. The digests were taken from the HX4
   * code. That HP3 and HX3 left these policies' outputs unchanged rests on indirect evidence (the
   * HP2 counts match, and the HX3 policy comparison found no other difference; HADOOP.md,
   * "Old-policy output pins"). A changed value means a changed output of these runs, which can come
   * from `chunk-sorted-v1` or `skip-oversize-v1` themselves or from anything upstream of them: the
   * fixtures, jobs 1 to 3 and 5, the reduce count, the partitioner or the output encoding (work
   * order HX5, R21 M2-NIT-1).
   */
  private val ChunkSortedPins = Map(
    "blocks" -> (56, "8aeb202c128fbb5c068865464f1d888a83b701fa423d452012ab4aa68679ee26"),
    "members" -> (570, "176d7bf845e61f5a5ef8af2d4a008da3e08ac7355cd26ece26f34fa3d8f31b6a"),
    "pairs" -> (7584, "69ebef8ab7c1a22647bd81da11ef5612f67634bbfb071461e9d3827335456574"),
    "match-candidates" ->
      (3151, "266b4d8df5ee55aa437e0ea8e8804afb2d3a96fc3fcd7a4dbb6d5d2e58f2a93d")
  )
  private val SkipOversizePins = Map(
    "blocks" -> (41, "936952eada676b37dabd588148096bd361e1ed396cb5509730e0412a8d9e9ac6"),
    "members" -> (117, "30764984591fcc62f0ac7c199bf054fa03b121b150ede418f6dbb18ad9f0e527"),
    "pairs" -> (126, "052f38153b8f37b51b1f720bc683973d736d6b63c45e40e8215b17b1173d667c"),
    "match-candidates" ->
      (91, "5219d15c356427bae5733c910f004031f5aea195d92aaa26bde7ceb9d0aa4098")
  )

  test("HX4 item 2: chunk-sorted-v1 block, member, pair and candidate outputs are pinned") {
    val (r, _, _) = first
    def d(k: String) = TestSupport.linesDigest(TestSupport.localPath(r.outputs(k)))
    assertEquals(
      Map(
        "blocks" -> d("work/candidate-blocks"),
        "members" -> d("work/candidate-members"),
        "pairs" -> d("work/candidate-pairs"),
        "match-candidates" -> d("match-candidates")
      ),
      ChunkSortedPins
    )
  }

  test(
    "job 4 pipeline: skip-oversize-v1 writes no oversize block and reports all its pairs as lost"
  ) {
    val (r, _, dir) = first
    val st = dir.resolve("skip")
    val hc = TestSupport.hadoopConfig(
      TestSupport.rootUri(dir.resolve("out3")),
      maxBlockSize = MaxBlock,
      policy = "skip-oversize-v1"
    )
    val j = HadoopPipeline.blocking(
      TestSupport.localConf(dir.resolve("t3")),
      hc,
      r.runId,
      blockingInputs(r, dir),
      JobSupport.path(st.toUri.toString)
    )
    val blocks = TestSupport
      .partFiles(st.resolve("blocks"))
      .flatMap(TestSupport.readGzLines)
      .map(l => Json.parse[CandidateBlock](l).toOption.get)
    assert(blocks.nonEmpty)
    assert(blocks.forall(b => !b.oversize && b.memberCount <= MaxBlock))
    assert(!blocks.exists(_.blockKey == CommonKey))
    val over = TestSupport
      .partFiles(st.resolve("oversize-blocks"))
      .flatMap(TestSupport.readGzLines)
      .map(l => Json.parse[OversizeBlockReport](l).toOption.get)
    assert(over.exists(_.blockKey == CommonKey))
    assert(
      over.forall(o =>
        o.pairsEmitted == 0L && o.subBlocksWritten == 0 && o.pairsNotEmitted == o.pairsImplied
      )
    )
    def c(n: String) = j.counter(BlockingJob.Group, n)
    assertEquals(c(BlockingJob.PairsNotEmitted), over.map(_.pairsImplied).sum)
    assertEquals(
      c(BlockingJob.PairsImplied),
      c(BlockingJob.PairsEmitted) + c(BlockingJob.PairsNotEmitted)
    )
    // HX4 item 2: the written blocks are exactly chunk-sorted-v1's blocks that are not oversize,
    // with the policy name changed; then job 5 on them, and every output pinned
    def order(bs: Vector[CandidateBlock]) =
      bs.sortBy(b => (b.candidateKind, b.blockKey, b.subBlock))
    assertEquals(
      order(blocks),
      order(
        blocksOf(r.outputs("work/candidate-blocks"))
          .filterNot(_.oversize)
          .map(_.copy(policy = "skip-oversize-v1"))
      )
    )
    val conf = TestSupport.localConf(dir.resolve("t3"))
    def q(p: Path) = JobSupport.qualified(JobSupport.path(p.toUri.toString), conf)
    def parts(k: String) = TestSupport.partFiles(TestSupport.localPath(r.outputs(k))).map(q)
    val ins = TestSupport.partFiles(st.resolve("blocks")).map(q(_) -> CandidateJobs.BlocksRole) ++
      r.outputs.keys.toVector.sorted.flatMap { k =>
        if (k.startsWith("author-mentions/")) parts(k).map(_ -> CandidateJobs.MentionsRole)
        else if (k.startsWith("works/")) parts(k).map(_ -> CandidateJobs.WorksRole)
        else if (k == "mention-authorships") parts(k).map(_ -> CandidateJobs.AuthorshipsRole)
        else Vector.empty
      }
    val work = dir.resolve("skip-candidates")
    HadoopPipeline.candidateJobs(conf, hc, r.runId, ins, s"file://${work.toAbsolutePath}")
    assertEquals(
      Map(
        "blocks" -> TestSupport.linesDigest(st.resolve("blocks")),
        "members" -> TestSupport.linesDigest(work.resolve(s"${CandidateJobs.JoinName}/members")),
        "pairs" -> TestSupport.linesDigest(work.resolve(s"${CandidateJobs.PairsName}/pairs")),
        "match-candidates" -> TestSupport.linesDigest(
          work.resolve(s"${CandidateJobs.CandidatesName}/match-candidates")
        )
      ),
      SkipOversizePins
    )
  }

  test("job 4: an unknown oversize-block policy fails at setup, before any output") {
    val dir = TestSupport.tempDir("scholarchain-blocking-policy")
    dirs :+= dir
    val out = dir.resolve("out")
    val hc =
      TestSupport.hadoopConfig(TestSupport.rootUri(out), policy = "example-oversize-block-policy")
    val r = HadoopPipeline.run(
      TestSupport.localConf(dir),
      hc,
      TestSupport.runId(4402L),
      inputs.take(1),
      startedAt,
      "test"
    )
    assert(r.isLeft)
    assert(
      r.left.toOption.get.contains("unknown oversize-block-policy 'example-oversize-block-policy'"),
      r.toString
    )
    assert(!Files.exists(out), "no output (not even the run manifest) is written")
    // the job entry point refuses it too
    intercept[Exception](
      HadoopPipeline.blocking(
        TestSupport.localConf(dir),
        hc,
        TestSupport.runId(4402L),
        Vector("file:/x" -> "works"),
        JobSupport.path(dir.resolve("s").toUri.toString)
      )
    )
  }

  // ---------------------------------------------------------------------------------------------
  // Work order HX7 (review R22 F3-MINOR-1): DBLP title keys come from the same input as
  // normalizedTitle (DblpRecordParser.titleNormalizationInput), never from a second decoding.
  // ---------------------------------------------------------------------------------------------

  /** The keys a work's normalized title implies: core's prefix and token rules on its words. */
  private def keysOfNormalized(nt: String, n: Int, min: Int): (Option[String], Vector[String]) = {
    val ts = BlockingKeys.fold(nt).split(' ').toVector.filter(_.nonEmpty)
    (
      Option.when(ts.nonEmpty)(
        s"${BlockingKeys.titlePrefixFunction(n)}:${ts.take(n).mkString(" ")}"
      ),
      IdEncoding.sortedDistinct(
        ts.filter(t => t.codePointCount(0, t.length) >= min)
          .map(t => s"${BlockingKeys.TitleTokenFunction}:$t")
      )
    )
  }

  test(
    "HX7 (R22 F3-MINOR-1): DBLP title keys with escaped markup and entities agree with " +
      "normalizedTitle; OpenAlex and Crossref titles keep core's rule"
  ) {
    val parser = new scholarchain.hadoop.dblp.DblpRecordParser
    val xml =
      """<article key="a/b/Hx7"><author>A Person</author>""" +
        """<title>&lt;b&gt;bold&lt;/b&gt; &amp;amp; x Markup Study</title></article>"""
    val w = parser
      .parse(xml, "article", scholarchain.hadoop.dblp.RecordStatus.Complete)
      .flatMap(parser.toWorkRecord(_, "s", TestSupport.runId(4701L)))
      .toOption
      .get
      .work
    assertEquals(w.source, SourceType.Dblp)
    assertEquals(w.title, "<b>bold</b> &amp; x Markup Study")
    assertEquals(w.normalizedTitle, "b bold b amp x markup study")
    Vector((3, 4), (3, 1), (1, 1), (10, 2)).foreach { (n, min) =>
      val got = BlockingJob.workKeys(w, n, min)
      assertEquals(got, keysOfNormalized(w.normalizedTitle, n, min), clue((n, min)))
      // the pre-HX7 keys (core's rule on the stored, already-decoded title) differ: a revert fails
      val old = (
        BlockingKeys.titlePrefix(w.title, n).toOption,
        BlockingKeys.titleTokens(w.title, min).getOrElse(Vector.empty)
      )
      assertNotEquals(got, old, clue((n, min)))
    }
    assertEquals(
      BlockingJob.workKeys(w, 3, 1),
      (
        Some("title-prefix3-v1:b bold b"),
        Vector(
          "title-token-v1:amp",
          "title-token-v1:b",
          "title-token-v1:bold",
          "title-token-v1:markup",
          "title-token-v1:study",
          "title-token-v1:x"
        )
      )
    )
    // what the old path gave: the decoded `<b>` taken for markup and `&amp;` decoded a second time
    assertEquals(
      BlockingKeys.titlePrefix(w.title, 3).toOption,
      Some("title-prefix3-v1:bold x markup")
    )
    // OpenAlex and Crossref: the stored title is the published text, through core's rule unchanged
    Vector(SourceType.OpenAlex, SourceType.Crossref).foreach { s =>
      val o = w.copy(source = s)
      assertEquals(BlockingJob.titleKeyInput(o), o.title)
      assertEquals(
        BlockingJob.workKeys(o, 3, 1),
        (
          BlockingKeys.titlePrefix(o.title, 3).toOption,
          BlockingKeys.titleTokens(o.title, 1).getOrElse(Vector.empty)
        ),
        clue(s)
      )
      assertEquals(BlockingJob.workKeys(o, 3, 1)._1, Some("title-prefix3-v1:bold x markup"))
    }
  }

  test(
    "HX7 (R22 F3-MINOR-1): every committed DBLP sample work's title keys agree with its " +
      "normalizedTitle"
  ) {
    val parser = new scholarchain.hadoop.dblp.DblpRecordParser
    val files = {
      val s = Files.walk(TestSupport.sample("dblp"))
      try {
        import scala.jdk.CollectionConverters.*
        s.iterator.asScala.filter(_.toString.endsWith(".xml")).toVector.sortBy(_.toString)
      } finally s.close()
    }
    assert(files.nonEmpty)
    var compared = 0
    files.foreach { f =>
      val in = Files.newInputStream(f)
      val recs =
        try {
          val s = new scholarchain.hadoop.dblp.DblpRecordScanner(in, 0L, Long.MaxValue, 1 << 20)
          Iterator.continually(s.next()).takeWhile(_.isDefined).map(_.get).toVector
        } finally in.close()
      recs.foreach { r =>
        val chunk = new String(r.bytes, java.nio.charset.StandardCharsets.ISO_8859_1)
        parser
          .parse(chunk, r.recordType, r.status)
          .flatMap(parser.toWorkRecord(_, "s", TestSupport.runId(4702L)))
          .toOption
          .foreach { x =>
            assertEquals(
              BlockingJob.workKeys(x.work, 3, 4),
              keysOfNormalized(x.work.normalizedTitle, 3, 4),
              clue(s"$f ${x.work.sourceRecordId}")
            )
            compared += 1
          }
      }
    }
    assert(compared > 100, clue(compared))
  }
}
