package scholarchain.er

import java.io.{ByteArrayOutputStream, InputStreamReader, OutputStreamWriter, PrintStream}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.nio.file.attribute.PosixFilePermissions
import java.time.{Clock, Instant, ZoneOffset}
import java.util.zip.{GZIPInputStream, GZIPOutputStream}

import scala.jdk.CollectionConverters.*
import scala.util.Using

import scholarchain.core.ids.{IdEncoding, RunIdGenerator, RunIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validator}
import scholarchain.core.validation.Validators.given
import scholarchain.core.validation.GraphValidators.given
import scholarchain.er.PipelineFixtures.*
import scholarchain.er.decision.DecisionContext
import scholarchain.er.exact.{ConflictGroups, ExactPolicy}
import scholarchain.er.input.{Coverage, CuratedIndex}
import scholarchain.er.resolve.{ResolvedWork, ResolvedWorks}
import scholarchain.er.scoring.{PipelineRules, ScoringPolicy}
import upickle.default.ReadWriter

/**
 * Work order ER-B2: the entity-resolution runner [[ResolveRun]]. A small synthetic curated tree is
 * built with core types in a temporary directory; no real person or work is named.
 */
class ResolveRunSuite extends munit.FunSuite {

  private val tmp = FunFixture[Path](
    setup = _ => Files.createTempDirectory("er-run-"),
    teardown = dir =>
      Using.resource(Files.walk(dir))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(p => Files.deleteIfExists(p))
      )
  )

  private val HadoopLabel = Fixtures.right(RunIds.snapshotLabel(Fixtures.HadoopRun))
  private val ErRun = Fixtures.ErRun
  private val DecidedAt = "2026-11-16T00:00:00Z"

  // --- the synthetic tree ---------------------------------------------------------------------

  private val pa = paper("conf/x/KaA24", team(Jane), title = "Alpha Graph Colouring Bounds")
  private val pb = paper("conf/x/KaB24", team(Jane), title = "Beta Graph Colouring Bounds")
  private val pc = paper("conf/x/KaC24", team(Jane), title = "Gamma Graph Colouring Bounds")
  private val h1 = paper("conf/x/HighA24", team(Jane), title = "Graphs Alpha")
  private val h2 = paper("conf/x/HighB24", team(Jane), title = "Trees Beta")

  /** a, b and c share DOI X; a and c disagree on arXiv, so `doi:10.1000/x` is a K1 group. */
  private val occurrences = Vector(
    Fixtures.workOcc("conf/x/KaA24", "doi", "10.1000/x"),
    Fixtures.workOcc("conf/x/KaB24", "doi", "10.1000/x"),
    Fixtures.workOcc("conf/x/KaC24", "doi", "10.1000/x"),
    Fixtures.workOcc("conf/x/KaA24", "arxiv", "2101.00001"),
    Fixtures.workOcc("conf/x/KaC24", "arxiv", "2101.00002")
  )

  private val conflictCandidate = ww(pa.sw, pb.sw)
  private val candidates = Vector(
    conflictCandidate,
    ww(pb.sw, pc.sw),
    mm(h1.mention(1), h2.mention(1)),
    mm(pa.mention(1), pa.mention(2))
  )
  private val papers = Vector(pa, pb, pc, h1, h2)

  private def write[A: ReadWriter: Validator](
      root: Path,
      recordType: String,
      source: String,
      snapshot: String,
      rs: Seq[A],
      key: A => String
  ): Unit = {
    rs.foreach(r => assert(Validation.validate(r).isRight, s"fixture: ${Validation.validate(r)}"))
    val dir = root.resolve(
      s"curated/$recordType/source=$source/snapshot=$snapshot/run=$HadoopLabel"
    )
    Files.createDirectories(dir)
    val sorted = rs.sortWith((x, y) => IdEncoding.compareUtf8(key(x), key(y)) < 0)
    Using.resource(
      new OutputStreamWriter(
        new GZIPOutputStream(Files.newOutputStream(dir.resolve("part-r-00000.jsonl.gz"))),
        StandardCharsets.UTF_8
      )
    )(w => sorted.foreach(r => w.write(Json.canonicalLine(r) + "\n")))
    Files.createFile(dir.resolve("_SUCCESS"))
  }

  private def tree(
      root: Path,
      ps: Vector[Paper] = papers,
      cs: Vector[MatchCandidate] = candidates,
      os: Vector[ExactIdentifierOccurrence] = occurrences
  ): Path = {
    val curated = root.resolve("in")
    val works = ps.map(_.work)
    write(
      curated,
      "works",
      "dblp",
      Fixtures.DblpSnapshot,
      works,
      (w: WorkRecord) => w.sourceRecordId
    )
    write(
      curated,
      "author-mentions",
      "dblp",
      Fixtures.DblpSnapshot,
      works.flatMap(_.authors),
      (m: AuthorMention) => m.mentionId
    )
    write(
      curated,
      "mention-teams",
      "scholarchain",
      HadoopLabel,
      ps.map(_.team),
      (t: MentionTeam) => t.sourceWorkId
    )
    write(
      curated,
      "match-candidates",
      "scholarchain",
      HadoopLabel,
      cs,
      (c: MatchCandidate) => c.candidateId
    )
    write(
      curated,
      "exact-identifiers",
      "dblp",
      Fixtures.DblpSnapshot,
      os,
      (o: ExactIdentifierOccurrence) =>
        s"${o.namespace}:${o.value} ${o.sourceRecordId} ${o.fieldPath}"
    )
    curated
  }

  private def argv(curated: Path, out: Path): Vector[String] =
    Vector(curated.toString, Fixtures.HadoopRun, out.toString, ErRun, DecidedAt, "er-v1")

  /** Fixed wall clock of the tests (MINOR-1): the manifest `startedAt`, distinct from decidedAt. */
  private val StartedAt = "2026-11-17T01:02:03Z"
  private val FixedClock = Clock.fixed(Instant.parse(StartedAt), ZoneOffset.UTC)

  private def exec(args: Seq[String]): (Int, String, String) = {
    val out = new ByteArrayOutputStream()
    val err = new ByteArrayOutputStream()
    val code =
      ResolveRun.execute(args, new PrintStream(out, true), new PrintStream(err, true), FixedClock)
    (code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8))
  }

  /** Every entry (files and directories, empty ones included) under `dir`, relative, sorted. */
  private def entries(dir: Path): Vector[String] =
    Using
      .resource(Files.walk(dir))(
        _.iterator().asScala.filter(_ != dir).map(p => dir.relativize(p).toString).toVector
      )
      .sorted

  private def derived(out: Path): Path = out.resolve("derived/entity-resolution")

  private def erLabel: String = Fixtures.right(RunIds.snapshotLabel(ErRun))

  private def files(dir: Path): Vector[String] =
    Using
      .resource(Files.walk(dir))(
        _.iterator().asScala
          .filter(Files.isRegularFile(_))
          .map(p => dir.relativize(p).toString)
          .toVector
      )
      .sorted

  private def runDir(out: Path): Path =
    out.resolve(s"derived/entity-resolution/run=${Fixtures.right(RunIds.snapshotLabel(ErRun))}")

  private def decisionLines(dir: Path): Vector[String] =
    Using.resource(
      new java.io.BufferedReader(
        new InputStreamReader(
          new GZIPInputStream(
            Files.newInputStream(dir.resolve("match-decisions/part-00000.jsonl.gz"))
          ),
          StandardCharsets.UTF_8
        )
      )
    )(_.lines().iterator().asScala.toVector)

  // --- argument errors (exit 2) ---------------------------------------------------------------

  test("argument errors exit 2 and print the usage") {
    val ok = Vector("/tmp/in", Fixtures.HadoopRun, "/tmp/out", ErRun, DecidedAt, "er-v1")
    val bad = Vector(
      ok.take(5),
      ok :+ "extra",
      Vector.empty[String],
      ok.updated(1, "run-not-a-uuid"),
      ok.updated(3, "run-" + ErRun.stripPrefix("run1:")),
      ok.updated(3, "not-a-run"),
      ok.updated(4, "2026-11-16T00:00:00+01:00"),
      ok.updated(4, "2026-11-16"),
      ok.updated(5, "er-v9"),
      ok.updated(5, ""),
      ok.updated(3, Fixtures.HadoopRun),
      ok.updated(0, " "),
      ok.updated(2, "")
    )
    bad.foreach { args =>
      val (code, _, err) = exec(args)
      assertEquals(code, 2, s"args ${args.mkString(" | ")}: $err")
      assert(err.contains(ResolveRun.Usage), err)
    }
  }

  test("parseArgs accepts the hadoop run label as well as the run ID") {
    val label = Vector("/tmp/in", HadoopLabel, "/tmp/out", ErRun, DecidedAt, "er-v1")
    val a = Fixtures.right(ResolveRun.parseArgs(label))
    assertEquals(a.hadoopRunId, Fixtures.HadoopRun)
    assertEquals(a.policy, ScoringPolicy.V1)
  }

  // --- end to end -----------------------------------------------------------------------------

  tmp.test("end to end: layout, order, _SUCCESS, valid decisions, manifest, determinism") { root =>
    val curated = tree(root)
    val outA = root.resolve("out-a")
    val outB = root.resolve("out-b")
    val (codeA, stdoutA, errA) = exec(argv(curated, outA))
    assertEquals(codeA, 0, errA)
    assert(stdoutA.contains("decisions=4"), stdoutA)
    val (codeB, _, errB) = exec(argv(curated, outB))
    assertEquals(codeB, 0, errB)

    val dirA = runDir(outA)
    val expected = Vector(
      "_RUN_COMPLETE.json",
      "authorships/_SUCCESS",
      "authorships/part-00000.jsonl.gz",
      "canonical-researchers/_SUCCESS",
      "canonical-researchers/part-00000.jsonl.gz",
      "cluster-report.json",
      "conflict-groups.json",
      "coverage.json",
      "match-decisions/_SUCCESS",
      "match-decisions/part-00000.jsonl.gz",
      "resolved-decisions/_SUCCESS",
      "resolved-decisions/part-00000.jsonl.gz",
      "resolved-works/_SUCCESS",
      "resolved-works/resolved-works.jsonl.gz",
      "run-manifest.json",
      "summary.json"
    )
    assertEquals(files(dirA), expected)
    // MINOR-5: every entry, empty directories included, so no leftover temporary directory.
    assertEquals(
      entries(derived(outA)).filterNot(_.contains("/")),
      Vector(s"run=$erLabel"),
      "no temp"
    )
    // MINOR-4 (O10 P6): mode 755 after the rename.
    assertEquals(
      PosixFilePermissions.toString(Files.getPosixFilePermissions(dirA)),
      "rwxr-xr-x"
    )
    assertEquals(Files.size(dirA.resolve("match-decisions/_SUCCESS")), 0L)

    // Decisions: one per candidate, sorted by decisionId, canonical lines, each valid.
    val lines = decisionLines(dirA)
    assertEquals(lines.size, candidates.size)
    val ds =
      lines.map(l => Json.parseValidated[MatchDecision](l).fold(e => fail(e.mkString), identity))
    lines.zip(ds).foreach((l, d) => assertEquals(l, Json.canonicalLine(d)))
    assertEquals(
      ds.map(_.decisionId),
      ds.map(_.decisionId).sortWith(IdEncoding.compareUtf8(_, _) < 0)
    )
    ds.foreach(d => assert(Validation.validate(d).isRight))
    assert(ds.forall(_.runId == ErRun) && ds.forall(_.decidedAt == DecidedAt))
    val conflict =
      ds.find(d =>
        d.sourceId == conflictCandidate.leftId && d.targetId == conflictCandidate.rightId
      )
    assertEquals(conflict.map(_.decision), Some(MatchOutcome.Conflict))

    // Manifest.
    val manifestText = Files.readString(dirA.resolve("run-manifest.json"))
    assert(manifestText.endsWith("\n") && manifestText.count(_ == '\n') == 1)
    val m = Json
      .parseValidated[RunManifest](manifestText.stripSuffix("\n"))
      .fold(e => fail(e.mkString), identity)
    assertEquals(m.runId, ErRun)
    assertEquals(m.stage, "entity-resolution")
    // MINOR-1 (O10 P2): the injected wall clock, not decidedAt.
    assertEquals(m.startedAt, StartedAt)
    assertNotEquals(m.startedAt, DecidedAt)
    assertEquals(m.parentRunIds, Vector(Fixtures.HadoopRun))
    assertEquals(m.policyVersions.get("scoring"), Some("er-v1"))
    assertEquals(m.policyVersions.get("pipeline"), Some(PipelineRules.Version))
    assertEquals(m.policyVersions.get("exact-policy"), Some(ExactPolicy.Version))
    assertEquals(m.policyVersions.size, 11)
    assertEquals(
      m.policyVersions.get("cluster-merge"),
      Some("er-cluster-v2:merge-shared-verified-id")
    )
    // G11-1 (cannot-link) is er-cluster-v2.
    assertEquals(m.policyVersions.get("cluster"), Some("er-cluster-v2"))
    assertEquals(m.policyVersions.get("resolved-works"), Some("er-resolved-works-v1"))
    assertEquals(m.policyVersions.get("authorship"), Some("er-authorship-v1"))
    assertEquals(
      m.parameters.get("output.resolved-works"),
      Some("resolved-works/resolved-works.jsonl.gz")
    )
    assertEquals(m.parameters.get("policy.digest"), Some(ScoringPolicy.digest(ScoringPolicy.V1)))
    assertEquals(m.parameters.get("threshold.researcher.accept"), Some("0.95"))
    assertEquals(m.parameters.get("threshold.work.reject"), Some("0.2"))
    assertEquals(m.parameters.get("arg.hadoop-run"), Some(Fixtures.HadoopRun))
    assertEquals(m.parameters.get("arg.output-root"), Some(outA.toAbsolutePath.normalize.toString))
    // MAJOR-1 (O10 P1): every record-type directory the run read, mention-teams included.
    val types = m.inputs.map(i => i.uri.split("/curated/")(1).takeWhile(_ != '/')).toSet
    assertEquals(
      types,
      Set("match-candidates", "author-mentions", "works", "exact-identifiers", "mention-teams")
    )
    assert(types.subsetOf(CuratedIndex.ReadRecordTypes.toSet))
    assertEquals(ResolveRun.InputRecordTypes, CuratedIndex.ReadRecordTypes)
    assertEquals(m.inputs.size, 5)
    assertEquals(
      m.provenance.upstreamSnapshots.map(s => (s.sourceType.wire, s.snapshot)).toSet,
      m.inputs.map(i => (i.sourceType.wire, i.snapshot)).toSet
    )
    assertEquals(m.provenance.sourceRecordIds.size, 2, "ds1 IDs: dblp and the hadoop run")
    assertEquals(m.provenance.policyVersion, Some("er-v1"))

    // Summary and coverage.
    val summary = ujson.read(Files.readString(dirA.resolve("summary.json")))
    assertEquals(summary("decisions").num.toInt, 4)
    assertEquals(
      summary("byKindOutcomePathState")("WORK_WORK")("CONFLICT")("path:exact-id")(
        "state:candidate"
      ).num.toInt,
      2
    )
    val coverage = ujson.read(Files.readString(dirA.resolve("coverage.json")))
    assertEquals(coverage("citationCoverage").str, Coverage.CitationsUnavailable)
    assertEquals(coverage("namespaces")("doi")("status").str, Coverage.Available)
    // MINOR-3: input-hygiene fields of summary.json.
    assertEquals(summary("blankLines").num.toInt, 0)
    assertEquals(summary("duplicateCandidates")("ids").num.toInt, 0)
    assertEquals(summary("duplicateCandidates")("copies").num.toInt, 0)
    assertEquals(summary("differingDuplicates").obj.size, 0)
    assertEquals(summary("skippedDirectories").arr.size, 0)
    val groups = ujson.read(Files.readString(dirA.resolve("conflict-groups.json")))
    assertEquals(
      groups("conflictGroups").arr.map(_("groupKey").str).toVector,
      Vector("doi:10.1000/x")
    )
    // NIT-6: declared level wire value and the run references.
    assertEquals(groups("conflictGroups")(0)("level").str, "Work")
    assertEquals(groups("runId").str, ErRun)
    assertEquals(groups("hadoopRunId").str, Fixtures.HadoopRun)

    // Determinism: byte-identical except the root-dependent manifest.
    val dirB = runDir(outB)
    assertEquals(files(dirB), expected)
    // E1: the marker lists the manifest's hash, so it differs with the manifest.
    expected.filterNot(Set("run-manifest.json", "_RUN_COMPLETE.json")).foreach { f =>
      assert(
        java.util.Arrays
          .equals(Files.readAllBytes(dirA.resolve(f)), Files.readAllBytes(dirB.resolve(f))),
        s"$f differs"
      )
    }
    val mb = Json
      .parseValidated[RunManifest](
        Files.readString(dirB.resolve("run-manifest.json")).stripSuffix("\n")
      )
      .fold(e => fail(e.mkString), identity)
    assertEquals(
      mb.copy(parameters = mb.parameters - "arg.output-root"),
      m.copy(parameters = m.parameters - "arg.output-root")
    )
  }

  tmp.test("run failures exit 1: an existing output and a run with no candidates directory") {
    root =>
      val curated = tree(root)
      val out = root.resolve("out")
      assertEquals(exec(argv(curated, out))._1, 0)
      val before = files(runDir(out))
      val (again, _, err) = exec(argv(curated, out))
      assertEquals(again, 1, err)
      assert(err.contains("write-once"), err)
      assertEquals(files(runDir(out)), before)
      val other = RunIdGenerator.seeded(99L).nextRunId()
      val (none, _, err2) =
        exec(argv(curated, root.resolve("out2")).updated(1, other))
      assertEquals(none, 1, err2)
      // MINOR-5: the message is checked, not only the status.
      assert(err2.startsWith("error: "), err2)
      assert(err2.contains("no complete match-candidates directory"), err2)
      assert(
        !Files.exists(
          root.resolve(
            "out2/derived/entity-resolution/run=" +
              Fixtures.right(RunIds.snapshotLabel(ErRun))
          )
        )
      )
  }

  // --- review R-ER-C2 MAJOR-2 and MINOR-2: the runner's collision branch ----------------------

  /**
   * Two unlinked DBLP papers whose authors carry the same OpenAlex A ID: an `sr1:` collision. ER-F1
   * (H21): the authors also assert two different ORCIDs, so the merge is forbidden by the ORCID
   * check and the collision stays (unmergeable); without them the clusters now merge.
   */
  private val dupX = paper(
    "conf/d/X24",
    Vector(Au("Kim Park", orcid = Some(Fixtures.OrcidA), openAlexA = Some("A100"))),
    "Dup X"
  )
  private val dupY = paper(
    "conf/d/Y24",
    Vector(Au("Kim Park", orcid = Some(Fixtures.OrcidB), openAlexA = Some("A100"))),
    "Dup Y"
  )

  /** Four papers, two pairs linked by an exact verified ORCID: two `r1:orcid` clusters. */
  private val orcidPapers = Vector("O1", "O2", "O3", "O4").map(k =>
    paper(s"conf/o/$k", Vector(Au("Ida Jung", orcid = Some(Fixtures.OrcidA))), s"Orcid $k")
  )
  private val orcidCandidates = Vector(
    mm(orcidPapers(0).mention(1), orcidPapers(1).mention(1)),
    mm(orcidPapers(2).mention(1), orcidPapers(3).mention(1))
  )

  /** One paper whose two authors carry the same OpenAlex A ID, with a candidate between them. */
  private val coauthors = paper(
    "conf/d/Co24",
    Vector(Au("Kim Park", openAlexA = Some("A200")), Au("Kim Park", openAlexA = Some("A200"))),
    "Coauthors"
  )

  private def diagnosticFile(out: Path): Path =
    derived(out).resolve(s"_collisions-run=$erLabel.json")

  /**
   * Runs a colliding tree; asserts exit 1, no run or temporary directory; returns the diagnostic.
   */
  private def collide(curated: Path, out: Path, expect: String): (Array[Byte], ujson.Value) = {
    val (code, stdout, err) = exec(argv(curated, out))
    assertEquals(code, 1, err)
    assertEquals(stdout, "")
    assert(err.startsWith("error: "), err)
    assert(err.contains(expect), err)
    assert(!Files.exists(runDir(out)))
    assertEquals(entries(derived(out)), Vector(s"_collisions-run=$erLabel.json"))
    val bytes = Files.readAllBytes(diagnosticFile(out))
    (bytes, ujson.read(bytes))
  }

  tmp.test("MAJOR-2: a researcher collision exits 1, leaves no directory, same bytes on rerun") {
    root =>
      val curated = tree(root, Vector(dupX, dupY), Vector.empty, Vector.empty)
      val out = root.resolve("out")
      val (b1, d) = collide(curated, out, "RESEARCHER_ID_COLLISION_UNMERGEABLE:")
      val (b2, _) = collide(curated, out, "RESEARCHER_ID_COLLISION_UNMERGEABLE:")
      assert(java.util.Arrays.equals(b1, b2), "the diagnostic bytes are identical on a rerun")
      val other = root.resolve("out-other")
      val (b3, _) = collide(curated, other, "RESEARCHER_ID_COLLISION")
      assert(java.util.Arrays.equals(b1, b3), "the diagnostic does not depend on the output root")
      assertEquals(d("diagnostic")("collisionCount").num, 1.0)
      assertEquals(
        d("diagnostic")("collisions")(0)("pairs")(0)("cause").str,
        "NO_DECISION_BETWEEN_CLUSTERS"
      )
      // MINOR-2: run identity, policy digest and code version; never-computed counts are null.
      assertEquals(d("runId").str, ErRun)
      assertEquals(d("hadoopRunId").str, Fixtures.HadoopRun)
      assertEquals(d("policyVersion").str, ScoringPolicy.V1.version)
      assertEquals(d("policyDigest").str, ScoringPolicy.digest(ScoringPolicy.V1))
      assertEquals(d("codeVersion").str, ResolveRun.CodeVersion)
      assertEquals(d("clusterReport")("authorships"), ujson.Null)
      assertEquals(d("clusterReport")("mentionsWithoutWork"), ujson.Null)
      assertEquals(d("workCollisions")("collisionCount").num, 0.0)
      assertEquals(
        PosixFilePermissions.toString(Files.getPosixFilePermissions(diagnosticFile(out))),
        "rw-r--r--"
      )
  }

  // ER-F1 (H21, DP-5 option b): this collision exited 1 before; it now merges at the runner.
  tmp.test("DP-5 (b): an r1:orcid collision merges; the run succeeds and records the merge") {
    root =>
      val curated = tree(root, orcidPapers, orcidCandidates, Vector.empty)
      val out = root.resolve("out")
      val (code, _, err) = exec(argv(curated, out))
      assertEquals(code, 0, err)
      assert(!Files.exists(diagnosticFile(out)))
      val rep = ujson.read(Files.readAllBytes(runDir(out).resolve(ResolveRun.ClusterReportFile)))
      val m = rep("researchers")("merges")
      assertEquals(m.arr.size, 1)
      assertEquals(m(0)("rule").str, "er-cluster-v2:merge-shared-verified-id")
      assertEquals(m(0)("sharedIds")(0)("namespace").str, "r1:orcid")
      assertEquals(m(0)("sharedIds")(0)("id").str, s"r1:orcid:${Fixtures.OrcidA}")
      assertEquals(m(0)("size").num, 4.0)
      assertEquals(rep("researchers")("unmergeable").arr.size, 0)
      val manifest = ujson.read(Files.readAllBytes(runDir(out).resolve("run-manifest.json")))
      assertEquals(
        manifest("policyVersions")("cluster-merge").str,
        "er-cluster-v2:merge-shared-verified-id"
      )
      // A rerun into another root gives byte-identical cluster outputs.
      val other = root.resolve("out-2")
      assertEquals(exec(argv(curated, other))._1, 0)
      Vector(ResolveRun.ClusterReportFile, "canonical-researchers/part-00000.jsonl.gz").foreach {
        f =>
          assert(
            java.util.Arrays.equals(
              Files.readAllBytes(runDir(out).resolve(f)),
              Files.readAllBytes(runDir(other).resolve(f))
            ),
            f
          )
      }
  }

  tmp.test("DP-5 (b): an unmergeable researcher collision lists the cause in the diagnostic") {
    root =>
      val curated = tree(root, Vector(dupX, dupY), Vector.empty, Vector.empty)
      val (_, d) = collide(curated, root.resolve("out"), "RESEARCHER_ID_COLLISION_UNMERGEABLE:")
      val u = d("clusterReport")("researchers")("unmergeable")
      assertEquals(u.arr.size, 1)
      assertEquals(u(0)("reasonCodes")(0).str, "UNMERGEABLE_CLUSTER_CONFLICT")
      assert(u(0)("reasonCodes").arr.map(_.str).contains("CLUSTER_CONFLICT_ORCID"), u.toString)
      assertEquals(d("clusterReport")("researchers")("merges").arr.size, 0)
  }

  tmp.test("MAJOR-2: the decisions-between-clusters branch lists the decision and its cause") {
    root =>
      val cand = mm(coauthors.mention(1), coauthors.mention(2))
      val curated = tree(root, Vector(coauthors), Vector(cand), Vector.empty)
      val (_, d) = collide(curated, root.resolve("out"), "RESEARCHER_ID_COLLISION")
      val pair = d("diagnostic")("collisions")(0)("pairs")(0)
      assertNotEquals(pair("cause").str, "NO_DECISION_BETWEEN_CLUSTERS")
      assertEquals(pair("decisions").arr.size, 1)
      val listed = pair("decisions")(0)
      assertEquals(pair("cause").str, listed("decision").str)
      assertNotEquals(listed("decision").str, "ACCEPTED")
      assert(listed("decisionId").str.startsWith("md1:"))
  }

  tmp.test("MINOR-2: a later successful run of the same label removes the stale diagnostic") {
    root =>
      val out = root.resolve("out")
      val bad = tree(root.resolve("bad"), Vector(dupX, dupY), Vector.empty, Vector.empty)
      collide(bad, out, "RESEARCHER_ID_COLLISION")
      val good = tree(root.resolve("good"))
      val (code, _, err) = exec(argv(good, out))
      assertEquals(code, 0, err)
      assert(!Files.exists(diagnosticFile(out)), "the stale diagnostic is removed")
      assertEquals(entries(derived(out)).filterNot(_.startsWith(s"run=$erLabel")), Vector.empty)
  }

  // --- review R-ER-C2-2 MINOR-A, NIT-E and NIT-B ----------------------------------------------

  /**
   * A non-empty directory at the diagnostic path: neither deleting nor replacing it can succeed.
   */
  private def blockDiagnostic(out: Path): Unit = {
    Files.createDirectories(diagnosticFile(out))
    Files.writeString(diagnosticFile(out).resolve("keep"), "x")
  }

  private def unblockDiagnostic(out: Path): Unit = {
    Files.delete(diagnosticFile(out).resolve("keep"))
    Files.delete(diagnosticFile(out))
  }

  tmp.test("MINOR-A: a failure to remove the stale diagnostic publishes nothing and exits 1") {
    root =>
      val curated = tree(root)
      val out = root.resolve("out")
      blockDiagnostic(out)
      val (code, stdout, err) = exec(argv(curated, out))
      assertEquals(code, 1, err)
      assertEquals(stdout, "")
      assert(err.startsWith("error: write failed"), err)
      assert(!Files.exists(runDir(out)), "no run directory is published")
      assertEquals(
        entries(derived(out)),
        Vector(s"_collisions-run=$erLabel.json", s"_collisions-run=$erLabel.json/keep"),
        "no temporary directory is left"
      )
      // Once the stale entry can be removed, the run succeeds and nothing sits beside it.
      unblockDiagnostic(out)
      assertEquals(exec(argv(curated, out))._1, 0)
      assertEquals(entries(derived(out)).filterNot(_.startsWith(s"run=$erLabel")), Vector.empty)
  }

  tmp.test("MINOR-A: the stale diagnostic is already gone when the run directory is renamed") {
    root =>
      val out = root.resolve("out")
      collide(tree(root.resolve("bad"), Vector(dupX, dupY), Vector.empty, Vector.empty), out, "")
      val good = tree(root.resolve("good"))
      val a = Fixtures.right(ResolveRun.parseArgs(argv(good, out)))
      var presentBeforeMove = false
      val r =
        ResolveRun.run(a, FixedClock, _ => presentBeforeMove = Files.exists(diagnosticFile(out)))
      assert(r.isRight, r.toString)
      assert(presentBeforeMove, "the hook runs before the removal")
      assert(!Files.exists(diagnosticFile(out)))
      assert(Files.isDirectory(runDir(out)))
  }

  tmp.test("NIT-E: leftover temporary diagnostics are removed by a failing and a successful run") {
    root =>
      val out = root.resolve("out")
      Files.createDirectories(derived(out))
      val leftover = derived(out).resolve(s"_tmp-collisions-run=$erLabel-123.json")
      val otherLabel = derived(out).resolve("_tmp-collisions-run=other-123.json")
      Files.writeString(leftover, "{}")
      Files.writeString(otherLabel, "{}")
      val bad = tree(root.resolve("bad"), Vector(dupX, dupY), Vector.empty, Vector.empty)
      val (code, _, err) = exec(argv(bad, out))
      assertEquals(code, 1, err)
      assert(!Files.exists(leftover), "removed before the diagnostic is written")
      assert(Files.exists(otherLabel), "another label's file is not touched")
      Files.writeString(leftover, "{}")
      assertEquals(exec(argv(tree(root.resolve("good")), out))._1, 0)
      assert(!Files.exists(leftover), "removed before the run directory is published")
      assertEquals(
        entries(derived(out)).filterNot(_.startsWith(s"run=$erLabel")),
        Vector("_tmp-collisions-run=other-123.json")
      )
  }

  tmp.test("NIT-E: a failed diagnostic write keeps the collision message and leaves no temp file") {
    root =>
      val curated = tree(root, Vector(dupX, dupY), Vector.empty, Vector.empty)
      val out = root.resolve("out")
      blockDiagnostic(out)
      val (code, stdout, err) = exec(argv(curated, out))
      assertEquals(code, 1, err)
      assertEquals(stdout, "")
      assert(err.startsWith("error: RESEARCHER_ID_COLLISION_UNMERGEABLE:"), err)
      assert(err.contains("diagnostic not written"), err)
      assert(!Files.exists(runDir(out)))
      assertEquals(
        entries(derived(out)),
        Vector(s"_collisions-run=$erLabel.json", s"_collisions-run=$erLabel.json/keep")
      )
  }

  /** dupX and a paper whose record carries dupX's work ID, with no link between them. */
  private def sharingWorkId(p: Paper): Paper = {
    val id = dupX.work.workId
    p.copy(
      work = p.work.copy(workId = id, authors = p.work.authors.map(_.copy(workId = id))),
      team = p.team.copy(workId = id)
    )
  }

  tmp.test("NIT-B: a work collision at the runner exits 1 with both work parts in the diagnostic") {
    root =>
      val y = sharingWorkId(paper("conf/d/W24", Vector(Au("Lu Wen")), "Work Y"))
      val curated = tree(root, Vector(dupX, y), Vector.empty, Vector.empty)
      val (_, d) =
        collide(curated, root.resolve("out"), "RESOLVED_WORK_ID_COLLISION_UNMERGEABLE:")
      assertEquals(d("diagnostic")("collisionCount").num, 0.0)
      assertEquals(d("workCollisions")("collisionCount").num, 1.0)
      assertEquals(d("workCollisions")("collisions")(0)("resolvedWorkId").str, dupX.work.workId)
      assertEquals(d("recordWorkCollisions")("collisionCount").num, 1.0)
      assertEquals(d("recordWorkCollisions")("collisions")(0)("recordWorkId").str, dupX.work.workId)
  }

  tmp.test("NIT-B: researcher and work collisions together are reported in one diagnostic") {
    root =>
      val curated = tree(root, Vector(dupX, sharingWorkId(dupY)), Vector.empty, Vector.empty)
      val out = root.resolve("out")
      val (b1, d) = collide(curated, out, "RESEARCHER_ID_COLLISION_UNMERGEABLE:")
      val (_, _, err) = exec(argv(curated, root.resolve("out-2")))
      val r = err.indexOf("RESEARCHER_ID_COLLISION")
      val w = err.indexOf("RESOLVED_WORK_ID_COLLISION")
      val c = err.indexOf("RECORD_WORK_ID_COLLISION")
      assert(r >= 0 && r < w && w < c, err)
      assertEquals(d("diagnostic")("collisionCount").num, 1.0)
      assertEquals(d("workCollisions")("collisionCount").num, 1.0)
      assertEquals(d("recordWorkCollisions")("collisionCount").num, 1.0)
      val (b2, _) = collide(curated, out, "RECORD_WORK_ID_COLLISION")
      assert(java.util.Arrays.equals(b1, b2), "the diagnostic bytes are identical on a rerun")
  }

  // --- review R-ER-C2 MINOR-4: merged clusters end to end ------------------------------------

  /** Two DBLP records of one work (shared DOI, verified exact link) with the same three authors. */
  private val mA = paper("conf/m/A24", team(Jane), "Merged Colouring Study")
  private val mB = paper("conf/m/B24", team(Jane), "Merged Colouring Study")
  private val mergedCandidates =
    ww(mA.sw, mB.sw) +: (1 to 3).toVector.map(i => mm(mA.mention(i), mB.mention(i)))
  private val mergedOccurrences = Vector(
    Fixtures.workOcc("conf/m/A24", "doi", "10.1000/m"),
    Fixtures.workOcc("conf/m/B24", "doi", "10.1000/m")
  )

  tmp.test("MINOR-4: merged researcher and work clusters end to end, deterministic") { root =>
    val curated = tree(root, Vector(mA, mB, pc), mergedCandidates, mergedOccurrences)
    val (outA, outB) = (root.resolve("out-a"), root.resolve("out-b"))
    assertEquals(exec(argv(curated, outA))._1, 0)
    assertEquals(exec(argv(curated, outB))._1, 0)
    val dir = runDir(outA)
    val works = gzLines(dir.resolve("resolved-works/resolved-works.jsonl.gz"))
      .map(l => upickle.default.read[ResolvedWork](l))
    works.foreach(w => assertEquals(ResolvedWorks.errors(w), Vector.empty))
    val merged = works.filter(_.clusterSourceWorkIds.size == 2)
    assertEquals(merged.map(_.recordWorkId).toSet, Set(mA.work.workId, mB.work.workId))
    val rep = ResolvedWorks.representative(Vector(mA.work.workId, mB.work.workId)).get
    assert(merged.forall(_.resolvedWorkId == rep))
    val researchers =
      parsed[CanonicalResearcher](dir.resolve("canonical-researchers/part-00000.jsonl.gz"))
    assertEquals(
      researchers.count(_.mentionIds.size == 2),
      3,
      researchers.map(_.mentionIds).toString
    )
    val authorships = parsed[AuthorshipRecord](dir.resolve("authorships/part-00000.jsonl.gz"))
    val onMerged = authorships.filter(_.workId == rep)
    assertEquals(onMerged.size, 6)
    assert(onMerged.forall(_.matchDecisionId.isDefined))
    // Determinism: every output except the manifest is byte-identical between output roots.
    ResolveRun.Outputs.map(_._2).foreach { p =>
      assert(
        java.util.Arrays.equals(
          Files.readAllBytes(dir.resolve(p)),
          Files.readAllBytes(runDir(outB).resolve(p))
        ),
        p
      )
    }
  }

  // --- review R-ER-B2 repairs ------------------------------------------------------------------

  private def runDirOf(curated: Path, recordType: String): Path =
    Using
      .resource(Files.walk(curated.resolve(s"curated/$recordType")))(
        _.iterator().asScala.filter(_.getFileName.toString == s"run=$HadoopLabel").toVector
      )
      .head

  private def writeGz(file: Path, text: String): Unit =
    Using.resource(
      new OutputStreamWriter(
        new GZIPOutputStream(Files.newOutputStream(file)),
        StandardCharsets.UTF_8
      )
    )(_.write(text))

  /** Exit 1 with an `error:` message and nothing (not even an empty directory) left behind. */
  private def assertFailsClean(curated: Path, out: Path, expect: String): Unit = {
    val (code, stdout, err) = exec(argv(curated, out))
    assertEquals(code, 1, err)
    assertEquals(stdout, "")
    assert(err.startsWith("error: "), err)
    assert(err.contains(expect), err)
    assert(!Files.exists(runDir(out)))
    if (Files.exists(derived(out))) assertEquals(entries(derived(out)), Vector.empty[String])
  }

  tmp.test("MINOR-3: a selected-run directory without _SUCCESS fails the run (any read type)") {
    root =>
      val curated = tree(root)
      Files.delete(runDirOf(curated, "mention-teams").resolve("_SUCCESS"))
      assertFailsClean(curated, root.resolve("out"), "incomplete directories")
  }

  tmp.test("MINOR-3: an empty selected-run directory without _SUCCESS also fails the run") { root =>
    val curated = tree(root)
    Files.createDirectories(
      curated.resolve(s"curated/venues/source=openalex/snapshot=api-x/run=$HadoopLabel")
    )
    assertFailsClean(curated, root.resolve("out"), "incomplete directories")
  }

  tmp.test("MINOR-3: blank lines and duplicate candidates are counted in summary.json") { root =>
    val curated = tree(root)
    val dir = runDirOf(curated, "match-candidates")
    writeGz(dir.resolve("part-r-00001.jsonl.gz"), "\n" + Json.canonicalLine(candidates(1)) + "\n")
    val out = root.resolve("out")
    val (code, _, err) = exec(argv(curated, out))
    assertEquals(code, 0, err)
    val summary = ujson.read(Files.readString(runDir(out).resolve("summary.json")))
    assertEquals(summary("blankLines").num.toInt, 1)
    assertEquals(summary("duplicateCandidates")("ids").num.toInt, 1)
    assertEquals(summary("duplicateCandidates")("copies").num.toInt, 2)
    assertEquals(summary("decisions").num.toInt, candidates.size)
  }

  tmp.test("MINOR-2: a truncated gzip part gives exit 1 with an error: message") { root =>
    val curated = tree(root)
    val part = runDirOf(curated, "match-candidates").resolve("part-r-00000.jsonl.gz")
    val bytes = Files.readAllBytes(part)
    Files.write(part, java.util.Arrays.copyOf(bytes, bytes.length / 2))
    assertFailsClean(curated, root.resolve("out"), "failure")
  }

  tmp.test("MINOR-2: an invalid input line gives exit 1 with an error: message") { root =>
    val curated = tree(root)
    writeGz(runDirOf(curated, "works").resolve("part-r-00001.jsonl.gz"), "{not json}\n")
    assertFailsClean(curated, root.resolve("out"), "invalid input lines")
  }

  tmp.test("MINOR-5: a failure after a partial write removes the temporary directory") { root =>
    val curated = tree(root)
    val out = root.resolve("out")
    val a = Fixtures.right(ResolveRun.parseArgs(argv(curated, out)))
    var seen = Vector.empty[String]
    val r = ResolveRun.run(
      a,
      FixedClock,
      tmpDir => {
        seen = entries(tmpDir)
        throw new java.io.IOException("injected failure before the rename")
      }
    )
    assert(seen.contains("match-decisions/part-00000.jsonl.gz"), seen.toString)
    assertEquals(r.left.toOption.map(_.exitCode), Some(1))
    assert(r.left.toOption.exists(_.message.contains("injected failure")), r.toString)
    assert(!Files.exists(runDir(out)))
    assertEquals(entries(derived(out)), Vector.empty[String])
  }

  test("NIT-1: the summary path comes from the path: entry, not the first rule") {
    val src = Files.readString(
      Iterator
        .iterate(Paths.get("").toAbsolutePath)(_.getParent)
        .takeWhile(_ != null)
        .map(_.resolve("modules/entity-resolution/src/main/scala/scholarchain/er/ResolveRun.scala"))
        .find(Files.isRegularFile(_))
        .orElse(
          Some(Paths.get("src/main/scala/scholarchain/er/ResolveRun.scala").toAbsolutePath)
            .filter(Files.isRegularFile(_))
        )
        .getOrElse(fail("ResolveRun.scala not found"))
    )
    assert(!src.contains("rulesFired.head"))
  }

  // --- NIT-R2 (review R-ER-AR) ----------------------------------------------------------------

  tmp.test("NIT-R2: the runner's K1 report is detect(occurrences) of the index it resolves") {
    root =>
      val curated = tree(root)
      val idx = Fixtures.right(CuratedIndex.load(curated, Fixtures.HadoopRun))
      val res = Fixtures.right(
        ResolveRun.resolve(idx, ScoringPolicy.V1, DecisionContext(ErRun, DecidedAt))
      )
      assertEquals(res.conflicts, ConflictGroups.detect(idx.occurrences))
      assert(res.conflicts.conflictGroups.nonEmpty, "the fixture has a K1 group")
      assert(res.index eq idx)
      assert(res.decisions.exists(_.decision == MatchOutcome.Conflict))
  }

  test("NIT-R2: no main-code path uses ConflictReport.empty") {
    val rel = Paths.get("modules/entity-resolution/src/main/scala")
    val start = Paths.get("").toAbsolutePath
    val base = Iterator
      .iterate(start)(_.getParent)
      .takeWhile(_ != null)
      .map(_.resolve(rel))
      .find(Files.isDirectory(_))
      .orElse(Some(start.resolve("src/main/scala")).filter(Files.isDirectory(_)))
      .getOrElse(fail(s"main sources not found from $start"))
    val uses = Using
      .resource(Files.walk(base))(
        _.iterator().asScala.filter(_.toString.endsWith(".scala")).toVector
      )
      .flatMap { f =>
        Files.readAllLines(f).asScala.zipWithIndex.collect {
          case (l, i) if l.contains("ConflictReport.empty") => s"$f:${i + 1}"
        }
      }
    assertEquals(uses, Vector.empty[String])
  }

  // --- review R-ER-B2-2 carry-overs (ER-C1) ---------------------------------------------------

  tmp.test("MINOR-N1: the mode is 755 on the temporary directory before the rename") { root =>
    val curated = tree(root)
    val out = root.resolve("out")
    val a = Fixtures.right(ResolveRun.parseArgs(argv(curated, out)))
    var mode = ""
    var targetBefore = true
    val r = ResolveRun.run(
      a,
      FixedClock,
      tmpDir => {
        mode = PosixFilePermissions.toString(Files.getPosixFilePermissions(tmpDir))
        targetBefore = Files.exists(runDir(out))
      }
    )
    assert(r.isRight, r.toString)
    assertEquals(mode, "rwxr-xr-x")
    assert(!targetBefore, "the target does not exist before the rename")
    assertEquals(
      PosixFilePermissions.toString(Files.getPosixFilePermissions(runDir(out))),
      "rwxr-xr-x"
    )
  }

  tmp.test("NIT-4: a failure to set the mode publishes nothing and leaves no temporary directory") {
    root =>
      val curated = tree(root)
      val out = root.resolve("out")
      val a = Fixtures.right(ResolveRun.parseArgs(argv(curated, out)))
      var seen: Option[java.nio.file.Path] = None
      val r = ResolveRun.run(
        a,
        FixedClock,
        _ => (),
        tmpDir => {
          seen = Some(tmpDir)
          throw new java.io.IOException("simulated: cannot set the mode")
        }
      )
      assert(r.isLeft, r.toString)
      assertEquals(r.left.toOption.get.exitCode, 1)
      assert(r.left.toOption.get.message.contains("simulated: cannot set the mode"), r.toString)
      assert(seen.isDefined, "the mode hook ran")
      assert(!Files.exists(seen.get), "the temporary directory is deleted")
      assert(!Files.exists(runDir(out)), "nothing is published")
  }

  test("NIT-N6: a malformed path argument is a usage error (exit 2), not an exception") {
    val (code, stdout, err) =
      exec(Vector("bad\u0000root", Fixtures.HadoopRun, "out", ErRun, DecidedAt, "er-v1"))
    assertEquals(code, 2, err)
    assertEquals(stdout, "")
    assert(err.startsWith("error: invalid path argument"), err)
  }

  test("NIT-N1: the read record types are the eleven distinct curated types, in order") {
    assertEquals(CuratedIndex.ReadRecordTypes.size, 11)
    assertEquals(CuratedIndex.ReadRecordTypes.distinct, CuratedIndex.ReadRecordTypes)
    assertEquals(CuratedIndex.ReadRecordTypes.head, "match-candidates")
    assertEquals(ResolveRun.InputRecordTypes, CuratedIndex.ReadRecordTypes)
  }

  /** A part file in a directory without a `run=` segment: never read, listed as skipped. */
  private def strayDir(curated: Path): Unit = {
    val dir = curated.resolve("curated/venues/source=dblp/snapshot=stray")
    Files.createDirectories(dir)
    writeGz(dir.resolve("part-r-00000.jsonl.gz"), "not read\n")
  }

  tmp.test("NIT-N4: skippedDirectories is non-empty and relative to the curated root") { root =>
    val curated = tree(root)
    strayDir(curated)
    val out = root.resolve("out")
    val (code, _, err) = exec(argv(curated, out))
    assertEquals(code, 0, err)
    val summary = ujson.read(Files.readString(runDir(out).resolve("summary.json")))
    val skipped = summary("skippedDirectories").arr.map(_.str).toVector
    assertEquals(skipped.size, 1, skipped.toString)
    assert(!skipped.head.startsWith("/"), skipped.head)
    assert(!skipped.head.contains(root.toString), skipped.head)
    assert(skipped.head.contains("snapshot=stray"), skipped.head)
  }

  tmp.test("NIT-N4: skippedDirectories does not depend on the curated root") { root =>
    val results = Vector("one", "two-longer").map { name =>
      val curated = tree(root.resolve(name))
      strayDir(curated)
      val out = root.resolve(s"out-$name")
      val (code, _, err) = exec(argv(curated, out))
      assertEquals(code, 0, err)
      ujson.read(Files.readString(runDir(out).resolve("summary.json")))("skippedDirectories")
    }
    assertEquals(results(0), results(1))
    assert(results(0).arr.nonEmpty)
  }

  tmp.test("NIT-N4: a work whose copies differ gives a non-zero differingDuplicates") { root =>
    val curated = tree(root)
    val changed = pa.work.copy(title = "Alpha Graph Colouring Bounds (changed copy)")
    writeGz(
      runDirOf(curated, "works").resolve("part-r-00001.jsonl.gz"),
      Json.canonicalLine(changed) + "\n"
    )
    val out = root.resolve("out")
    val (code, _, err) = exec(argv(curated, out))
    assertEquals(code, 0, err)
    val summary = ujson.read(Files.readString(runDir(out).resolve("summary.json")))
    assertEquals(summary("differingDuplicates")("works").num.toInt, 1)
  }

  private def gzLines(file: Path): Vector[String] =
    Using.resource(
      new java.io.BufferedReader(
        new InputStreamReader(
          new GZIPInputStream(Files.newInputStream(file)),
          StandardCharsets.UTF_8
        )
      )
    )(_.lines().iterator().asScala.toVector)

  private def parsed[A: ReadWriter: Validator](file: Path): Vector[A] =
    gzLines(file).map(l => Json.parseValidated[A](l).fold(e => fail(e.mkString), identity))

  tmp.test(
    "ER-C2 end to end: researchers, resolved works, authorships, report; valid and F9-clean"
  ) { root =>
    val curated = tree(root)
    val out = root.resolve("out")
    val (code, _, err) = exec(argv(curated, out))
    assertEquals(code, 0, err)
    val dir = runDir(out)
    val rs = parsed[CanonicalResearcher](dir.resolve("canonical-researchers/part-00000.jsonl.gz"))
    val as = parsed[AuthorshipRecord](dir.resolve("authorships/part-00000.jsonl.gz"))
    val ds = parsed[MatchDecision](dir.resolve("resolved-decisions/part-00000.jsonl.gz"))
    val ws = gzLines(dir.resolve("resolved-works/resolved-works.jsonl.gz"))
      .map(l => upickle.default.read[scholarchain.er.resolve.ResolvedWork](l))
    ws.foreach(w => assertEquals(scholarchain.er.resolve.ResolvedWorks.errors(w), Vector.empty))
    val mentions = rs.flatMap(_.mentionIds)
    assertEquals(mentions.distinct.size, mentions.size, "each mention in one researcher")
    assertEquals(as.map(_.mentionId).sorted, mentions.sorted, "one authorship per mention")
    assertEquals(ws.size, papers.size)
    assertEquals(ds.size, candidates.size)
    assertEquals(
      scholarchain.er.resolve.ReferenceCheck.all(
        ds,
        rs,
        ws,
        as,
        scholarchain.er.resolve.ReferenceCheck.mentionWorks(
          Fixtures.right(CuratedIndex.load(curated, Fixtures.HadoopRun)),
          as
        )
      ),
      Vector.empty,
      "F9 clean"
    )
    val report = ujson.read(Files.readString(dir.resolve("cluster-report.json")))
    assertEquals(report("canonicalResearchers").num.toInt, rs.size)
    assertEquals(report("authorships").num.toInt, as.size)
    assertEquals(report("researchers")("entities").num.toInt, mentions.size)
    assert(report("works")("sizeHistogram").obj.nonEmpty)
  }

  tmp.test(
    "ER-C2: the whole output tree is byte-identical across output roots except the manifest"
  ) { root =>
    val curated = tree(root)
    val (outA, outB) = (root.resolve("tree-a"), root.resolve("tree-b"))
    assertEquals(exec(argv(curated, outA))._1, 0)
    assertEquals(exec(argv(curated, outB))._1, 0)
    val (dirA, dirB) = (runDir(outA), runDir(outB))
    assertEquals(files(dirA), files(dirB))
    files(dirA).filterNot(Set("run-manifest.json", "_RUN_COMPLETE.json")).foreach { f =>
      assert(
        java.util.Arrays
          .equals(Files.readAllBytes(dirA.resolve(f)), Files.readAllBytes(dirB.resolve(f))),
        f
      )
    }
  }

  test("ER-C1: decision lines stay byte-identical between output roots after the carry-overs") {
    // The carry-overs touch only argument parsing, the directory mode and a test hook; the
    // decisions of one fixed tree stay byte-identical between two output roots.
    val root = Files.createTempDirectory("er-c1-")
    try {
      val curated = tree(root)
      val lines = Vector("a", "b").map { n =>
        val out = root.resolve(s"out-$n")
        assertEquals(exec(argv(curated, out))._1, 0)
        decisionLines(runDir(out))
      }
      assertEquals(lines(0), lines(1))
      assertEquals(lines(0).size, candidates.size)
    } finally
      Using.resource(Files.walk(root))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(p => Files.deleteIfExists(p))
      )
  }

  // --- work order E1: run completion marker (D4-4) and core ResolvedWork (D4-6) ---------------

  private def marker(dir: Path): RunComplete =
    scholarchain.core.layout.RunCompletion
      .parse(Files.readString(dir.resolve("_RUN_COMPLETE.json")))
      .fold(e => fail(e.mkString("; ")), identity)

  private def manifestOf(dir: Path): RunManifest =
    Json
      .parseValidated[RunManifest](
        Files.readString(dir.resolve("run-manifest.json")).stripSuffix("\n")
      )
      .fold(e => fail(e.mkString), identity)

  tmp.test("E1: a successful run has _RUN_COMPLETE.json and it verifies against the folder") {
    root =>
      val curated = tree(root)
      val out = root.resolve("out")
      val (code, _, err) = exec(argv(curated, out))
      assertEquals(code, 0, err)
      val dir = runDir(out)
      val text = Files.readString(dir.resolve("_RUN_COMPLETE.json"))
      assert(text.endsWith("\n") && text.count(_ == '\n') == 1, text)
      val mk = marker(dir)
      assertEquals(text, scholarchain.core.layout.RunCompletion.render(mk))
      assertEquals(
        scholarchain.core.layout.RunCompletion.verify(mk, ResolveRun.listing(dir)),
        Vector.empty
      )
      assertEquals(
        Validation.validate(mk).isRight,
        true
      )
      val m = manifestOf(dir)
      assertEquals(mk.format, "run-complete-v1")
      assertEquals(mk.runId, ErRun)
      assertEquals(mk.stage, "entity-resolution")
      assertEquals(mk.parentRunIds, Vector(Fixtures.HadoopRun))
      assertEquals(mk.policyVersions, m.policyVersions)
      assertEquals(mk.codeVersion, m.codeVersion)
      assertEquals(mk.codeVersion, "scholarchain-entity-resolution/er-e1")
      assertEquals(
        ResolveRun.RunCompleteName,
        scholarchain.core.layout.ResolutionLayout.Files.RunComplete
      )
      assertEquals(
        ResolveRun.DerivedDir,
        s"${scholarchain.core.layout.ResolutionLayout.Zone}/${scholarchain.core.layout.ResolutionLayout.Stage}"
      )
      // The core layout renders the published directory.
      assertEquals(
        scholarchain.core.layout.ResolutionLayout.runDir("file://" + out.toString, ErRun),
        Right("file://" + dir.toString + "/")
      )
      // Mode 644 like the other files, and no temporary marker left.
      assertEquals(
        PosixFilePermissions.toString(
          Files.getPosixFilePermissions(dir.resolve("_RUN_COMPLETE.json"))
        ),
        "rw-r--r--"
      )
      assert(!files(dir).exists(_.contains(ResolveRun.TmpRunCompletePrefix)), files(dir).toString)
  }

  tmp.test("E1: the marker lists every file of the run and not itself; counts equal line counts") {
    root =>
      val curated = tree(root)
      val out = root.resolve("out")
      assertEquals(exec(argv(curated, out))._1, 0)
      val dir = runDir(out)
      val mk = marker(dir)
      assertEquals(mk.files.map(_.path).sorted, files(dir).filterNot(_ == "_RUN_COMPLETE.json"))
      assert(!mk.files.exists(_.path.endsWith("_RUN_COMPLETE.json")))
      assertEquals(mk.files.count(_.path.endsWith("/_SUCCESS")), 5)
      mk.files.foreach { f =>
        val p = dir.resolve(f.path)
        assertEquals(f.bytes, Files.size(p), f.path)
        if (f.path.endsWith(".jsonl.gz"))
          assertEquals(f.records, Some(gzLines(p).size.toLong), f.path)
        else assertEquals(f.records, None, f.path)
      }
      val ws = mk.files.find(_.path == "resolved-works/resolved-works.jsonl.gz").get
      assertEquals(ws.records, Some(papers.size.toLong))
      assertEquals(
        mk.files.find(_.path == "match-decisions/part-00000.jsonl.gz").flatMap(_.records),
        Some(candidates.size.toLong)
      )
  }

  test("E1: lineCount counts a final line without a line feed and an empty gzip stream") {
    val d = Files.createTempDirectory("er-e1-lines-")
    try {
      def gz(name: String, s: String): Path = {
        val p = d.resolve(name)
        Using.resource(new GZIPOutputStream(Files.newOutputStream(p)))(
          _.write(s.getBytes(StandardCharsets.UTF_8))
        )
        p
      }
      assertEquals(ResolveRun.lineCount(gz("a.jsonl.gz", "")), 0L)
      assertEquals(ResolveRun.lineCount(gz("b.jsonl.gz", "{}\n{}\n")), 2L)
      assertEquals(ResolveRun.lineCount(gz("c.jsonl.gz", "{}\n{}")), 2L)
    } finally
      Using.resource(Files.walk(d))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(p => Files.deleteIfExists(p))
      )
  }

  tmp.test("E1: two runs into different roots give equal markers except run-manifest.json") {
    root =>
      val curated = tree(root)
      val (outA, outB) = (root.resolve("m-a"), root.resolve("m-b"))
      assertEquals(exec(argv(curated, outA))._1, 0)
      assertEquals(exec(argv(curated, outB))._1, 0)
      val (ma, mb) = (marker(runDir(outA)), marker(runDir(outB)))
      val noManifest =
        (m: RunComplete) => m.copy(files = m.files.filterNot(_.path == "run-manifest.json"))
      assertEquals(noManifest(ma), noManifest(mb))
      assertNotEquals(
        ma.files.find(_.path == "run-manifest.json"),
        mb.files.find(_.path == "run-manifest.json"),
        "the manifest records the output root"
      )
  }

  tmp.test(
    "E1: the marker is written before the rename; a failure before the move publishes nothing"
  ) { root =>
    val curated = tree(root)
    val out = root.resolve("out")
    val a = Fixtures.right(ResolveRun.parseArgs(argv(curated, out)))
    var seen = Vector.empty[String]
    var tmpDir: Option[Path] = None
    val r = ResolveRun.run(
      a,
      FixedClock,
      d => {
        seen = entries(d)
        tmpDir = Some(d)
        throw new java.io.IOException("injected failure after the marker")
      }
    )
    assert(seen.contains("_RUN_COMPLETE.json"), seen.toString)
    assertEquals(r.left.toOption.map(_.exitCode), Some(1))
    assert(!Files.exists(runDir(out)), "nothing is published")
    assert(!tmpDir.exists(Files.exists(_)), "the temporary directory is deleted")
    assertEquals(entries(derived(out)), Vector.empty[String])
  }

  tmp.test(
    "E1: a marker that fails to build or to write fails the run (exit 1), publishes nothing"
  ) { root =>
    val curated = tree(root)
    val a = Fixtures.right(ResolveRun.parseArgs(argv(curated, root.resolve("out-1"))))
    // Build failure: an invalid run ID makes RunCompletion.build return Left.
    val r1 = ResolveRun.run(
      a,
      FixedClock,
      _ => (),
      d => Files.setPosixFilePermissions(d, ResolveRun.RunDirPermissions): Unit,
      (d, m) => ResolveRun.writeRunComplete(d, m.copy(runId = "not-a-run")): Unit
    )
    assertEquals(r1.left.toOption.map(_.exitCode), Some(1))
    assert(r1.left.toOption.exists(_.message.contains("run marker")), r1.toString)
    assert(!Files.exists(runDir(root.resolve("out-1"))))
    assertEquals(entries(derived(root.resolve("out-1"))), Vector.empty[String])
    // Write failure.
    val b = Fixtures.right(ResolveRun.parseArgs(argv(curated, root.resolve("out-2"))))
    val r2 = ResolveRun.run(
      b,
      FixedClock,
      _ => (),
      d => Files.setPosixFilePermissions(d, ResolveRun.RunDirPermissions): Unit,
      (_, _) => throw new java.io.IOException("simulated: cannot write the marker")
    )
    assertEquals(r2.left.toOption.map(_.exitCode), Some(1))
    assert(r2.left.toOption.exists(_.message.contains("cannot write the marker")), r2.toString)
    assert(!Files.exists(runDir(root.resolve("out-2"))))
    assertEquals(entries(derived(root.resolve("out-2"))), Vector.empty[String])
  }

  /** The entity-resolution record as it was before D4-6, to pin the wire bytes. */
  private final case class LegacyResolvedWork(
      sourceWorkId: String,
      schemaVersion: Int,
      recordWorkId: String,
      resolvedWorkId: String,
      clusterSourceWorkIds: Vector[String],
      matchDecisionIds: Vector[String],
      policyVersion: String,
      runId: String
  ) derives ReadWriter

  tmp.test("E1 (D4-6): resolved-works bytes are unchanged and pass the core codec and validator") {
    root =>
      val curated = tree(root)
      val out = root.resolve("out")
      assertEquals(exec(argv(curated, out))._1, 0)
      val lines = gzLines(runDir(out).resolve("resolved-works/resolved-works.jsonl.gz"))
      assertEquals(lines.size, papers.size)
      lines.foreach { l =>
        val core = Json.parse[scholarchain.core.model.ResolvedWork](l).fold(e => fail(e), identity)
        assertEquals(Json.canonicalLine(core), l)
        val legacy = upickle.default.read[LegacyResolvedWork](l)
        assertEquals(Json.canonicalLine(legacy), l, "same bytes as the pre-D4-6 ER record")
        assertEquals(
          Validation.validate(core).isRight,
          true
        )
        assertEquals(ResolvedWorks.coreErrors(core), Vector.empty)
        assertEquals(
          ujson.read(l).obj.keys.toVector.sorted,
          Vector(
            "clusterSourceWorkIds",
            "matchDecisionIds",
            "policyVersion",
            "recordWorkId",
            "resolvedWorkId",
            "runId",
            "schemaVersion",
            "sourceWorkId"
          )
        )
      }
      assertEquals(ResolvedWorks.Version, scholarchain.core.model.ResolvedWork.PolicyVersion)
  }

  test("E1 (D4-6): ResolvedWorks.errors and the core validator both reject a broken record") {
    val w = ResolvedWork(
      sourceWorkId = "sw1:" + "a" * 64,
      schemaVersion = 1,
      recordWorkId = "w1:doi:10.1000/x",
      resolvedWorkId = "w1:doi:10.1000/x",
      clusterSourceWorkIds = Vector("sw1:" + "a" * 64),
      matchDecisionIds = Vector.empty,
      policyVersion = ResolvedWorks.Version,
      runId = ErRun
    )
    val bad = w.copy(policyVersion = "other", clusterSourceWorkIds = Vector.empty)
    assert(ResolvedWorks.errors(bad).nonEmpty)
    assert(ResolvedWorks.coreErrors(bad).nonEmpty)
  }
}
