package scholarchain.hadoop

import java.nio.file.{Files, Path}

import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.layout.CuratedLayout.RecordTypes
import scholarchain.core.layout.RecordKeys
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.hadoop.common.Counters
import scholarchain.hadoop.jobs.{
  DblpExtractJob,
  JobSupport,
  MentionPairsJob,
  MentionTeamsJob,
  OversizeTeamReport,
  SourceRekeyJob,
  SourceTeamStats
}
import scholarchain.hadoop.pipeline.HadoopPipeline
import scholarchain.hadoop.source.{
  CrossrefNormalizer,
  NormalizedWork,
  OpenAlexNormalizer,
  SourceDiagnosticCodes
}

/**
 * Work order HP2 (D1 items 3, 4, 7): `work-topics` and `source-mention-attributes` from the
 * OpenAlex and Crossref normalizers, and teams, authorships and pairs for every source (README job
 * 6). Unit tests on the Phase 4 fixtures, the REAL Phase 3 samples and crafted records; pipeline
 * tests on the shared Phase 4 run ([[SharedRuns.phase4]]) plus reruns of the two team jobs only (no
 * new full pipeline run). SYNTHETIC fixtures and the committed REAL samples only.
 */
class HP2Suite extends munit.FunSuite {
  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(15, "min")

  private val runId = TestSupport.runId(2201L)
  private val Snap = TestSupport.SyntheticSnapshot
  private val OaP4 = "openalex/phase4/openalex-works-phase4.synthetic.jsonl"
  private val CrP4 = "crossref/phase4/crossref-works-phase4.synthetic.jsonl"
  private val OaReal = "openalex/openalex-works.real.jsonl"
  private val CrReal = "crossref/crossref-works.real.jsonl"

  private def lines(rel: String): Vector[String] =
    Files
      .readAllLines(TestSupport.sample(rel))
      .toArray(Array.empty[String])
      .toVector
      .filter(_.strip().nonEmpty)

  private def normalized(source: SourceType, rel: String): Vector[NormalizedWork] =
    lines(rel).flatMap { l =>
      val r =
        if (source == SourceType.OpenAlex) OpenAlexNormalizer.normalize(l, "file:/x", Snap, runId)
        else CrossrefNormalizer.normalize(l, "file:/x", Snap, runId)
      r.toOption
    }

  private def assertWellFormed(ns: Vector[NormalizedWork], what: String): Unit = {
    assert(ns.nonEmpty, what)
    ns.foreach { n =>
      // every record validates; one attributes record per mention, in position order
      (n.workTopics.flatMap(Validation.errors(_)) ++
        n.mentionAttributes.flatMap(Validation.errors(_))) match {
        case Vector() => ()
        case es => fail(s"$what ${n.work.sourceRecordId}: $es")
      }
      assertEquals(n.mentionAttributes.map(_.mentionId), n.work.authors.map(_.mentionId), what)
      assertEquals(n.workTopics.map(RecordKeys.sourceWorkTopic).distinct.size, n.workTopics.size)
      n.workTopics.foreach(t => assertEquals(t.provenance, n.work.provenance))
      n.mentionAttributes.foreach(a => assertEquals(a.provenance, n.work.provenance))
    }
  }

  test("HP2 item 2/3: every Phase 4 and REAL sample record gives valid links and attributes") {
    Vector(
      (SourceType.OpenAlex, OaP4),
      (SourceType.OpenAlex, OaReal),
      (SourceType.Crossref, CrP4),
      (SourceType.Crossref, CrReal)
    ).foreach((s, rel) => assertWellFormed(normalized(s, rel), rel))
    // the REAL OpenAlex sample carries topics; every record of the REAL Crossref sample has an
    // empty `subject` list (HP3 item 0, review U1-NIT-4: observed on the committed sample), so it
    // gives no subject link
    assert(normalized(SourceType.OpenAlex, OaReal).exists(_.workTopics.nonEmpty))
    val crReal = normalized(SourceType.Crossref, CrReal)
    assertEquals(crReal.size, 5)
    assert(lines(CrReal).forall(_.contains("\"subject\":[]")))
    assert(crReal.forall(_.workTopics.isEmpty))
    assert(normalized(SourceType.OpenAlex, OaReal).forall(_.mentionAttributes.forall { a =>
      a.positionLabel.isDefined && a.givenName.isEmpty && a.orcidAuthenticated.isEmpty
    }))
  }

  test("HP2 item 2: golden work-topic links (OpenAlex W99990000000001, Crossref p4-0003)") {
    val oa = normalized(SourceType.OpenAlex, OaP4)
      .find(_.work.sourceRecordId == "W99990000000001")
      .get
    val sw = StableIds.sourceWork(SourceType.OpenAlex, "W99990000000001").toOption.get
    val tp = StableIds.topic("T999900001").toOption.get
    assertEquals(tp, "tp1:openalex:T999900001")
    // primary_topic repeats topics[0]: it is still its own record (another field path)
    assertEquals(
      oa.workTopics.map(t => (t.sourceWorkId, t.fieldPath, t.topicId, t.label, t.sourceScore)),
      Vector(
        (sw, "topics[0]", Some(tp), "Synthetic Topic Alpha", Some(0.9)),
        (sw, "primary_topic", Some(tp), "Synthetic Topic Alpha", Some(0.9))
      )
    )
    assertEquals(oa.workTopics.map(_.workId).distinct, Vector(oa.work.workId))
    val cr = normalized(SourceType.Crossref, CrP4)
      .find(_.work.sourceRecordId == "10.5555/scholarchain-synthetic-p4-0003")
      .get
    assertEquals(
      cr.workTopics.map(t => (t.fieldPath, t.topicId, t.label, t.sourceScore)),
      Vector(("subject[0]", None, "Synthetic Subject Alpha", None))
    )
    // the canonical JSON line of a link (key order sorted, §6.1)
    assert(Json.canonicalLine(cr.workTopics.head).contains("\"topicId\":null"))
  }

  test(
    "HP2 item 3: golden source mention attributes (OpenAlex W99990000000001, Crossref p4-0003)"
  ) {
    val oa = normalized(SourceType.OpenAlex, OaP4)
      .find(_.work.sourceRecordId == "W99990000000001")
      .get
    assertEquals(
      oa.mentionAttributes.map(a =>
        (
          a.position,
          a.givenName,
          a.familyName,
          a.sourceDisplayName,
          a.positionLabel,
          a.affiliationTexts,
          a.orcidAuthenticated
        )
      ),
      Vector("first" -> "First", "middle" -> "Second", "last" -> "Third").zipWithIndex.map {
        case ((label, n), i) =>
          (
            i + 1,
            None,
            None,
            Some(s"Linkage Synthetic-$n"),
            Some(label),
            Vector("Synthetic University of Example, Placeholder City"),
            None
          )
      }
    )
    val cr = normalized(SourceType.Crossref, CrP4)
      .find(_.work.sourceRecordId == "10.5555/scholarchain-synthetic-p4-0003")
      .get
    assertEquals(
      cr.mentionAttributes.map(a =>
        (
          a.mentionId,
          a.givenName,
          a.familyName,
          a.sourceDisplayName,
          a.positionLabel,
          a.affiliationTexts,
          a.orcidAuthenticated
        )
      ),
      Vector(
        ("Synthetic-First", "first", Some(true)),
        ("Synthetic-Second", "additional", None),
        ("Synthetic-Third", "additional", None)
      ).zipWithIndex.map { case ((fam, seq, auth), i) =>
        (
          StableIds
            .authorMention(SourceType.Crossref, "10.5555/scholarchain-synthetic-p4-0003", i + 1)
            .toOption
            .get,
          Some("Linkage"),
          Some(fam),
          None,
          Some(seq),
          Vector("Synthetic University of Example"),
          auth
        )
      }
    )
  }

  test("HP2 items 2/3: crafted shapes: score, subject, flag, display name, blank texts") {
    val oa = OpenAlexNormalizer
      .normalize(
        """{"id":"https://openalex.org/W99990000000091","title":"Crafted HP2 Title","type":"article",""" +
          """"authorships":[{"author":{"display_name":"Second Name"},"raw_author_name":"Raw Name",""" +
          """"author_position":7,"raw_affiliation_strings":["A1"," ","A1",3]},""" +
          """{"author":{"display_name":"Only Display"}}],""" +
          """"topics":[{"id":"https://openalex.org/T1","display_name":"T one","score":"high"},""" +
          """{"id":"not-a-topic","display_name":"No ID","score":0.5},{"id":"https://openalex.org/T3"}],""" +
          """"primary_topic":{"id":"https://openalex.org/T1","display_name":"T one","score":1}}""",
        "file:/x",
        Snap,
        runId
      )
      .fold(r => fail(r.toString), identity)
    assertEquals(
      oa.workTopics.map(t => (t.fieldPath, t.topicId, t.label, t.sourceScore)),
      Vector(
        ("topics[0]", Some("tp1:openalex:T1"), "T one", None),
        ("topics[1]", None, "No ID", Some(0.5)),
        ("primary_topic", Some("tp1:openalex:T1"), "T one", Some(1.0))
      )
    )
    // a non-object topics[] entry is reported once (by the normalizer), not again for the links
    val shaped = OpenAlexNormalizer
      .normalize(
        """{"id":"https://openalex.org/W99990000000093","title":"Crafted HP2 Title","type":"x",""" +
          """"topics":[7,{"id":"https://openalex.org/T2","display_name":"Two"}]}""",
        "file:/x",
        Snap,
        runId
      )
      .fold(r => fail(r.toString), identity)
    assertEquals(shaped.issues.count(_.field == "topics[0]"), 1)
    assertEquals(shaped.workTopics.map(_.fieldPath), Vector("topics[1]"))
    val ma = oa.mentionAttributes
    // raw_author_name used: the second name is author.display_name; else no second name
    assertEquals(ma.map(_.sourceDisplayName), Vector(Some("Second Name"), None))
    assertEquals(ma.map(_.positionLabel), Vector(None, None))
    assertEquals(ma.head.affiliationTexts, Vector("A1", "A1"))
    def issues(code: String) = oa.issues.filter(_.code == code).map(_.field)
    assertEquals(
      issues(SourceDiagnosticCodes.UnexpectedShape).toSet,
      Set(
        "topics[0].score",
        "authorships[0].author_position",
        "authorships[0].raw_affiliation_strings[3]"
      )
    )
    val cr = CrossrefNormalizer
      .normalize(
        """{"DOI":"10.5555/scholarchain-synthetic-hp2-0091","title":["Crafted HP2 Title"],""" +
          """"type":"journal-article","subject":"not a list","author":[{"given":"G","family":"F",""" +
          """"sequence":"first","authenticated-orcid":"yes","affiliation":[{"name":"N1"},{"id":[]},""" +
          """{"name":""}]},{"name":"Org Author"}]}""",
        "file:/x",
        Snap,
        runId
      )
      .fold(r => fail(r.toString), identity)
    assertEquals(cr.workTopics, Vector.empty)
    assertEquals(
      cr.mentionAttributes.map(a =>
        (a.givenName, a.familyName, a.positionLabel, a.affiliationTexts, a.orcidAuthenticated)
      ),
      Vector(
        (Some("G"), Some("F"), Some("first"), Vector("N1"), None),
        (None, None, None, Vector.empty, None)
      )
    )
    assertEquals(
      cr.issues.filter(_.code == SourceDiagnosticCodes.UnexpectedShape).map(_.field).toSet,
      Set("subject", "author[0].authenticated-orcid")
    )
    val subj = CrossrefNormalizer
      .normalize(
        """{"DOI":"10.5555/scholarchain-synthetic-hp2-0092","title":["T"],"type":"x",""" +
          """"subject":["S0","  ",null,{"a":1},"S4"]}""",
        "file:/x",
        Snap,
        runId
      )
      .fold(r => fail(r.toString), identity)
    assertEquals(
      subj.workTopics.map(t => t.fieldPath -> t.label),
      Vector("subject[0]" -> "S0", "subject[4]" -> "S4")
    )
    assertEquals(
      subj.issues.filter(i => i.field.startsWith("subject")).map(i => i.code -> i.field),
      Vector(
        SourceDiagnosticCodes.InvalidAttribute -> "subject[1]",
        SourceDiagnosticCodes.UnexpectedShape -> "subject[3]"
      )
    )
  }

  // ---- pipeline: the shared Phase 4 run (DBLP, OpenAlex, Crossref, ORCID fixtures) ----

  private lazy val shared = SharedRuns.phase4
  private def r = shared._1
  private def out(k: String): Vector[String] = TestSupport.linesOf(r.outputs(k))

  private def sorted(ls: Vector[String], key: String => String): Boolean =
    ls.map(key).sliding(2).forall {
      case Vector(a, b) => IdEncoding.compareUtf8(a, b) < 0
      case _ => true
    }

  test("HP2 items 2/3: curated work-topics and source-mention-attributes: valid, unique, sorted") {
    val rekey = r.job(SourceRekeyJob.Name)
    Vector(
      RecordTypes.WorkTopics -> Counters.WorkTopics,
      RecordTypes.SourceMentionAttributes -> Counters.SourceMentionAttributes
    ).foreach { (rt, counter) =>
      var total = 0L
      Vector("openalex", "crossref").foreach { s =>
        val k = s"$rt/$s/$Snap"
        val d = TestSupport.localPath(r.outputs(k))
        assert(Files.exists(d.resolve("_SUCCESS")), k)
        TestSupport.partFiles(d).foreach { p =>
          val ls = TestSupport.readGzLines(p)
          val key: String => String =
            if (rt == RecordTypes.WorkTopics)
              l => RecordKeys.sourceWorkTopic(Json.parseValidated[SourceWorkTopic](l).toOption.get)
            else
              l =>
                RecordKeys.sourceMentionAttributes(
                  Json.parseValidated[SourceMentionAttributes](l).toOption.get
                )
          ls.foreach { l =>
            val ok =
              if (rt == RecordTypes.WorkTopics) Json.parseValidated[SourceWorkTopic](l).isRight
              else Json.parseValidated[SourceMentionAttributes](l).isRight
            assert(ok, l)
          }
          assert(sorted(ls, key), s"$k $p")
        }
        val all = out(k)
        assert(all.nonEmpty, k)
        total += all.size
      }
      assertEquals(rekey.counter(Counters.OutputGroup, counter), total, rt)
    }
    // one attributes record per curated author mention, same IDs (OpenAlex and Crossref)
    Vector("openalex", "crossref").foreach { s =>
      val mentions = out(s"${RecordTypes.AuthorMentions}/$s/$Snap")
        .map(upickle.default.read[AuthorMention](_).mentionId)
      val attrs = out(s"${RecordTypes.SourceMentionAttributes}/$s/$Snap")
        .map(upickle.default.read[SourceMentionAttributes](_).mentionId)
      assertEquals(attrs.sorted, mentions.sorted, s)
    }
    // the run manifest lists nothing new; the run report lists the new directories
    assert(r.outputs.contains(s"${RecordTypes.WorkTopics}/openalex/$Snap"))
  }

  private def teams: Vector[MentionTeam] =
    out(RecordTypes.MentionTeams).map(upickle.default.read[MentionTeam](_))

  test("HP2 item 4: teams, authorships and pairs for every source; counters per source") {
    val ts = teams
    val works = r.outputs.keys.toVector
      .filter(_.startsWith(s"${RecordTypes.Works}/"))
      .flatMap(k => out(k).map(upickle.default.read[WorkRecord](_)))
    val mt = r.job(MentionTeamsJob.Name)
    val mp = r.job(MentionPairsJob.Name)
    def tc(job: scholarchain.hadoop.pipeline.JobReport, s: SourceType, n: String) =
      job.counter(Counters.TeamSourceGroup, Counters.teamSource(s, n))
    val authorships =
      out(RecordTypes.MentionAuthorships).map(upickle.default.read[MentionAuthorship](_))
    val pairs =
      out(RecordTypes.MentionPairCandidates).map(upickle.default.read[MentionPairCandidate](_))
    Vector(SourceType.Dblp, SourceType.OpenAlex, SourceType.Crossref).foreach { s =>
      val st = ts.filter(_.source == s)
      // one team per retained work of the source
      assertEquals(st.size, works.count(_.source == s), s.wire)
      assert(st.nonEmpty, s.wire)
      assertEquals(tc(mt, s, Counters.SourceTeams), st.size.toLong, s.wire)
      // n(n-1)/2 per team
      val expanded = st.map(t => MentionPairs.pairCount(t.authorCount.toLong)).sum
      assertEquals(tc(mp, s, Counters.SourcePairsExpanded), expanded, s.wire)
      assertEquals(tc(mp, s, Counters.SourceAuthorships), st.map(_.authorCount.toLong).sum, s.wire)
      assertEquals(authorships.count(_.source == s).toLong, st.map(_.authorCount.toLong).sum)
      assertEquals(tc(mp, s, Counters.SourcePairs), pairs.count(_.source == s).toLong, s.wire)
      // the team of each work: its mentions in position order, its year
      val byId = works
        .filter(_.source == s)
        .map(w => StableIds.sourceWork(s, w.sourceRecordId).toOption.get -> w)
        .toMap
      st.foreach { t =>
        val w = byId(t.sourceWorkId)
        assertEquals(t.mentionIds, w.authors.map(_.mentionId))
        assertEquals(t.year, w.year)
      }
    }
    // per-source counters sum to the job totals
    assertEquals(
      Vector(SourceType.Dblp, SourceType.OpenAlex, SourceType.Crossref)
        .map(tc(mt, _, Counters.SourceTeams))
        .sum,
      mt.counter(Counters.OutputGroup, Counters.MentionTeams)
    )
    assertEquals(
      Vector(SourceType.Dblp, SourceType.OpenAlex, SourceType.Crossref)
        .map(tc(mp, _, Counters.SourcePairsExpanded))
        .sum,
      mp.counter(Counters.OutputGroup, Counters.PairsExpanded)
    )
    // OpenAlex and Crossref authorships carry the work's year (job 5's yearDistance input)
    assert(authorships.exists(a => a.source == SourceType.OpenAlex && a.year.isDefined))
    assert(authorships.exists(a => a.source == SourceType.Crossref && a.year.isDefined))
    // the per-source report: one line per source, consistent with the teams
    assertEquals(r.largestTeamBySource.map(_.source), Vector("CROSSREF", "DBLP", "OPENALEX"))
    r.largestTeamBySource.foreach { l =>
      val st = ts.filter(_.source.wire == l.source)
      assertEquals(l.maxTeamSize, st.map(_.authorCount).max, l.source)
      assertEquals(l.teams, st.size.toLong, l.source)
      assertEquals(l.pairCount, MentionPairs.pairCount(l.maxTeamSize.toLong))
      assertEquals(l.format, MentionTeamsJob.SourceTeamStatsFormat)
    }
    // the job order: README job 2 before the team jobs
    val names = HadoopPipeline.JobNames
    assert(names.indexOf("source-rekey") < names.indexOf(MentionTeamsJob.Name))
    assert(names.indexOf(MentionPairsJob.Name) < names.indexOf("orcid-normalize"))
  }

  test("HP2 item 4: job 5 gets years for OpenAlex and Crossref mentions (yearDistance)") {
    val years = out(RecordTypes.MentionAuthorships)
      .map(upickle.default.read[MentionAuthorship](_))
      .map(a => a.mentionId -> (a.source, a.year))
      .toMap
    val mm = out(RecordTypes.MatchCandidates)
      .map(upickle.default.read[MatchCandidate](_))
      .filter(_.candidateKind == MatchCandidateKind.MentionMention)
    assert(mm.nonEmpty)
    // every mention side now has an authorship record (all three sources)
    mm.foreach(m => assert(years.contains(m.leftId) && years.contains(m.rightId), m.candidateId))
    val withBoth = mm.filter(m => years(m.leftId)._2.isDefined && years(m.rightId)._2.isDefined)
    withBoth.foreach { m =>
      assertEquals(
        m.features.get("yearDistance"),
        Some(math.abs(years(m.leftId)._2.get - years(m.rightId)._2.get).toDouble),
        m.candidateId
      )
    }
    // before HP2 a pair with an OpenAlex or Crossref side always omitted yearDistance
    assert(
      withBoth.exists(m =>
        Set(years(m.leftId)._1, years(m.rightId)._1).exists(_ != SourceType.Dblp)
      ),
      "no OpenAlex or Crossref mention pair with a yearDistance"
    )
    // the omission counter is exactly the pairs where a year is unknown
    val j = r.job(scholarchain.hadoop.jobs.CandidateJobs.CandidatesName)
    assertEquals(
      j.counter(
        scholarchain.hadoop.jobs.CandidateJobs.OmittedGroup,
        scholarchain.hadoop.jobs.CandidateJobs
          .omitted(MatchCandidateKind.MentionMention, "yearDistance")
      ),
      (mm.size - withBoth.size).toLong
    )
  }

  private lazy val scratch: Path = {
    val d = TestSupport.tempDir("scholarchain-hp2")
    Runtime.getRuntime.addShutdownHook(new Thread(() => TestSupport.deleteTree(d)))
    d
  }

  private def bytes(p: Path): Vector[(String, Vector[Byte])] =
    TestSupport.partFiles(p).map(f => (f.getFileName.toString, Files.readAllBytes(f).toVector))

  test("HP2 item 4: DBLP team output is byte-identical to a DBLP-only run of the team jobs") {
    val conf = TestSupport.localConf(scratch.resolve("dblp-conf"))
    val label = RunIds.snapshotLabel(r.runId).toOption.get
    val root = shared._2
    val q = (p: Path) => JobSupport.qualified(JobSupport.path(p.toUri.toString), conf)
    val dblpWorks =
      TestSupport.partFiles(TestSupport.localPath(r.outputs(s"${RecordTypes.Works}/$Snap"))).map(q)
    val attrs = TestSupport
      .partFiles(
        root.resolve(
          s"_work/hadoop/run=$label/${DblpExtractJob.Name}/${DblpExtractJob.attributesBase(Snap)}"
        )
      )
      .map(q)
    assert(dblpWorks.nonEmpty && attrs.nonEmpty)
    val hc = TestSupport.hadoopConfig(TestSupport.rootUri(scratch.resolve("dblp-root")))
    val tStaging = scratch.resolve("dblp-teams")
    HadoopPipeline.mentionTeams(
      conf,
      hc,
      r.runId,
      dblpWorks,
      attrs,
      JobSupport.path(tStaging.toUri.toString)
    )
    // test runtime (work order HP2 item 5): the pair rerun leaves out the oversize teams (the
    // 1000-author giant team alone is 499 500 pairs); their lines are left out of the comparison
    val rerunTeams = TestSupport
      .partFiles(tStaging.resolve("mention-teams"))
      .flatMap(TestSupport.readGzLines)
    val (oversize, kept) =
      rerunTeams.partition(l => upickle.default.read[MentionTeam](l).authorCount > 100)
    assert(oversize.nonEmpty && kept.nonEmpty)
    val excluded = oversize.map(l => upickle.default.read[MentionTeam](l).sourceWorkId)
    val keptFile = scratch.resolve("dblp-kept-teams/teams.jsonl")
    Files.createDirectories(keptFile.getParent)
    Files.writeString(keptFile, kept.mkString("", "\n", "\n"))
    val pStaging = scratch.resolve("dblp-pairs")
    HadoopPipeline.mentionPairs(
      conf,
      hc,
      r.runId,
      Vector(q(keptFile)),
      JobSupport.path(pStaging.toUri.toString)
    )
    def notExcluded(l: String): Boolean =
      !excluded.exists(sw => l.contains(s"\"sourceWorkId\":\"$sw\""))
    // DBLP curated author mentions and attributes: the same bytes, file by file
    assertEquals(
      bytes(tStaging.resolve(s"author-mentions/snapshot=$Snap")),
      bytes(TestSupport.localPath(r.outputs(s"${RecordTypes.AuthorMentions}/$Snap")))
    )
    assertEquals(
      bytes(tStaging.resolve(DblpExtractJob.attributesBase(Snap))),
      bytes(TestSupport.localPath(r.outputs(s"${RecordTypes.SourceWorkAttributes}/$Snap")))
    )
    // teams (all of them), authorships and pairs (all but the oversize teams'): in each part file,
    // the DBLP lines of the all-source run are the lines of the DBLP-only run, in the same order
    Vector(
      (RecordTypes.MentionTeams, tStaging.resolve("mention-teams"), (_: String) => true),
      (RecordTypes.MentionAuthorships, pStaging.resolve("mention-authorships"), notExcluded),
      (RecordTypes.MentionPairCandidates, pStaging.resolve("mention-pair-candidates"), notExcluded)
    ).foreach { (rt, only, keep) =>
      val all = TestSupport.partFiles(TestSupport.localPath(r.outputs(rt)))
      val dblp = TestSupport.partFiles(only)
      assertEquals(all.map(_.getFileName.toString), dblp.map(_.getFileName.toString), rt)
      all.zip(dblp).foreach { (a, d) =>
        val filtered =
          TestSupport.readGzLines(a).filter(l => l.contains("\"source\":\"DBLP\"") && keep(l))
        assertEquals(filtered, TestSupport.readGzLines(d), s"$rt $a")
      }
      assert(dblp.flatMap(TestSupport.readGzLines).nonEmpty, rt)
    }
    // the oversize DBLP teams of the all-source run are exactly the excluded ones
    assertEquals(
      r.oversizeTeams.filter(_.source == "DBLP").map(_.sourceWorkId).toSet,
      excluded.toSet
    )
  }

  test("HP2 item 4: oversize OpenAlex and Crossref teams are counted, reported, never dropped") {
    val conf = TestSupport.localConf(scratch.resolve("oversize-conf"))
    val q = (p: Path) => JobSupport.qualified(JobSupport.path(p.toUri.toString), conf)
    val ins = Vector("openalex", "crossref").flatMap(s =>
      TestSupport.partFiles(TestSupport.localPath(r.outputs(s"${RecordTypes.Works}/$s/$Snap")))
    )
    val hc =
      TestSupport.hadoopConfig(TestSupport.rootUri(scratch.resolve("oversize-root")), threshold = 2)
    val staging = scratch.resolve("oversize-teams")
    val rep = HadoopPipeline.mentionTeams(
      conf,
      hc,
      r.runId,
      ins.map(q),
      Vector.empty,
      JobSupport.path(staging.toUri.toString)
    )
    val ts = TestSupport
      .partFiles(staging.resolve("mention-teams"))
      .flatMap(TestSupport.readGzLines)
      .map(upickle.default.read[MentionTeam](_))
    val big = ts.filter(_.authorCount > 2)
    assert(
      big.exists(_.source == SourceType.OpenAlex) && big.exists(_.source == SourceType.Crossref)
    )
    val reports = TestSupport
      .partFiles(staging.resolve("oversize-teams"))
      .flatMap(TestSupport.readGzLines)
      .map(upickle.default.read[OversizeTeamReport](_))
    assertEquals(reports.map(_.sourceWorkId).toSet, big.map(_.sourceWorkId).toSet)
    reports.foreach(o => assertEquals(o.pairCount, MentionPairs.pairCount(o.teamSize.toLong)))
    assertEquals(rep.counter(Counters.OversizeAuthorTeam), big.size.toLong)
    Vector(SourceType.OpenAlex, SourceType.Crossref).foreach { s =>
      assertEquals(
        rep.counter(Counters.TeamSourceGroup, Counters.teamSource(s, Counters.SourceOversizeTeams)),
        big.count(_.source == s).toLong,
        s.wire
      )
    }
    // no author mentions are curated by this job for OpenAlex or Crossref
    assertEquals(
      TestSupport.partFiles(staging.resolve(s"author-mentions/snapshot=$Snap")),
      Vector.empty
    )
    // every team is written, oversize or not
    assertEquals(ts.size.toLong, rep.counter(Counters.OutputGroup, Counters.MentionTeams))
    val stats = TestSupport
      .partFiles(staging.resolve("team-stats-by-source"))
      .flatMap(TestSupport.readGzLines)
      .map(upickle.default.read[SourceTeamStats](_))
    assertEquals(SourceTeamStats.reduce(stats).map(_.source), Vector("CROSSREF", "OPENALEX"))
  }
}
