package scholarchain.hadoop

import java.nio.file.{Files, Path}

import scala.concurrent.duration.Duration

import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.normalize.BlockingKeys
import scholarchain.hadoop.common.Counters
import scholarchain.hadoop.jobs.*
import scholarchain.hadoop.pipeline.{HadoopPipeline, PipelineResult}

/**
 * Work order HP3 items 1-3: `refine-then-chunk-v1`. Unit tests of each refined key function
 * (Unicode, missing given names, missing year, single-token titles), of the job 4 hand-over
 * (exactly at `max-block-size`, one over), of the refinement core at max, max + 1 and very large
 * (refinement succeeds, partially succeeds, falls back to `chunk-sorted-v1`) with exact pins of
 * each per-level loss counter, and a local-runner pipeline over the Phase 4 fixtures with
 * max-block-size 50 (the common-name block and the `title-token-v1:synthetic` block now refine;
 * counters reconcile with job 4 and job 5; a rerun of `candidate-refine` is byte-identical).
 *
 * The loss identities (implied = emitted + not emitted; occurrences = emitted + repeated) hold by
 * construction, because the not-emitted counts are computed as remainders; asserting them cannot
 * catch a counting defect (work order HX5, R21 M1-MINOR-1). The guards are the exact per-counter
 * pins of the unit tests and the cross-job checks (job 4's deferred pairs and members, job 5's pair
 * occurrences).
 */
class RefineSuite extends munit.FunSuite {

  override val munitTimeout: Duration = Duration(15, "min")

  private var dirs = Vector.empty[Path]
  override def afterAll(): Unit = dirs.foreach(TestSupport.deleteTree)

  private val MM = MatchCandidateKind.MentionMention.wire
  private val WW = MatchCandidateKind.WorkWork.wire

  // ------------------------------------------------------------------- refined key functions

  test("HP3 keys: name-given-surname-v1 (Unicode, comma order, DBLP suffix, no given name)") {
    assertEquals(
      RefineKeys.givenSurname("Jan van der Berg"),
      Some("name-given-surname-v1:jan van der berg")
    )
    assertEquals(
      RefineKeys.givenSurname("van der Berg, Jan"),
      Some("name-given-surname-v1:jan berg")
    )
    // the core fold: marks removed, the fold table applied; letters and digits only
    assertEquals(
      RefineKeys.givenSurname("Łukasz Jean-Pierre Müller"),
      Some("name-given-surname-v1:lukasz jeanpierre muller")
    )
    assertEquals(RefineKeys.givenSurname("Zoë O'Brien"), Some("name-given-surname-v1:zoe obrien"))
    // the DBLP suffix is ignored, as by name-surname-initial-v1
    assertEquals(
      RefineKeys.givenSurname("Alex Placeholder 0001"),
      RefineKeys.givenSurname("Alex Placeholder")
    )
    assertEquals(
      RefineKeys.givenSurname("Alex Placeholder"),
      Some("name-given-surname-v1:alex placeholder")
    )
    // non-Latin script keeps its letters
    assertEquals(RefineKeys.givenSurname("Ivan Петров"), Some("name-given-surname-v1:ivan петров"))
    // missing given names: no key (the member is chunked under the original key)
    assertEquals(RefineKeys.givenSurname("Placeholder"), None)
    assertEquals(RefineKeys.givenSurname("Placeholder,"), None)
    assertEquals(RefineKeys.givenSurname("   "), None)
    // always inside its name-surname-initial-v1 block, and valid
    Vector("Jan van der Berg", "van der Berg, Jan", "Zoë O'Brien", "Alex Placeholder 0002")
      .foreach { n =>
        val k = RefineKeys.givenSurname(n).get
        assertEquals(BlockingKeys.syntaxError(k), None)
        val v = BlockingJob.keyValue(k).split(' ')
        assertEquals(
          BlockingKeys.surnameInitial(n),
          Right(s"name-surname-initial-v1:${v.last} ${v.head.head}")
        )
      }
  }

  private def mention(id: String, raw: String) =
    AuthorMention(
      id,
      1,
      "w1:dblp:x",
      1,
      raw,
      raw.toLowerCase,
      None,
      Vector.empty,
      Vector.empty,
      Provenance(SourceType.Dblp, "s1", Vector("k"), "run1:x", 1, Vector.empty, None)
    )

  test("HP3 keys: name-coauthor-v1, one key per coauthor; authors without a key get none") {
    val ctx = RefineKeys.coauthorContexts(
      Vector(
        mention("am1:a", "Alex Placeholder"),
        mention("am1:b", "Zoë Müller"),
        mention("am1:c", "   "),
        mention("am1:d", "Bo Ng")
      )
    )
    assertEquals(
      ctx,
      Vector(
        (
          "name-surname-initial-v1:placeholder a",
          "am1:a",
          Vector("name-coauthor-v1:placeholder a|muller z", "name-coauthor-v1:placeholder a|ng b")
        ),
        (
          "name-surname-initial-v1:muller z",
          "am1:b",
          Vector("name-coauthor-v1:muller z|ng b", "name-coauthor-v1:muller z|placeholder a")
        ),
        (
          "name-surname-initial-v1:ng b",
          "am1:d",
          Vector("name-coauthor-v1:ng b|muller z", "name-coauthor-v1:ng b|placeholder a")
        )
      )
    )
    // a single author has no coauthor key
    assertEquals(
      RefineKeys.coauthorContexts(Vector(mention("am1:a", "Alex Placeholder"))),
      Vector()
    )
    ctx.flatMap(_._3).foreach(k => assertEquals(BlockingKeys.syntaxError(k), None))
  }

  test(
    "HX3 keys (decision 2): work level 1 is the year-free title-token-pair-v1; level 2 the year key"
  ) {
    val one = (_: String) => 1L
    val r = MemberRefine(year = Some(2020), tokens = Vector("graph", "survey"))
    // level 1: the token pair, in a title-token-v1 block and in a title-prefix<n>-v1 block alike
    assertEquals(
      RefineKeys.level1(WW, "title-token-v1:graph", r, one),
      Some("title-token-pair-v1:graph|survey")
    )
    assertEquals(
      RefineKeys.level1(WW, "title-prefix3-v1:a graph survey", r, one),
      Some("title-token-pair-v1:graph|survey")
    )
    // year-free: works of two years share their level-1 key
    assertEquals(
      RefineKeys.level1(WW, "title-token-v1:graph", r.copy(year = Some(1999)), one),
      RefineKeys.level1(WW, "title-token-v1:graph", r, one)
    )
    assertEquals(
      RefineKeys.level1(WW, "title-token-v1:graph", r.copy(year = None), one),
      Some("title-token-pair-v1:graph|survey")
    )
    // a single-token title has no level-1 key (chunked under the original key)
    assertEquals(
      RefineKeys.level1(WW, "title-token-v1:graph", r.copy(tokens = Vector("graph")), one),
      None
    )
    // level 2 (only inside an oversize level-1 group): the year companion of the original block
    assertEquals(
      RefineKeys.level2(WW, "title-token-v1:graph", r),
      Vector("title-token-year-v1:graph|2020")
    )
    assertEquals(
      RefineKeys.level2(WW, "title-prefix3-v1:a graph survey", r),
      Vector("title-prefix-year-v1:a graph survey|2020")
    )
    assertEquals(RefineKeys.level2(WW, "title-token-v1:graph", r.copy(year = None)), Vector())
    assertEquals(
      RefineKeys.level2(WW, "title-token-v1:größe", r),
      Vector("title-token-year-v1:größe|2020")
    )
    // a mention's level-1 key is its name-given-surname-v1 key
    assertEquals(
      RefineKeys.level1(
        MM,
        "name-surname-initial-v1:berg j",
        MemberRefine(name = Some("x-v1:y")),
        one
      ),
      Some("x-v1:y")
    )
    assertEquals(RefineKeys.level1(MM, "name-surname-initial-v1:berg j", MemberRefine(), one), None)
  }

  test("HP3 keys: title-token-pair-v1, the two rarest tokens (global size, ties by byte order)") {
    val sizes = Map("graph" -> 900L, "survey" -> 300L, "zeta" -> 2L, "alpha" -> 2L)
    def size(t: String) = sizes.getOrElse(t, 1L)
    // rarest: alpha, zeta (size 2; tie by bytes) -> byte order alpha|zeta
    assertEquals(
      RefineKeys.tokenPair(Vector("graph", "survey", "zeta", "alpha"), size),
      Some("title-token-pair-v1:alpha|zeta")
    )
    // a token in no block of 2 or more counts as size 1, the rarest
    assertEquals(
      RefineKeys.tokenPair(Vector("graph", "survey", "unique"), size),
      Some("title-token-pair-v1:survey|unique")
    )
    // Unicode byte order: "é" (0xC3 0xA9) sorts after "z"
    assertEquals(
      RefineKeys.tokenPair(Vector("été", "zoo"), _ => 1L),
      Some("title-token-pair-v1:zoo|été")
    )
    // HX5 (R21 M1-NIT-1): UTF-8 byte order, not String.compareTo (UTF-16 code units). U+FF41
    // (EF BD 81) sorts before U+1D41A (F0 9D 90 9A) in bytes, after it in UTF-16 (FF41 > D835)
    val fw = "ａ"
    val supp = "𝐚"
    assert(supp.compareTo(fw) < 0) // the UTF-16 order is the opposite one
    assertEquals(
      RefineKeys.tokenPair(Vector(supp, fw), _ => 1L),
      Some(s"title-token-pair-v1:$fw|$supp")
    )
    // and the rarity tie-break: of three tokens of size 1, the two first in byte order are taken
    assertEquals(
      RefineKeys.tokenPair(Vector(supp, fw, "zz"), _ => 1L),
      Some(s"title-token-pair-v1:zz|$fw")
    )
    // single-token titles and empty titles: no key
    assertEquals(RefineKeys.tokenPair(Vector("graph"), size), None)
    assertEquals(RefineKeys.tokenPair(Vector("graph", "graph"), size), None)
    assertEquals(RefineKeys.tokenPair(Vector.empty, size), None)
  }

  test("HX3 item 9 (V1-NIT-2): one oversize-team rule for mention-teams and coauthor contexts") {
    // a team of exactly the threshold is not oversize (it gives coauthor contexts); one more is
    assertEquals(Teams.isOversize(5, 5), false)
    assertEquals(Teams.isOversize(6, 5), true)
    assertEquals(Teams.isOversize(1000, 50), true)
  }

  test("HX4 (W3-NIT-3): one threshold reader, no default, for mention-teams and job 4") {
    val c = new org.apache.hadoop.conf.Configuration(false)
    // unset: both jobs fail at setup (mention-teams used Int.MaxValue, job 4 used 0)
    intercept[IllegalStateException](JobKeys.oversizeTeamThreshold(c))
    c.setInt(JobKeys.OversizeTeamThreshold, 1)
    intercept[IllegalStateException](JobKeys.oversizeTeamThreshold(c))
    c.setInt(JobKeys.OversizeTeamThreshold, 5)
    assertEquals(JobKeys.oversizeTeamThreshold(c), 5)
    // HX5 (R21 M1-NIT-3): the boundary value 2 is accepted (core's HadoopConfig minimum)
    c.setInt(JobKeys.OversizeTeamThreshold, 2)
    assertEquals(JobKeys.oversizeTeamThreshold(c), 2)
    // HX5 (R21 M6-NIT-1): a programmatic caller with a threshold below 2 is refused up front,
    // before the run manifest or any job output exists (the job setups are covered in
    // MentionTeamsMapperSuite)
    val dir = TestSupport.tempDir("scholarchain-hx5-threshold")
    dirs :+= dir
    val out = dir.resolve("out")
    val hc = TestSupport.hadoopConfig(TestSupport.rootUri(out)).copy(oversizeTeamThreshold = 1)
    val res = HadoopPipeline.run(
      TestSupport.localConf(dir),
      hc,
      TestSupport.runId(4501L),
      SharedRuns.phase4Inputs.take(1),
      SharedRuns.StartedAt,
      "test"
    )
    assertEquals(res.left.toOption, Some("oversize-team-threshold must be at least 2, got 1"))
    assert(!Files.exists(out), s"$out was created")
  }

  test("HP3: coauthor contexts fold into their mention; a context without its mention is counted") {
    val a =
      BlockMember("am1:a", "DBLP", Vector("k1"), Vector("s1"), Some(MemberRefine(Some("n-v1:a"))))
    val b = BlockMember("am1:b", "DBLP", Vector("k2"), Vector("s1"))
    val lines = Iterator(
      "Cam1:0\t[\"name-coauthor-v1:x|y\"]", // orphan before any member
      Json.canonicalLine(a),
      "Cam1:a\t[\"name-coauthor-v1:a|z\"]",
      "Cam1:a\t[\"name-coauthor-v1:a|c\"]",
      "Cam1:a2\t[\"name-coauthor-v1:a2|c\"]", // orphan: its mention is missing
      Json.canonicalLine(b)
    )
    var ok = 0
    var bad = 0
    val got = RefineKeys.attachContexts(lines)(x => if (x) ok += 1 else bad += 1).toVector
    assertEquals(got.map(_.id), Vector("am1:a", "am1:b"))
    assertEquals(
      got.head.refine,
      Some(MemberRefine(Some("n-v1:a"), Vector("name-coauthor-v1:a|c", "name-coauthor-v1:a|z")))
    )
    assertEquals(got(1).refine, None)
    assertEquals((ok, bad), (2, 2))
    // the written form carries no refinement data
    assertEquals(got.head.written.refine, None)
  }

  // ------------------------------------------------------------------- job 4 hand-over (unit)

  private def member(i: Int): BlockMember =
    BlockMember(f"am1:x$i%06d", "DBLP", Vector(s"k/$i"), Vector("s1"))

  test("HP3: job 4 under refine-then-chunk-v1 writes a block of max whole and defers max + 1") {
    assertEquals(BlockPolicy.parse("refine-then-chunk-v1"), Right(BlockPolicy.RefineThenChunk))
    assertEquals(BlockPolicy.Default, BlockPolicy.RefineThenChunk)
    def run(n: Int) = {
      val w = Vector.newBuilder[Vector[BlockMember]]
      val d = Vector.newBuilder[BlockMember]
      val s = BlockSplitter.split(
        Iterator.range(0, n).map(member),
        5,
        BlockPolicy.RefineThenChunk,
        d += _
      )((_, _, v) => w += v)
      (s, w.result(), d.result())
    }
    val (s5, w5, d5) = run(5)
    assertEquals(
      (s5.oversize, w5.map(_.size), d5.size, s5.pairsEmitted),
      (false, Vector(5), 0, 10L)
    )
    val (s6, w6, d6) = run(6)
    assertEquals(
      (s6.oversize, w6, d6.map(_.id)),
      (true, Vector(), Vector.range(0, 6).map(member(_).id))
    )
    assertEquals((s6.pairsEmitted, s6.maxHeld), (0L, 6))
    val (sl, wl, dl) = run(100003)
    assertEquals((sl.size, wl.size, dl.size, sl.maxHeld), (100003L, 0, 100003, 6))
  }

  // ------------------------------------------------------------------- refinement core (unit)

  private def entry(id: String, l1: String, l2: Vector[String]): Vector[RefineEntry] = {
    val m = BlockMember(id, "DBLP", Vector("k"), Vector("s1"))
    RefineEntry(l1, 0, "", l2, m) +: (if (l1.isEmpty) Vector()
                                      else l2.map(RefineEntry(l1, 1, _, l2, m)))
  }

  /** Sorts entries as the shuffle does (the key suffix, in byte order). */
  private def shuffled(es: Vector[RefineEntry]): Iterator[RefineEntry] =
    es.sortBy(e => RefineJob.suffix(e).getBytes("UTF-8").map(b => (b & 0xff).toChar).mkString)
      .iterator

  private def refine(es: Vector[RefineEntry], max: Int) = {
    val w = Vector.newBuilder[(String, Vector[String], String, Int, Boolean, Vector[String])]
    val s = RefineSplitter.run(shuffled(es), "orig-v1:k", max)((k, p, l, sub, o, ms) =>
      w += ((k, p, l, sub, o, ms.map(_.id)))
    )
    // sanity only: both hold by construction (HX5, R21 M1-MINOR-1); the tests pin each counter
    assertEquals(s.implied, s.emitted + s.notEmitted, "identity")
    assertEquals(s.occurrences, s.emitted + s.repeated, "occurrences")
    assert(s.maxHeld <= max + 1, s.maxHeld.toString)
    (s, w.result())
  }

  test("HP3 refine: level-1 groups at max are written whole; level-1 loss is counted") {
    val es = (0 until 3).flatMap(i => entry(f"am1:a$i", "g-v1:a", Vector())) ++
      (0 until 2).flatMap(i => entry(f"am1:b$i", "g-v1:b", Vector()))
    val (s, w) = refine(es.toVector, 3)
    assertEquals(
      w,
      Vector(
        (
          "g-v1:a",
          Vector("orig-v1:k"),
          RefineSplitter.Level1,
          1,
          false,
          Vector("am1:a0", "am1:a1", "am1:a2")
        ),
        ("g-v1:b", Vector("orig-v1:k"), RefineSplitter.Level1, 1, false, Vector("am1:b0", "am1:b1"))
      )
    )
    assertEquals((s.size, s.e1, s.n1, s.e2, s.ec, s.n2, s.nc), (5L, 4L, 6L, 0L, 0L, 0L, 0L))
    assertEquals(
      (s.level1Groups, s.level1Oversize, s.largestLevel1, s.largestWritten),
      (2L, 0L, 3L, 3L)
    )
  }

  test(
    "HP3 refine: an oversize level-1 group (max + 1) refines by level 2; residuals are chunked"
  ) {
    // 4 members of g-v1:a with max 3: oversize; a0, a1 share c1 and c2 (pair counted once, in c1),
    // a2 has c2, a3 has no level-2 key (residual, chunked alone: nothing written)
    val es = entry("am1:a0", "g-v1:a", Vector("c-v1:1", "c-v1:2")) ++
      entry("am1:a1", "g-v1:a", Vector("c-v1:1", "c-v1:2")) ++
      entry("am1:a2", "g-v1:a", Vector("c-v1:2")) ++
      entry("am1:a3", "g-v1:a", Vector())
    val (s, w) = refine(es, 3)
    val parents = Vector("orig-v1:k", "g-v1:a")
    assertEquals(
      w,
      Vector(
        ("c-v1:1", parents, RefineSplitter.Level2, 1, false, Vector("am1:a0", "am1:a1")),
        ("c-v1:2", parents, RefineSplitter.Level2, 1, false, Vector("am1:a0", "am1:a1", "am1:a2"))
      )
    )
    // implied 6: emitted level 2 = (a0,a1) in c1 + (a0,a2),(a1,a2) in c2 = 3; the c2 occurrence of
    // (a0,a1) is repeated; not emitted at level 2: the 3 pairs with a3
    assertEquals((s.implied, s.e1, s.e2, s.ec, s.n1, s.n2, s.nc), (6L, 0L, 3L, 0L, 0L, 3L, 0L))
    assertEquals((s.occurrences, s.repeated), (4L, 1L))
    assertEquals((s.level1Oversize, s.level2Groups, s.withoutLevel2), (1L, 2L, 1L))
  }

  test("HP3 refine: very large blocks fall back to chunk-sorted-v1 at every level") {
    // 10 001 members without a level-1 key: chunked under the original key (max 50)
    val noKey = (0 until 10001).flatMap(i => entry(f"am1:n$i%06d", "", Vector())).toVector
    val (s0, w0) = refine(noKey, 50)
    assertEquals(w0.size, 200) // 200 chunks of 50, the last member alone is not written
    assert(w0.forall(b => b._1 == "orig-v1:k" && b._2.isEmpty && b._3 == RefineSplitter.Chunk))
    assertEquals(w0.map(_._4), Vector.range(1, 201))
    assertEquals((s0.ec, s0.withoutLevel1), (200L * 1225L, 10001L))
    assertEquals(s0.nc, BlockPolicy.pairs(10001) - 200L * 1225L)
    // 120 members of one level-1 group sharing one level-2 key: level 2 oversize -> chunks of 50
    val big = (0 until 120).flatMap(i => entry(f"am1:b$i%04d", "g-v1:a", Vector("c-v1:1"))).toVector
    val (s1, w1) = refine(big, 50)
    assertEquals(
      w1.map(b => (b._1, b._3, b._4, b._6.size)),
      Vector(
        ("c-v1:1", RefineSplitter.Chunk, 1, 50),
        ("c-v1:1", RefineSplitter.Chunk, 2, 50),
        ("c-v1:1", RefineSplitter.Chunk, 3, 20)
      )
    )
    assertEquals((s1.level2Oversize, s1.ec, s1.e2), (1L, 1225L + 1225L + 190L, 0L))
    assertEquals(s1.n2, BlockPolicy.pairs(120) - s1.ec)
    // partial: two level-1 groups, one fits (written whole), one oversize with no level-2 key
    val part = ((0 until 4).flatMap(i => entry(f"am1:p$i", "g-v1:p", Vector())) ++
      (0 until 7).flatMap(i => entry(f"am1:q$i", "g-v1:q", Vector()))).toVector
    val (s2, w2) = refine(part, 5)
    assertEquals(
      w2.map(b => (b._1, b._3, b._6.size)),
      Vector(
        ("g-v1:p", RefineSplitter.Level1, 4),
        ("g-v1:q", RefineSplitter.Chunk, 5),
        ("g-v1:q", RefineSplitter.Chunk, 2)
      )
    )
    assertEquals((s2.e1, s2.ec, s2.nc, s2.n1), (6L, 11L, 10L, 28L))
  }

  test(
    "HP3 refine: a pair cut apart in its smallest shared level-2 group is counted conservatively"
  ) {
    // max 2: a, b, c share c-v1:1 (oversize: chunk [a, b], c alone); b and c also share c-v1:2
    val es = entry("am1:a", "g-v1:a", Vector("c-v1:1")) ++
      entry("am1:b", "g-v1:a", Vector("c-v1:1", "c-v1:2")) ++
      entry("am1:c", "g-v1:a", Vector("c-v1:1", "c-v1:2"))
    val (s, w) = refine(es, 2)
    assertEquals(
      w.map(b => (b._1, b._6)),
      Vector(
        ("c-v1:1", Vector("am1:a", "am1:b")),
        ("c-v1:2", Vector("am1:b", "am1:c"))
      )
    )
    // (b, c) is written in c-v1:2, but its smallest shared key is c-v1:1, where it was cut apart:
    // counted as not emitted, its occurrence as repeated
    assertEquals((s.ec, s.e2, s.n2, s.repeated), (1L, 0L, 2L, 1L))
  }

  test("HX3 item 2: one member twice in one level-2 group is merged; no self-pair is written") {
    // a carries the coauthor key c-v1:1 twice (as if two coauthors gave one name-coauthor-v1 key
    // and the list were not distinct): its two section-1 entries have one shuffle key. Before HX3,
    // held2 = [a, a, b] overflowed max 2 and chunk [a, a] was written: a self-pair.
    val es = entry("am1:a", "g-v1:a", Vector("c-v1:1", "c-v1:1")) ++
      entry("am1:b", "g-v1:a", Vector("c-v1:1")) ++
      entry("am1:c", "g-v1:a", Vector())
    val (s, w) = refine(es, 2)
    assertEquals(
      w,
      Vector(
        (
          "c-v1:1",
          Vector("orig-v1:k", "g-v1:a"),
          RefineSplitter.Level2,
          1,
          false,
          Vector("am1:a", "am1:b")
        )
      )
    )
    w.foreach(b => assertEquals(b._6.distinct, b._6, b.toString))
    assertEquals((s.duplicates, s.size, s.e2, s.n2, s.withoutLevel2), (1L, 3L, 1L, 2L, 1L))
    // the mapper's level-2 keys are distinct, so this cannot arise from job 4's hand-over
    assertEquals(
      RefineKeys.level2(
        MM,
        "name-surname-initial-v1:ng b",
        MemberRefine(coauthors = Vector("c-v1:1", "c-v1:1"))
      ),
      Vector("c-v1:1")
    )
    // two coauthors with one surname-initial key give one name-coauthor-v1 key
    assertEquals(
      RefineKeys
        .coauthorContexts(
          Vector(
            mention("am1:a", "Bo Ng"),
            mention("am1:b", "Alex Placeholder"),
            mention("am1:c", "Ann Placeholder")
          )
        )
        .head
        ._3,
      Vector("name-coauthor-v1:ng b|placeholder a")
    )
    // the candidate-pair-features guard: a second copy of one entity is merged, never paired
    def jm(id: String, rec: String) =
      JoinedMember(
        CandidateJobs.MemberFormat,
        "r",
        MM,
        "k-v1:x",
        1,
        BlockMember(id, "DBLP", Vector(rec), Vector("s1")),
        None
      )
    val ms = scala.collection.mutable.ArrayBuffer.empty[JoinedMember]
    val merged = Vector(jm("am1:a", "k1"), jm("am1:a", "k2"), jm("am1:b", "k3"))
      .map(CandidateJobs.addMember(ms, _))
    assertEquals(merged, Vector(false, true, false))
    assertEquals(ms.map(_.member.id).toVector, Vector("am1:a", "am1:b"))
    assertEquals(ms.head.member.sourceRecordIds, Vector("k1", "k2"))
  }

  private val keys4 = (1 to 4).toVector.map(i => s"c-v1:$i")

  test("HX4 (W1-NIT-1), HX5: copies of one member with different level-2 keys fail in the merge") {
    // a's four copies each carry one coauthor key: before HX5 the section-0 copies merged, the
    // section-1 entries did not, so (a, b) was counted in c1..c4 (e2 = 4 > the 3 pairs of a, b, c)
    val es = (1 to 4).toVector.flatMap(i => entry("am1:a", "g-v1:a", Vector(s"c-v1:$i"))) ++
      entry("am1:b", "g-v1:a", keys4) ++
      entry("am1:c", "g-v1:a", Vector())
    val e = intercept[IllegalStateException](refine(es, 2))
    assert(
      e.getMessage.contains(
        "copies of member am1:a in level-1 group g-v1:a of orig-v1:k carry " +
          "different level-2 key lists (c-v1:1 vs c-v1:2)"
      ),
      e.getMessage
    )
    // one copy with all its keys (job 4's form) is accepted, and n2 counts (a, c) and (b, c)
    val (s, _) = refine(
      entry("am1:a", "g-v1:a", keys4) ++ entry("am1:b", "g-v1:a", keys4) ++
        entry("am1:c", "g-v1:a", Vector()),
      2
    )
    assertEquals((s.e2, s.n2, s.duplicates), (1L, 2L, 0L))
    // the n2 < 0 backstop is kept: level-2 entries of members without a level-1 entry (u..z)
    // give 4 chunk pairs in c-v1:1 against the 3 pairs of a, b and c
    def orphan(id: String) =
      RefineEntry(
        "g-v1:a",
        1,
        "c-v1:1",
        Vector("c-v1:1"),
        BlockMember(id, "DBLP", Vector("k"), Vector("s1"))
      )
    val neg = intercept[IllegalStateException](
      refine(
        entry("am1:a", "g-v1:a", Vector("c-v1:1")) ++ entry("am1:b", "g-v1:a", Vector("c-v1:1")) ++
          entry("am1:c", "g-v1:a", Vector()) ++ Vector("u", "v", "w", "x", "y", "z").map(i =>
            orphan(s"am1:$i")
          ),
        2
      )
    )
    assert(
      neg.getMessage.contains("level-2 pairs not emitted is negative (-1) in level-1 group g-v1:a"),
      neg.getMessage
    )
  }

  test(
    "HX5 (R21 M6-MINOR-1): the review counterexample (n2 stays >= 0 but e2 is inflated) fails; " +
      "the same members in job 4's form pass with exact counters"
  ) {
    // the W1-NIT-1 input plus d with no level-2 key: before HX5, n2 = 6 - 1 - 4 = 1 >= 0 passed
    // the backstop while e2 was 4 instead of 1
    val bad = (1 to 4).toVector.flatMap(i => entry("am1:a", "g-v1:a", Vector(s"c-v1:$i"))) ++
      entry("am1:b", "g-v1:a", keys4) ++
      entry("am1:c", "g-v1:a", Vector()) ++
      entry("am1:d", "g-v1:a", Vector())
    val e = intercept[IllegalStateException](refine(bad, 2))
    assert(e.getMessage.contains("carry different level-2 key lists"), e.getMessage)
    // job 4's form: one entry per member; c and d are the residual chunk, (a, b) is counted once
    // (in c-v1:1), its other 3 occurrences are repeated, and n2 counts the 4 pairs with c or d
    val (s, w) = refine(
      entry("am1:a", "g-v1:a", keys4) ++ entry("am1:b", "g-v1:a", keys4) ++
        entry("am1:c", "g-v1:a", Vector()) ++ entry("am1:d", "g-v1:a", Vector()),
      2
    )
    assertEquals(
      w.map(b => (b._1, b._3, b._6)),
      ("g-v1:a", RefineSplitter.Chunk, Vector("am1:c", "am1:d")) +:
        keys4.map(k => (k, RefineSplitter.Level2, Vector("am1:a", "am1:b")))
    )
    assertEquals(
      (s.size, s.e1, s.e2, s.ec, s.n1, s.n2, s.nc, s.repeated, s.duplicates),
      (4L, 0L, 1L, 1L, 0L, 4L, 0L, 3L, 0L)
    )
  }

  test(
    "HX5 (R21 M1-NIT-2): the splitter merge unions the copies' provenance (not the first copy)"
  ) {
    def m(rec: String, snap: String) = BlockMember("am1:a", "DBLP", Vector(rec), Vector(snap))
    // two section-0 copies of a (same empty level-2 list), the later one sorting first by record
    val es = Iterator(
      RefineEntry("g-v1:a", 0, "", Vector(), m("k9", "s2")),
      RefineEntry("g-v1:a", 0, "", Vector(), m("k1", "s1")),
      RefineEntry(
        "g-v1:a",
        0,
        "",
        Vector(),
        BlockMember("am1:b", "DBLP", Vector("k5"), Vector("s1"))
      )
    )
    val w = Vector.newBuilder[Vector[BlockMember]]
    val s = RefineSplitter.run(es, "orig-v1:k", 3)((_, _, _, _, _, ms) => w += ms)
    assertEquals(
      w.result(),
      Vector(
        Vector(
          BlockMember("am1:a", "DBLP", Vector("k1", "k9"), Vector("s1", "s2")),
          BlockMember("am1:b", "DBLP", Vector("k5"), Vector("s1"))
        )
      )
    )
    assertEquals((s.duplicates, s.size, s.e1), (1L, 2L, 1L))
  }

  test("HX3 item 3 (V1-MINOR-1): all buffers together hold at most max + 1 entries") {
    // max 4; g-v1:a has 8 members (oversize): m0..m4 share c-v1:1 (an oversize level-2 group of
    // 5), r0..r2 have no level-2 key (a residual chunk of 3 = max - 1, never full). Before HX3 the
    // residual chunk lived until the end of the group while the level-2 buffer filled: 3 + 5 = 8
    // = 2 x max held. Now it is flushed at the group's first section-1 entry.
    val es = (0 until 5).flatMap(i => entry(s"am1:m$i", "g-v1:a", Vector("c-v1:1"))) ++
      (0 until 3).flatMap(i => entry(s"am1:r$i", "g-v1:a", Vector()))
    val (s, w) = refine(es.toVector, 4)
    assertEquals(s.maxHeld, 5)
    assertEquals(
      w.map(b => (b._1, b._3, b._4, b._6)),
      Vector(
        ("g-v1:a", RefineSplitter.Chunk, 1, Vector("am1:r0", "am1:r1", "am1:r2")),
        ("c-v1:1", RefineSplitter.Chunk, 1, Vector("am1:m0", "am1:m1", "am1:m2", "am1:m3"))
      )
    )
    assertEquals((s.ec, s.nc, s.e2, s.n2, s.n1), (9L, 0L, 0L, 19L, 0L))
    // the bound holds for a very large level-1 group with residuals and level-2 groups too
    val big = (0 until 3000).flatMap(i =>
      entry(f"am1:x$i%05d", "g-v1:b", if (i % 3 == 0) Vector() else Vector(s"c-v1:${i % 7}"))
    )
    val (sb, _) = refine(big.toVector, 50)
    assert(sb.maxHeld <= 51, sb.maxHeld.toString)
  }

  // ------------------------------------------------------------------- pipeline (local runner)

  private val Max = 50

  private lazy val run: (PipelineResult, Path, Path) = {
    val dir = TestSupport.tempDir("scholarchain-refine-it")
    dirs :+= dir
    val out = dir.resolve("out")
    val hc = TestSupport.hadoopConfig(
      TestSupport.rootUri(out),
      maxBlockSize = Max,
      policy = BlockPolicy.RefineThenChunk.name
    )
    val r = HadoopPipeline
      .run(
        TestSupport.localConf(dir),
        hc,
        TestSupport.runId(4403L),
        // test runtime (check under 500 s): the giant-team fixture (499 500 pairs, no oversize
        // block) and the ORCID fixtures do not take part in blocking and are left out
        SharedRuns.phase4Inputs.filterNot(i =>
          i.source == SourceType.Orcid || i.uri.endsWith(TestSupport.Giant.split('/').last)
        ),
        SharedRuns.StartedAt,
        "test"
      )
      .fold(m => fail(s"pipeline failed: $m"), identity)
    (r, out, dir)
  }

  private def refined(r: PipelineResult): Vector[RefinedBlockReport] =
    TestSupport
      .linesOf(r.outputs("reports/refined-blocks"))
      .map(upickle.default.read[RefinedBlockReport](_))

  test(
    "HP3 pipeline: the common-name and title-token-v1:synthetic blocks refine; the refine " +
      "counters reconcile with job 4's deferred pairs and members"
  ) {
    // HX5 (R21 M1-MINOR-1): the per-level sums below hold by construction (n1, nc and n2 are
    // remainders); what guards the counters is the comparison with job 4 (implied = deferred,
    // members = deferred members), with job 5 (next test) and the exact per-counter pins of the
    // unit tests above
    val (r, _, _) = run
    val j4 = r.job(BlockingJob.Name)
    val jr = r.job(RefineJob.Name)
    assert(!jr.skipped)
    def c4(n: String) = j4.counter(BlockingJob.Group, n)
    def cr(n: String) = jr.counter(RefineJob.Group, n)
    // job 4: implied = emitted + not emitted + deferred; nothing of an oversize block is written
    assertEquals(
      c4(BlockingJob.PairsImplied),
      c4(BlockingJob.PairsEmitted) + c4(BlockingJob.PairsNotEmitted) + c4(BlockingJob.PairsDeferred)
    )
    assertEquals(c4(BlockingJob.PairsNotEmitted), 0L)
    assertEquals(c4(BlockingJob.MembersDeferred), c4(BlockingJob.MembersInOversize))
    assert(c4(BlockingJob.CoauthorContextsAttached) > 0)
    // HX3 item 5: the shuffle volume of the contexts and of the members is measured
    assert(c4(BlockingJob.CoauthorContextBytes) > c4(BlockingJob.CoauthorContexts))
    assert(c4(BlockingJob.MemberBytes) > c4(BlockingJob.BlockKeys))
    assert(jr.counter(RefineJob.Group, RefineJob.TokenSizeChars) > 0)
    assertEquals(
      c4(BlockingJob.CoauthorContexts),
      c4(BlockingJob.CoauthorContextsAttached) + c4(BlockingJob.CoauthorContextsUnmatched)
    )
    // candidate-refine accounts for exactly the deferred pairs, per level
    assertEquals(cr(RefineJob.PairsImplied), c4(BlockingJob.PairsDeferred))
    assertEquals(cr(RefineJob.Members), c4(BlockingJob.MembersDeferred))
    assertEquals(
      cr(RefineJob.PairsImplied),
      Vector(
        RefineJob.EmittedLevel1,
        RefineJob.EmittedLevel2,
        RefineJob.EmittedChunk,
        RefineJob.NotEmittedLevel1,
        RefineJob.NotEmittedLevel2,
        RefineJob.NotEmittedChunk
      ).map(cr).sum
    )
    assertEquals(jr.counter(Counters.EmittedPairs), cr(RefineJob.PairOccurrences))
    // per original block: the identity, and one line per oversize block of job 4
    val lines = refined(r)
    lines.foreach { l =>
      assertEquals(
        l.pairsImplied,
        l.pairsEmittedLevel1 + l.pairsEmittedLevel2 + l.pairsEmittedChunk + l.pairsNotEmittedLevel1 +
          l.pairsNotEmittedLevel2 + l.pairsNotEmittedChunk,
        l.blockKey
      )
      assertEquals(l.pairsEmitted + l.pairsNotEmitted, l.pairsImplied, l.blockKey)
      assertEquals(l.pairsImplied, BlockPolicy.pairs(l.blockSize), l.blockKey)
    }
    val over = TestSupport
      .linesOf(r.outputs("reports/oversize-blocks"))
      .map(upickle.default.read[OversizeBlockReport](_))
    assertEquals(
      lines.map(l => (l.candidateKind, l.blockKey, l.blockSize)).toSet,
      over.map(o => (o.candidateKind, o.blockKey, o.blockSize)).toSet
    )
    assert(
      over.forall(o =>
        o.pairsDeferred == o.pairsImplied && o.pairsEmitted == 0L && o.subBlocksWritten == 0
      )
    )
    assertEquals(r.refinedBlockCount, lines.size.toLong)
    // the common-name block refines at level 1 (alex 50, alexandra 5, a 5 with max 50)
    val common = lines.find(_.blockKey == "name-surname-initial-v1:placeholder a").get
    assert(common.blockSize > Max)
    assert(common.level1Groups >= 3, common.toString)
    assert(common.pairsEmittedLevel1 > 0, common.toString)
    assert(common.largestWrittenBlock <= Max)
    // the synthetic title token block refines
    val syn = lines.find(_.blockKey == "title-token-v1:synthetic").get
    assert(syn.blockSize > Max, syn.toString)
    assert(syn.level1Groups >= 2, syn.toString)
    assert(syn.pairsEmittedLevel1 + syn.pairsEmittedLevel2 > 0, syn.toString)
  }

  test("HP3 pipeline: refined blocks are valid, bounded and reconcile with job 5") {
    val (r, _, _) = run
    val blocks = TestSupport
      .linesOf(r.outputs("work/refined-blocks"))
      .map(l => Json.parse[CandidateBlock](l).fold(m => fail(m), identity))
    assert(blocks.nonEmpty)
    blocks.foreach { b =>
      assertEquals(BlockingKeys.syntaxError(b.blockKey), None)
      assert(b.members.size >= 2 && b.members.size <= Max, b.blockKey)
      assertEquals(b.policy, BlockPolicy.RefineThenChunk.name)
      assert(b.refineLevel.isDefined && b.members.forall(_.refine.isEmpty), b.blockKey)
      assert(b.parents.nonEmpty || b.refineLevel.contains(RefineSplitter.Chunk), b.blockKey)
    }
    // every written block is unique by (kind, key, sub-block, parents)
    val ids = blocks.map(b => (b.candidateKind, b.blockKey, b.subBlock, b.parents))
    assertEquals(ids.distinct.size, ids.size)
    // the refined key functions used carry their version
    val fns = blocks.map(_.keyFunction).toSet
    assert(fns.contains(RefineKeys.GivenSurnameFunction), fns.toString)
    // HX3 (decision 2): the year-free work key is level 1
    assert(fns.contains(RefineKeys.TitleTokenPairFunction), fns.toString)
    // job 4 blocks under this policy carry no refinement data either
    val j4blocks = TestSupport
      .linesOf(r.outputs("work/candidate-blocks"))
      .map(l => Json.parse[CandidateBlock](l).toOption.get)
    assert(j4blocks.forall(b => !b.oversize && b.members.forall(_.refine.isEmpty)))
    // job 5: pair occurrences = job 4 emitted + candidate-refine occurrences
    val j8 = r.job(CandidateJobs.PairsName)
    assertEquals(
      j8.counter(CandidateJobs.PairsGroup, CandidateJobs.PairOccurrences),
      r.job(BlockingJob.Name).counter(BlockingJob.Group, BlockingJob.PairsEmitted) +
        r.job(RefineJob.Name).counter(RefineJob.Group, RefineJob.PairOccurrences)
    )
    // HX4 item 1 (W2-MINOR-1): on pipeline output neither self-pair guard fires; job 4 and the
    // refine mapper give no duplicate (a non-zero value would hide a defect upstream)
    assertEquals(j8.counter(CandidateJobs.PairsGroup, CandidateJobs.DuplicateMembers), 0L)
    assertEquals(r.job(RefineJob.Name).counter(RefineJob.Group, RefineJob.DuplicateEntries), 0L)
    assert(r.job(RefineJob.Name).counter(RefineJob.Group, RefineJob.Members) > 0)
    // refined keys reach MatchCandidate.blockKeys; no score or decision is written
    val mcs = TestSupport
      .linesOf(r.outputs(scholarchain.core.layout.CuratedLayout.RecordTypes.MatchCandidates))
      .map(upickle.default.read[MatchCandidate](_))
    assert(mcs.exists(_.blockKeys.exists(_.startsWith(RefineKeys.GivenSurnameFunction))))
    assert(mcs.forall(_.featureSetVersion == PreliminaryFeatures.Version))
    // HX4 (W2-NIT-1): the run manifest records the level order (year-free work key first); the
    // manifest passes core validation (parameters are free-form, keys only are checked)
    import scholarchain.core.validation.Validators.given
    val manifest = Json
      .parseValidated[RunManifest](
        Files.readString(TestSupport.localPath(r.manifestPath)).stripLineEnd
      )
      .fold(e => fail(e.mkString("; ")), identity)
    assertEquals(
      (manifest.parameters("refine-work-levels"), manifest.parameters("refine-mention-levels")),
      (
        "title-token-pair-v1,title-token-year-v1|title-prefix-year-v1",
        "name-given-surname-v1,name-coauthor-v1"
      )
    )
  }

  test(
    "HX5 (R21 M3-MINOR-1): the refined-block outputs of counters.json, the summary lines and " +
      "the derived counters LARGEST_LEVEL1_GROUP and LARGEST_WRITTEN_BLOCK"
  ) {
    val (r, out, _) = run
    val lines = refined(r)
    assert(lines.nonEmpty)
    val expTop = lines.sorted(using RefinedBlockReport.ordering).take(RefineJob.ListedRefinedBlocks)
    // the driver's result: the count is the total, the list is the largest few in report order
    assertEquals(r.refinedBlockCount, lines.size.toLong)
    assertEquals(r.refinedBlocks, expTop)
    // the derived counters are the maxima over every report line
    val jr = r.job(RefineJob.Name)
    assertEquals(
      jr.counter(RefineJob.Group, RefineJob.LargestLevel1Group),
      lines.map(_.largestLevel1Group).max
    )
    assertEquals(
      jr.counter(RefineJob.Group, RefineJob.LargestWrittenBlock),
      lines.map(_.largestWrittenBlock).max
    )
    assert(jr.counter(RefineJob.Group, RefineJob.LargestWrittenBlock) <= Max)
    // counters.json carries the same three fields and the derived counters
    val countersFile = TestSupport
      .localPath(r.outputs("reports/refined-blocks"))
      .getParent
      .resolve("counters.json")
    assert(countersFile.startsWith(out))
    val report = ujson.read(Files.readString(countersFile)).obj
    assertEquals(report("refinedBlockCount").num.toLong, lines.size.toLong)
    assertEquals(
      report("refinedBlocks").arr.toVector.map(v => upickle.default.read[RefinedBlockReport](v)),
      expTop
    )
    assertEquals(report("refinedBlocksReport").str, r.outputs("reports/refined-blocks"))
    val rc = report("jobs")(RefineJob.Name)(RefineJob.Group)
    assertEquals(
      (rc(RefineJob.LargestLevel1Group).num.toLong, rc(RefineJob.LargestWrittenBlock).num.toLong),
      (lines.map(_.largestLevel1Group).max, lines.map(_.largestWrittenBlock).max)
    )
    // the summary: one count line and one line per listed block, in list order
    val summary = scholarchain.hadoop.pipeline.PipelineSummary.render(r).linesIterator.toVector
    assertEquals(
      summary.filter(_.startsWith("refined blocks ")),
      Vector(
        s"refined blocks ${lines.size} (the ${expTop.size} largest listed; all in " +
          s"${r.outputs("reports/refined-blocks")})"
      )
    )
    val blockLines = summary.filter(_.startsWith("refined block "))
    assertEquals(
      blockLines.map(_.split('\'')(1)),
      expTop.map(_.blockKey),
      blockLines.mkString("\n")
    )
    val b = expTop.head
    assertEquals(
      blockLines.head,
      s"refined block ${b.candidateKind} '${b.blockKey}' size ${b.blockSize} level-1 groups " +
        s"${b.level1Groups} (largest ${b.largestLevel1Group}, oversize ${b.level1Oversize}) " +
        s"level-2 groups ${b.level2Groups} (largest ${b.largestLevel2Group}) largest written " +
        s"${b.largestWrittenBlock} pairs implied ${b.pairsImplied} emitted level-1 " +
        s"${b.pairsEmittedLevel1} level-2 ${b.pairsEmittedLevel2} chunk ${b.pairsEmittedChunk} " +
        s"not emitted level-1 ${b.pairsNotEmittedLevel1} level-2 ${b.pairsNotEmittedLevel2} " +
        s"chunk ${b.pairsNotEmittedChunk}"
    )
    // the cap of 10 and its order (the run has fewer refined blocks than the cap): 1000 reports
    def rep(kind: String, key: String, n: Long, l1: Long, lw: Long) =
      b.copy(
        candidateKind = kind,
        blockKey = key,
        blockSize = n,
        largestLevel1Group = l1,
        largestWrittenBlock = lw
      )
    val xs = (1 to 1000).map(i =>
      rep(if (i % 2 == 0) WW else MM, f"k-v1:k$i%04d", (i % 37).toLong, i.toLong, (i % 50).toLong)
    )
    val (n, top, l1, lw) =
      RefinedBlockReport.countAndTop(xs.iterator, RefineJob.ListedRefinedBlocks)
    assertEquals((n, l1, lw), (1000L, 1000L, 49L))
    assertEquals(top, xs.sorted(using RefinedBlockReport.ordering).take(10).toVector)
    assertEquals(top.size, 10)
    assert(top.forall(_.blockSize == 36L))
    // ties: kind in byte order (MENTION_MENTION before WORK_WORK), then key byte order
    assertEquals(top.map(_.candidateKind), top.map(_.candidateKind).sorted)
    assertEquals(
      top.map(t => (t.candidateKind, t.blockKey)),
      top.map(t => (t.candidateKind, t.blockKey)).sorted
    )
    assertEquals(RefinedBlockReport.countAndTop(Iterator.empty, 10), (0L, Vector.empty, 0L, 0L))
  }

  test(
    "HX4 item 3 (W3-NIT-2): a team of exactly the threshold is not oversize in mention-teams " +
      "and gets coauthor contexts in job 4; one larger team is oversize in both"
  ) {
    val (r, _, dir) = run
    val ws = r.outputs.toVector
      .sortBy(_._1)
      .filter(_._1.startsWith("works/"))
      .flatMap((_, d) => TestSupport.linesOf(d))
      .map(l => Json.parse[WorkRecord](l).fold(m => fail(m), identity))
    // the smallest team with coauthor contexts, and the smallest team larger than it
    val at = ws
      .filter(w => w.authors.size >= 2 && RefineKeys.coauthorContexts(w.authors).nonEmpty)
      .minBy(w => (w.authors.size, w.workId))
    val threshold = at.authors.size
    val over = ws
      .filter(w => w.authors.size > threshold && RefineKeys.coauthorContexts(w.authors).nonEmpty)
      .minBy(w => (w.authors.size, w.workId))
    val sub = dir.resolve("hx4-threshold")
    val conf = TestSupport.localConf(sub)
    val works = sub.resolve("works.jsonl")
    Files.createDirectories(sub)
    Files.write(
      works,
      Vector(at, over).map(Json.canonicalLine(_) + "\n").mkString.getBytes("UTF-8")
    )
    val q = JobSupport.qualified(JobSupport.path(works.toUri.toString), conf)
    val hc = TestSupport.hadoopConfig(
      TestSupport.rootUri(sub.resolve("out")),
      threshold = threshold,
      maxBlockSize = Max,
      policy = BlockPolicy.RefineThenChunk.name
    )
    // call site 1: mention-teams flags only the larger team
    val st2 = sub.resolve("teams")
    val j2 = HadoopPipeline.mentionTeams(
      conf,
      hc,
      r.runId,
      Vector(q),
      Vector.empty,
      JobSupport.path(st2.toUri.toString)
    )
    val flagged = TestSupport
      .partFiles(st2.resolve("oversize-teams"))
      .flatMap(TestSupport.readGzLines)
      .map(upickle.default.read[OversizeTeamReport](_))
    assertEquals(flagged.map(_.teamSize), Vector(over.authors.size))
    assertEquals(j2.counter(Counters.OversizeAuthorTeam), 1L)
    // call site 2: job 4 writes coauthor contexts for the team at the threshold only
    val j4 = HadoopPipeline.blocking(
      conf,
      hc,
      r.runId,
      Vector(q -> BlockingJob.WorksRole),
      JobSupport.path(sub.resolve("blocking").toUri.toString)
    )
    assertEquals(
      j4.counter(BlockingJob.Group, BlockingJob.CoauthorContexts),
      RefineKeys.coauthorContexts(at.authors).size.toLong
    )
  }

  test("HX3 item 7: retention of the HP3 _work directories (kept, _SUCCESS, part files only)") {
    val (r, out, _) = run
    val work = HadoopPipeline.workDir(TestSupport.rootUri(out), r.runId)
    val kept = Vector(
      "work/oversize-members" -> s"$work/${BlockingJob.Name}/oversize-members/",
      "work/title-token-sizes" -> s"$work/${BlockingJob.Name}/token-sizes/",
      "work/refined-blocks" -> s"$work/${RefineJob.Name}/blocks/"
    )
    kept.foreach { (k, d) =>
      assertEquals(r.outputs.get(k), Some(d), k)
      val names =
        TestSupport.allFiles(TestSupport.localPath(d)).filterNot(_.split('/').last.startsWith("."))
      assert(names.contains("_SUCCESS"), s"no _SUCCESS in $d")
      assert(names.exists(_ != "_SUCCESS"), s"no part file in $d")
      names
        .filterNot(_ == "_SUCCESS")
        .foreach(n => assert(n.matches("part-r-[0-9]{5}\\.jsonl\\.gz"), s"$d: $n"))
    }
    // candidate-refine's _work holds its own _SUCCESS and the kept blocks, nothing else; the
    // refined-blocks report was promoted; no _temporary anywhere
    val refineWork = TestSupport
      .allFiles(TestSupport.localPath(s"$work/${RefineJob.Name}/"))
      .filterNot(_.split('/').last.startsWith("."))
    assertEquals(refineWork.filterNot(_.startsWith("blocks/")), Vector("_SUCCESS"))
    assert(
      TestSupport
        .allFiles(TestSupport.localPath(r.outputs("reports/refined-blocks")))
        .contains("_SUCCESS")
    )
    assertEquals(
      TestSupport.allDirs(out).filter(_.split('/').contains("_temporary")),
      Vector.empty
    )
    // the job 4 hand-over directories hold no other file names
    val blockingWork = TestSupport
      .allFiles(TestSupport.localPath(s"$work/${BlockingJob.Name}/"))
      .filterNot(_.split('/').last.startsWith("."))
    assert(
      blockingWork.forall(f =>
        f == "_SUCCESS" || Vector("blocks/", "oversize-members/", "token-sizes/").exists(
          f.startsWith
        )
      ),
      blockingWork.toString
    )
  }

  test("HP3 pipeline: candidate-refine rerun on the same inputs is byte-identical") {
    val (r, out, dir) = run
    val work = HadoopPipeline.workDir(TestSupport.rootUri(out), r.runId)
    val members = TestSupport
      .partFiles(TestSupport.localPath(s"$work/${BlockingJob.Name}/oversize-members"))
      .map(_.toUri.toString)
    val sizes = TestSupport
      .partFiles(TestSupport.localPath(s"$work/${BlockingJob.Name}/token-sizes"))
      .map(_.toUri.toString)
    assert(members.nonEmpty && sizes.nonEmpty)
    val staging = dir.resolve("rerun-refine")
    val hc = TestSupport.hadoopConfig(
      TestSupport.rootUri(out),
      maxBlockSize = Max,
      policy = BlockPolicy.RefineThenChunk.name
    )
    val rr = HadoopPipeline.refine(
      TestSupport.localConf(dir),
      hc,
      r.runId,
      members,
      sizes,
      org.apache.hadoop.fs.Path(staging.toUri)
    )
    assert(!rr.skipped)
    def bytes(d: Path) =
      TestSupport.partFiles(d).map(p => p.getFileName.toString -> TestSupport.readGzLines(p))
    assertEquals(
      bytes(staging.resolve("blocks")),
      bytes(TestSupport.localPath(r.outputs("work/refined-blocks")))
    )
    assertEquals(
      bytes(staging.resolve("refined-blocks")),
      bytes(TestSupport.localPath(r.outputs("reports/refined-blocks")))
    )
    assert(Files.isDirectory(staging.resolve("blocks")))
    // level 2 through the job: at max 40 the 50-member level-1 group `alex placeholder` of the
    // common-name block is oversize and refines by its name-coauthor-v1 keys
    val s40 = dir.resolve("rerun-refine-40")
    val r40 = HadoopPipeline.refine(
      TestSupport.localConf(dir),
      hc.copy(maxBlockSize = 40),
      r.runId,
      members,
      sizes,
      org.apache.hadoop.fs.Path(s40.toUri)
    )
    val lines40 = TestSupport
      .partFiles(s40.resolve("refined-blocks"))
      .flatMap(TestSupport.readGzLines)
      .map(upickle.default.read[RefinedBlockReport](_))
    val c40 = lines40.find(_.blockKey == "name-surname-initial-v1:placeholder a").get
    assert(c40.level1Oversize >= 1 && c40.level2Groups >= 1, c40.toString)
    assert(c40.largestLevel1Group > 40 && c40.largestWrittenBlock <= 40, c40.toString)
    assert(c40.pairsNotEmittedLevel2 > 0, c40.toString)
    lines40.foreach(l =>
      assertEquals(
        l.pairsImplied,
        l.pairsEmittedLevel1 + l.pairsEmittedLevel2 + l.pairsEmittedChunk + l.pairsNotEmittedLevel1 +
          l.pairsNotEmittedLevel2 + l.pairsNotEmittedChunk,
        l.blockKey
      )
    )
    assert(r40.counter(RefineJob.Group, RefineJob.Level2Groups) > 0)
    val b40 = TestSupport
      .partFiles(s40.resolve("blocks"))
      .flatMap(TestSupport.readGzLines)
      .map(l => Json.parse[CandidateBlock](l).toOption.get)
    assert(b40.forall(_.members.size <= 40))
    // HX5 (R21 M1-NIT-4): the max-40 rerun reaches level-2 emission through the work blocks
    // (title-token-year-v1), not through the common-name mention block: the 50 mentions of its
    // oversize level-1 group `alex placeholder` share no name-coauthor-v1 key (50 level-2 groups
    // of 1 member each), so that block writes no level-2 block. Both are pinned exactly
    assertEquals(
      (c40.level2Groups, c40.largestLevel2Group, c40.level2Oversize, c40.pairsEmittedLevel2),
      (50L, 1L, 0L, 0L)
    )
    assertEquals(
      (c40.pairsNotEmittedLevel2, c40.pairsEmittedLevel1, c40.pairsNotEmittedLevel1),
      (1225L, 20L, 525L)
    )
    assert(!b40.exists(_.keyFunction == RefineKeys.CoauthorFunction))
    val syn40 = lines40.find(_.blockKey == "title-token-v1:synthetic").get
    assertEquals(
      (syn40.blockSize, syn40.level1Oversize, syn40.level2Groups, syn40.pairsEmittedLevel2),
      (90L, 1L, 20L, 60L)
    )
    val e2all = lines40.map(_.pairsEmittedLevel2).sum
    assert(e2all > 0L)
    assertEquals(r40.counter(RefineJob.Group, RefineJob.EmittedLevel2), e2all)
    assert(b40.exists(_.keyFunction == RefineKeys.TitleTokenYearFunction))
    // under another policy the job is skipped
    val other = HadoopPipeline.refine(
      TestSupport.localConf(dir),
      hc.copy(oversizeBlockPolicy = "chunk-sorted-v1"),
      r.runId,
      members,
      sizes,
      org.apache.hadoop.fs.Path(dir.resolve("never").toUri)
    )
    assert(other.skipped)
  }
}
