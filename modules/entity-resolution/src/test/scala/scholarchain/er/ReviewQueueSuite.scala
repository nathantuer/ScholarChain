package scholarchain.er

import java.io.{ByteArrayOutputStream, PrintStream}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.util.zip.GZIPOutputStream

import scala.jdk.CollectionConverters.*
import scala.util.Using

import scholarchain.core.model.*
import scholarchain.er.review.*
import scholarchain.er.review.synthetic.LegacySelection
import scholarchain.er.review.synthetic.SyntheticQueueFixtures.*

/**
 * Work order ER-E1: the review queue generator `er-review-queue-v1` (ER.md section 15). Synthetic
 * fixtures only; no label is read, written or inferred.
 */
class ReviewQueueSuite extends munit.FunSuite {

  private val tmp = FunFixture[Path](
    setup = _ => Files.createTempDirectory("er-e1-"),
    teardown = dir =>
      Using.resource(Files.walk(dir))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(p => Files.deleteIfExists(p))
      )
  )

  private lazy val W = world()
  private lazy val Q = ReviewQueue.build(W.index, W.decisions)

  private val Forbidden =
    Vector(
      "score",
      "confidence",
      "outcome",
      "decision",
      "path",
      "state",
      "rule",
      "reason",
      "feature",
      "band",
      "stratum",
      "strata",
      "policy",
      "threshold",
      "label"
    )

  private def keys(v: ujson.Value): Vector[String] = v match {
    case ujson.Obj(m) => m.keys.toVector ++ m.values.toVector.flatMap(keys)
    case ujson.Arr(xs) => xs.toVector.flatMap(keys)
    case _ => Vector.empty
  }

  private def strings(v: ujson.Value): Vector[String] = v match {
    case ujson.Obj(m) => m.values.toVector.flatMap(strings)
    case ujson.Arr(xs) => xs.toVector.flatMap(strings)
    case ujson.Str(s) => Vector(s)
    case _ => Vector.empty
  }

  // --- strata, quotas, determinism ---------------------------------------------------------------

  test("quotas: the documented strata sum to the target of 360, fill takes the rest (ER-F3)") {
    assertEquals(ReviewQueue.Target, 360)
    assertEquals(ReviewQueue.Strata.map(_.quota).sum, ReviewQueue.Target)
    assertEquals(ReviewQueue.Strata.last, Stratum(ReviewQueue.Fill, 75))
    assertEquals(ReviewQueue.Strata.map(_.name).distinct.size, ReviewQueue.Strata.size)
    assertEquals(ReviewQueue.Strata.count(_.name.startsWith("hard:")), 4)
  }

  test("ER-F3: a new target changes only the fill quota; the fixed quotas are as documented") {
    val fixed = (t: Int) => ReviewQueue.strataFor(t).filterNot(_.name == ReviewQueue.Fill)
    assertEquals(fixed(ReviewQueue.PreviousTarget), fixed(ReviewQueue.Target))
    assertEquals(fixed(ReviewQueue.Target).map(_.quota).sum, 285)
    assertEquals(
      fixed(ReviewQueue.Target).map(s => s.name -> s.quota),
      Vector(
        "hard:surname-initial-different-given" -> 30,
        "hard:dblp-suffix-differs" -> 30,
        "hard:same-name-cross-source" -> 30,
        "hard:work-title-similar-doi-differs" -> 30,
        "researcher|exact" -> 10,
        "researcher|deterministic" -> 10,
        "researcher|probabilistic-accepted" -> 20,
        "researcher|probabilistic-rejected" -> 20,
        "researcher|unresolved" -> 20,
        "researcher|llm-eligible" -> 15,
        "researcher|conflict" -> 15,
        "work|exact" -> 5,
        "work|deterministic" -> 10,
        "work|probabilistic-accepted" -> 10,
        "work|probabilistic-rejected" -> 10,
        "work|unresolved" -> 10,
        "work|llm-eligible" -> 5,
        "work|conflict" -> 5
      )
    )
    assertEquals(ReviewQueue.strataFor(ReviewQueue.PreviousTarget).last.quota, 15)
    // The hash domains are unchanged: the version string is kept (ER.md section 15.2).
    assertEquals(ReviewQueue.Version, "er-review-queue-v1")
  }

  test("ER-F3: the 300-item selection is a subset of the 360-item selection (synthetic)") {
    val worlds = Vector(
      W.index -> W.decisions,
      W.index -> Vector.empty,
      W.index -> W.decisions.zipWithIndex.collect { case (d, i) if i % 3 != 0 => d }, {
        val s = world(plain = 70, plainWorks = 0, hard = 0); s.index -> s.decisions
      }, {
        val s = world(plain = 900, plainWorks = 40, hard = 5); s.index -> s.decisions
      }, {
        // Sparse strata: shortfalls go to fill at both targets.
        val s = world(plain = 300, plainWorks = 6, hard = 2); s.index -> s.decisions
      }
    )
    worlds.foreach { (idx, ds) =>
      val small = ReviewQueue.build(idx, ds, ReviewQueue.PreviousTarget)
      val large = ReviewQueue.build(idx, ds)
      // The frozen pre-change code at 300 gives the same 300-item selection.
      assertEquals(
        small.items.map(i => LegacySelection.Item(i.itemId, i.candidateId, i.split, i.stratum)),
        LegacySelection.items(idx, ds, ReviewQueue.PreviousTarget)
      )
      val key =
        (i: QueueItem) => (i.itemId, i.candidateId, i.split, i.stratum, i.primary, i.band, i.row)
      val byId = large.items.map(i => i.itemId -> key(i)).toMap
      small.items.foreach(i => assertEquals(byId.get(i.itemId), Some(key(i)), i.itemId))
      assertEquals(large.items.size, math.min(ReviewQueue.Target, large.candidates))
      assertEquals(small.items.size, math.min(ReviewQueue.PreviousTarget, small.candidates))
      // Quota picks are identical; only fill grows, by the next-lowest leftover sampling hashes.
      val quota = (q: Queue) => q.items.filter(_.stratum != ReviewQueue.Fill).map(_.itemId).toSet
      assertEquals(quota(large), quota(small))
      val added = large.items.filterNot(i => small.items.exists(_.itemId == i.itemId))
      assert(added.forall(_.stratum == ReviewQueue.Fill), added.toString)
      val smallFill = small.items.filter(_.stratum == ReviewQueue.Fill)
      if (smallFill.nonEmpty && added.nonEmpty)
        assert(
          added.map(i => ReviewQueue.sampleHash(i.candidateId)).min >
            smallFill.map(i => ReviewQueue.sampleHash(i.candidateId)).max
        )
      // The cells (populations) are the same; sampled counts only grow.
      assertEquals(
        large.cells.map(c => (c.stratum, c.band, c.members)),
        small.cells.map(c => (c.stratum, c.band, c.members))
      )
      large.cells.zip(small.cells).foreach((l, s) => assert(l.sampled >= s.sampled, l.toString))
    }
  }

  test("quotas: every stratum takes min(quota, available) and the queue has 360 items") {
    assertEquals(Q.items.size, ReviewQueue.Target)
    Q.strata.filterNot(_.name == ReviewQueue.Fill).foreach { s =>
      assertEquals(s.sampled, math.min(s.quota, s.available), s.toString)
    }
    assertEquals(Q.strata.map(_.sampled).sum, ReviewQueue.Target)
    assertEquals(Q.items.map(_.candidateId).distinct.size, ReviewQueue.Target, "no candidate twice")
  }

  test("quotas: a short stratum gives its shortfall to fill") {
    val small = world(plain = 70, plainWorks = 0, hard = 0)
    val q = ReviewQueue.build(small.index, small.decisions)
    assertEquals(q.items.size, 70, "fewer candidates than the target: all are taken once")
    val fill = q.strata.find(_.name == ReviewQueue.Fill).get
    assertEquals(
      fill.sampled,
      70 - q.strata.filterNot(_.name == ReviewQueue.Fill).map(_.sampled).sum
    )
  }

  test("determinism: two builds give byte-identical files") {
    val q2 = ReviewQueue.build(W.index, W.decisions)
    assertEquals(QueueRun.render(q2), QueueRun.render(Q))
  }

  test("determinism: input order of candidates and decisions does not matter") {
    val rev = W.copy(candidates = W.candidates.reverse, decisions = W.decisions.reverse)
    assertEquals(QueueRun.render(ReviewQueue.build(rev.index, rev.decisions)), QueueRun.render(Q))
  }

  test("sampling: within a stratum, items are the lowest sha256(version, candidate ID) per band") {
    val h = ReviewQueue.sampleHash("mc1:x")
    assertEquals(h, ReviewQueue.sha256Hex(s"${ReviewQueue.Version}\nmc1:x"))
    // Exact researcher pairs exist in all four bands; the 10 picks cover more than one band.
    val exact = Q.items.filter(_.stratum == "researcher|exact").map(_.candidateId).toSet
    val bands = W.decisions
      .filter(d =>
        W.candidates.exists(c => exact.contains(c.candidateId) && c.leftId == d.sourceId)
      )
      .map(ReviewQueue.bandOf)
      .distinct
    assert(bands.size >= 3, bands.toString)
  }

  test("sampling: a candidate without a decision enters only through fill") {
    val noDecisions = ReviewQueue.build(W.index, Vector.empty)
    assert(
      noDecisions.items.forall(i => i.stratum == ReviewQueue.Fill || i.stratum.startsWith("hard:"))
    )
    assertEquals(noDecisions.items.size, ReviewQueue.Target)
  }

  // --- split -----------------------------------------------------------------------------------

  test("split: frozen per candidate ID, kept only in sealed/strata.jsonl (O21 Q2)") {
    val strata = QueueRun.render(Q).toMap.apply("sealed/strata.jsonl").linesIterator.toVector
    assertEquals(strata.size, Q.items.size)
    Q.items.zip(strata).foreach { (i, line) =>
      assertEquals(i.split, ReviewQueue.splitOf(i.candidateId))
      assert(!i.row.obj.contains("split"), i.row.toString)
      val s = ujson.read(line)
      assertEquals(s("itemId").str, i.itemId)
      assertEquals(s("split").str, i.split)
      assertEquals(s("stratum").str, i.stratum)
      assertEquals(s("band").str, i.band)
      assertEquals(s("primary").str, i.primary)
    }
    assert(Q.items.map(_.split).toSet.subsetOf(Set("dev", "test")))
  }

  // --- ER-E2aR MAJOR-1 (H19 Q1 option (ii)): sampling cells ------------------------------------

  test("H20 Q1: (primary stratum, band) cells partition the candidates; no single fill cell") {
    assert(!Q.cells.exists(_.stratum == ReviewQueue.Fill))
    Q.cells.foreach(c => assertEquals(c.available, c.members, c.toString))
    Q.cells.foreach(c => assert(c.sampled <= c.available, c.toString))
    assertEquals(Q.cells.map(c => (c.stratum, c.band)).distinct.size, Q.cells.size)
    assertEquals(Q.cells.map(_.available).sum, Q.candidates)
    assertEquals(Q.cells.map(_.sampled).sum, Q.items.size)
    // Every quota stratum's cells hold exactly its members.
    Q.strata.filterNot(_.name == ReviewQueue.Fill).foreach { s =>
      assertEquals(Q.cells.filter(_.stratum == s.name).map(_.members).sum, s.available, s.name)
    }
    // Item cells (primary, band) match the recorded cells; fill items count in their own cell.
    val byCell = Q.items.groupBy(i => (i.primary, i.band)).map((k, v) => k -> v.size)
    Q.cells.foreach(c => assertEquals(byCell.getOrElse((c.stratum, c.band), 0), c.sampled))
    val fill = Q.items.filter(_.stratum == ReviewQueue.Fill)
    assert(fill.nonEmpty)
    assert(fill.forall(i => i.primary != ReviewQueue.Fill && ReviewQueue.Bands.contains(i.band)))
    Q.items
      .filter(_.stratum != ReviewQueue.Fill)
      .foreach(i => assertEquals(i.primary, i.stratum, i.toString))
  }

  test("H20 Q1: undecided candidates form band-none cells, which hold no decided candidate") {
    // SYNTHETIC: every fourth decision dropped.
    val ds = W.decisions.zipWithIndex.collect { case (d, i) if i % 4 != 0 => d }
    val q = ReviewQueue.build(W.index, ds)
    val none = q.cells.filter(_.band == ReviewQueue.NoBand)
    assert(none.exists(_.stratum == "researcher|undecided"), none.toString)
    assert(none.exists(_.stratum == "work|undecided"), none.toString)
    val joined = ReviewQueue.join(W.index, ds).fold(e => fail(e), identity)
    assertEquals(none.map(_.available).sum, q.candidates - joined.size)
    assertEquals(q.cells.map(_.available).sum, q.candidates)
    q.items
      .filter(i => !joined.contains(i.candidateId))
      .foreach(i => assertEquals(i.band, ReviewQueue.NoBand, i.toString))
  }

  test("H20 Q1: selection, item IDs, order, split and reasons equal the pre-ER-E2aR2 generator") {
    // LegacySelection is a frozen copy of the earlier selection code; the expected values are
    // computed by it from the same inputs, not written by hand.
    val worlds = Vector(
      W.index -> W.decisions,
      W.index -> Vector.empty,
      W.index -> W.decisions.zipWithIndex.collect { case (d, i) if i % 3 != 0 => d }, {
        val s = world(plain = 70, plainWorks = 0, hard = 0); s.index -> s.decisions
      }, {
        val s = world(plain = 900, plainWorks = 40, hard = 5); s.index -> s.decisions
      }
    )
    worlds.foreach { (idx, ds) =>
      val expected = LegacySelection.items(idx, ds)
      val got = ReviewQueue.build(idx, ds).items
      assertEquals(
        got.map(i => LegacySelection.Item(i.itemId, i.candidateId, i.split, i.stratum)),
        expected
      )
    }
    assertEquals(ReviewQueue.Target, 360)
    assertEquals(ReviewQueue.Strata.map(_.quota).sum, 360)
  }

  test("MAJOR-1: item IDs and order carry no stratum or band (the cells change neither)") {
    Q.items.foreach(i => assertEquals(i.itemId, ReviewQueue.itemIdOf(i.candidateId)))
    assertEquals(Q.items.map(_.itemId), Q.items.map(_.itemId).sorted)
  }

  test("O21 Q1/Q2: no labeler file contains split, a stratum or a sealed name") {
    val files = QueueRun.render(Q)
    assertEquals(
      files.map(_._1).sorted,
      Vector(
        "labeler/labels-template.csv",
        "labeler/queue.csv",
        "labeler/queue.jsonl",
        "sealed/strata.jsonl"
      )
    )
    val stratumNames = ReviewQueue.Strata.map(_.name).filterNot(_ == ReviewQueue.Fill)
    files.filter(_._1.startsWith("labeler/")).foreach { (name, text) =>
      assert(!text.contains("split"), name)
      assert(!text.contains("stratum") && !text.contains("strata"), name)
      stratumNames.foreach(s => assert(!text.contains(s), s"$name: $s"))
      assert(!text.contains("\"dev\"") && !text.contains("\"test\""), name)
      // MINOR-A (O22 Q1): no candidate ID, in name or value, in any labeler file.
      assert(!text.contains("candidateId") && !text.contains("candidateSourceRecordIds"), name)
      Q.items.foreach(i => assert(!text.contains(i.candidateId), s"$name: ${i.candidateId}"))
    }
    assert(!Evidence.RowKeys.contains("candidateId"))
    assert(!Evidence.CsvHeader.exists(h => h.startsWith("candidate") && h != "candidateKind"))
  }

  // --- item order (MAJOR-1) ------------------------------------------------------------------

  private def pearson(xs: Vector[Double], ys: Vector[Double]): Double = {
    val (mx, my) = (xs.sum / xs.size, ys.sum / ys.size)
    val cov = xs.zip(ys).map((x, y) => (x - mx) * (y - my)).sum
    val sx = math.sqrt(xs.map(x => (x - mx) * (x - mx)).sum)
    val sy = math.sqrt(ys.map(y => (y - my) * (y - my)).sum)
    cov / (sx * sy)
  }

  /** Correlation of queue position with the item's inclusion probability (sampled/available). */
  private def orderLeak(items: Vector[QueueItem]): Double = {
    val p = Q.strata.map(s => s.name -> s.sampled.toDouble / math.max(1, s.available)).toMap
    pearson(items.indices.map(_.toDouble).toVector, items.map(i => p(i.stratum)))
  }

  test("MAJOR-1: the item ID and order come from a hash separate from the sampling hash") {
    Q.items.foreach { i =>
      assertEquals(i.itemId, "rq1:" + ReviewQueue.itemHash(i.candidateId).take(24))
      assert(!ReviewQueue.sampleHash(i.candidateId).startsWith(i.itemId.drop(4)))
    }
    assertEquals(Q.items.map(_.itemId), Q.items.map(_.itemId).sorted)
    val bySampling = Q.items.sortBy(i => ReviewQueue.sampleHash(i.candidateId))
    assertNotEquals(Q.items.map(_.candidateId), bySampling.map(_.candidateId))
    val samplingRank = bySampling.map(_.candidateId).zipWithIndex.toMap
    val r = pearson(
      Q.items.indices.map(_.toDouble).toVector,
      Q.items.map(i => samplingRank(i.candidateId).toDouble)
    )
    assert(math.abs(r) < 0.2, s"position vs sampling rank r = $r")
  }

  test("MAJOR-1: the order does not correlate with stratum size (unequal synthetic strata)") {
    val sizes = Q.strata.filter(_.sampled > 0).map(s => s.available.toDouble / s.sampled)
    assert(sizes.max / sizes.min > 5, s"strata are unequal: $sizes")
    // Control: the old order (by sampling hash) leaks; the item-hash order does not.
    val old = orderLeak(Q.items.sortBy(i => ReviewQueue.sampleHash(i.candidateId)))
    assert(old > 0.3, s"control: the sampling-hash order leaks, r = $old")
    val now = orderLeak(Q.items)
    assert(math.abs(now) < 0.2, s"queue order vs inclusion probability r = $now")
    // The first 60 items are not drawn mostly from the plentiful strata.
    val plentiful = Q.strata.filter(s => s.available > 3 * s.quota).map(_.name).toSet
    val share = Q.items.count(i => plentiful.contains(i.stratum)).toDouble / Q.items.size
    val head = Q.items.take(60).count(i => plentiful.contains(i.stratum)).toDouble / 60
    assert(head < share + 0.2, s"head share $head vs overall $share")
  }

  test("split: about 30% dev over 5000 synthetic IDs") {
    val dev = (0 until 5000).count(i => ReviewQueue.splitOf(f"mc1:s$i%06d") == "dev")
    assert(dev > 1300 && dev < 1700, s"dev = $dev")
  }

  test("split: independent of decisions (and so of any label)") {
    val flipped = W.decisions.map(d =>
      d.copy(decision =
        if (d.decision == MatchOutcome.Accepted) MatchOutcome.Rejected else MatchOutcome.Accepted
      )
    )
    val q2 = ReviewQueue.build(W.index, flipped)
    val common = q2.items.map(_.candidateId).toSet.intersect(Q.items.map(_.candidateId).toSet)
    assert(common.nonEmpty)
    val s1 = Q.items.map(i => i.candidateId -> i.split).toMap
    q2.items
      .filter(i => common.contains(i.candidateId))
      .foreach(i => assertEquals(i.split, s1(i.candidateId)))
  }

  // --- blinding --------------------------------------------------------------------------------

  test("blinding: no row key names a score, outcome, path, state or confidence") {
    Q.items.foreach { i =>
      keys(i.row).foreach { k =>
        val lk = k.toLowerCase(java.util.Locale.ROOT)
        Forbidden.foreach(f => assert(!lk.contains(f), s"forbidden key $k"))
      }
    }
  }

  test("blinding: no row value carries a rule, reason code, outcome or stratum") {
    val words = Vector(
      "path:",
      "LLM_ELIGIBLE",
      "ACCEPTED",
      "REJECTED",
      "UNRESOLVED",
      "CONFLICT",
      "hard:",
      "researcher|",
      "work|",
      "synthetic-policy"
    )
    Q.items.foreach(i => strings(i.row).foreach(s => words.foreach(w => assert(!s.contains(w), s))))
  }

  test("blinding: the CSV header and the template header name no forbidden field") {
    // The template header names the label columns the human fills; it carries no other field.
    assertEquals(
      QueueRun.TemplateHeader,
      Vector("itemId", "label", "labelerInitials", "labelDate", "note")
    )
    Evidence.CsvHeader.foreach { h =>
      Forbidden.foreach(f => assert(!h.toLowerCase(java.util.Locale.ROOT).contains(f), h))
      assert(!h.toLowerCase(java.util.Locale.ROOT).contains("split"), h)
    }
    val jsonl = QueueRun.render(Q).toMap.apply("labeler/queue.jsonl")
    assert(!jsonl.contains("stratum") && !jsonl.contains("\"score\""))
  }

  // --- traceability and evidence ----------------------------------------------------------------

  test("traceability: sealed/strata.jsonl cites each mc1:; rows cite both source records") {
    val byId = W.candidates.map(c => c.candidateId -> c).toMap
    val strata = QueueRun.render(Q).toMap.apply("sealed/strata.jsonl").linesIterator.toVector
    Q.items.zip(strata).foreach { (i, line) =>
      val c = byId(i.candidateId)
      assert(i.candidateId.startsWith("mc1:"))
      val s = ujson.read(line)
      assertEquals(s("candidateId").str, c.candidateId)
      assertEquals(
        s("candidateSourceRecordIds").arr.map(_.str).toVector,
        c.provenance.sourceRecordIds
      )
      assert(!i.row.obj.contains("candidateId"), i.row.toString)
      assert(!i.row.obj.contains("candidateSourceRecordIds"), i.row.toString)
      assertEquals(i.row("left")("entityId").str, c.leftId)
      assertEquals(i.row("right")("entityId").str, c.rightId)
      assert(i.row("left")("sourceRecordIds").arr.nonEmpty, i.row.toString)
      assert(i.row("right")("sourceRecordIds").arr.nonEmpty, i.row.toString)
      assertEquals(i.itemId, ReviewQueue.itemIdOf(c.candidateId))
    }
  }

  test("evidence: a mention side shows its work, position, coauthors, affiliations and URLs") {
    val a = mention("am-e-a", "Ada Example")
    val b =
      mention("am-e-b", "Ada Example", SourceType.OpenAlex, orcid = Some("0000-0002-1825-0097"))
    val co = mention("am-e-c", "Bob Coauthor")
    val w = work("conf/syn/E1", "Evidence Paper", Some("10.9999/ev"), authors = Vector(a, co))
    val auth = MentionAuthorship(
      a.mentionId,
      1,
      sw(w),
      SourceType.Dblp,
      "conf/syn/E1",
      "work:x",
      2,
      2,
      Some(2024),
      prov(SourceType.Dblp)
    )
    val attr = SourceMentionAttributes(
      a.mentionId,
      1,
      SourceType.Dblp,
      "conf/syn/E1",
      2,
      "work:x",
      None,
      None,
      None,
      None,
      Vector("Synthetic Institute"),
      None,
      prov(SourceType.Dblp)
    )
    val c = cand("mc1:ev", MatchCandidateKind.MentionMention, a.mentionId, b.mentionId)
    val wd = World(Vector(c), Vector(a, b, co), Vector(w), Vector.empty, Vector(auth), Vector(attr))
    val row = ReviewQueue.build(wd.index, Vector.empty).items.head.row
    val l = row("left")
    assertEquals(l("title").str, "Evidence Paper")
    assertEquals(l("mentionWork").str, sw(w))
    assertEquals(l("mentionPosition").num, 2.0)
    assertEquals(l("mentionTeamSize").num, 2.0, "NIT-3: team size beside the 1-based position")
    assertEquals(l("year").num, 2024.0)
    assertEquals(l("coauthors").arr.map(_.str).toVector, Vector("Bob Coauthor"))
    assertEquals(l("affiliations").arr.map(_.str).toVector, Vector("Synthetic Institute"))
    assert(l("urls").arr.map(_.str).toSet.contains("https://dblp.org/rec/conf/syn/E1"), l.toString)
    assert(l("urls").arr.map(_.str).toSet.contains("https://doi.org/10.9999/ev"), l.toString)
    assertEquals(l("namesAsWritten").arr.map(_.str).toVector, Vector("Ada Example"))
    assertEquals(row("right")("source").str, "OPENALEX")
    assert(row("right")("urls").arr.map(_.str).contains("https://orcid.org/0000-0002-1825-0097"))
    // NIT-g: the team size is the authorship's authorCount where present, not the shown authors.
    val wd5 = wd.copy(authorships = Vector(auth.copy(authorCount = 5)))
    val row5 = ReviewQueue.build(wd5.index, Vector.empty).items.head.row
    assertEquals(row5("left")("mentionTeamSize").num, 5.0)
    assertEquals(row5("left")("mentionPosition").num, 2.0)
  }

  test("evidence: work sides show DOI and OpenAlex URLs; a person-record side its ORCID page") {
    val l = work("conf/syn/K1", "A Work", Some("10.9999/k1"))
    val r = work("W77", "A Work", Some("10.9999/k1"), SourceType.OpenAlex)
    val c1 = cand("mc1:k1", MatchCandidateKind.WorkWork, sw(l), sw(r))
    val m = mention("am-k-a", "Kim Example")
    val c2 =
      cand("mc1:k2", MatchCandidateKind.MentionPersonRecord, m.mentionId, "0000-0002-1825-0097")
    val wd = World(Vector(c1, c2), Vector(m), Vector(l, r), Vector.empty)
    val rows =
      ReviewQueue.build(wd.index, Vector.empty).items.map(i => i.candidateId -> i.row).toMap
    val wr = rows("mc1:k1")("right")
    assert(
      wr("urls").arr.map(_.str).toSet == Set(
        "https://openalex.org/W77",
        "https://doi.org/10.9999/k1"
      ),
      wr.toString
    )
    assertEquals(rows("mc1:k1")("kind").str, "work")
    val pr = rows("mc1:k2")("right")
    assertEquals(pr("entityType").str, "person-record")
    assert(pr("urls").arr.map(_.str).contains("https://orcid.org/0000-0002-1825-0097"), pr.toString)
  }

  // --- hard-case strata --------------------------------------------------------------------------

  test("hard: different DBLP homonym suffixes") {
    val d = Some(SourceType.Dblp)
    assertEquals(
      ReviewQueue.hardNames("Wei Wang 0001", d, "Wei Wang 0002", d),
      Some(ReviewQueue.HardDblpSuffix)
    )
    assertEquals(
      ReviewQueue.hardNames("Wei Wang 0001", d, "Wei Wang", d),
      Some(ReviewQueue.HardDblpSuffix)
    )
    assertEquals(ReviewQueue.hardNames("Wei Wang 0001", d, "Wei Wang 0001", d), None)
    assertEquals(ReviewQueue.splitSuffix("Wei Wang 0003"), ("Wei Wang", Some("0003")))
  }

  test("hard: same surname and initial, different full given names") {
    val d = Some(SourceType.Dblp)
    assertEquals(
      ReviewQueue.hardNames("Wei Li", d, "Wen Li", d),
      Some(ReviewQueue.HardSurnameInitial)
    )
    assertEquals(
      ReviewQueue.hardNames("W. Li", d, "Wen Li", d),
      None,
      "an initial alone is not a full name"
    )
    assertEquals(ReviewQueue.hardNames("Wei Li", d, "Wei Li", d), None)
    assertEquals(ReviewQueue.hardNames("Wei Li", d, "Ann Li", d), None)
  }

  test("hard: the same name across sources, accents folded") {
    val acute = s"Jos${cp(0xe9)} Garc${cp(0xed)}a"
    assertEquals(
      ReviewQueue.hardNames(acute, Some(SourceType.Dblp), "Jose Garcia", Some(SourceType.OpenAlex)),
      Some(ReviewQueue.HardCrossSource)
    )
    assertEquals(
      ReviewQueue
        .hardNames("Jose Garcia", Some(SourceType.Dblp), "Jose Garcia", Some(SourceType.Dblp)),
      None
    )
  }

  test("hard: work pairs with a high title similarity and different DOIs") {
    val a = work("conf/syn/T1", "Learning Graphs at Scale", Some("10.9999/x"))
    val b = work("conf/syn/T2", "Learning graphs at scale.", Some("10.9999/y"))
    assertEquals(ReviewQueue.hardWorks(a, b), Some(ReviewQueue.HardWorkTitleDoi))
    assertEquals(
      ReviewQueue.hardWorks(a, b.copy(doi = Some("10.9999/X"))),
      None,
      "DOI case is ignored"
    )
    assertEquals(ReviewQueue.hardWorks(a, b.copy(title = "Something Else Entirely")), None)
    assertEquals(ReviewQueue.hardWorks(a, b.copy(doi = None)), None)
  }

  test("hard: every hard-case stratum is filled to its quota on the synthetic world") {
    val hard = Q.strata.filter(_.name.startsWith("hard:"))
    assertEquals(hard.size, 4)
    hard.foreach(s => assertEquals((s.available, s.sampled), (40, 30), s.toString))
  }

  // --- CSV and template ------------------------------------------------------------------------

  test("CSV: round trip with commas, quotes, newlines and non-ASCII") {
    val tricky = Vector(
      Vector(
        "a,b",
        "say \"hi\"",
        "line1\nline2",
        s"M${cp(0xfc)}ller ${cp(0x738b)}${cp(0x4f1f)}",
        ""
      ),
      Vector("crlf\r\ninside", "\"", ",", s"${cp(0x1f600)}", "x")
    )
    assertEquals(Csv.parse(Csv.write(tricky)), tricky)
    assert(Csv.write(tricky).startsWith("\"a,b\""))
  }

  test("CSV: queue.csv parses back to the row cells, UTF-8, one row per item") {
    val f = QueueRun.render(Q).toMap
    val rows = Csv.parse(f("labeler/queue.csv"))
    assertEquals(rows.head, Evidence.CsvHeader)
    assertEquals(rows.tail, Q.items.map(i => Evidence.csvRow(i.row).map(Csv.neutralize)))
    assertEquals(f("labeler/queue.jsonl").linesIterator.size, Q.items.size)
  }

  test("MINOR-2: queue.csv neutralizes formula cells with a leading quote; queue.jsonl does not") {
    Vector("=1+1", "+x", "-x", "@x", "\tx", "\rx").foreach { s =>
      assertEquals(Csv.neutralize(s), "'" + s, s)
    }
    Vector("", "x=1", "Ada", "'x", "10.9999/a").foreach(s => assertEquals(Csv.neutralize(s), s))
    val a = mention("am-f-a", "=HYPERLINK(1)")
    val b = mention("am-f-b", "-Ada Example", SourceType.OpenAlex)
    val wd = World(
      Vector(cand("mc1:f", MatchCandidateKind.MentionMention, a.mentionId, b.mentionId)),
      Vector(a, b),
      Vector.empty,
      Vector.empty
    )
    val f = QueueRun.render(ReviewQueue.build(wd.index, Vector.empty)).toMap
    val rows = Csv.parse(f("labeler/queue.csv"))
    val col = (h: String) => rows.head.indexOf(h)
    assertEquals(rows(1)(col("left.namesAsWritten")), "'=HYPERLINK(1)")
    assertEquals(rows(1)(col("right.namesAsWritten")), "'-Ada Example")
    val j = ujson.read(f("labeler/queue.jsonl").linesIterator.next())
    assertEquals(j("left")("namesAsWritten")(0).str, "=HYPERLINK(1)")
    assertEquals(j("right")("namesAsWritten")(0).str, "-Ada Example")
  }

  test("NIT-6: Csv.parse is strict") {
    Vector("\"a\"x\r\n", "a\"b\r\n", "\"open\r\n", "a\rb\r\n", "a,b\r\nc\r\n").foreach { bad =>
      intercept[IllegalArgumentException](Csv.parse(bad))
    }
    assertEquals(Csv.parse("a,\"b\"\nc,d"), Vector(Vector("a", "b"), Vector("c", "d")))
    assertEquals(Csv.parse("a,\r\n"), Vector(Vector("a", "")))
  }

  test("NIT-2: DOI URLs are percent-encoded") {
    assertEquals(Evidence.doiUrl("10.9999/ev"), "https://doi.org/10.9999/ev")
    assertEquals(
      Evidence.doiUrl("10.1002/(SICI)1097#x y"),
      "https://doi.org/10.1002/%28SICI%291097%23x%20y"
    )
    assertEquals(Evidence.doiUrl(s"10.1/${cp(0xe9)}"), "https://doi.org/10.1/%C3%A9")
    assertEquals(
      Evidence.identifierUrls(Vector("doi:10.1/a?b")),
      Vector("https://doi.org/10.1/a%3Fb")
    )
  }

  test("template: headers plus item IDs, no split; the label columns are blank") {
    val t = Csv.parse(QueueRun.render(Q).toMap.apply("labeler/labels-template.csv"))
    assertEquals(t.head, QueueRun.TemplateHeader)
    assertEquals(t.tail.map(_(0)), Q.items.map(_.itemId))
    val labelCol = QueueRun.TemplateHeader.indexOf("label")
    assert(t.tail.forall(r => r.drop(1).forall(_.isEmpty) && r(labelCol).isEmpty))
  }

  // --- join (NIT-5) and warnings (MINOR-4) ---------------------------------------------------

  test("NIT-5: decisions join by the cited candidate ID; two decisions for one candidate fail") {
    val a = mention("am-j-a", "Ann Join")
    val b = mention("am-j-b", "Ann Join")
    val c = cand("mc1:j", MatchCandidateKind.MentionMention, a.mentionId, b.mentionId)
    val wd = World(Vector(c), Vector(a, b), Vector.empty, Vector.empty)
    // Cites the candidate ID but names other sides: joined by candidate ID.
    val byId = decision("x", "y", "path:probabilistic", MatchOutcome.Rejected, 0.1)
    val cited = byId.copy(provenance = byId.provenance.copy(sourceRecordIds = Vector("mc1:j")))
    val q = ReviewQueue.buildChecked(wd.index, Vector(cited)).fold(fail(_), identity)
    assertEquals(q.joined, 1)
    val d1 = decision(a.mentionId, b.mentionId, "path:probabilistic", MatchOutcome.Rejected, 0.1)
    val d2 = decision(b.mentionId, a.mentionId, "path:probabilistic", MatchOutcome.Accepted, 0.9)
    val r = ReviewQueue.buildChecked(wd.index, Vector(d1, d2))
    assert(r.swap.exists(_.contains("mc1:j")), r.toString)
    intercept[IllegalArgumentException](ReviewQueue.build(wd.index, Vector(d1, d2)))
  }

  test("MINOR-4: fewer than 200 test items gives a warning; the target stays 360") {
    val small = world(plain = 70, plainWorks = 0, hard = 0)
    val q = ReviewQueue.build(small.index, small.decisions)
    assert(q.testItems < 200)
    assert(ReviewQueue.warnings(q).exists(_.contains("fewer than 200")), ReviewQueue.warnings(q))
    assertEquals(ReviewQueue.warnings(Q).nonEmpty, Q.testItems < 200)
    assertEquals(ReviewQueue.Target, 360)
  }

  // --- writing and the runner ------------------------------------------------------------------

  tmp.test("write: never under a labels path, in any case; nothing is created") { root =>
    Vector("gold-set/labels/q", "labels", "x/LABELS/y", "a/Labels").foreach { rel =>
      val out = root.resolve(rel)
      assertEquals(QueueRun.write(Q, out, ujson.Obj()).swap.toOption.map(_._1), Some(3), rel)
      assert(!Files.exists(out), rel)
    }
    assert(!QueueRun.underLabels(root.resolve("gold-set/queue")))
  }

  private def created(root: Path): Vector[Path] =
    Using.resource(Files.walk(root))(_.iterator().asScala.toVector).filterNot(_ == root)

  tmp.test("MINOR-1: '..' and non-ASCII outputs under a temporary root are refused; none created") {
    root =>
      val refused = Vector(
        root.resolve("labels/../q"),
        root.resolve("x/LaBeLs/../../q"),
        root.resolve("gold-set/labels/er-e1r-q"),
        root.resolve("er-e1r-tmp/../labels"),
        root.resolve(s"label${cp(0x17f)}"),
        root.resolve(s"q-${cp(0xe9)}")
      )
      refused.foreach { out =>
        assertEquals(QueueRun.write(Q, out, ujson.Obj()).swap.toOption.map(_._1), Some(3), out)
        assertEquals(exec(args(root, out))._1, 3, out.toString)
      }
      assertEquals(created(root), Vector.empty)
  }

  test("MINOR-C: relative labels outputs are refused by safeOutput alone, which writes nothing") {
    // Only the pure check runs on relative paths: no write or runner call is made with them, so a
    // regression cannot create anything outside a temporary directory.
    Vector("gold-set/labels/er-e1r-q", "er-e1r-tmp/../labels", "a/LABELS", "labels").foreach { s =>
      val p = java.nio.file.Paths.get(s)
      assert(!p.isAbsolute, s)
      assert(QueueRun.safeOutput(p).isLeft, s)
    }
  }

  tmp.test("MINOR-C: relative paths resolved against a temporary base are refused; none created") {
    root =>
      Vector("gold-set/labels/er-e1r-q", "er-e1r-tmp/../labels", "x/Labels/y").foreach { s =>
        val out = root.resolve(java.nio.file.Paths.get(s))
        assertEquals(QueueRun.write(Q, out, ujson.Obj()).swap.toOption.map(_._1), Some(3), s)
      }
      assertEquals(created(root), Vector.empty)
  }

  tmp.test("NIT-c: an output through a symbolic link to a labels directory is refused (exit 3)") {
    root =>
      val labels = Files.createDirectory(root.resolve("labels"))
      val link = Files.createSymbolicLink(root.resolve("innocent"), labels)
      val out = link.resolve("q")
      assert(!QueueRun.underLabels(out), "the raw and normalized paths have no labels segment")
      assert(QueueRun.safeOutput(out).swap.exists(_.contains("real path")), out.toString)
      assertEquals(QueueRun.write(Q, out, ujson.Obj()).swap.toOption.map(_._1), Some(3))
      assertEquals(exec(args(root, out))._1, 3)
      assertEquals(created(labels), Vector.empty)
  }

  tmp.test("NIT-d: an existing empty output directory is replaced by the rename; no temp is left") {
    root =>
      val out = Files.createDirectory(root.resolve("empty-out"))
      val files = QueueRun.write(Q, out, ujson.Obj()).fold(e => fail(e._2), identity)
      assert(files.forall(_.startsWith(out)), files.toString)
      assert(Files.isRegularFile(out.resolve(QueueRun.ManifestPath)))
      assertEquals(created(root).filter(_.getParent == root), Vector(out))
  }

  tmp.test("MINOR-1: the normalized path is the one written; the raw '..' parent is not created") {
    root =>
      val files =
        QueueRun.write(Q, root.resolve("a/../ok"), ujson.Obj()).fold(e => fail(e._2), identity)
      assert(files.forall(_.startsWith(root.resolve("ok"))), files.toString)
      assert(!Files.exists(root.resolve("a")))
      assertEquals(
        QueueRun.safeOutput(root.resolve("a/../ok")),
        Right(root.resolve("ok").toAbsolutePath)
      )
  }

  tmp.test("write: refuses a non-empty output; labeler/ and sealed/ files with matching sha256s") {
    root =>
      val out = root.resolve("queue-out")
      val files = QueueRun
        .write(Q, out, ujson.Obj("synthetic" -> true), Vector("w1"))
        .fold(e => fail(e._2), identity)
      assertEquals(
        files.map(out.relativize(_).toString).sorted,
        Vector(
          "labeler/labels-template.csv",
          "labeler/queue.csv",
          "labeler/queue.jsonl",
          "sealed/queue-manifest.json",
          "sealed/strata.jsonl"
        )
      )
      // NIT-4: the temporary directory is gone after the rename.
      assertEquals(created(root).filter(_.getParent == root), Vector(out))
      val m = ujson.read(Files.readString(out.resolve(QueueRun.ManifestPath)))
      assertEquals(m("warnings").arr.map(_.str).toVector, Vector("w1"))
      m("files").obj.foreach { (name, sha) =>
        val bytes = Files.readAllBytes(out.resolve(name))
        val got = java.security.MessageDigest
          .getInstance("SHA-256")
          .digest(bytes)
          .map(b => f"${b & 0xff}%02x")
          .mkString
        assertEquals(got, sha.str, name)
      }
      assertEquals(m("items").num, 360.0)
      assertEquals(m("target").num, 360.0)
      assertEquals(m("splitCounts")("dev").num + m("splitCounts")("test").num, 360.0)
      assertEquals(QueueRun.write(Q, out, ujson.Obj()).swap.toOption.map(_._1), Some(3))
      // Every written path stays inside the output directory.
      Using
        .resource(Files.walk(root))(_.iterator().asScala.toVector)
        .filter(Files.isRegularFile(_))
        .foreach { p =>
          assert(p.startsWith(out), p.toString)
        }
  }

  private def exec(as: Seq[String]): (Int, String, String) = {
    val o = new ByteArrayOutputStream()
    val e = new ByteArrayOutputStream()
    val c = QueueRun.execute(as, new PrintStream(o, true), new PrintStream(e, true))
    (c, o.toString(StandardCharsets.UTF_8), e.toString(StandardCharsets.UTF_8))
  }

  private def args(root: Path, out: Path): Seq[String] = Seq(
    "--curated-root",
    root.resolve("curated-root").toString,
    "--hadoop-run",
    Fixtures.HadoopRun,
    "--resolution-run",
    root.resolve("run").toString,
    "--output",
    out.toString
  )

  tmp.test("MINOR-2: a link to a non-ASCII real directory is refused (exit 3); none created") {
    root =>
      // The non-ASCII name is built from a code point (U+00E9), never typed as an escape.
      val odd = Files.createDirectory(root.resolve("caf" + new String(Character.toChars(0xe9))))
      val link = Files.createSymbolicLink(root.resolve("plain"), odd)
      val out = link.resolve("q")
      assert(QueueRun.printableAscii(out.toString))
      assert(QueueRun.safeOutput(out).swap.exists(_.contains("real path must be printable ASCII")))
      val (c, _, e) = exec(args(root, out))
      assertEquals(c, 3, e)
      assertEquals(created(odd), Vector.empty)
  }

  tmp.test("MINOR-2: a non-empty output with unreadable inputs is exit 3, not 1") { root =>
    val full = Files.createDirectories(root.resolve("full"))
    Files.writeString(full.resolve("x"), "x")
    assert(!Files.exists(root.resolve("curated-root")))
    val (c, _, e) = exec(args(root, full))
    assertEquals(c, 3, e)
    assert(e.contains("not an empty directory"), e)
  }

  tmp.test("runner: exit 2 on usage errors") { root =>
    assertEquals(exec(Seq.empty)._1, 2)
    assertEquals(exec(args(root, root.resolve("o")) ++ Seq("--extra", "x"))._1, 2)
    assertEquals(exec(args(root, root.resolve("o")).take(6))._1, 2)
    assertEquals(exec(args(root, root.resolve("o")) ++ Seq("--output", "y"))._1, 2)
  }

  tmp.test("runner: exit 3 for a labels output; exit 1 without a resolution run manifest") { root =>
    val (c3, _, e3) = exec(args(root, root.resolve("gold-set/labels/out")))
    assertEquals(c3, 3, e3)
    assert(!Files.exists(root.resolve("gold-set")))
    val (c1, _, e1) = exec(args(root, root.resolve("o")))
    assertEquals(c1, 1, e1)
    assert(e1.contains("run-manifest.json"), e1)
    assert(!Files.exists(root.resolve("o")))
  }

  private val PartRel = "resolved-decisions/part-00000.jsonl.gz"

  /** A synthetic resolution run directory (MINOR-3). */
  private def resolutionRun(
      root: Path,
      parents: Vector[String] = Vector(Fixtures.HadoopRun),
      named: String = PartRel,
      writePart: Boolean = true
  ): Unit = {
    val run = root.resolve("run")
    val dir = Files.createDirectories(run.resolve("resolved-decisions"))
    if (writePart) {
      val d = decision("am-a", "am-b", "path:probabilistic", MatchOutcome.Rejected, 0.1)
      Using.resource(new GZIPOutputStream(Files.newOutputStream(run.resolve(PartRel)))) { g =>
        g.write((upickle.default.write(d) + "\n").getBytes(StandardCharsets.UTF_8))
      }
    }
    Files.write(dir.resolve("_SUCCESS"), Array.emptyByteArray)
    val m = RunManifest(
      "er-synthetic-run",
      1,
      "entity-resolution",
      "synthetic",
      "2026-11-17T00:00:00Z",
      Vector.empty,
      parents,
      Map.empty,
      Map("output.resolved-decisions" -> named),
      prov(SourceType.ScholarChain)
    )
    Files.writeString(run.resolve("run-manifest.json"), upickle.default.write(m) + "\n")
    Files.createDirectories(root.resolve("curated-root"))
  }

  tmp.test("MINOR-3: exit 1 when --hadoop-run is not a parent of the resolution run") { root =>
    resolutionRun(root, parents = Vector("some-other-run"))
    val (c, _, e) = exec(args(root, root.resolve("o")))
    assertEquals(c, 1, e)
    assert(e.contains("parentRunIds"), e)
    assert(!Files.exists(root.resolve("o")))
  }

  tmp.test("MINOR-3: exit 1 on a missing part file, and on no part file (no 'absent')") { root =>
    resolutionRun(root, named = "resolved-decisions/part-00001.jsonl.gz")
    val (c, _, e) = exec(args(root, root.resolve("o")))
    assertEquals(c, 1, e)
    assert(e.contains("part file missing"), e)
    Files.delete(root.resolve("run").resolve(PartRel))
    val (c2, _, e2) = exec(args(root, root.resolve("o")))
    assertEquals(c2, 1, e2)
    assert(!Files.exists(root.resolve("o")))
  }

  tmp.test("MINOR-3: exit 1 when the decision join rate is below the documented 90%") { root =>
    val a = QueueRun.Args(root, Fixtures.HadoopRun, root.resolve("run"), root.resolve("o"))
    val e = new ByteArrayOutputStream()
    val ps = new PrintStream(e, true)
    val low = QueueRun.Resolution("r", W.decisions.take(W.decisions.size / 2), Vector.empty)
    val r = QueueRun.produce(a, W.index, low, ps)
    assert(r.swap.exists((c, m) => c == 1 && m.contains("join rate")), r.toString)
    assert(!Files.exists(root.resolve("o")))
    assertEquals(ReviewQueue.MinJoinRate, 0.9)
    val ok = QueueRun.produce(a, W.index, QueueRun.Resolution("r", W.decisions, Vector.empty), ps)
    assert(ok.isRight, ok.toString)
    val m = ujson.read(Files.readString(root.resolve("o").resolve(QueueRun.ManifestPath)))
    assertEquals(m("joined").num, W.candidates.size.toDouble)
  }

  tmp.test("MINOR-B: exit 1 for an empty curated root (zero candidates); nothing is written") {
    root =>
      resolutionRun(root)
      val (c, o, e) = exec(args(root, root.resolve("o")))
      assertEquals(c, 1, e)
      assert(e.contains("no candidates"), e)
      assert(!o.contains("wrote"), o)
      assert(!Files.exists(root.resolve("o")))
  }

  tmp.test("MINOR-B: exit 1 when decisions exist but none joins; zero candidates also refused") {
    root =>
      val a = QueueRun.Args(root, Fixtures.HadoopRun, root.resolve("run"), root.resolve("o"))
      val ps = new PrintStream(new ByteArrayOutputStream(), true)
      val stray =
        decision("am-nobody-a", "am-nobody-b", "path:probabilistic", MatchOutcome.Rejected, 0.1)
      val none =
        QueueRun.produce(a, W.index, QueueRun.Resolution("r", Vector(stray), Vector.empty), ps)
      assert(none.swap.exists((c, m) => c == 1 && m.contains("none joins")), none.toString)
      val empty = W.copy(candidates = Vector.empty).index
      val zero = QueueRun.produce(a, empty, QueueRun.Resolution("r", W.decisions, Vector.empty), ps)
      assert(zero.swap.exists((c, m) => c == 1 && m.contains("no candidates")), zero.toString)
      val zero2 =
        QueueRun.produce(a, empty, QueueRun.Resolution("r", Vector.empty, Vector.empty), ps)
      assert(zero2.swap.exists((c, _) => c == 1), zero2.toString)
      assert(!Files.exists(root.resolve("o")))
  }

  tmp.test("NIT-a: exit 1 when resolved-decisions has no part file at all") { root =>
    resolutionRun(root, named = "resolved-decisions/_SUCCESS", writePart = false)
    val r = QueueRun.readResolution(root.resolve("run"), Fixtures.HadoopRun)
    assert(r.swap.exists(_.contains("no decision part file")), r.toString)
    val (c, _, e) = exec(args(root, root.resolve("o")))
    assertEquals(c, 1, e)
    assert(e.contains("no decision part file"), e)
    assert(!Files.exists(root.resolve("o")))
  }

  tmp.test(
    "runner: a read resolution gives a queue; manifest names run IDs and relative paths only"
  ) { root =>
    resolutionRun(root)
    val res = QueueRun
      .readResolution(root.resolve("run"), Fixtures.HadoopRun)
      .fold(fail(_), identity)
    // NIT-e: the recorded sha256 is of the bytes that were parsed.
    assertEquals(res.decisions.size, 1)
    val bytes = Files.readAllBytes(root.resolve("run").resolve(PartRel))
    val sha = java.security.MessageDigest
      .getInstance("SHA-256")
      .digest(bytes)
      .map(b => f"${b & 0xff}%02x")
      .mkString
    assertEquals(res.partSha256, Vector(PartRel -> sha))
    val a = QueueRun.Args(root, Fixtures.HadoopRun, root.resolve("run"), root.resolve("o"))
    val e = new ByteArrayOutputStream()
    val small = world(plain = 70, plainWorks = 0, hard = 0)
    val r = QueueRun.produce(
      a,
      small.index,
      res.copy(decisions = small.decisions),
      new PrintStream(e, true)
    )
    assert(r.isRight, r.toString)
    // MINOR-4: fewer than 200 test items, so a warning on stderr and in the sealed manifest.
    val err = e.toString(StandardCharsets.UTF_8)
    assert(err.contains("warning: only"), err)
    val m = ujson.read(Files.readString(root.resolve("o").resolve(QueueRun.ManifestPath)))
    assertEquals(m("queueVersion").str, ReviewQueue.Version)
    assertEquals(m("items").num, 70.0)
    assert(m("warnings").arr.exists(_.str.contains("fewer than 200")), m.toString)
    val in = m("inputs")
    assertEquals(in("resolutionRunId").str, "er-synthetic-run")
    assertEquals(in("hadoopRun").str, Fixtures.HadoopRun)
    assertEquals(in("resolvedDecisionsSha256").obj.keys.toVector, Vector(PartRel))
    assertEquals(in("resolvedDecisionsSha256")(PartRel).str, sha)
    val text = ujson.write(m)
    assert(!text.contains(root.toString) && !text.contains(root.toRealPath().toString), text)
  }
}
