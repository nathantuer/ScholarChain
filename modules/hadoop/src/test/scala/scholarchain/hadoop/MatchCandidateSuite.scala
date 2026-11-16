package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

import scala.concurrent.duration.Duration

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validators}
import scholarchain.hadoop.common.{Counters, RejectRecord}
import scholarchain.hadoop.jobs.{
  BlockMember,
  BlockingJob,
  CandidateBlock,
  CandidateJobs,
  FeatureProfile,
  JobSupport,
  JoinedMember,
  PairOccurrence
}
import scholarchain.hadoop.pipeline.{HadoopPipeline, PipelineResult}

/**
 * Work order PD2, README Phase 4 job 5 (`candidate-member-join`, `candidate-pair-features`,
 * `match-candidates`): unit tests of every preliminary feature (missing inputs, Unicode, bounds),
 * the decision-word rule over the vocabulary, candidate ID stability across blocks; a local-runner
 * pipeline test on the Phase 4 fixtures (common name, giant team, OpenAlex, Crossref; the run
 * shared with `BlockingSuite`, R9-MINOR-4) checking every candidate against an independent
 * recomputation from job 4's blocks and the curated records, the core validator, the reconciliation
 * with job 4 and determinism (a byte-identical rerun). Work order PD3 (R9-MINOR-1) adds the failure
 * and edge paths of the three jobs on crafted inputs.
 */
class MatchCandidateSuite extends munit.FunSuite {
  import scholarchain.hadoop.jobs.PreliminaryFeatures as F

  override val munitTimeout: Duration = Duration(15, "min")

  private var dirs = Vector.empty[Path]
  override def afterAll(): Unit = dirs.foreach(TestSupport.deleteTree)

  private val MM = MatchCandidateKind.MentionMention
  private val WW = MatchCandidateKind.WorkWork

  private def bm(id: String, source: String = "DBLP") =
    BlockMember(id, source, Vector("k"), Vector("s1"))

  private def mention(
      id: String,
      name: String,
      orcid: Option[String] = None,
      year: Option[Int] = None
  ) =
    FeatureProfile(id, Some("w1:dblp:x/" + id), Some(name), orcid, year = year)

  // ---------------------------------------------------------------------------- features (unit)

  test("job 5 feature wordJaccard: words of normalized text; Unicode kept; bounds; no word") {
    assertEquals(F.wordJaccard("a b c", "b c d"), Some(0.5))
    assertEquals(F.wordJaccard("a b", "b a"), Some(1.0))
    assertEquals(F.wordJaccard("a", "b"), Some(0.0))
    // diacritics are kept by core normalization, so josé and jose are different words
    assertEquals(F.wordJaccard("josé garcía", "josé garcia"), Some(1.0 / 3.0))
    assertEquals(F.wordJaccard("名前 テスト", "名前"), Some(0.5))
    // a repeated word counts once (sets)
    assertEquals(F.wordJaccard("a a b", "a b"), Some(1.0))
    assertEquals(F.wordJaccard("", "a"), None)
    assertEquals(F.wordJaccard(" ", "a"), None)
    val r = new scala.util.Random(7)
    (0 until 200).foreach { _ =>
      def t = Vector.fill(1 + r.nextInt(5))(r.nextInt(6).toString).mkString(" ")
      val (a, b) = (t, t)
      assertEquals(F.wordJaccard(a, a), Some(1.0))
      val k = F.wordJaccard(a, b).get
      assert(k >= 0.0 && k <= 1.0, s"$a / $b: $k")
      assertEquals(F.wordJaccard(b, a), Some(k))
    }
  }

  test("job 5 features MENTION_MENTION: every feature, and each omitted without its input") {
    val a = mention("am1:a", "alex placeholder", Some("0000-0002-1825-0097"), Some(2001))
    val b = mention("am1:b", "alex placeholder 0001", Some("0000-0002-1825-0097"), Some(2010))
    val f = F.of(MM, bm("am1:a"), Some(a), bm("am1:b", "OPENALEX"), Some(b))
    assertEquals(
      f,
      Map(
        F.SameSource -> 0.0,
        F.NormalizedNameEqual -> 0.0,
        F.NameTokenJaccard -> 2.0 / 3.0,
        F.OrcidEqual -> 1.0,
        F.SameWorkId -> 0.0,
        F.YearDistance -> 9.0
      )
    )
    // one ORCID or one year missing: those features are omitted, never NaN
    val g =
      F.of(MM, bm("am1:a"), Some(a.copy(orcid = None)), bm("am1:b"), Some(b.copy(year = None)))
    assertEquals(
      g.keySet,
      Set(F.SameSource, F.NormalizedNameEqual, F.NameTokenJaccard, F.SameWorkId)
    )
    assertEquals(g(F.SameSource), 1.0)
    // same work, same name
    val c = a.copy(id = "am1:c")
    val h = F.of(MM, bm("am1:a"), Some(a), bm("am1:c"), Some(c))
    assertEquals(
      (h(F.NormalizedNameEqual), h(F.NameTokenJaccard), h(F.SameWorkId)),
      (1.0, 1.0, 1.0)
    )
    // no profile at all: only the member-derived feature
    assertEquals(F.of(MM, bm("am1:a"), None, bm("am1:b"), Some(b)), Map(F.SameSource -> 1.0))
    // Unicode names: equality is on the core-normalized form, unchanged
    val u1 = mention("am1:u", "zoë ångström")
    val u2 = mention("am1:v", "zoë angstrom")
    val uf = F.of(MM, bm("am1:u"), Some(u1), bm("am1:v"), Some(u2))
    assertEquals((uf(F.NormalizedNameEqual), uf(F.NameTokenJaccard)), (0.0, 1.0 / 3.0))
    Vector(f, g, h, uf).foreach(m => assert(m.values.forall(v => !v.isNaN && !v.isInfinite)))
  }

  test("job 5 features WORK_WORK: every feature, bounds, and omission without input") {
    def w(id: String, title: String, doi: Option[String], year: Option[Int], work: String) =
      FeatureProfile(id, Some(work), title = Some(title), doi = doi, year = year)
    val a =
      w("sw1:a", "a synthetic study of graphs", Some("10.5555/x"), Some(1000), "w1:doi:10.5555/x")
    val b =
      w("sw1:b", "a synthetic study of graphs", Some("10.5555/x"), Some(9999), "w1:doi:10.5555/x")
    val f = F.of(WW, bm("sw1:a"), Some(a), bm("sw1:b", "CROSSREF"), Some(b))
    assertEquals(
      f,
      Map(
        F.SameSource -> 0.0,
        F.NormalizedTitleEqual -> 1.0,
        F.TitleTokenJaccard -> 1.0,
        F.YearDistance -> 8999.0,
        F.WorkIdEqual -> 1.0,
        F.DoiEqual -> 1.0
      )
    )
    val c = w("sw1:c", "graphs of a study", None, None, "wf1:abc")
    val g = F.of(WW, bm("sw1:a"), Some(a), bm("sw1:c"), Some(c))
    assertEquals(
      g,
      Map(
        F.SameSource -> 1.0,
        F.NormalizedTitleEqual -> 0.0,
        F.TitleTokenJaccard -> 4.0 / 5.0,
        F.WorkIdEqual -> 0.0
      )
    )
    assertEquals(
      F.vocabulary(WW).toSet -- g.keySet,
      Set(F.BlockKeyCount, F.YearDistance, F.DoiEqual)
    )
    intercept[IllegalArgumentException](
      F.of(
        MatchCandidateKind.MentionPersonRecord,
        bm("am1:a"),
        None,
        bm("src1:dblp:homepages/x"),
        None
      )
    )
  }

  test("job 5 features: no vocabulary name is a decision word or a DBLP-PID assertion") {
    (F.vocabulary(MM) ++ F.vocabulary(WW)).distinct.foreach { n =>
      assertEquals(Validators.decisionLikeFeatureName(n), None, n)
      assert(!Validators.assertsDblpPidEquality(n), n)
    }
    assertEquals(F.vocabulary(MatchCandidateKind.MentionPersonRecord), Vector.empty)
  }

  // ------------------------------------------------------------------ candidate ID stability (unit)

  private val runId = TestSupport.runId(5501L)

  private def occurrence(kind: MatchCandidateKind, l: String, r: String, key: String) = {
    val id = StableIds.matchCandidate(kind, l, r, F.Version).toOption.get
    PairOccurrence(
      CandidateJobs.PairFormat,
      runId,
      kind.wire,
      id,
      l,
      r,
      key,
      Map(F.SameSource -> 1.0),
      bm(l),
      bm(r)
    )
  }

  test("job 5: one pair from two blocks is one candidate with both keys; the ID ignores blocks") {
    val am1 = StableIds.authorMention(SourceType.Dblp, "journals/x/a", 1).toOption.get
    val am2 = StableIds.authorMention(SourceType.Dblp, "journals/x/b", 1).toOption.get
    val (l, r) = if (IdEncoding.compareUtf8(am1, am2) < 0) (am1, am2) else (am2, am1)
    val o1 = occurrence(MM, l, r, "name-surname-initial-v1:berg j")
    val o2 = occurrence(MM, l, r, "name-surname-initial-v1:aaa b")
    assertEquals(o1.candidateId, o2.candidateId)
    assertEquals(o1.candidateId, StableIds.matchCandidate(MM, r, l, F.Version).toOption.get)
    assertNotEquals(o1.candidateId, StableIds.matchCandidate(MM, l, r, "other-set-v1").toOption.get)
    val c = CandidateJobs
      .candidate(o1, o1.left.merge(o2.left), o1.right, Vector(o2.blockKey, o1.blockKey), runId)
      .fold(m => fail(m), identity)
    assertEquals(
      c.blockKeys,
      Vector("name-surname-initial-v1:aaa b", "name-surname-initial-v1:berg j")
    )
    assertEquals(c.features(F.BlockKeyCount), 2.0)
    assertEquals(c.provenance.sourceRecordIds, Vector(l, r))
    assertEquals(c.provenance.upstreamSnapshots, Vector(SnapshotRef(SourceType.Dblp, "s1")))
    import Validators.given
    assertEquals(Validation.validate(c).map(_.candidateId), Right(o1.candidateId))
    // a decision-like feature name is refused by the core validator (P4-2 boundary)
    assert(Validation.validate(c.copy(features = c.features + ("matchScore" -> 1.0))).isLeft)
  }

  // ---------------------------------------------------------------------- pipeline (local runner)

  private val MaxBlock = SharedRuns.MaxBlock

  /**
   * The shared Phase 4 run (R9-MINOR-4: the same run `BlockingSuite` reads; Phase 4 fixtures with
   * the common name, the giant team, OpenAlex and Crossref) and this suite's own scratch directory.
   */
  private lazy val first: (PipelineResult, Path) = {
    val (r, _, _) = SharedRuns.phase4
    val dir = TestSupport.tempDir("scholarchain-candidates-it")
    dirs :+= dir
    (r, dir)
  }

  private def candidates(r: PipelineResult): Vector[MatchCandidate] =
    TestSupport
      .linesOf(r.outputs(scholarchain.core.layout.CuratedLayout.RecordTypes.MatchCandidates))
      .map(l => Json.parse[MatchCandidate](l).fold(m => fail(m), identity))

  test("job 5 pipeline: candidates equal an independent recomputation; features; validator") {
    import Validators.given
    val (r, _) = first
    val cs = candidates(r)
    assert(cs.nonEmpty)
    // every written record passes the core validator (decision-word rule included)
    cs.foreach(c => assertEquals(Validation.validate(c).left.toOption, None, c.candidateId))
    // part files are sorted by candidateId; IDs are unique in the directory
    TestSupport
      .partFiles(TestSupport.localPath(r.outputs("match-candidates")))
      .foreach { p =>
        val ids = TestSupport.readGzLines(p).map(l => ujson.read(l)("candidateId").str)
        assertEquals(ids, ids.sortWith(IdEncoding.compareUtf8(_, _) < 0), p.toString)
      }
    assertEquals(cs.map(_.candidateId).distinct.size, cs.size)
    // independent recomputation from job 4's blocks: every pair of every written block
    val blocks = TestSupport
      .linesOf(r.outputs("work/candidate-blocks"))
      .map(l => Json.parse[CandidateBlock](l).fold(m => fail(m), identity))
    val expected = blocks
      .flatMap { b =>
        val ids = b.members.map(_.id)
        for (i <- ids.indices; j <- (i + 1) until ids.size)
          yield (b.candidateKind, ids(i), ids(j)) -> b.blockKey
      }
      .groupMap(_._1)(_._2)
      .view
      .mapValues(IdEncoding.sortedDistinct)
      .toMap
    val got = cs.map(c => (c.candidateKind.wire, c.leftId, c.rightId) -> c.blockKeys).toMap
    assertEquals(got, expected)
    cs.foreach { c =>
      assertEquals(
        c.candidateId,
        StableIds.matchCandidate(c.candidateKind, c.rightId, c.leftId, F.Version).toOption.get
      )
      assertEquals(c.featureSetVersion, F.Version)
      assertEquals(c.features(F.BlockKeyCount), c.blockKeys.size.toDouble)
      assert(c.features.keySet.subsetOf(F.vocabulary(c.candidateKind).toSet), c.features.toString)
      assertEquals(c.provenance.runId, r.runId)
    }
    // a pair from several blocks is one candidate with every key
    assert(cs.exists(_.blockKeys.size >= 2))
    // features recomputed independently from the curated records
    def recs[A: upickle.default.ReadWriter](prefix: String): Vector[A] =
      r.outputs.toVector
        .filter(_._1.startsWith(prefix))
        .flatMap((_, d) => TestSupport.linesOf(d))
        .map(l => Json.parse[A](l).fold(m => fail(m), identity))
    val ms = recs[AuthorMention]("author-mentions/").map(m => m.mentionId -> m).toMap
    val years = recs[MentionAuthorship]("mention-authorships").map(a => a.mentionId -> a.year).toMap
    val ws = recs[WorkRecord]("works/")
      .map(w => StableIds.sourceWork(w.source, w.sourceRecordId).toOption.get -> w)
      .toMap
    def src(id: String) =
      if (id.startsWith("am1:")) ms(id).provenance.sourceType else ws(id).source
    def jac(a: String, b: String) = {
      val (x, y) = (a.split(" ").toSet, b.split(" ").toSet)
      (x & y).size.toDouble / (x | y).size
    }
    def b(x: Boolean) = if (x) 1.0 else 0.0
    cs.foreach { c =>
      val (l, rr) = (c.leftId, c.rightId)
      val common =
        Map(F.SameSource -> b(src(l) == src(rr)), F.BlockKeyCount -> c.blockKeys.size.toDouble)
      val want = c.candidateKind match {
        case MatchCandidateKind.MentionMention =>
          val (x, y) = (ms(l), ms(rr))
          common ++ Map(
            F.NormalizedNameEqual -> b(x.normalizedName == y.normalizedName),
            F.NameTokenJaccard -> jac(x.normalizedName, y.normalizedName),
            F.SameWorkId -> b(x.workId == y.workId)
          ) ++ (for (o1 <- x.orcid; o2 <- y.orcid) yield F.OrcidEqual -> b(o1 == o2)) ++
            (for (y1 <- years.get(l).flatten; y2 <- years.get(rr).flatten)
              yield F.YearDistance -> math.abs(y1 - y2).toDouble)
        case _ =>
          val (x, y) = (ws(l), ws(rr))
          common ++ Map(
            F.NormalizedTitleEqual -> b(x.normalizedTitle == y.normalizedTitle),
            F.TitleTokenJaccard -> jac(x.normalizedTitle, y.normalizedTitle),
            F.WorkIdEqual -> b(x.workId == y.workId)
          ) ++ (for (d1 <- x.doi; d2 <- y.doi) yield F.DoiEqual -> b(d1 == d2)) ++
            (for (y1 <- x.year; y2 <- y.year) yield F.YearDistance -> math.abs(y1 - y2).toDouble)
      }
      assertEquals(c.features, want, c.candidateId)
      // provenance cites both sides and their dataset snapshots
      val ups =
        Vector(l, rr).map(id => SnapshotRef(src(id), TestSupport.SyntheticSnapshot)).distinct
      assertEquals(c.provenance.upstreamSnapshots.toSet, ups.toSet)
    }
    // the fixtures: the common-name cluster gives mention candidates; the giant team's 1000
    // singleton blocks give none; OpenAlex and Crossref give cross-source work candidates
    assert(cs.exists(_.blockKeys.contains("name-surname-initial-v1:placeholder a")))
    assert(!cs.exists(_.blockKeys.exists(_.startsWith("name-surname-initial-v1:syntheticmember"))))
    assert(cs.exists(c => c.candidateKind == WW && c.features(F.SameSource) == 0.0))
    assert(
      cs.exists(_.provenance.upstreamSnapshots.exists(_.sourceType == SourceType.OpenAlex)) &&
        cs.exists(_.provenance.upstreamSnapshots.exists(_.sourceType == SourceType.Crossref))
    )
    assert(cs.exists(c => c.candidateKind == MM && c.features.contains(F.YearDistance)))
  }

  test("job 5 pipeline: counters reconcile with job 4 and with the written candidates") {
    val (r, _) = first
    val cs = candidates(r)
    val j4 = r.job(BlockingJob.Name)
    val (j7, j8, j9) = (
      r.job(CandidateJobs.JoinName),
      r.job(CandidateJobs.PairsName),
      r.job(CandidateJobs.CandidatesName)
    )
    Vector(j7, j8, j9).foreach { j =>
      assert(!j.skipped, j.name)
      assertEquals(j.counter(Counters.Rejected), 0L, j.name)
      assertEquals(j.counter(Counters.Input), j.counter(Counters.Accepted), j.name)
    }
    val emitted = j4.counter(BlockingJob.Group, BlockingJob.PairsEmitted)
    assert(emitted > 0)
    assertEquals(j8.counter(CandidateJobs.PairsGroup, CandidateJobs.PairOccurrences), emitted)
    // HX4 item 1 (W2-MINOR-1): a tripwire, not a revert check: the pair reducer's guard does not
    // fire on this pipeline's output. It would detect a job 4 defect that produced copies, but it
    // does not fail when either guard is reverted (the crafted job 5 tests and BlockingSuite
    // "R8-MINOR-2" do). HX5 (R21 M2-NIT-2): job 4 itself merged no copy on this input either.
    assertEquals(j8.counter(CandidateJobs.PairsGroup, CandidateJobs.DuplicateMembers), 0L)
    assertEquals(j4.counter(Counters.Duplicate), 0L)
    assertEquals(
      j8.counter(CandidateJobs.PairsGroup, CandidateJobs.SubBlocks),
      j4.counter(BlockingJob.Group, BlockingJob.BlocksWritten)
    )
    def c9(n: String) = j9.counter(CandidateJobs.CandidatesGroup, n)
    assertEquals(c9(CandidateJobs.PairOccurrences), emitted)
    assertEquals(
      c9(CandidateJobs.CandidatesWritten) + c9(CandidateJobs.DuplicatePairsMerged) +
        c9(CandidateJobs.OccurrencesRejected),
      emitted
    )
    assertEquals(c9(CandidateJobs.CandidatesWritten), cs.size.toLong)
    assertEquals(c9(CandidateJobs.DuplicatePairsMerged), cs.map(_.blockKeys.size - 1L).sum)
    assertEquals(j9.counter(Counters.Duplicate), c9(CandidateJobs.DuplicatePairsMerged))
    assert(c9(CandidateJobs.DuplicatePairsMerged) > 0)
    Vector(MM, WW).foreach { k =>
      val n = cs.count(_.candidateKind == k).toLong
      assert(n > 0, k.wire)
      assertEquals(c9(CandidateJobs.candidatesOf(k)), n)
      assertEquals(r.matchCandidates(k.wire), n)
      F.vocabulary(k).foreach { f =>
        assertEquals(
          j9.counter(CandidateJobs.OmittedGroup, CandidateJobs.omitted(k, f)),
          cs.count(c => c.candidateKind == k && !c.features.contains(f)).toLong,
          s"${k.wire}.$f"
        )
      }
    }
    // the join: every block reference was joined, each with a record
    def c7(n: String) = j7.counter(CandidateJobs.JoinGroup, n)
    assertEquals(c7(CandidateJobs.MembersJoined), c7(CandidateJobs.BlockReferences))
    assertEquals(c7(CandidateJobs.MembersWithoutRecord), 0L)
    assertEquals(c7(CandidateJobs.MembersAllPartsConflicted), 0L)
    assertEquals(c7(CandidateJobs.ProfileConflicts), 0L)
    // R9-MINOR-2: the README-named standard counters carry the real values
    assertEquals(j7.counter(Counters.Conflict), c7(CandidateJobs.ProfileConflicts))
    assertEquals(j7.counter(Counters.EmittedPairs), 0L)
    assertEquals(
      j8.counter(Counters.EmittedPairs),
      j8.counter(CandidateJobs.PairsGroup, CandidateJobs.PairOccurrences)
    )
    assertEquals(j9.counter(Counters.EmittedPairs), c9(CandidateJobs.CandidatesWritten))
    assertEquals((j8.counter(Counters.Conflict), j9.counter(Counters.Conflict)), (0L, 0L))
    assertEquals(
      c7(CandidateJobs.MembersJoined),
      j8.counter(CandidateJobs.PairsGroup, CandidateJobs.Members)
    )
    assert(c7(CandidateJobs.RecordsWithoutBlock) >= 1000L, "the giant team's singleton mentions")
    // the summary names the candidates per kind
    val s = scholarchain.hadoop.pipeline.PipelineSummary.render(r)
    assert(s.contains(s"match candidates MENTION_MENTION ${r.matchCandidates(MM.wire)}"), s)
  }

  test("job 5 pipeline: determinism: rerunning the three jobs gives byte-identical files") {
    val (r, dir) = first
    val conf = TestSupport.localConf(dir.resolve("t2"))
    def q(p: Path) = JobSupport.qualified(JobSupport.path(p.toUri.toString), conf)
    def parts(k: String) = TestSupport.partFiles(TestSupport.localPath(r.outputs(k))).map(q)
    val ins =
      parts("work/candidate-blocks").map(_ -> CandidateJobs.BlocksRole) ++
        r.outputs.keys.toVector.sorted.flatMap { k =>
          if (k.startsWith("author-mentions/")) parts(k).map(_ -> CandidateJobs.MentionsRole)
          else if (k.startsWith("works/")) parts(k).map(_ -> CandidateJobs.WorksRole)
          else if (k == "mention-authorships") parts(k).map(_ -> CandidateJobs.AuthorshipsRole)
          else Vector.empty
        }
    val work = dir.resolve("again")
    val hc =
      TestSupport.hadoopConfig(TestSupport.rootUri(dir.resolve("out2")), maxBlockSize = MaxBlock)
    val (a, b, c) =
      HadoopPipeline.candidateJobs(conf, hc, r.runId, ins, s"file://${work.toAbsolutePath}")
    def bytes(p: Path) =
      TestSupport.partFiles(p).map(f => (f.getFileName.toString, Files.readAllBytes(f).toVector))
    val mc = bytes(TestSupport.localPath(r.outputs("match-candidates")))
    assert(mc.nonEmpty)
    assertEquals(bytes(work.resolve(s"${CandidateJobs.CandidatesName}/match-candidates")), mc)
    assertEquals(
      bytes(work.resolve(s"${CandidateJobs.PairsName}/pairs")),
      bytes(TestSupport.localPath(r.outputs("work/candidate-pairs")))
    )
    assertEquals(
      bytes(work.resolve(s"${CandidateJobs.JoinName}/members")),
      bytes(TestSupport.localPath(r.outputs("work/candidate-members")))
    )
    Vector(
      (a, CandidateJobs.JoinGroup),
      (b, CandidateJobs.PairsGroup),
      (c, CandidateJobs.CandidatesGroup)
    ).foreach { (j, g) =>
      assertEquals(j.counters(g), r.job(j.name).counters(g), j.name)
    }
  }

  // ------------------------------------------- failure and edge paths of job 5 (review R9-MINOR-1)

  /** Writes plain-text lines (line offsets are byte offsets); returns the file and the offsets. */
  private def textFile(dir: Path, name: String, lines: Vector[String]): (Path, Vector[Long]) = {
    val p = dir.resolve(name)
    Files.write(p, lines.map(_ + "\n").mkString.getBytes(StandardCharsets.UTF_8))
    (p, lines.scanLeft(0L)((o, l) => o + l.getBytes(StandardCharsets.UTF_8).length + 1L).init)
  }

  private def rejectsIn(dir: Path): Vector[RejectRecord] =
    TestSupport
      .partFiles(dir)
      .flatMap(TestSupport.readGzLines)
      .map(l => Json.parse[RejectRecord](l).fold(m => fail(m), identity))

  /** The crafted inputs and reports of the three jobs run one after the other on them. */
  private final case class Edge(
      ids: Vector[String],
      other: String,
      authorships: Map[String, MentionAuthorship],
      blocksFile: (String, Vector[Long]),
      mentionsFile: (String, Vector[Long]),
      authorshipsFile: (String, Vector[Long]),
      badMembersFile: (String, Vector[Long]),
      badPairsFile: (String, Vector[Long]),
      decisionId: String,
      j7: scholarchain.hadoop.pipeline.JobReport,
      j8: scholarchain.hadoop.pipeline.JobReport,
      j9: scholarchain.hadoop.pipeline.JobReport,
      st7: Path,
      st8: Path,
      st9: Path
  )

  /**
   * One written MENTION_MENTION block of the shared run, cut to its first 4 members m0..m3 (m0:
   * mention and authorship; m1: mention and two different authorships, a conflict; m2: only two
   * different authorships, so every part conflicts; m3: no record at all) plus one mention in no
   * block; each input file has map-side rejects. Then job 5b on the members plus a bad file, and
   * job 5c on the pairs plus a bad file and two occurrences, from two blocks, of a candidate whose
   * feature name is a decision word (refused by the core validator).
   */
  private lazy val edge: Edge = {
    val (r, _, _) = SharedRuns.phase4
    val dir = TestSupport.tempDir("scholarchain-candidates-edge")
    dirs :+= dir
    val conf = TestSupport.localConf(dir)
    def q(p: Path) = JobSupport.qualified(JobSupport.path(p.toUri.toString), conf)
    val hc =
      TestSupport.hadoopConfig(TestSupport.rootUri(dir.resolve("out")), maxBlockSize = MaxBlock)
    def recs(prefix: String) =
      r.outputs.toVector
        .sortBy(_._1)
        .filter(_._1.startsWith(prefix))
        .flatMap((_, d) => TestSupport.linesOf(d))
    val mentionLines = recs("author-mentions/")
      .map(l => Json.parse[AuthorMention](l).fold(m => fail(m), identity).mentionId -> l)
      .toMap
    val auths = recs("mention-authorships")
      .map(l => Json.parse[MentionAuthorship](l).fold(m => fail(m), identity))
      .map(a => a.mentionId -> a)
      .toMap
    val block = TestSupport
      .linesOf(r.outputs("work/candidate-blocks"))
      .map(l => Json.parse[CandidateBlock](l).fold(m => fail(m), identity))
      .filter(b =>
        b.candidateKind == MM.wire && b.members.size >= 6 &&
          b.members.take(6).forall(m => mentionLines.contains(m.id) && auths.contains(m.id))
      )
      .minBy(b => (b.blockKey, b.subBlock))
    val ms = block.members.take(6)
    val ids = ms.map(_.id)
    val other = mentionLines.keys.toVector.filterNot(ids.contains).sorted.head
    def changed(id: String): String = {
      val a = auths(id)
      Json.canonicalLine(a.copy(year = Some(a.year.fold(2000)(y => y - 1))))
    }
    val cut = block.copy(members = ms.take(4), memberCount = 4)
    val (bf, bo) = textFile(
      dir,
      "blocks.jsonl",
      Vector(
        """{"not":"a block"}""",
        Json.canonicalLine(cut.copy(format = "candidate-block-v0")),
        Json.canonicalLine(cut)
      )
    )
    val (mf, mo) = textFile(
      dir,
      "mentions.jsonl",
      Vector(mentionLines(ids(0)), mentionLines(ids(1)), "{}", mentionLines(other))
    )
    val (af, ao) = textFile(
      dir,
      "authorships.jsonl",
      Vector(
        Json.canonicalLine(auths(ids(0))),
        Json.canonicalLine(auths(ids(1))),
        changed(ids(1)),
        "not json",
        Json.canonicalLine(auths(ids(2))),
        changed(ids(2))
      )
    )
    val st7 = dir.resolve("j7")
    val j7 = HadoopPipeline.candidateJoin(
      conf,
      hc,
      r.runId,
      Vector(
        q(bf) -> CandidateJobs.BlocksRole,
        q(mf) -> CandidateJobs.MentionsRole,
        q(af) -> CandidateJobs.AuthorshipsRole
      ),
      JobSupport.path(st7.toUri.toString)
    )
    // job 5b: the joined members plus a file with an unreadable line and a wrong format
    val memberFiles = TestSupport.partFiles(st7.resolve("members"))
    val aMember = memberFiles.flatMap(TestSupport.readGzLines).head
    val (bm8, bo8) = textFile(
      dir,
      "bad-members.jsonl",
      Vector("garbage", aMember.replace(CandidateJobs.MemberFormat, "candidate-member-v0"))
    )
    // work order HX4 item 1 (W2-MINOR-1): a second copy of one joined member, in its own file, so
    // the reducer's group holds that entity twice (adjacent: the shuffle sorts by entity ID)
    val (dm8, _) = textFile(dir, "duplicate-member.jsonl", Vector(aMember))
    val st8 = dir.resolve("j8")
    val j8 = HadoopPipeline.candidatePairs(
      conf,
      hc,
      r.runId,
      memberFiles.map(q) :+ q(bm8) :+ q(dm8),
      JobSupport.path(st8.toUri.toString)
    )
    // job 5c: the pairs plus a bad file: an unreadable line, a wrong format, and two occurrences
    // (two block keys) of one candidate (m4, m5) carrying a decision-word feature name
    val pairFiles = TestSupport.partFiles(st8.resolve("pairs"))
    val aPair = pairFiles.flatMap(TestSupport.readGzLines).head
    val (l, rr) =
      if (IdEncoding.compareUtf8(ms(4).id, ms(5).id) < 0) (ms(4), ms(5)) else (ms(5), ms(4))
    val decisionId = StableIds.matchCandidate(MM, l.id, rr.id, F.Version).toOption.get
    def decision(key: String) =
      Json.canonicalLine(
        PairOccurrence(
          CandidateJobs.PairFormat,
          r.runId,
          MM.wire,
          decisionId,
          l.id,
          rr.id,
          key,
          Map(F.SameSource -> 1.0, "matchScore" -> 0.5),
          l,
          rr
        )
      )
    val (bp9, bo9) = textFile(
      dir,
      "bad-pairs.jsonl",
      Vector(
        "garbage",
        aPair.replace(CandidateJobs.PairFormat, "candidate-pair-v0"),
        decision(block.blockKey),
        decision("name-surname-initial-v1:zz edge")
      )
    )
    val st9 = dir.resolve("j9")
    val j9 = HadoopPipeline.matchCandidates(
      conf,
      hc,
      r.runId,
      pairFiles.map(q) :+ q(bp9),
      JobSupport.path(st9.toUri.toString)
    )
    Edge(
      ids,
      other,
      auths,
      (q(bf), bo),
      (q(mf), mo),
      (q(af), ao),
      (q(bm8), bo8),
      (q(bp9), bo9),
      decisionId,
      j7,
      j8,
      j9,
      st7,
      st8,
      st9
    )
  }

  test(
    "R9-MINOR-1: candidate-member-join: map-side SCHEMA_FAILURE per role, profile conflict, " +
      "all parts conflicted, member without record, record without block"
  ) {
    val e = edge
    val j = e.j7
    def c(n: String) = j.counter(CandidateJobs.JoinGroup, n)
    // 3 block lines + 4 mention lines + 6 authorship lines; 4 unreadable or invalid
    assertEquals(j.counter(Counters.Input), 13L)
    assertEquals(j.counter(Counters.Accepted), 9L)
    assertEquals(j.counter(Counters.Rejected), 4L)
    assertEquals(j.counter(Counters.SchemaFailure), 4L)
    assertEquals(j.counter(Counters.ReasonGroup, "SCHEMA_FAILURE"), 4L)
    val rej = rejectsIn(e.st7.resolve("rejects"))
    assert(rej.forall(x => x.job == CandidateJobs.JoinName && x.reasonCode == "SCHEMA_FAILURE"))
    def at(f: (String, Vector[Long]), i: Int) = (f._1, s"line-offset=${f._2(i)}")
    assertEquals(
      rej.map(x => (x.inputUri, x.locator)).toSet,
      Set(at(e.blocksFile, 0), at(e.blocksFile, 1), at(e.mentionsFile, 2), at(e.authorshipsFile, 3))
    )
    assert(
      rej.exists(_.reason.contains("not a candidate-block-v1 line")),
      rej.map(_.reason).toString
    )
    // conflicts: m1's and m2's two authorships differ (one per entity and tag)
    assertEquals(c(CandidateJobs.ProfileParts), 8L)
    assertEquals(c(CandidateJobs.ProfileConflicts), 2L)
    assertEquals(j.counter(Counters.Conflict), 2L) // R9-MINOR-2
    assertEquals(j.counter(Counters.Duplicate), 0L)
    assertEquals(j.counter(Counters.EmittedPairs), 0L)
    assertEquals(c(CandidateJobs.BlockLines), 1L)
    assertEquals(c(CandidateJobs.BlockReferences), 4L)
    assertEquals(c(CandidateJobs.MembersJoined), 4L)
    // R9-NIT-1: m3 has no part (without record); m2's parts all conflicted, counted once
    assertEquals(c(CandidateJobs.MembersWithoutRecord), 1L)
    assertEquals(c(CandidateJobs.MembersAllPartsConflicted), 1L)
    assertEquals(c(CandidateJobs.RecordsWithoutBlock), 1L) // `other`
    val joined = TestSupport
      .partFiles(e.st7.resolve("members"))
      .flatMap(TestSupport.readGzLines)
      .map(l => Json.parse[JoinedMember](l).fold(m => fail(m), identity))
      .map(m => m.member.id -> m.profile)
      .toMap
    assertEquals(joined.keySet, e.ids.take(4).toSet)
    val p0 = joined(e.ids(0)).get
    assertEquals(p0.year, e.authorships(e.ids(0)).year)
    assert(p0.name.isDefined && p0.workId.isDefined)
    // m1: the conflicting tag's fields (the year) are left out, never guessed; the mention kept
    val p1 = joined(e.ids(1)).get
    assertEquals(p1.year, None)
    assert(p1.name.isDefined)
    assertEquals(joined(e.ids(2)), None)
    assertEquals(joined(e.ids(3)), None)
  }

  test(
    "R9-MINOR-1: candidate-pair-features: map-side SCHEMA_FAILURE; features without records; " +
      "HX4 item 1: a duplicated member is merged and counted, no self-pair is written"
  ) {
    val e = edge
    val j = e.j8
    // 4 joined members + 2 bad lines + 1 duplicate of a joined member
    assertEquals(j.counter(Counters.Input), 7L)
    assertEquals(j.counter(Counters.Accepted), 5L)
    assertEquals(j.counter(Counters.Rejected), 2L)
    // HX4 item 1 (W2-MINOR-1): the reducer merged the copy (CandidateJobs.addMember); a plain
    // append would give 5 members, 10 occurrences and a self-pair (or a failed candidate ID)
    assertEquals(j.counter(CandidateJobs.PairsGroup, CandidateJobs.DuplicateMembers), 1L)
    assertEquals(j.counter(Counters.SchemaFailure), 2L)
    val rej = rejectsIn(e.st8.resolve("rejects"))
    assertEquals(
      rej.map(x => (x.job, x.inputUri, x.locator, x.reasonCode)),
      e.badMembersFile._2.map(o =>
        (CandidateJobs.PairsName, e.badMembersFile._1, s"line-offset=$o", "SCHEMA_FAILURE")
      )
    )
    assert(rej(1).reason.contains("unknown format 'candidate-member-v0'"), rej(1).reason)
    assertEquals(j.counter(CandidateJobs.PairsGroup, CandidateJobs.SubBlocks), 1L)
    assertEquals(j.counter(CandidateJobs.PairsGroup, CandidateJobs.Members), 4L)
    assertEquals(j.counter(CandidateJobs.PairsGroup, CandidateJobs.PairOccurrences), 6L)
    assertEquals(j.counter(Counters.EmittedPairs), 6L) // R9-MINOR-2
    val occ = TestSupport
      .partFiles(e.st8.resolve("pairs"))
      .flatMap(TestSupport.readGzLines)
      .map(l => Json.parse[PairOccurrence](l).fold(m => fail(m), identity))
    assertEquals(occ.size, 6)
    assert(occ.forall(o => o.leftId != o.rightId), "self-pair written")
    assertEquals(occ.map(o => (o.leftId, o.rightId)).distinct.size, 6)
    assertEquals(occ.flatMap(o => Vector(o.leftId, o.rightId)).toSet, e.ids.take(4).toSet)
    val (m0, m1) = (e.ids(0), e.ids(1))
    occ.foreach { o =>
      val sides = Set(o.leftId, o.rightId)
      if (sides == Set(m0, m1)) {
        assert(o.features.contains(F.NormalizedNameEqual), o.features.toString)
        assert(!o.features.contains(F.YearDistance), "m1's year conflicted")
      } else if (sides.contains(e.ids(2)) || sides.contains(e.ids(3)))
        assertEquals(o.features.keySet, Set(F.SameSource), sides.toString)
    }
  }

  test(
    "R9-MINOR-1: match-candidates: map-side SCHEMA_FAILURE; the core validator refuses a " +
      "candidate, every occurrence is rejected"
  ) {
    val e = edge
    val j = e.j9
    def c(n: String) = j.counter(CandidateJobs.CandidatesGroup, n)
    assertEquals(j.counter(Counters.Input), 10L)
    assertEquals(j.counter(Counters.Accepted), 8L)
    assertEquals(c(CandidateJobs.PairOccurrences), 8L)
    assertEquals(c(CandidateJobs.CandidatesWritten), 6L)
    assertEquals(j.counter(Counters.EmittedPairs), 6L) // R9-MINOR-2
    assertEquals(c(CandidateJobs.CandidatesRejected), 1L)
    assertEquals(c(CandidateJobs.OccurrencesRejected), 2L)
    assertEquals(c(CandidateJobs.DuplicatePairsMerged), 0L)
    assertEquals(
      c(CandidateJobs.PairOccurrences),
      c(CandidateJobs.CandidatesWritten) + c(CandidateJobs.DuplicatePairsMerged) +
        c(CandidateJobs.OccurrencesRejected)
    )
    // 2 map-side rejects + 2 occurrences of the refused candidate
    assertEquals(j.counter(Counters.Rejected), 4L)
    assertEquals(j.counter(Counters.SchemaFailure), 4L)
    val rej = rejectsIn(e.st9.resolve("rejects"))
    val f = e.badPairsFile
    assertEquals(
      rej.map(x => (x.job, x.inputUri, x.locator, x.reasonCode)).toSet,
      f._2.map(o => (CandidateJobs.CandidatesName, f._1, s"line-offset=$o", "SCHEMA_FAILURE")).toSet
    )
    val refused = rej.filter(_.reason.contains(s"match candidate ${e.decisionId}"))
    assertEquals(refused.map(_.locator).toSet, f._2.drop(2).map(o => s"line-offset=$o").toSet)
    assert(rej.exists(_.reason.contains("unknown format 'candidate-pair-v0'")), rej.toString)
    // the refused candidate is not written; every written one validates
    import Validators.given
    val cs = TestSupport
      .partFiles(e.st9.resolve("match-candidates"))
      .flatMap(TestSupport.readGzLines)
      .map(l => Json.parse[MatchCandidate](l).fold(m => fail(m), identity))
    assertEquals(cs.size, 6)
    assert(!cs.exists(_.candidateId == e.decisionId))
    cs.foreach(x => assertEquals(Validation.validate(x).left.toOption, None, x.candidateId))
  }
}
