package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.Json
import scholarchain.core.layout.CuratedLayout.RecordTypes
import scholarchain.core.layout.{JsonLinesFiles, RecordKeys}
import scholarchain.core.model.*
import scholarchain.core.validation.Validators.given
import scholarchain.hadoop.common.{
  Counters,
  NonCanonicalIds,
  RejectReasons,
  RejectRecord,
  StablePartition
}
import scholarchain.hadoop.jobs.{
  ExactIdentifierGroup,
  ExactIdentifiersJob,
  JobSupport,
  OrcidNormalizeJob
}
import scholarchain.hadoop.pipeline.HadoopPipeline

/**
 * Work order HP1, items 2 to 4, with the Hadoop local runner: README job 3 (`exact-identifiers`)
 * and `orcid-normalize` in the shared Phase 4 run ([[SharedRuns.phase4]]: DBLP, OpenAlex, Crossref
 * and ORCID fixtures, two reduce tasks per job). SYNTHETIC fixtures only.
 */
class ExactIdentifierSuite extends munit.FunSuite {
  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(15, "min")

  private lazy val shared = SharedRuns.phase4
  private def r = shared._1
  private lazy val scratch: Path = {
    val d = TestSupport.tempDir("scholarchain-exact-ids")
    Runtime.getRuntime.addShutdownHook(new Thread(() => TestSupport.deleteTree(d)))
    d
  }
  private val Snap = TestSupport.SyntheticSnapshot

  private def keys(prefix: String): Vector[String] =
    r.outputs.keys.toVector.filter(_.startsWith(prefix)).sorted

  private def occurrenceDirs: Vector[String] = keys(s"${RecordTypes.ExactIdentifiers}/")

  private def occurrences: Vector[ExactIdentifierOccurrence] =
    occurrenceDirs.flatMap(k => TestSupport.linesOf(r.outputs(k))).map { l =>
      Json.parseValidated[ExactIdentifierOccurrence](l).fold(e => fail(s"$l: $e"), identity)
    }

  private def job = r.job(ExactIdentifiersJob.Name)
  private def xc(name: String) = job.counter(ExactIdentifiersJob.Group, name)

  test("job 3: one directory per (source, snapshot); every relation kind on the fixtures") {
    assertEquals(
      occurrenceDirs,
      Vector("crossref", "dblp", "openalex", "orcid").map(s =>
        s"${RecordTypes.ExactIdentifiers}/$s/$Snap"
      )
    )
    val os = occurrences
    assertEquals(os.map(_.relation).toSet, IdentifierRelation.values.toSet)
    def has(rel: IdentifierRelation, src: SourceType, ns: String, v: String, f: String) =
      assert(
        os.exists(o =>
          o.relation == rel && o.source == src && o.namespace == ns && o.value == v && o.fieldPath == f
        ),
        s"$rel $src $ns:$v at $f"
      )
    // Crossref relation (gap h): RELATED_WORK_ID, never the work's arXiv ID
    has(
      IdentifierRelation.RelatedWorkId,
      SourceType.Crossref,
      "arxiv",
      "2601.99021",
      "relation.has-preprint[0].id"
    )
    // ORCID claimed works (CLAIMED_WORK_ID) and the record's own iD (RECORD_ID, no sw1:)
    has(
      IdentifierRelation.ClaimedWorkId,
      SourceType.Orcid,
      "arxiv",
      "2601.99003",
      "activities-summary.works.group[0].external-ids.external-id[1].external-id-value"
    )
    has(
      IdentifierRelation.RecordId,
      SourceType.Orcid,
      "orcid",
      "0000-0000-0001-119X",
      "orcid-identifier.path"
    )
    assert(os.filter(_.source == SourceType.Orcid).forall(_.sourceWorkId.isEmpty))
    // DBLP: both DOIs of the shared-DOI pair are WORK_IDs at their ee path, normalized
    has(
      IdentifierRelation.WorkId,
      SourceType.Dblp,
      "doi",
      "10.5555/scholarchain-synthetic-p4-0019",
      "ee[0]"
    )
    has(IdentifierRelation.RecordId, SourceType.Dblp, "dblp", "conf/synthp4/DupDoiB24", "key")
    // AUTHOR_ID carries the position and the am1: of that position
    val a = os.filter(_.relation == IdentifierRelation.AuthorId)
    assert(a.nonEmpty)
    a.foreach { o =>
      assertEquals(
        o.mentionId,
        scholarchain.core.ids.StableIds
          .authorMention(o.source, o.sourceRecordId, o.position.get)
          .toOption
      )
    }
    // claimed IDs in non-work namespaces never become occurrences (CD2)
    assert(
      os.filter(o => o.relation == IdentifierRelation.ClaimedWorkId)
        .forall(o => Set("doi", "arxiv", "dblp", "openalex").contains(o.namespace))
    )
  }

  test("job 3: every line validates, files are sorted by the file key, keys unique per directory") {
    occurrenceDirs.foreach { k =>
      val dir = TestSupport.localPath(r.outputs(k))
      assert(Files.exists(dir.resolve("_SUCCESS")), k)
      val all = TestSupport.partFiles(dir).flatMap { f =>
        val ls = TestSupport.readGzLines(f)
        val ks = ls
          .map(l => RecordKeys.exactIdentifier(upickle.default.read[ExactIdentifierOccurrence](l)))
        assertEquals(ks, ks.sortWith((x, y) => IdEncoding.compareUtf8(x, y) < 0), f.toString)
        ls.foreach(l =>
          assertEquals(l, Json.canonicalLine(upickle.default.read[ExactIdentifierOccurrence](l)))
        )
        ks
      }
      assertEquals(all.distinct.size, all.size, k)
    }
  }

  test("job 3: partition contiguity across two reduce tasks: one identifier, one part file") {
    assertEquals(job.reduceTasks, 2)
    var parts = Set.empty[Int]
    occurrenceDirs.foreach { k =>
      val dir = TestSupport.localPath(r.outputs(k))
      val byPrefix = TestSupport.partFiles(dir).flatMap { f =>
        val n = JsonLinesFiles.partitionOf(f.getFileName.toString).get
        TestSupport
          .readGzLines(f)
          .map(l =>
            RecordKeys
              .exactIdentifierPartition(upickle.default.read[ExactIdentifierOccurrence](l)) -> n
          )
      }
      byPrefix.groupBy(_._1).foreach { (prefix, xs) =>
        val ns = xs.map(_._2).distinct
        assertEquals(ns.size, 1, s"$k: $prefix spans part files $ns")
        // the partition is the FNV-1a hash of the prefix only, the same in every directory
        val b = prefix.getBytes(StandardCharsets.UTF_8)
        assertEquals(ns.head, StablePartition.of(b, b.length, 2), prefix)
        parts += ns.head
      }
    }
    assertEquals(parts, Set(0, 1), "both reduce tasks wrote occurrences")
  }

  test("job 3: counters reconcile (occurrences = sum per namespace = sum per relation = lines)") {
    val os = occurrences
    assertEquals(xc(ExactIdentifiersJob.Occurrences), os.size.toLong)
    assertEquals(job.counter(Counters.Accepted), os.size.toLong)
    val g = job.counters(ExactIdentifiersJob.Group)
    assertEquals(g.filter(_._1.startsWith("NS:")).values.sum, os.size.toLong)
    assertEquals(
      g.filter((n, _) => IdentifierRelation.values.exists(rel => n.endsWith(s":${rel.wire}")))
        .values
        .sum,
      os.size.toLong
    )
    os.groupBy(_.namespace).foreach { (ns, xs) =>
      assertEquals(xc(ExactIdentifiersJob.namespaceCounter(ns)), xs.size.toLong, ns)
    }
    // the input is exactly the occurrence lines the three normalizing jobs wrote
    val written = Vector("dblp-extract", "source-normalize", OrcidNormalizeJob.Name)
      .map(j => r.job(j).counter(Counters.OutputGroup, JobSupport.OccurrenceLines))
      .sum
    assertEquals(job.counter(Counters.Input), written)
    assertEquals(
      job.counter(Counters.Input),
      job.counter(Counters.Accepted) + job.counter(Counters.Duplicate) + job.counter(
        Counters.Rejected
      )
    )
    assertEquals(job.counter(Counters.Rejected), 0L)
    // distinct keys and duplicate keys
    val byKey = os.groupBy(RecordKeys.exactIdentifierPartition)
    assertEquals(xc(ExactIdentifiersJob.Keys), byKey.size.toLong)
    assertEquals(
      xc(ExactIdentifiersJob.DuplicateKeys),
      byKey.count(_._2.map(o => (o.source, o.sourceRecordId)).distinct.size > 1).toLong
    )
    assertEquals(
      xc(ExactIdentifiersJob.CrossSourceKeys),
      byKey.count(_._2.map(_.source).distinct.size > 1).toLong
    )
    assert(xc(ExactIdentifiersJob.CrossSourceKeys) > 0L)
  }

  test("job 3: occurrences agree with the curated records of the run") {
    val os = occurrences
    def curated[A: upickle.default.ReadWriter](rt: String): Vector[A] =
      keys(s"$rt/").filterNot(_.contains("/orcid/") && rt != RecordTypes.PersonRecords).flatMap {
        k =>
          TestSupport.linesOf(r.outputs(k)).map(upickle.default.read[A](_))
      }
    val works = curated[WorkRecord](RecordTypes.Works)
    val persons = curated[PersonRecord](RecordTypes.PersonRecords)
    assertEquals(
      os.filter(_.relation == IdentifierRelation.RecordId)
        .map(o => (o.source, o.sourceRecordId))
        .toSet,
      works.map(w => (w.source, w.sourceRecordId)).toSet ++
        persons.map(p => (p.source, p.sourceRecordId)).toSet
    )
    // every curated mention ORCID is one AUTHOR_ID occurrence at its position
    assertEquals(
      os.filter(o => o.relation == IdentifierRelation.AuthorId && o.namespace == "orcid")
        .map(o => (o.mentionId.get, o.value))
        .toSet,
      works.flatMap(_.authors).flatMap(m => m.orcid.map(m.mentionId -> _)).toSet
    )
    // every claimed work-namespace ID with relationship self is a CLAIMED_WORK_ID
    assertEquals(
      os.filter(_.relation == IdentifierRelation.ClaimedWorkId)
        .map(o => (o.sourceRecordId, o.value))
        .toSet,
      persons
        .flatMap(p =>
          p.claimedWorks.flatMap(w =>
            w.externalIds.zip(w.relationships).collect {
              case (e, "self") if Set("doi", "arxiv", "dblp").contains(e.namespace) =>
                p.sourceRecordId -> e.id
            }
          )
        )
        .toSet
    )
    // the work DOI of every DBLP, OpenAlex record is a WORK_ID (Crossref: the RECORD_ID)
    works
      .filter(_.source != SourceType.Crossref)
      .flatMap(w => w.doi.map(w.sourceRecordId -> _))
      .foreach { (id, d) =>
        assert(
          os.exists(o =>
            o.sourceRecordId == id && o.relation == IdentifierRelation.WorkId && o.value == d
          ),
          s"$id $d"
        )
      }
  }

  test("job 3: reports: the shared DBLP DOI is a conflict; the largest groups are listed") {
    val conflicts = TestSupport
      .linesOf(r.outputs("reports/exact-identifier-conflicts"))
      .map(upickle.default.read[ExactIdentifierGroup](_))
    val shared = conflicts.find(_.key == "doi:10.5555/scholarchain-synthetic-p4-0019").get
    assertEquals(shared.conflicts, Vector(ExactIdentifiersJob.WorkIdShared))
    assert(shared.recordIds.contains("DBLP:conf/synthp4/DupDoiB24"), shared.toString)
    assert(shared.recordIds.contains("DBLP:journals/synthp4/DupDoiA24"), shared.toString)
    assertEquals(xc(ExactIdentifiersJob.ConflictKeys), conflicts.size.toLong)
    assert(xc(ExactIdentifiersJob.WorkIdConflictKeys) >= 1L)
    val groups = TestSupport
      .linesOf(r.outputs("reports/exact-identifier-groups"))
      .map(upickle.default.read[ExactIdentifierGroup](_))
    assert(groups.nonEmpty)
    assert(groups.forall(g => g.records > 1 && g.format == ExactIdentifiersJob.ReportFormat))
    assert(groups.size <= ExactIdentifiersJob.TopGroups * 2)
    // the cross-source linkage DOI (DBLP, OpenAlex, Crossref, ORCID) is a group of four sources
    val linkage = groups.find(_.key == "doi:10.5555/scholarchain-synthetic-p4-0003").get
    assertEquals(linkage.sources, Vector("CROSSREF", "DBLP", "OPENALEX", "ORCID"))
  }

  test("job 3: determinism: rerunning the job on the same inputs gives byte-identical files") {
    val conf = TestSupport.localConf(scratch.resolve("conf"))
    val ins = keys("work/occurrences/").flatMap(k =>
      TestSupport
        .partFiles(TestSupport.localPath(r.outputs(k)))
        .map(p => JobSupport.qualified(JobSupport.path(p.toUri.toString), conf))
    )
    val staging = scratch.resolve("again")
    val hc = TestSupport.hadoopConfig(TestSupport.rootUri(scratch.resolve("out2")))
    val again = HadoopPipeline.exactIdentifiers(
      conf,
      hc,
      r.runId,
      ins,
      JobSupport.path(staging.toUri.toString)
    )
    assertEquals(again.counters(ExactIdentifiersJob.Group), job.counters(ExactIdentifiersJob.Group))
    def bytes(p: Path) =
      TestSupport.partFiles(p).map(f => (f.getFileName.toString, Files.readAllBytes(f).toVector))
    Vector("crossref", "dblp", "openalex", "orcid").foreach { s =>
      val first =
        bytes(TestSupport.localPath(r.outputs(s"${RecordTypes.ExactIdentifiers}/$s/$Snap")))
      assert(first.nonEmpty, s)
      assertEquals(
        bytes(staging.resolve(s"${RecordTypes.ExactIdentifiers}/source=$s/snapshot=$Snap")),
        first,
        s
      )
    }
    Vector("exact-identifier-groups", "exact-identifier-conflicts").foreach { rep =>
      assertEquals(
        bytes(staging.resolve(rep)),
        bytes(TestSupport.localPath(r.outputs(s"reports/$rep")))
      )
    }
  }

  test(
    "job 3 (R16 S3-MAJOR-1): crafted inputs: mapper SCHEMA_FAILURE, identical-copy merge, " +
      "differing-copy RECORD_CONFLICT (rejects, counters, output)"
  ) {
    val dblpLines = TestSupport.linesOf(r.outputs(s"${RecordTypes.ExactIdentifiers}/dblp/$Snap"))
    val parsed = dblpLines.map(upickle.default.read[ExactIdentifierOccurrence](_))
    // three occurrences with three different file keys
    val three = parsed.distinctBy(RecordKeys.exactIdentifier).take(3)
    assertEquals(three.size, 3)
    val (a, b, c) = (three(0), three(1), three(2))
    val la = Json.canonicalLine(a)
    val lb = Json.canonicalLine(b)
    val lc = Json.canonicalLine(c)
    // a differing copy of c: same file key, another (valid) run ID in its provenance
    val c2 = c.copy(provenance = c.provenance.copy(runId = TestSupport.runId(9901L)))
    val lc2 = Json.parseValidated[ExactIdentifierOccurrence](Json.canonicalLine(c2)) match {
      case Right(v) => Json.canonicalLine(v)
      case Left(e) => fail(s"crafted differing copy must validate: $e")
    }
    assertNotEquals(lc2, lc)
    assertEquals(RecordKeys.exactIdentifier(c2), RecordKeys.exactIdentifier(c))
    val bad = """{"schemaVersion":1,"namespace":"doi"}"""
    val dir = scratch.resolve(s"crafted/occurrences/source=dblp/snapshot=$Snap")
    Files.createDirectories(dir)
    val fa = dir.resolve("part-a.jsonl")
    val fb = dir.resolve("part-b.jsonl")
    Files.writeString(fa, Vector(la, bad, lb, lc).mkString("", "\n", "\n"))
    Files.writeString(fb, Vector(la, lc2).mkString("", "\n", "\n"))
    val conf = TestSupport.localConf(scratch.resolve("crafted-conf"))
    val ins = Vector(fa, fb).map(p => JobSupport.qualified(JobSupport.path(p.toUri.toString), conf))
    val staging = scratch.resolve("crafted-out")
    val hc = TestSupport.hadoopConfig(TestSupport.rootUri(scratch.resolve("crafted-root")))
    val rep =
      HadoopPipeline.exactIdentifiers(
        conf,
        hc,
        r.runId,
        ins,
        JobSupport.path(staging.toUri.toString)
      )
    // counters: 6 lines = 2 accepted (a once, b) + 1 duplicate (a) + 3 rejected (bad, c, c2)
    assertEquals(rep.counter(Counters.Input), 6L)
    assertEquals(rep.counter(Counters.Accepted), 2L)
    assertEquals(rep.counter(Counters.Duplicate), 1L)
    assertEquals(rep.counter(Counters.Rejected), 3L)
    assertEquals(rep.counter(Counters.Conflict), 2L)
    assertEquals(rep.counter(Counters.SchemaFailure), 1L)
    assertEquals(rep.counter(Counters.ReasonGroup, RejectReasons.SchemaFailure), 1L)
    assertEquals(rep.counter(Counters.ReasonGroup, RejectReasons.RecordConflict), 2L)
    assertEquals(rep.counter(ExactIdentifiersJob.Group, ExactIdentifiersJob.Occurrences), 2L)
    // output: exactly a and b, in file-key order; c is in neither copy
    val out = TestSupport
      .partFiles(staging.resolve(s"${RecordTypes.ExactIdentifiers}/source=dblp/snapshot=$Snap"))
      .flatMap(TestSupport.readGzLines)
    assertEquals(out.sorted, Vector(la, lb).sorted)
    // rejects: the schema failure at its line offset, both conflicting copies at theirs
    val rejects = TestSupport
      .partFiles(staging.resolve("rejects"))
      .flatMap(TestSupport.readGzLines)
      .map(upickle.default.read[RejectRecord](_))
    assertEquals(rejects.size, 3)
    assert(
      rejects.forall(x =>
        x.format == RejectRecord.Format && x.job == ExactIdentifiersJob.Name && x.source == "DBLP" &&
          x.snapshot == Snap && x.runId == r.runId
      ),
      rejects.toString
    )
    val schema = rejects.filter(_.reasonCode == RejectReasons.SchemaFailure)
    assertEquals(schema.size, 1)
    assertEquals(schema.head.inputUri, ins(0))
    assertEquals(
      schema.head.locator,
      s"line-offset=${la.getBytes(StandardCharsets.UTF_8).length + 1}"
    )
    assertEquals(schema.head.excerpt, bad)
    assertEquals(schema.head.recordId, None)
    val conflicts = rejects.filter(_.reasonCode == RejectReasons.RecordConflict)
    val offC = Vector(la, bad, lb).map(_.getBytes(StandardCharsets.UTF_8).length + 1).sum
    val offC2 = la.getBytes(StandardCharsets.UTF_8).length + 1
    assertEquals(
      conflicts.map(x => (x.inputUri, x.locator, x.recordId, x.excerpt)).toSet,
      Set(
        (ins(0), s"line-offset=$offC", Some(c.sourceRecordId), RejectRecord.excerptOf(lc)._1),
        (ins(1), s"line-offset=$offC2", Some(c.sourceRecordId), RejectRecord.excerptOf(lc2)._1)
      )
    )
    assert(conflicts.forall(_.reason.contains("2 differing occurrence lines")), conflicts.toString)
  }

  test("R16 S4-2: jobs 1 and 2 write only counters of their named lists; bounds 57 and 111") {
    // user-defined groups only: framework groups (TaskCounter, ...) do not count against the limit
    def written(j: String): Set[(String, String)] =
      r.job(j)
        .counters
        .toVector
        .filter(_._1.startsWith(Counters.Group))
        .flatMap((g, m) => m.keys.map(g -> _))
        .toSet
    val one = scholarchain.hadoop.jobs.DblpExtractJob.counterNames
    assertEquals(one.size, 57)
    assertEquals(one.distinct.size, one.size)
    val two = scholarchain.hadoop.jobs.SourceNormalizeJob.counterNames
    assertEquals(two.size, 111)
    assertEquals(two.distinct.size, two.size)
    assertEquals(written("dblp-extract") -- one.toSet, Set.empty[(String, String)])
    assertEquals(written("source-normalize") -- two.toSet, Set.empty[(String, String)])
    // the occurrence-lines counter is really written by both (the name S4-2 found missing)
    assert(written("source-normalize").contains(Counters.OutputGroup -> JobSupport.OccurrenceLines))
    assert(written("dblp-extract").contains(Counters.OutputGroup -> JobSupport.OccurrenceLines))
  }

  test("R16 S5-MINOR-2: ORCID and job 3 retention: rejects, kept occurrences, reports, _SUCCESS") {
    val out = shared._2
    def lines(k: String) = TestSupport.linesOf(r.outputs(k))
    Vector(OrcidNormalizeJob.Name, ExactIdentifiersJob.Name).foreach { j =>
      val d = TestSupport.localPath(r.outputs(s"rejects/$j"))
      assert(Files.exists(d.resolve("_SUCCESS")), j)
      assertEquals(lines(s"rejects/$j").size.toLong, r.job(j).counter(Counters.Rejected), j)
    }
    assertEquals(r.job(OrcidNormalizeJob.Name).counter(Counters.Rejected), 6L)
    // the kept working occurrence lines (job 3's input) equal each job's counter, with _SUCCESS
    Vector("dblp-extract", "source-normalize", OrcidNormalizeJob.Name).foreach { j =>
      val ks = keys(s"work/occurrences/$j/")
      assert(ks.nonEmpty, j)
      ks.foreach(k =>
        assert(Files.exists(TestSupport.localPath(r.outputs(k)).resolve("_SUCCESS")), k)
      )
      assertEquals(
        ks.map(k => lines(k).size.toLong).sum,
        r.job(j).counter(Counters.OutputGroup, JobSupport.OccurrenceLines),
        j
      )
    }
    // each job's own Hadoop _SUCCESS stays in _work; no _temporary anywhere
    val label = scholarchain.core.ids.RunIds.snapshotLabel(r.runId).toOption.get
    Vector(OrcidNormalizeJob.Name, ExactIdentifiersJob.Name).foreach { j =>
      assert(Files.exists(out.resolve(s"_work/hadoop/run=$label/$j/_SUCCESS")), j)
    }
    assertEquals(
      TestSupport.allDirs(out).filter(_.split('/').contains("_temporary")),
      Vector.empty[String]
    )
    // reports: _SUCCESS, and the conflict report lines = CONFLICT_KEYS - CONFLICT_REPORT_OMITTED
    Vector("exact-identifier-groups", "exact-identifier-conflicts").foreach { rep =>
      assert(Files.exists(TestSupport.localPath(r.outputs(s"reports/$rep")).resolve("_SUCCESS")))
    }
    assertEquals(
      lines("reports/exact-identifier-conflicts").size.toLong,
      xc(ExactIdentifiersJob.ConflictKeys) - xc(ExactIdentifiersJob.ConflictReportOmitted)
    )
  }

  test("R16 S5-MINOR-3: the run manifest records HP1's policies, reduce tasks and ORCID inputs") {
    val m = Json
      .parseValidated[RunManifest](Files.readString(TestSupport.localPath(r.manifestPath)).strip())
      .fold(e => fail(e.toString), identity)
    val pv = m.policyVersions
    assertEquals(pv.get("orcid-mapping"), Some("orcid-summary-v1"))
    assertEquals(pv.get("orcid-raw-name"), Some("orcid-raw-name-v1"))
    assertEquals(pv.get("noncanonical-rule"), Some(NonCanonicalIds.RuleVersion))
    assertEquals(pv.get("noncanonical-rule"), Some("noncanonical-carrier-v1"))
    assertEquals(pv.get("exact-identifier-partitioner"), Some("fnv1a32-group-prefix-v1"))
    assertEquals(pv.get("exact-identifier-report"), Some("exact-identifier-group-v1"))
    Vector(OrcidNormalizeJob.Name, ExactIdentifiersJob.Name).foreach { j =>
      assertEquals(m.parameters.get(s"job-reduce-tasks.$j"), Some("2"), j)
    }
    // the six ORCID input files, their snapshot and their dataset snapshot in the provenance
    val orcidInputs = m.inputs.filter(_.sourceType == SourceType.Orcid)
    assertEquals(orcidInputs.size, SharedRuns.orcidInputs.size)
    assert(orcidInputs.forall(_.snapshot == Snap))
    assert(m.provenance.upstreamSnapshots.contains(SnapshotRef(SourceType.Orcid, Snap)))
    assert(
      m.provenance.sourceRecordIds.contains(
        scholarchain.core.ids.StableIds.datasetSnapshot(SourceType.Orcid, Snap).toOption.get
      )
    )
  }

  test(
    "R16 S3-MINOR-2: curated agreement: OpenAlex A and W IDs, WORK_ID both ways, ORCID relations"
  ) {
    val os = occurrences
    def curated[A: upickle.default.ReadWriter](rt: String): Vector[A] =
      keys(s"$rt/").flatMap(k => TestSupport.linesOf(r.outputs(k)).map(upickle.default.read[A](_)))
    val works = curated[WorkRecord](RecordTypes.Works)
    val mentions = curated[AuthorMention](RecordTypes.AuthorMentions)
    val persons = curated[PersonRecord](RecordTypes.PersonRecords)
    // every OpenAlex A or dblp-pid source author ID of a curated mention is one AUTHOR_ID occurrence
    // (OpenAlex) at its position; dblp-pid has no curated value in the bulk XML, so none appears
    assertEquals(
      os.filter(o => o.relation == IdentifierRelation.AuthorId && o.namespace != "orcid")
        .map(o => (o.mentionId.get, o.namespace, o.value))
        .toSet,
      mentions
        .flatMap(m =>
          m.sourceAuthorIds
            .filter(e => e.namespace == "openalex" || e.namespace == "dblp-pid")
            .map(e => (m.mentionId, e.namespace, e.id))
        )
        .toSet
    )
    assert(os.exists(o => o.relation == IdentifierRelation.AuthorId && o.namespace == "openalex"))
    // reverse direction: every WORK_ID occurrence is the DOI or arXiv ID of a curated work record,
    // or another valid DOI/arXiv ee of a DBLP record (only the first is on the work record)
    val dblpLinks = curated[SourceWorkAttributes](RecordTypes.SourceWorkAttributes)
      .filter(_.source == SourceType.Dblp)
      .flatMap(a =>
        a.links.flatMap(l =>
          scholarchain.hadoop.dblp.DblpLinks
            .doi(l)
            .map("doi" -> _)
            .orElse(scholarchain.hadoop.dblp.DblpLinks.arxiv(l).map("arxiv" -> _))
            .map(v => (a.source, a.sourceRecordId, v._1, v._2))
        )
      )
      .toSet
    // review R17 T1-NIT-1: the source is part of the compared tuple
    val onWorks = works
      .flatMap(w =>
        w.doi.map(d => (w.source, w.sourceRecordId, "doi", d)).toVector ++
          w.arxivId.map(a => (w.source, w.sourceRecordId, "arxiv", a)).toVector
      )
      .toSet
    os.filter(_.relation == IdentifierRelation.WorkId).foreach { o =>
      val t = (o.source, o.sourceRecordId, o.namespace, o.value)
      assert(onWorks.contains(t) || dblpLinks.contains(t), t.toString)
    }
    // ORCID relations agree with the person records (the committed fixtures hold only `self`
    // relationships, so the RELATED_WORK_ID set is empty here; the crafted test below covers it)
    assertOrcidRelations(os, persons, requireNonEmpty = false)
  }

  /**
   * ORCID non-self relationships in a work namespace (`doi`, `arxiv`, `dblp`, `openalex` W) are
   * RELATED_WORK_IDs and `self` ones CLAIMED_WORK_IDs, exactly (review R16 S3-MINOR-2); with
   * `requireNonEmpty` both sets, and the openalex W part of each, must be non-empty (review R17
   * T1-MINOR-1: no comparison of two empty sets).
   */
  private def assertOrcidRelations(
      os: Vector[ExactIdentifierOccurrence],
      persons: Vector[PersonRecord],
      requireNonEmpty: Boolean
  ): Unit = {
    val unspecified = scholarchain.hadoop.orcid.OrcidNormalizer.Unspecified
    def isWork(e: ExternalId) =
      Set("doi", "arxiv", "dblp").contains(e.namespace) ||
        (e.namespace == "openalex" && e.id.startsWith("W"))
    def personIds(self: Boolean) = persons
      .flatMap(p =>
        p.claimedWorks.flatMap(w =>
          w.externalIds.zip(w.relationships).collect {
            case (e, rel) if isWork(e) && (rel == "self") == self && rel != unspecified =>
              (p.sourceRecordId, e.namespace, e.id)
          }
        )
      )
      .toSet
    def got(rel: IdentifierRelation) =
      os.filter(o => o.source == SourceType.Orcid && o.relation == rel)
        .map(o => (o.sourceRecordId, o.namespace, o.value))
        .toSet
    val related = got(IdentifierRelation.RelatedWorkId)
    val claimed = got(IdentifierRelation.ClaimedWorkId)
    assertEquals(related, personIds(self = false))
    assertEquals(claimed, personIds(self = true))
    if (requireNonEmpty) {
      assert(related.nonEmpty, "RELATED_WORK_ID set is empty")
      assert(claimed.nonEmpty, "CLAIMED_WORK_ID set is empty")
      assert(related.exists(_._2 == "openalex"), related.toString)
      assert(claimed.exists(_._2 == "openalex"), claimed.toString)
    }
  }

  test(
    "HP2 item 0 (R17 T1-MINOR-1): crafted ORCID input with non-self relationships and openalex " +
      "W IDs: orcid-normalize then exact-identifiers agree with the person records, non-empty"
  ) {
    def ext(t: String, v: String, rel: String) =
      s"<common:external-id><common:external-id-type>$t</common:external-id-type>" +
        s"<common:external-id-value>$v</common:external-id-value>" +
        s"<common:external-id-relationship>$rel</common:external-id-relationship></common:external-id>"
    def group(exts: String*) =
      "<activities:group><common:external-ids>" + exts.mkString +
        "</common:external-ids><work:work-summary><work:title><common:title>T</common:title>" +
        "</work:title></work:work-summary></activities:group>"
    val id = "0000-0000-0001-1042"
    val rec =
      s"""<record:record path="/$id"><common:orcid-identifier><common:path>$id</common:path>""" +
        "</common:orcid-identifier><person:person><person:name>" +
        "<personal-details:given-names>Crafted</personal-details:given-names>" +
        "<personal-details:family-name>Synthetic</personal-details:family-name>" +
        "</person:name></person:person><activities:activities-summary><activities:works>" +
        group(
          ext("doi", "10.5555/scholarchain-synthetic-hp2-0001", "self"),
          ext("doi", "10.5555/scholarchain-synthetic-hp2-0002", "part-of"),
          ext("openalex", "W99990000000041", "self")
        ) +
        group(
          ext("openalex", "W99990000000042", "version-of"),
          ext("arxiv", "2601.99951", "part-of")
        ) +
        "</activities:works></activities:activities-summary></record:record>"
    val dir = scratch.resolve("hp2-orcid-in")
    Files.createDirectories(dir)
    val f = dir.resolve("orcid-hp2-relations.synthetic.xml")
    Files.writeString(f, rec + "\n")
    val conf = TestSupport.localConf(scratch.resolve("hp2-orcid-conf"))
    val hc = TestSupport.hadoopConfig(TestSupport.rootUri(scratch.resolve("hp2-orcid-root")))
    val oStaging = scratch.resolve("hp2-orcid-out")
    val o = HadoopPipeline.orcidNormalize(
      conf,
      hc,
      r.runId,
      Vector(
        scholarchain.hadoop.jobs
          .InputFile(JobSupport.qualified(JobSupport.path(f.toUri.toString), conf), Snap)
      ),
      JobSupport.path(oStaging.toUri.toString)
    )
    assertEquals(o.counter(Counters.Accepted), 1L)
    val persons = TestSupport
      .partFiles(oStaging.resolve(OrcidNormalizeJob.partBase(RecordTypes.PersonRecords, Snap)))
      .flatMap(TestSupport.readGzLines)
      .map(l => Json.parseValidated[PersonRecord](l).fold(e => fail(e.toString), identity))
    assertEquals(persons.map(_.sourceRecordId), Vector(id))
    val ins = TestSupport
      .partFiles(oStaging.resolve(JobSupport.occurrencesBase(SourceType.Orcid, Snap)))
      .map(p => JobSupport.qualified(JobSupport.path(p.toUri.toString), conf))
    val xStaging = scratch.resolve("hp2-orcid-x")
    val x =
      HadoopPipeline.exactIdentifiers(
        conf,
        hc,
        r.runId,
        ins,
        JobSupport.path(xStaging.toUri.toString)
      )
    assertEquals(x.counter(Counters.Rejected), 0L)
    val os = TestSupport
      .partFiles(xStaging.resolve(ExactIdentifiersJob.partBase(SourceType.Orcid, Snap)))
      .flatMap(TestSupport.readGzLines)
      .map(l =>
        Json.parseValidated[ExactIdentifierOccurrence](l).fold(e => fail(s"$l: $e"), identity)
      )
    assertOrcidRelations(os, persons, requireNonEmpty = true)
    assertEquals(
      os.filter(_.relation == IdentifierRelation.RelatedWorkId).map(_.value).toSet,
      Set("10.5555/scholarchain-synthetic-hp2-0002", "W99990000000042", "2601.99951")
    )
    assertEquals(
      os.filter(_.relation == IdentifierRelation.ClaimedWorkId).map(_.value).toSet,
      Set("10.5555/scholarchain-synthetic-hp2-0001", "W99990000000041")
    )
  }

  test("orcid-normalize: person records, unsupported identifiers, rejects and counters") {
    val o = r.job(OrcidNormalizeJob.Name)
    val persons = TestSupport
      .linesOf(r.outputs(s"${RecordTypes.PersonRecords}/orcid/$Snap"))
      .map(l => Json.parseValidated[PersonRecord](l).fold(e => fail(e.toString), identity))
    // two reduce tasks: each part file is sorted, so compare as a sorted list
    assertEquals(
      persons.map(_.sourceRecordId).sorted,
      Vector(
        "0000-0000-0001-1018",
        "0000-0000-0001-1026",
        "0000-0000-0001-1034",
        "0000-0000-0001-1042",
        "0000-0000-0001-119X",
        "0000-0000-0001-1202"
      )
    )
    assertEquals(o.counter(Counters.Input), 12L) // 4 + 2 + 6
    assertEquals(o.counter(Counters.Accepted), 6L)
    assertEquals(o.counter(Counters.Rejected), 6L)
    assertEquals(o.counter(Counters.OutputGroup, OrcidNormalizeJob.PersonRecords), 6L)
    val rejects = TestSupport
      .linesOf(r.outputs(s"rejects/${OrcidNormalizeJob.Name}"))
      .map(upickle.default.read[RejectRecord](_))
    assertEquals(
      rejects.map(_.reasonCode).sorted,
      Vector(
        RejectReasons.MalformedDoi,
        RejectReasons.MalformedKey,
        RejectReasons.MalformedKey,
        RejectReasons.MissingKey,
        RejectReasons.RecordPathMismatch,
        RejectReasons.XmlParseError
      ).sorted
    )
    assert(
      rejects.forall(x =>
        x.source == "ORCID" && x.snapshot == Snap && x.locator.startsWith("byte-offset=")
      )
    )
    val unsupported = TestSupport
      .linesOf(r.outputs(s"${RecordTypes.UnsupportedIdentifiers}/orcid/$Snap"))
      .map(l => Json.parseValidated[UnsupportedIdentifier](l).fold(e => fail(e.toString), identity))
    assertEquals(
      unsupported.map(_.rawNamespace),
      Vector("other-id", "pmc", "scholarchain-unknown-type")
    )
    // non-canonical counters of every normalizing job (dataset rule, work order HP1)
    def nc(j: String, s: SourceType, ns: String) =
      r.job(j).counter(NonCanonicalIds.Group, NonCanonicalIds.counterName(s, ns))
    assertEquals(nc(OrcidNormalizeJob.Name, SourceType.Orcid, "orcid"), 1L)
    assertEquals(nc(OrcidNormalizeJob.Name, SourceType.Orcid, "doi"), 1L)
    assertEquals(nc("dblp-extract", SourceType.Dblp, "doi"), 1L)
    assertEquals(nc("source-normalize", SourceType.OpenAlex, "doi"), 1L)
    assertEquals(nc("source-normalize", SourceType.Crossref, "doi"), 1L)
    assertEquals(r.job(OrcidNormalizeJob.Name).counters(NonCanonicalIds.Group).values.sum, 2L)
  }
}
