package scholarchain.er

import java.io.{
  BufferedReader,
  ByteArrayOutputStream,
  InputStreamReader,
  OutputStreamWriter,
  PrintStream
}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.time.{Clock, Instant, ZoneOffset}
import java.util.zip.{GZIPInputStream, GZIPOutputStream}

import scala.jdk.CollectionConverters.*
import scala.util.Using

import scholarchain.core.ids.{IdEncoding, RunIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validator}
import scholarchain.core.validation.Validators.given
import scholarchain.er.PipelineFixtures.*
import scholarchain.er.adjudication.*
import scholarchain.er.decision.DecisionContext
import scholarchain.er.input.CuratedIndex
import scholarchain.er.scoring.{ScoringPolicy, Thresholds}
import upickle.default.ReadWriter

/**
 * Work order ER-D2b: adjudication settings and the ResolveRun wiring (offline). Synthetic trees in
 * temporary directories only; no model is ever called.
 */
class AdjudicationWiringSuite extends munit.FunSuite {

  private val tmp = FunFixture[Path](
    setup = _ => Files.createTempDirectory("er-d2b-"),
    teardown = dir =>
      Using.resource(Files.walk(dir))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(p => Files.deleteIfExists(p))
      )
  )

  private val HadoopLabel = Fixtures.right(RunIds.snapshotLabel(Fixtures.HadoopRun))
  private val ErRun = Fixtures.ErRun
  private val DecidedAt = "2026-11-16T00:00:00Z"
  private val Clock0 = Clock.fixed(Instant.parse("2026-11-17T01:02:03Z"), ZoneOffset.UTC)
  private val Ctx = DecisionContext(ErRun, DecidedAt)
  private val Model = "test-model-v0"
  private val P = ScoringPolicy.V1

  // --- settings text --------------------------------------------------------------------------

  private def conf(root: String = "/tmp/er-d2b"): Map[String, String] = Map(
    "mode" -> "replay",
    "model-id" -> "test-model-v0",
    "region" -> "us-east-2",
    "prompt-version" -> AdjudicationVersions.PromptVersion,
    "max-calls" -> "10",
    "max-input-tokens" -> "100000",
    "max-output-tokens" -> "100000",
    "max-concurrency" -> "1",
    "cache-dir" -> s"$root/cache",
    "provenance-dir" -> s"$root/prov"
  )

  private def text(m: Map[String, String], extra: Seq[(String, String)] = Nil): String =
    ("# test settings" +: (m.toVector.sortBy(_._1) ++ extra).map((k, v) => s"$k = $v"))
      .mkString("\n") + "\n"

  test("settings: a complete file loads with every field and no defaults") {
    val s = Fixtures.right(AdjudicationSettings.parse(text(conf())))
    assertEquals(s.mode, AdjudicationMode.Replay)
    assertEquals(
      (s.modelId, s.region, s.promptVersion),
      (Model, "us-east-2", "er-adjudication-prompt-v1")
    )
    assertEquals(s.budget, AdjudicationBudget(10, 100000L, 100000L, 1))
    assertEquals(s.cacheDir.toString, "/tmp/er-d2b/cache")
    assertEquals(s.provenanceDir.toString, "/tmp/er-d2b/prov")
  }

  test("settings: every key is required (no defaults)") {
    AdjudicationSettings.Keys.foreach { k =>
      val r = AdjudicationSettings.parse(text(conf() - k))
      assert(r.swap.exists(e => e.contains("missing keys") && e.contains(k)), s"$k: $r")
    }
  }

  test("settings: an unknown key and a duplicate key are rejected") {
    val u = AdjudicationSettings.parse(text(conf(), Seq("max-retries" -> "1")))
    assert(u.swap.exists(_.contains("unknown keys on lines")), u.toString)
    assert(!u.swap.exists(_.contains("max-retries")), s"NIT-A: key text echoed: $u")
    val d = AdjudicationSettings.parse(text(conf(), Seq("mode" -> "disabled")))
    assert(d.swap.exists(_.contains("duplicate keys: mode")), d.toString)
  }

  test("settings: secret-like key names are rejected and their values never echoed") {
    val bad = Vector(
      "aws-secret-access",
      "api-token",
      "access-key",
      "db-password",
      "credential-file",
      "max-tokens"
    )
    bad.foreach { k =>
      val r = AdjudicationSettings.parse(text(conf(), Seq(k -> "VALUE-NEVER-ECHOED")))
      assert(r.swap.exists(_.contains("credential-like keys")), s"$k: $r")
      assert(!r.swap.exists(_.contains("VALUE-NEVER-ECHOED")), s"$k echoed its value")
    }
    assert(AdjudicationSettings.isSecretLike("model-key"))
    assert(!AdjudicationSettings.isSecretLike("max-input-tokens"))
    assert(!AdjudicationSettings.isSecretLike("max-output-tokens"))
    assert(!AdjudicationSettings.isSecretLike("model-id"))
  }

  /** A string of one Unicode code point, spelled in hex (no escape in the source text). */
  private def cp(codePoint: Int): String = new String(Character.toChars(codePoint))

  test("MINOR-2: a line whose key fails [a-z][a-z0-9-]* is reported by line number only") {
    val base64 = "c2VjcmV0LXZhbHVlLXNob3VsZC1ub3QtbGVhaw=="
    val unicodeKey = s"mod${cp(0xe9)}l-${cp(0x4e2d)}"
    val bad = Vector(
      base64 -> Seq("c2Vj", "LXNob3", "bGVhaw"),
      s"$base64 = tail-of-secret" -> Seq("c2Vj", "tail-of-secret"),
      s"$unicodeKey = hidden-value" -> Seq("mod", cp(0xe9), cp(0x4e2d), "hidden-value"),
      "max calls = 5" -> Seq("max calls", "calls"),
      "SECRET = UPPER-VALUE" -> Seq("SECRET", "UPPER-VALUE"),
      "Session-Token = mixed-case" -> Seq("Session", "Token", "mixed-case")
    )
    bad.foreach { (line, fragments) =>
      val t = text(conf()) + line + "\n"
      val r = AdjudicationSettings.parse(t)
      val lineNo = t.split("\n", -1).indexOf(line) + 1
      assert(r.swap.exists(_.contains(s"line $lineNo:")), s"$line: $r")
      assert(r.swap.exists(_.startsWith(s"${AdjudicationSettings.Version}: ")), r.toString)
      fragments.foreach(f => assert(!r.swap.exists(_.contains(f)), s"'$f' echoed: $r"))
      // Nothing outside ASCII is ever echoed.
      assert(r.swap.exists(_.forall(_ < 0x80)), r.toString)
    }
    // NIT-A (R-ER-D2b-2, O20): a key that passes the pattern is no longer named either.
    val u = AdjudicationSettings.parse(text(conf(), Seq("api-token" -> "VALUE")))
    assert(u.swap.exists(e => !e.contains("api-token") && !e.contains("VALUE")), u.toString)
  }

  test("NIT-A: credential-like and unknown keys are reported by line number only") {
    // A lowercase-hex or UUID-shaped secret followed by `=` passes the key pattern.
    val hexSecret = "f39a0c7e1b2d4f6a8c0e2b4d6f8a0c1e"
    val uuidSecret = "b07c2e4a-91d3-4f5e-8a6b-2c4d6e8f0a1b"
    Vector(hexSecret, uuidSecret, "aws-session-token", "zz-unknown-key", "max-retries").foreach {
      k =>
        val t = text(conf(), Seq(k -> "v"))
        val r = AdjudicationSettings.parse(t)
        val lineNo = t.split("\n", -1).indexWhere(_.startsWith(k)) + 1
        assert(r.isLeft, s"$k: $r")
        assert(r.swap.exists(_.contains(s"lines $lineNo")), s"$k: $r")
        assert(!r.swap.exists(_.contains(k)), s"NIT-A: key text echoed for $k: $r")
    }
    // The unknown-key error may list the fixed known keys, and only them.
    val u = AdjudicationSettings.parse(text(conf(), Seq(hexSecret -> "v")))
    assert(u.swap.exists(e => AdjudicationSettings.Keys.forall(e.contains)), u.toString)
  }

  test("NIT-A: several offending lines are all listed by number") {
    val t = text(conf(), Seq("aa-one" -> "1", "bb-two" -> "2"))
    val ls = t.split("\n", -1).toVector
    val (a, b) =
      (ls.indexWhere(_.startsWith("aa-one")) + 1, ls.indexWhere(_.startsWith("bb-two")) + 1)
    val r = AdjudicationSettings.parse(t)
    assert(r.swap.exists(_.contains(s"lines $a, $b")), r.toString)
  }

  test("NIT-F: prompt-version is checked against a pattern before any resource lookup") {
    Vector("../x", "er-adjudication-prompt-v1/../../y", "er-adjudication-prompt-v1.txt", "", "a b")
      .foreach { v =>
        val r = PromptTemplate.load(v)
        assert(r.swap.exists(_.contains("does not match")), s"$v: $r")
        assert(v.isEmpty || !r.swap.exists(_.contains(v)), s"$v echoed: $r")
        val s = AdjudicationSettings.parse(text(conf().updated("prompt-version", v)))
        assert(s.isLeft, s"$v: $s")
      }
    // A well-formed but absent version passes the pattern and fails the lookup.
    assert(PromptTemplate.load("er-adjudication-prompt-v999").swap.exists(_.contains("not found")))
    assert(PromptTemplate.load().isRight)
  }

  test("NIT-F: adjudicationVersions records the configured prompt version") {
    assertEquals(
      ResolveRun.adjudicationVersions("er-adjudication-prompt-v7")("adjudication-prompt"),
      "er-adjudication-prompt-v7"
    )
    assertEquals(
      ResolveRun.adjudicationVersions(AdjudicationVersions.PromptVersion)("adjudication-prompt"),
      AdjudicationVersions.PromptVersion
    )
  }

  test("NIT-9: the max-calls error carries the settings version prefix") {
    val r = AdjudicationSettings.parse(text(conf().updated("max-calls", "99999999999")))
    assertEquals(r.swap.toOption, Some(s"${AdjudicationSettings.Version}: max-calls is too large"))
  }

  test("settings: modes disabled, replay, live and fake (ER-G1); other spellings are rejected") {
    assertEquals(
      Fixtures.right(AdjudicationSettings.parse(text(conf().updated("mode", "disabled")))).mode,
      AdjudicationMode.Disabled
    )
    Vector("REPLAY", "Live", "FAKE", "").foreach { m =>
      val r = AdjudicationSettings.parse(text(conf().updated("mode", m)))
      assert(r.isLeft, s"$m: $r")
    }
    // ER-G1: fake needs a fake- model ID; with a real-looking model ID it is rejected.
    assert(AdjudicationSettings.parse(text(conf().updated("mode", "fake"))).isLeft)
  }

  // --- ER-G1: live and fake settings rules --------------------------------------------------------

  private def liveConf: Map[String, String] =
    conf().updated("mode", "live").updated("max-calls", "40").updated("max-concurrency", "2")

  test("ER-G1 settings: live loads at the caps (max-calls 40, max-concurrency 2)") {
    val s = Fixtures.right(AdjudicationSettings.parse(text(liveConf)))
    assertEquals(s.mode, AdjudicationMode.Live)
    assertEquals((s.budget.maxCalls, s.budget.maxConcurrency), (40, 2))
  }

  test("ER-G1 settings: live rejects max-calls above 40 and max-concurrency above 2") {
    val c = AdjudicationSettings.parse(text(liveConf.updated("max-calls", "41")))
    assert(c.swap.exists(_.contains("max-calls must be at most 40")), c.toString)
    val k = AdjudicationSettings.parse(text(liveConf.updated("max-concurrency", "3")))
    assert(k.swap.exists(_.contains("max-concurrency must be at most 2")), k.toString)
    // The caps apply to live only: replay keeps its earlier rules.
    assert(AdjudicationSettings.parse(text(conf().updated("max-calls", "41"))).isRight)
  }

  test("ER-G1 settings: live requires every key, and a secret or token key is still rejected") {
    AdjudicationSettings.Keys.foreach { k =>
      val r = AdjudicationSettings.parse(text(liveConf - k))
      assert(r.swap.exists(e => e.contains("missing keys") && e.contains(k)), s"$k: $r")
    }
    Vector("aws-secret-access-key", "session-token", "bedrock-api-key").foreach { k =>
      val r = AdjudicationSettings.parse(text(liveConf, Seq(k -> "VALUE-NEVER-ECHOED")))
      assert(r.swap.exists(_.contains("credential-like keys")), s"$k: $r")
      assert(!r.swap.exists(_.contains("VALUE-NEVER-ECHOED")), s"$k echoed its value")
      assert(!r.swap.exists(_.contains(k)), s"$k echoed")
    }
    // A placeholder model ID is rejected in live mode as before.
    assert(AdjudicationSettings.parse(text(liveConf.updated("model-id", "<MODEL_ID>"))).isLeft)
  }

  test("ER-G1 settings: fake needs a fake- model ID; live refuses one") {
    val f = conf().updated("mode", "fake").updated("model-id", "fake-abstain-v1")
    assertEquals(Fixtures.right(AdjudicationSettings.parse(text(f))).mode, AdjudicationMode.Fake)
    val l = AdjudicationSettings.parse(text(liveConf.updated("model-id", "fake-abstain-v1")))
    assert(l.swap.exists(_.contains("exactly when mode is fake")), l.toString)
  }

  test("ER-G1: the live example template holds placeholders only and loads once replaced") {
    val ex = Option(getClass.getResourceAsStream(BedrockAdjudicatorSettingsExample))
      .map(in =>
        try new String(in.readAllBytes(), StandardCharsets.UTF_8)
        finally in.close()
      )
      .getOrElse(fail("live example missing"))
    val r = AdjudicationSettings.parse(ex)
    assert(r.swap.exists(_.contains("placeholder values")), r.toString)
    assert(ex.contains("mode = live"), ex)
    // No real model ID, region, account or path is committed: every other value is a placeholder.
    ex.linesIterator
      .filter(l => l.contains("=") && !l.strip().startsWith("#"))
      .filterNot(_.startsWith("mode ="))
      .foreach(l => assert(l.contains("<") && l.contains(">"), l))
    val filled = ex
      .replace("<BEDROCK_MODEL_ID>", "anthropic.example-model-v1")
      .replace("<AWS_REGION>", "us-east-2")
      .replace("<PROMPT_VERSION>", AdjudicationVersions.PromptVersion)
      .replace("<MAX_CALLS_AT_MOST_40>", "40")
      .replace("<MAX_INPUT_TOKENS>", "200000")
      .replace("<MAX_OUTPUT_TOKENS>", "500000")
      .replace("<MAX_CONCURRENCY_AT_MOST_2>", "1")
      .replace("<ABSOLUTE_CACHE_DIR>", "/tmp/er-g1/cache")
      .replace("<ABSOLUTE_PROVENANCE_DIR>", "/tmp/er-g1/prov")
    assertEquals(Fixtures.right(AdjudicationSettings.parse(filled)).mode, AdjudicationMode.Live)
  }

  private val BedrockAdjudicatorSettingsExample =
    "/scholarchain/er/adjudication/adjudication-live.example.conf"

  test("settings: invalid values are rejected") {
    val bad = Vector(
      "region" -> "us_east_2",
      "model-id" -> "-bad model",
      "max-calls" -> "-1",
      "max-input-tokens" -> "x",
      "max-concurrency" -> "0",
      "cache-dir" -> "relative/cache",
      "provenance-dir" -> "/tmp/er-d2b/cache",
      "provenance-dir" -> "/tmp/er-d2b/cache/prov",
      "provenance-dir" -> "/tmp/er-d2b",
      "prompt-version" -> "er-adjudication-prompt-v9"
    )
    bad.foreach { (k, v) =>
      val r = AdjudicationSettings.parse(text(conf().updated(k, v)))
      assert(r.isLeft, s"$k=$v: $r")
    }
  }

  test("settings: the committed example loads apart from its placeholders") {
    val ex = Fixtures.right(AdjudicationSettings.exampleText)
    val r = AdjudicationSettings.parse(ex)
    assert(
      r.swap.exists(e =>
        e.contains("placeholder values") && AdjudicationSettings.Keys.forall(e.contains)
      ),
      r.toString
    )
    // Replacing each placeholder (and nothing else) makes it load.
    val filled = conf().foldLeft(ex) { case (t, (k, v)) =>
      t.linesIterator
        .map(l => if (l.startsWith(s"$k = <")) s"$k = $v" else l)
        .mkString("\n")
    }
    assert(AdjudicationSettings.parse(filled).isRight, filled)
    assert(!ex.toLowerCase.contains("aws_access") && !ex.contains("arn:"), "placeholders only")
  }

  tmp.test("settings: loaded from a file; an unreadable file is a Left") { root =>
    val f = root.resolve("a.conf")
    Files.writeString(f, text(conf(root.toString)))
    assertEquals(Fixtures.right(AdjudicationSettings.load(f)).cacheDir, root.resolve("cache"))
    assert(AdjudicationSettings.load(root.resolve("absent.conf")).isLeft)
  }

  tmp.test("parseArgs: the optional --adjudication-settings flag; errors exit 2") { root =>
    val f = root.resolve("a.conf")
    Files.writeString(f, text(conf(root.toString)))
    val six = Vector("/tmp/in", Fixtures.HadoopRun, "/tmp/out", ErRun, DecidedAt, "er-v1")
    assertEquals(Fixtures.right(ResolveRun.parseArgs(six)).adjudication, None)
    val a = Fixtures.right(ResolveRun.parseArgs(six :+ s"--adjudication-settings=$f"))
    assertEquals(a.adjudication.map(_._1), Some(f))
    assertEquals(a.adjudication.map(_._2.mode), Some(AdjudicationMode.Replay))
    val bad = root.resolve("bad.conf")
    Files.writeString(bad, text(conf(root.toString), Seq("api-token" -> "x")))
    Vector(
      six :+ "--adjudication-settings=",
      six :+ s"--settings=$f",
      six :+ s"--adjudication-settings=$bad",
      six :+ s"--adjudication-settings=${root.resolve("absent.conf")}"
    ).foreach { args =>
      val (code, _, err) = exec(args)
      assertEquals(code, 2, s"${args.last}: $err")
      assert(err.contains(ResolveRun.Usage), err)
    }
  }

  // --- synthetic trees -------------------------------------------------------------------------

  private def write[A: ReadWriter: Validator](
      root: Path,
      recordType: String,
      source: String,
      snapshot: String,
      rs: Seq[A],
      key: A => String
  ): Unit = {
    rs.foreach(r => assert(Validation.validate(r).isRight, s"fixture: ${Validation.validate(r)}"))
    val dir =
      root.resolve(s"curated/$recordType/source=$source/snapshot=$snapshot/run=$HadoopLabel")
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

  private def tree(root: Path, ps: Vector[Paper], cs: Vector[MatchCandidate]): Path = {
    val curated = root.resolve("in")
    val works = ps.map(_.work)
    val snap = Fixtures.DblpSnapshot
    write(curated, "works", "dblp", snap, works, (w: WorkRecord) => w.sourceRecordId)
    write(
      curated,
      "author-mentions",
      "dblp",
      snap,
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
      snap,
      Vector(Fixtures.workOcc(ps.head.work.sourceRecordId, "doi", "10.1000/d2b")),
      (o: ExactIdentifierOccurrence) =>
        s"${o.namespace}:${o.value} ${o.sourceRecordId} ${o.fieldPath}"
    )
    curated
  }

  private val wa = paper("conf/x/WangA24", Vector(Au("Wei Wang 0001")), title = "Alpha Graphs")
  private val wb = paper("conf/x/WangB24", Vector(Au("Wei Wang 0001")), title = "Beta Trees")
  private val bandPapers = Vector(wa, wb)
  private val bandPair = mm(wa.mention(1), wb.mention(1))

  private def bandTree(root: Path): Path = tree(root, bandPapers, Vector(bandPair))

  /** er-v1 with the researcher LLM band moved onto the scores of `pairs` (as AdjudicatorSuite). */
  private def bandPolicy(curated: Path, pairs: Vector[MatchCandidate]): ScoringPolicy = {
    val idx = Fixtures.right(CuratedIndex.load(curated, Fixtures.HadoopRun))
    val ds = Fixtures.right(ResolveRun.resolve(idx, P, Ctx)).decisions
    val ss =
      pairs.map(c => ds.find(d => d.sourceId == c.leftId && d.targetId == c.rightId).get.confidence)
    val t = Thresholds(math.nextUp(ss.max), math.nextDown(ss.min), ss.min, math.nextUp(ss.max))
    P.copy(version = "er-test-band", researcher = P.researcher.copy(thresholds = t))
  }

  private def settings(root: Path, mode: AdjudicationMode, prov: String = "prov") =
    AdjudicationSettings(
      mode,
      Model,
      "us-east-2",
      AdjudicationVersions.PromptVersion,
      AdjudicationBudget(100, 10000000L, 10000000L, 1),
      root.resolve("cache"),
      root.resolve(prov)
    )

  /** ER-G2 (HQ3): a live run within the cumulative cap of 40 calls. */
  private def liveSettings(root: Path, calls: Int = 40) =
    settings(root, AdjudicationMode.Live)
      .copy(budget = AdjudicationBudget(calls, 10000000L, 10000000L, 1))

  private def args(
      curated: Path,
      out: Path,
      pol: ScoringPolicy,
      st: Option[AdjudicationSettings]
  ): ResolveRun.Args =
    ResolveRun.Args(
      curated,
      Fixtures.HadoopRun,
      out,
      ErRun,
      DecidedAt,
      pol,
      st.map(s => out.resolveSibling("settings.conf") -> s)
    )

  private def answer(r: AdjudicationRequest, decision: String): String =
    s"""{"decision":"$decision","candidateIds":["${r.candidateIds._1}","${r.candidateIds._2}"],""" +
      """"citedFields":["left.name"],"confidence":0.7,"reasonCodes":["NAME_CONSISTENT"]}"""

  /** Seeds a Live-kind VALID entry for every sendable pair through the package-private path. */
  private def seed(curated: Path, pol: ScoringPolicy, cacheDir: Path, decision: String): Int = {
    val idx = Fixtures.right(CuratedIndex.load(curated, Fixtures.HadoopRun))
    val res = Fixtures.right(ResolveRun.resolve(idx, pol, Ctx))
    val t = Fixtures.right(PromptTemplate.load())
    val items = ResolveRun.itemsOf(res).map(Fixtures.right)
    items.foreach { it =>
      val req =
        Fixtures.right(Adjudication.buildRequest(it.candidate, it.prior, it.left, it.right, t))
      val c = AdjudicationCache(cacheDir)
      assertEquals(
        CacheSeed.record(c, req, Model, answer(req, decision), AdjudicatorKind.Live),
        Right(true)
      )
    }
    items.size
  }

  private def exec(as: Seq[String]): (Int, String, String) = {
    val out = new ByteArrayOutputStream()
    val err = new ByteArrayOutputStream()
    val code =
      ResolveRun.execute(as, new PrintStream(out, true), new PrintStream(err, true), Clock0)
    (code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8))
  }

  private def runOk(a: ResolveRun.Args): (Path, ResolveRun.Resolution) =
    ResolveRun.run(a, Clock0).fold(f => fail(f.message), identity)

  private def gzLines(f: Path): Vector[String] =
    Using.resource(
      new BufferedReader(
        new InputStreamReader(new GZIPInputStream(Files.newInputStream(f)), StandardCharsets.UTF_8)
      )
    )(_.lines().iterator().asScala.toVector)

  private def decisions(dir: Path, sub: String): Vector[MatchDecision] =
    gzLines(dir.resolve(s"$sub/part-00000.jsonl.gz")).map(upickle.default.read[MatchDecision](_))

  private def files(dir: Path): Vector[(String, Vector[Byte])] =
    Using
      .resource(Files.walk(dir))(
        _.iterator().asScala.filter(Files.isRegularFile(_)).toVector
      )
      .map(p => dir.relativize(p).toString -> Files.readAllBytes(p).toVector)
      .sortBy(_._1)

  private def manifestOf(dir: Path): ujson.Value =
    ujson.read(Files.readString(dir.resolve("run-manifest.json")))

  private def onePerMd1(ds: Vector[MatchDecision]): Unit =
    assertEquals(ds.map(_.decisionId).distinct.size, ds.size, "one decision per md1 (O15 P1)")

  private def bandDecision(ds: Vector[MatchDecision]): MatchDecision =
    ds.find(d => d.sourceId == bandPair.leftId && d.targetId == bandPair.rightId).get

  // --- wiring ----------------------------------------------------------------------------------

  tmp.test("no settings: outputs are byte-identical to a run without the stage") { root =>
    val curated = bandTree(root)
    val pol = bandPolicy(curated, Vector(bandPair))
    val (d1, r1) = runOk(args(curated, root.resolve("o1"), pol, None))
    val (d2, _) = runOk(args(curated, root.resolve("o2"), pol, None))
    // E1: the marker lists the manifest's hash, so it differs with the manifest.
    def noManifest(d: Path) =
      files(d).filterNot(f => f._1 == "run-manifest.json" || f._1 == "_RUN_COMPLETE.json")
    assertEquals(noManifest(d1), noManifest(d2))
    assertEquals(r1.adjudication, None)
    // match-decisions is exactly the decideAll output (no stage ran).
    val idx = Fixtures.right(CuratedIndex.load(curated, Fixtures.HadoopRun))
    assertEquals(
      decisions(d1, "match-decisions"),
      Fixtures.right(ResolveRun.resolve(idx, pol, Ctx)).decisions
    )
    val m = manifestOf(d1)
    assert(!m("parameters").obj.keys.exists(_.startsWith("adjudication")), m.toString)
    assert(!m("policyVersions").obj.keys.exists(_.startsWith("adjudication")), m.toString)
    assert(!Files.exists(root.resolve("cache")) && !Files.exists(root.resolve("prov")))
    assert(LLMEligible(decisions(d1, "match-decisions")), "the band pair is LLM_ELIGIBLE")
  }

  private def LLMEligible(ds: Vector[MatchDecision]): Boolean =
    bandDecision(ds).reasonCodes.contains("LLM_ELIGIBLE")

  tmp.test("disabled: the band pair is UNRESOLVED with LLM_DISABLED, end to end") { root =>
    val curated = bandTree(root)
    val pol = bandPolicy(curated, Vector(bandPair))
    val (d, res) =
      runOk(args(curated, root.resolve("o"), pol, Some(settings(root, AdjudicationMode.Disabled))))
    val md = decisions(d, "match-decisions")
    onePerMd1(md)
    val b = bandDecision(md)
    assertEquals(b.decision, MatchOutcome.Unresolved)
    assert(b.reasonCodes.contains("LLM_DISABLED"), b.reasonCodes.toString)
    assertEquals(res.adjudication.map(_.summary.disabled), Some(1))
    assertEquals(res.adjudication.map(_.permits), Some(0))
    assert(!Files.exists(root.resolve("prov").resolve("provenance-manifest.json")))
  }

  tmp.test("replay with an empty cache: LLM_CACHE_MISS, nothing written to the cache") { root =>
    val curated = bandTree(root)
    val pol = bandPolicy(curated, Vector(bandPair))
    val (d, res) =
      runOk(args(curated, root.resolve("o"), pol, Some(settings(root, AdjudicationMode.Replay))))
    val b = bandDecision(decisions(d, "match-decisions"))
    assertEquals(b.decision, MatchOutcome.Unresolved)
    assert(b.reasonCodes.contains("LLM_CACHE_MISS"), b.reasonCodes.toString)
    assertEquals(res.adjudication.map(s => (s.summary.cacheMiss, s.summary.calls)), Some((1, 0)))
    assert(!Files.exists(root.resolve("cache")), "a replay run never writes the cache")
  }

  tmp.test("replay hit: adjudicated, provenance persisted and verified, one decision per md1") {
    root =>
      val curated = bandTree(root)
      val pol = bandPolicy(curated, Vector(bandPair))
      assertEquals(seed(curated, pol, root.resolve("cache"), "ACCEPT"), 1)
      val st = settings(root, AdjudicationMode.Replay)
      val (d, res) = runOk(args(curated, root.resolve("o"), pol, Some(st)))
      val md = decisions(d, "match-decisions")
      onePerMd1(md)
      val b = bandDecision(md)
      assertEquals(b.decision, MatchOutcome.Accepted)
      assert(b.rulesFired.contains(AdjudicationVersions.PathRule), b.rulesFired.toString)
      assertEquals(b.modelVersion, Some(s"$Model@${AdjudicationVersions.PromptVersion}"))
      assert(!b.reasonCodes.contains("LLM_ELIGIBLE"))
      val entries = Fixtures.right(ProvenanceStore(st.provenanceDir).entries)
      assertEquals(entries.map(_("decisionId").str), Vector(b.decisionId))
      assertEquals(entries.head("adjudicatorKind").str, "replay")
      assertEquals(entries.head("responseDecision").str, "ACCEPT")
      assertEquals(res.adjudication.map(s => (s.permits, s.summary.replayed)), Some((1, 1)))
      assertEquals(md.size, 1)
      assert(Validation.validate(b).isRight)
  }

  tmp.test("manifest: adjudication mode, model, prompt and template, versions, limits, counts") {
    root =>
      val curated = bandTree(root)
      val pol = bandPolicy(curated, Vector(bandPair))
      seed(curated, pol, root.resolve("cache"), "REJECT")
      val st = settings(root, AdjudicationMode.Replay)
      val (d, _) = runOk(args(curated, root.resolve("o"), pol, Some(st)))
      val m = manifestOf(d)
      val p = m("parameters").obj.view.mapValues(_.str).toMap
      assertEquals(p("adjudication.mode"), "replay")
      assertEquals(p("adjudication.model-id"), Model)
      assertEquals(p("adjudication.region"), "us-east-2")
      assertEquals(p("adjudication.prompt-version"), AdjudicationVersions.PromptVersion)
      assertEquals(p("adjudication.template-sha256"), Fixtures.right(PromptTemplate.load()).sha256)
      assertEquals(p("adjudication.max-calls"), "100")
      assertEquals(p("adjudication.max-concurrency"), "1")
      assertEquals(p("adjudication.write-permits"), "1")
      assertEquals(p("adjudication.settings-version"), AdjudicationSettings.Version)
      val sha = (f: Path) =>
        java.security.MessageDigest
          .getInstance("SHA-256")
          .digest(Files.readAllBytes(f))
          .map(b => f"${b & 0xff}%02x")
          .mkString
      assertEquals(
        p("adjudication.input.cache-manifest-sha256"),
        sha(st.cacheDir.resolve("cache-manifest.json"))
      )
      assertEquals(
        p("adjudication.input.provenance-manifest-sha256"),
        sha(st.provenanceDir.resolve("provenance-manifest.json"))
      )
      assertEquals(p("adjudication.input.cache-dir"), st.cacheDir.toUri.toString)
      val summary = ujson.read(p("adjudication.summary"))
      assertEquals(summary("rejected").num, 1.0)
      assertEquals(summary("replayed").num, 1.0)
      val v = m("policyVersions").obj.view.mapValues(_.str).toMap
      assertEquals(v("adjudication-mapping"), AdjudicationVersions.MappingVersion)
      assertEquals(v("adjudication-response-schema"), AdjudicationVersions.ResponseSchemaVersion)
      assertEquals(v("adjudication-limits"), AdjudicationLimits.Version)
      assertEquals(v("adjudication-cache"), AdjudicationCache.Format)
      assertEquals(v("adjudication-provenance"), "er-adjudication-provenance-v3")
      // NIT-7 (R-ER-D2b): the cache-key encoding and an ER-D2 code version.
      assertEquals(v("adjudication-cache-key"), "er-adjudication-cache-key-v1")
      assertEquals(m("codeVersion").str, "scholarchain-entity-resolution/er-e1")
      assert(Validation.validate(upickle.default.read[RunManifest](m)).isRight)
  }

  tmp.test("determinism: two output roots give identical outputs and provenance bytes") { root =>
    val curated = bandTree(root)
    val pol = bandPolicy(curated, Vector(bandPair))
    seed(curated, pol, root.resolve("cache"), "ACCEPT")
    val (d1, _) =
      runOk(
        args(curated, root.resolve("o1"), pol, Some(settings(root, AdjudicationMode.Replay, "p1")))
      )
    val (d2, _) =
      runOk(
        args(curated, root.resolve("o2"), pol, Some(settings(root, AdjudicationMode.Replay, "p2")))
      )
    // E1: the marker lists the manifest's hash, so it differs with the manifest.
    def noManifest(d: Path) =
      files(d).filterNot(f => f._1 == "run-manifest.json" || f._1 == "_RUN_COMPLETE.json")
    assertEquals(noManifest(d1), noManifest(d2))
    assertEquals(files(root.resolve("p1")), files(root.resolve("p2")))
  }

  tmp.test("a provenance failure fails the run and publishes nothing (H16 Q3)") { root =>
    val curated = bandTree(root)
    val pol = bandPolicy(curated, Vector(bandPair))
    seed(curated, pol, root.resolve("cache"), "ACCEPT")
    Files.writeString(root.resolve("prov"), "not a directory")
    val out = root.resolve("o")
    val r =
      ResolveRun.run(args(curated, out, pol, Some(settings(root, AdjudicationMode.Replay))), Clock0)
    assert(r.swap.exists(f => f.exitCode == 1 && f.message.contains("no write permit")), r.toString)
    assert(!Files.exists(out), "nothing is published")
  }

  tmp.test("a second run into the same provenance store fails on the md1 (O15 P1)") { root =>
    val curated = bandTree(root)
    val pol = bandPolicy(curated, Vector(bandPair))
    seed(curated, pol, root.resolve("cache"), "ACCEPT")
    val st = settings(root, AdjudicationMode.Replay)
    runOk(args(curated, root.resolve("o1"), pol, Some(st)))
    val out2 = root.resolve("o2")
    val r = ResolveRun.run(args(curated, out2, pol, Some(st)), Clock0)
    assert(r.swap.exists(_.message.contains("already exists")), r.toString)
    assert(!Files.exists(out2))
    assertEquals(Fixtures.right(ProvenanceStore(st.provenanceDir).entries).size, 1)
  }

  tmp.test("a non-live answer never gets a write permit (O18 P1)") { root =>
    val curated = bandTree(root)
    val pol = bandPolicy(curated, Vector(bandPair))
    val idx = Fixtures.right(CuratedIndex.load(curated, Fixtures.HadoopRun))
    val res = Fixtures.right(ResolveRun.resolve(idx, pol, Ctx))
    val st = settings(root, AdjudicationMode.Replay)
    val fake = FakeAdjudicator(Model, (r, _) => answer(r, "ACCEPT"))
    val r = ResolveRun.adjudicateItems(
      res,
      ResolveRun.itemsOf(res),
      fake,
      "absent",
      root.resolve("s.conf"),
      st,
      Ctx
    )
    assert(r.swap.exists(_.contains("O18 P1")), r.toString)
    assert(!Files.exists(st.provenanceDir.resolve("provenance-manifest.json")))
  }

  tmp.test("an LLM ACCEPT that would merge conflicting clusters is rewritten to CONFLICT") { root =>
    val ca = paper(
      "conf/x/LiA24",
      Vector(Au("Wei Wang 0001", orcid = Some(Fixtures.OrcidA))),
      title = "Alpha Graphs"
    )
    val cb = paper("conf/x/LiB24", Vector(Au("Wei Wang 0001")), title = "Beta Trees")
    val cc = paper(
      "conf/x/LiC24",
      Vector(Au("Wei Wang 0001", orcid = Some(Fixtures.OrcidB))),
      title = "Gamma Paths"
    )
    val pairs = Vector(mm(ca.mention(1), cb.mention(1)), mm(cb.mention(1), cc.mention(1)))
    val curated = tree(root, Vector(ca, cb, cc), pairs)
    val pol = bandPolicy(curated, pairs)
    assertEquals(seed(curated, pol, root.resolve("cache"), "ACCEPT"), 2)
    val (d, _) =
      runOk(args(curated, root.resolve("o"), pol, Some(settings(root, AdjudicationMode.Replay))))
    val md = decisions(d, "match-decisions")
    onePerMd1(md)
    assert(md.forall(_.decision == MatchOutcome.Accepted), md.map(_.decision).toString)
    val resolved = decisions(d, "resolved-decisions")
    assert(resolved.exists(_.decision == MatchOutcome.Conflict), resolved.map(_.decision).toString)
  }

  // --- O18 P3 and the R-ER-D2a-2 NITs ----------------------------------------------------------

  private final class CountingLive extends Adjudicator {
    var count = 0
    val modelId: String = Model
    val billable: Boolean = true
    val kind: AdjudicatorKind = AdjudicatorKind.Live
    def call(r: AdjudicationRequest, p: String): Either[AdjudicatorFailure, String] = {
      count += 1; Right(answer(r, "ACCEPT"))
    }
  }

  private def bandItems(root: Path): (ResolveRun.Resolution, Vector[AdjudicationItem]) = {
    val curated = bandTree(root)
    val pol = bandPolicy(curated, Vector(bandPair))
    val idx = Fixtures.right(CuratedIndex.load(curated, Fixtures.HadoopRun))
    val res = Fixtures.right(ResolveRun.resolve(idx, pol, Ctx))
    (res, ResolveRun.itemsOf(res).map(Fixtures.right))
  }

  private val Big = AdjudicationBudget(100, 10000000L, 10000000L, 1)

  tmp.test(
    "O18 P3: provenance stores the response codes; verify checks the decision against them"
  ) { root =>
    val (_, items) = bandItems(root)
    val t = Fixtures.right(PromptTemplate.load())
    val live = CountingLive()
    val (rs, _) = Fixtures.right(AdjudicationRunner.run(items, live, Big, None, t, Ctx))
    val a = rs.collect { case ItemResult.Adjudicated(x) => x }.head
    assertEquals(a.provenance.adjudicatorKind, "live")
    assertEquals(a.provenance.responseReasonCodes, Vector("NAME_CONSISTENT"))
    val st = ProvenanceStore(root.resolve("p"))
    Fixtures.right(st.persistThenVerify(a))
    val dropped =
      a.decision.copy(reasonCodes = a.decision.reasonCodes.filterNot(_ == "NAME_CONSISTENT"))
    assert(st.verify(dropped, a.provenance).isLeft, "a response code missing from the decision")
    val other = a.decision.copy(reasonCodes = a.decision.reasonCodes :+ "NAME_CONFLICT")
    assert(st.verify(other, a.provenance).isLeft, "a vocabulary code the response did not give")
  }

  tmp.test("O18 P1: persistThenVerify refuses fake, disabled and unset kinds") { root =>
    val (_, items) = bandItems(root)
    val t = Fixtures.right(PromptTemplate.load())
    val (rs, _) = Fixtures.right(AdjudicationRunner.run(items, CountingLive(), Big, None, t, Ctx))
    val a = rs.collect { case ItemResult.Adjudicated(x) => x }.head
    Vector("fake", "disabled", AdjudicationProvenance.UnsetKind).foreach { k =>
      val st = ProvenanceStore(root.resolve(s"p-$k"))
      val r = st.persistThenVerify(a.copy(provenance = a.provenance.copy(adjudicatorKind = k)))
      assert(r.swap.exists(_.contains("O18 P1")), s"$k: $r")
      assertEquals(Fixtures.right(st.entries), Vector.empty, s"$k: nothing persisted")
    }
  }

  tmp.test("NIT-2: a held cache lock fails the run before the first billable call") { root =>
    val (_, items) = bandItems(root)
    val t = Fixtures.right(PromptTemplate.load())
    val cache = AdjudicationCache(root.resolve("c"))
    Files.createDirectories(root.resolve("c"))
    Files.createFile(cache.lockFile)
    val live = CountingLive()
    val r = AdjudicationRunner.run(items, live, Big, Some(cache), t, Ctx)
    assert(r.swap.exists(_.contains("lock")), r.toString)
    assertEquals(live.count, 0, "no call was paid for")
    assert(Files.exists(cache.lockFile), "the lock is never broken")
  }

  tmp.test("NIT-4: inconsistent kind and billable combinations are rejected") { root =>
    val (_, items) = bandItems(root)
    val t = Fixtures.right(PromptTemplate.load())
    def adj(k: AdjudicatorKind, b: Boolean): Adjudicator = new Adjudicator {
      val modelId: String = Model
      val billable: Boolean = b
      val kind: AdjudicatorKind = k
      def call(r: AdjudicationRequest, p: String): Either[AdjudicatorFailure, String] =
        Right(answer(r, "ACCEPT"))
    }
    Vector(
      AdjudicatorKind.Live -> false,
      AdjudicatorKind.Fake -> false,
      AdjudicatorKind.Replay -> true,
      AdjudicatorKind.Disabled -> true
    ).foreach { (k, b) =>
      val r = AdjudicationRunner.run(items, adj(k, b), Big, None, t, Ctx)
      assert(r.swap.exists(_.contains("inconsistent")), s"$k/$b: $r")
    }
  }

  tmp.test("NIT-1: the lock is removed by its owner only; a writer leaves no lock behind") { root =>
    val c = AdjudicationCache(root.resolve("c"))
    val (_, items) = bandItems(root)
    val t = Fixtures.right(PromptTemplate.load())
    val it = items.head
    val req =
      Fixtures.right(Adjudication.buildRequest(it.candidate, it.prior, it.left, it.right, t))
    assertEquals(
      CacheSeed.record(c, req, Model, answer(req, "ACCEPT"), AdjudicatorKind.Live),
      Right(true)
    )
    assert(!Files.exists(c.lockFile))
    // A foreign lock (another writer's token) is never removed by a refused writer.
    Files.writeString(c.lockFile, "another-writers-token")
    assert(CacheSeed.record(c, req, Model, answer(req, "ACCEPT"), AdjudicatorKind.Live).isLeft)
    assertEquals(Files.readString(c.lockFile), "another-writers-token")
  }

  // --- R-ER-D2b repairs (ER-D2bR) --------------------------------------------------------------

  private val chain = Vector(
    paper("conf/x/WangC24", Vector(Au("Wei Wang 0001")), title = "Gamma Paths"),
    paper("conf/x/WangD24", Vector(Au("Wei Wang 0001")), title = "Delta Sets"),
    paper("conf/x/WangE24", Vector(Au("Wei Wang 0001")), title = "Epsilon Maps"),
    paper("conf/x/WangF24", Vector(Au("Wei Wang 0001")), title = "Zeta Lines")
  )
  private val chainPairs =
    chain.sliding(2).map(v => mm(v(0).mention(1), v(1).mention(1))).toVector

  private def entriesFiles(dir: Path): Vector[String] =
    Using
      .resource(Files.list(dir))(_.iterator().asScala.map(_.getFileName.toString).toVector)
      .filter(_.startsWith("provenance-entries-"))

  /** The adjudicated decisions of a replay of `curated` under `pol`, sorted by decisionId. */
  private def replayed(
      curated: Path,
      pol: ScoringPolicy,
      cacheDir: Path
  ): Vector[AdjudicatedDecision] = {
    val idx = Fixtures.right(CuratedIndex.load(curated, Fixtures.HadoopRun))
    val res = Fixtures.right(ResolveRun.resolve(idx, pol, Ctx))
    val t = Fixtures.right(PromptTemplate.load())
    val items = ResolveRun.itemsOf(res).map(Fixtures.right)
    val (rs, _) = Fixtures.right(
      AdjudicationRunner.run(
        items,
        ReplayAdjudicator(Model, AdjudicationCache(cacheDir)),
        Big,
        None,
        t,
        Ctx
      )
    )
    rs.collect { case ItemResult.Adjudicated(a) => a }.sortBy(_.decision.decisionId)
  }

  tmp.test("MINOR-1: many adjudicated decisions, one store write; permits match the entries") {
    root =>
      val curated = tree(root, chain, chainPairs)
      val pol = bandPolicy(curated, chainPairs)
      assertEquals(seed(curated, pol, root.resolve("cache"), "REJECT"), 3)
      val st = settings(root, AdjudicationMode.Replay)
      val (d, res) = runOk(args(curated, root.resolve("o"), pol, Some(st)))
      assertEquals(entriesFiles(st.provenanceDir).size, 1, "exactly one entries file")
      val entries = Fixtures.right(ProvenanceStore(st.provenanceDir).entries)
      val permits = res.adjudication.toVector.flatMap(_.writePermits)
      assertEquals(permits.size, 3)
      assertEquals(
        permits.map(p => p.decision.decisionId -> p.provenanceEntrySha256).sortBy(_._1),
        entries.map(e => e("decisionId").str -> e("entrySha256").str).sortBy(_._1)
      )
      // MINOR-3, O19 Q3: every entry records the ER run ID.
      assertEquals(entries.map(_("runId").str).distinct, Vector(ErRun))
      val md = decisions(d, "match-decisions")
      assertEquals(
        md.filter(_.rulesFired.contains(AdjudicationVersions.PathRule)).sortBy(_.decisionId),
        permits.map(_.decision).sortBy(_.decisionId)
      )
  }

  tmp.test("MINOR-3: a verify failure after a successful persist issues no permit") { root =>
    val curated = tree(root, chain, chainPairs)
    val pol = bandPolicy(curated, chainPairs)
    seed(curated, pol, root.resolve("cache"), "REJECT")
    val as = replayed(curated, pol, root.resolve("cache"))
    assertEquals(as.size, 3)
    // Item k = 2 (index 1): its decision no longer matches its provenance, so verify fails after
    // the batch was persisted.
    val tampered = as.updated(1, as(1).copy(decision = as(1).decision.copy(policyVersion = "x")))
    val st = ProvenanceStore(root.resolve("prov"))
    val r = st.persistAllThenVerify(tampered)
    assert(
      r.swap.exists(e => e.contains(as(1).decision.decisionId) && e.contains("policy")),
      r.toString
    )
    // The persisted entries stay (append-only, O19 Q2) and carry the run ID (ER.md 14.7).
    val entries = Fixtures.right(st.entries)
    assertEquals(entries.size, 3)
    assertEquals(entries.map(_("runId").str).distinct, Vector(ErRun))
  }

  tmp.test("NIT-B: a decisionId repeated in one batch persists nothing and issues no permit") {
    root =>
      val curated = tree(root, chain, chainPairs)
      val pol = bandPolicy(curated, chainPairs)
      seed(curated, pol, root.resolve("cache"), "REJECT")
      val as = replayed(curated, pol, root.resolve("cache"))
      val st = ProvenanceStore(root.resolve("prov"))
      val r1 = st.persistAll(Vector(as(0), as(1), as(0)))
      assert(r1.swap.exists(_.contains("repeats in the batch")), r1.toString)
      val r2 = st.persistAllThenVerify(Vector(as(0), as(1), as(0)))
      assert(r2.swap.exists(_.contains("repeats in the batch")), r2.toString)
      assert(!Files.exists(root.resolve("prov").resolve("provenance-manifest.json")))
  }

  // NIT-B is accepted as partial (O21 Q5): this test does not inject a verify failure after a
  // persist inside the run; it covers a refused run update and a store-level verify failure.
  tmp.test(
    "NIT-B (partial): a pre-persisted provenance store refuses the run (nothing published); " +
      "a tampered batch fails store verify"
  ) { root =>
    val curated = tree(root, chain, chainPairs)
    val pol = bandPolicy(curated, chainPairs)
    seed(curated, pol, root.resolve("cache"), "REJECT")
    val st = settings(root, AdjudicationMode.Replay)
    // The run's provenance store is persisted with the run's own entries (by a concurrent writer
    // in effect), so the run's single locked update is refused and no permit exists.
    val as = replayed(curated, pol, st.cacheDir)
    Fixtures.right(ProvenanceStore(st.provenanceDir).persistAll(as))
    val out = root.resolve("o")
    val r = ResolveRun.run(args(curated, out, pol, Some(st)), Clock0)
    assert(r.swap.exists(f => f.exitCode == 1 && f.message.contains("no write permit")), r.toString)
    assert(!Files.exists(out), "nothing is published")
    // At store level the verify step itself fails after a successful persist (MINOR-3 test above);
    // a mismatching decision verified through the run path yields no permit either.
    val tampered = as.map(a => a.copy(decision = a.decision.copy(policyVersion = "x")))
    val other = ProvenanceStore(root.resolve("prov-2"))
    assert(other.persistAllThenVerify(tampered).isLeft)
    assertEquals(Fixtures.right(other.entries).size, as.size, "entries stay (append-only)")
  }

  tmp.test("MINOR-3: a failure on item k persists nothing and publishes nothing") { root =>
    val curated = tree(root, chain, chainPairs)
    val pol = bandPolicy(curated, chainPairs)
    seed(curated, pol, root.resolve("cache"), "REJECT")
    val st = settings(root, AdjudicationMode.Replay)
    val as = replayed(curated, pol, st.cacheDir)
    // Item k = 2 already has an entry: the whole batch is refused (O15 P1, O19 Q2).
    Fixtures.right(ProvenanceStore(st.provenanceDir).persist(as(1)))
    val before = files(st.provenanceDir)
    val out = root.resolve("o")
    val r = ResolveRun.run(args(curated, out, pol, Some(st)), Clock0)
    assert(
      r.swap.exists(f => f.exitCode == 1 && f.message.contains("no write permit")),
      r.toString
    )
    assert(!Files.exists(out), "nothing is published")
    assertEquals(files(st.provenanceDir), before, "items 1 and 3 were not persisted")
  }

  tmp.test("NIT-1: an LLM decision without its permit fails the final check") { root =>
    val (_, items) = bandItems(root)
    val t = Fixtures.right(PromptTemplate.load())
    val (rs, _) = Fixtures.right(AdjudicationRunner.run(items, CountingLive(), Big, None, t, Ctx))
    val a = rs.collect { case ItemResult.Adjudicated(x) => x }.head
    val permits = Fixtures.right(ProvenanceStore(root.resolve("p")).persistAllThenVerify(Vector(a)))
    val stage = ResolveRun.AdjudicationStage(
      root.resolve("s.conf"),
      settings(root, AdjudicationMode.Replay),
      AdjudicationSummary(),
      1,
      t.sha256,
      "absent",
      "absent",
      permits
    )
    assertEquals(ResolveRun.permitCheck(Vector(a.decision), Some(stage)), Right(()))
    assert(ResolveRun.permitCheck(Vector(a.decision), None).swap.exists(_.contains("NIT-1")))
    val forged = a.decision.copy(confidence = 0.99)
    assert(ResolveRun.permitCheck(Vector(forged), Some(stage)).isLeft, "a changed decision")
    val prior = items.head.prior
    assertEquals(ResolveRun.permitCheck(Vector(prior), None), Right(()), "no LLM path rule")
  }

  tmp.test("NIT-3: a cache manifest that changes during the replay fails the stage") { root =>
    val (res, items) = bandItems(root)
    val st = settings(root, AdjudicationMode.Replay)
    val cache = AdjudicationCache(st.cacheDir)
    val replay = ReplayAdjudicator(Model, cache)
    // A replay adjudicator during whose call another writer records into the cache.
    val racing = new Adjudicator {
      val modelId: String = Model
      val billable: Boolean = false
      val kind: AdjudicatorKind = AdjudicatorKind.Replay
      def call(r: AdjudicationRequest, p: String): Either[AdjudicatorFailure, String] = {
        assertEquals(
          CacheSeed.record(cache, r, Model, answer(r, "ACCEPT"), AdjudicatorKind.Live),
          Right(true)
        )
        replay.call(r, p)
      }
    }
    val r = ResolveRun.adjudicateItems(
      res,
      items.map(Right(_)),
      racing,
      "absent",
      root.resolve("s.conf"),
      st,
      Ctx
    )
    assert(r.swap.exists(_.contains("NIT-3")), r.toString)
    assert(!Files.exists(st.provenanceDir.resolve("provenance-manifest.json")), "no permit")
  }

  tmp.test("NIT-4: nested or overlapping directories are rejected (usage and run)") { root =>
    val curated = bandTree(root)
    val pol = bandPolicy(curated, Vector(bandPair))
    val nested = Vector(
      settings(root, AdjudicationMode.Disabled).copy(provenanceDir = root.resolve("o/prov")),
      settings(root, AdjudicationMode.Disabled).copy(cacheDir = root.resolve("in/cache")),
      settings(root, AdjudicationMode.Disabled).copy(cacheDir = root)
    )
    nested.foreach { s =>
      val a = args(curated, root.resolve("o"), pol, Some(s))
      assert(ResolveRun.directoryOverlap(a).exists(_.contains("NIT-4")), s.toString)
      val r = ResolveRun.run(a, Clock0)
      assert(r.swap.exists(_.message.contains("NIT-4")), r.toString)
      assert(!Files.exists(ResolveRun.runDir(a)))
    }
    assertEquals(
      ResolveRun.directoryOverlap(
        args(curated, root.resolve("o"), pol, Some(settings(root, AdjudicationMode.Disabled)))
      ),
      None
    )
    val f = root.resolve("a.conf")
    Files.writeString(f, text(conf(root.toString)))
    val six = Vector(
      curated.toString,
      Fixtures.HadoopRun,
      root.resolve("cache/out").toString,
      ErRun,
      DecidedAt,
      "er-v1"
    )
    val (code, _, err) = exec(six :+ s"--adjudication-settings=$f")
    assertEquals(code, 2, err)
    assert(err.contains("NIT-4"), err)
  }

  tmp.test("NIT-5: notSendable is counted from the full decision set") { root =>
    val wc = paper("conf/x/LiN24", Vector(Au("Na Li")), title = "Omega Rings")
    val other = mm(wa.mention(1), wc.mention(1))
    val curated = tree(root, Vector(wa, wb, wc), Vector(bandPair, other))
    val pol = bandPolicy(curated, Vector(bandPair))
    val idx = Fixtures.right(CuratedIndex.load(curated, Fixtures.HadoopRun))
    val priors = Fixtures.right(ResolveRun.resolve(idx, pol, Ctx)).decisions
    val expected = priors.count(d => !Adjudication.isSendable(d))
    assert(expected >= 1, priors.map(_.reasonCodes).toString)
    val (_, res) =
      runOk(args(curated, root.resolve("o"), pol, Some(settings(root, AdjudicationMode.Disabled))))
    val s = res.adjudication.get.summary
    assertEquals(
      (s.items, s.notSendable, s.sendable),
      (priors.size, expected, priors.size - expected)
    )
    assertEquals(s.invariantErrors, Vector.empty)
  }

  tmp.test("NIT-8: a lock whose token was replaced is not released; the update is a Left") { root =>
    val (r, lock) = CacheSeed.updateWithForeignToken(root.resolve("s"), "another-writers-token")
    assert(r.swap.exists(_.contains("lock release failed")), r.toString)
    assertEquals(Files.readString(lock), "another-writers-token", "the foreign lock stays")
  }

  tmp.test("NIT-9: verify uses the configured prompt version") { root =>
    val (_, items) = bandItems(root)
    val t = Fixtures.right(PromptTemplate.load())
    val (rs, _) = Fixtures.right(AdjudicationRunner.run(items, CountingLive(), Big, None, t, Ctx))
    val a = rs.collect { case ItemResult.Adjudicated(x) => x }.head
    val st = ProvenanceStore(root.resolve("p"))
    Fixtures.right(st.persistThenVerify(a, AdjudicationVersions.PromptVersion))
    assert(st.verify(a.decision, a.provenance, AdjudicationVersions.PromptVersion).isRight)
    val other = st.verify(a.decision, a.provenance, "er-adjudication-prompt-v9")
    assert(other.swap.exists(_.contains("er-adjudication-prompt-v9")), other.toString)
    // MINOR-3: verify also checks the run ID.
    val wrongRun = st.verify(a.decision, a.provenance.copy(runId = Fixtures.HadoopRun))
    assert(wrongRun.isLeft, wrongRun.toString)
  }

  // --- ER-G1: BedrockAdjudicator with an injected transport (never fromEnv, never a network) ----

  /** A scripted transport: records every (model, max tokens, prompt) and answers by call index. */
  private final class ScriptedTransport(f: Int => Either[String, TransportReply])
      extends MessagesTransport {
    var sent: Vector[(String, Long, String)] = Vector.empty
    def send(m: String, mt: Long, p: String): Either[String, TransportReply] = {
      sent :+= ((m, mt, p)); f(sent.size - 1)
    }
  }

  private def ansFor(it: AdjudicationItem, decision: String): String =
    s"""{"decision":"$decision","candidateIds":["${it.prior.sourceId}","${it.prior.targetId}"],""" +
      """"citedFields":["left.name"],"confidence":0.6,"reasonCodes":["NAME_CONSISTENT"]}"""

  private def reply(text: Option[String], stop: String = "end_turn") =
    Right(TransportReply(text, Some(stop), 1200L, 80L))

  test("ER-G1 SDK request: model, max_tokens and one user message holding the prompt only") {
    val p = SdkMessagesTransport.params("anthropic.example-v1", BedrockAdjudicator.MaxTokens, "P")
    assertEquals(p.model().asString(), "anthropic.example-v1")
    assertEquals(p.maxTokens(), TokenEstimate.ReservedOutputPerCall)
    assertEquals(p.messages().size(), 1)
    assertEquals(p.messages().get(0).content().string().orElse(""), "P")
    assertEquals(p.messages().get(0).role().asString(), "user")
    // No new request parameters (DP3-B; the template sets none).
    assert(samplingParamsAbsent(p))
  }

  // The SDK marks the sampling accessors deprecated; they are read here only to prove absence.
  @annotation.nowarn("cat=deprecation")
  private def samplingParamsAbsent(p: com.anthropic.models.messages.MessageCreateParams): Boolean =
    !p.temperature().isPresent && !p.topP().isPresent && !p.topK().isPresent

  tmp.test("ER-G1 Bedrock: the canonical prompt is sent; a valid answer is a live decision") {
    root =>
      val (_, items) = bandItems(root)
      val t = Fixtures.right(PromptTemplate.load())
      val tr = ScriptedTransport(_ => reply(Some(ansFor(items.head, "REJECT"))))
      val b = BedrockAdjudicator(Model, tr)
      val cache = AdjudicationCache(root.resolve("cache"))
      val (rs, s) = Fixtures.right(AdjudicationRunner.run(items, b, Big, Some(cache), t, Ctx))
      val a = rs.collect { case ItemResult.Adjudicated(x) => x }.head
      assertEquals(a.decision.decision, MatchOutcome.Rejected)
      assertEquals(a.provenance.adjudicatorKind, "live")
      val it = items.head
      val req =
        Fixtures.right(Adjudication.buildRequest(it.candidate, it.prior, it.left, it.right, t))
      assertEquals(tr.sent, Vector((Model, BedrockAdjudicator.MaxTokens, t.render(req))))
      // Usage: the service-reported tokens, kept apart from the budget estimate.
      assertEquals((b.reportedInputTokens, b.reportedOutputTokens, b.calls), (1200L, 80L, 1))
      assertEquals(
        ujson.read(Adjudication.canonical(b.usageJson))("reportedInputTokens").num,
        1200.0
      )
      assertEquals(s.calls, 1)
      // Cache-before-use: the live answer was recorded; a second run is a hit and sends nothing.
      assertEquals(Fixtures.right(cache.entries).map(_("adjudicatorKind").str), Vector("live"))
      val tr2 = ScriptedTransport(_ => Left("must not be called"))
      val (_, s2) = Fixtures.right(
        AdjudicationRunner.run(items, BedrockAdjudicator(Model, tr2), Big, Some(cache), t, Ctx)
      )
      assertEquals((s2.cacheHits, s2.calls, tr2.sent.size), (1, 0, 0))
  }

  tmp.test("ER-G1 Bedrock: a schema-invalid answer is retried once, then LLM_INVALID_OUTPUT") {
    root =>
      val (_, items) = bandItems(root)
      val t = Fixtures.right(PromptTemplate.load())
      val b =
        BedrockAdjudicator(Model, ScriptedTransport(_ => reply(Some("""{"decision":"YES"}"""))))
      val (rs, s) = Fixtures.right(AdjudicationRunner.run(items, b, Big, None, t, Ctx))
      assert(rs.exists {
        case ItemResult.KeptUnresolved(_, c) => c == "LLM_INVALID_OUTPUT"; case _ => false
      })
      assertEquals((s.calls, s.retries, s.invalidOutput, b.calls), (2, 1, 1, 2))
  }

  tmp.test("ER-G1 Bedrock: a refusal and an empty response are invalid output, and counted") {
    root =>
      val (_, items) = bandItems(root)
      val t = Fixtures.right(PromptTemplate.load())
      val tr = ScriptedTransport {
        case 0 => reply(Some("I can't help with that."), BedrockAdjudicator.RefusalStopReason)
        case _ => reply(None)
      }
      val b = BedrockAdjudicator(Model, tr)
      val (rs, s) = Fixtures.right(AdjudicationRunner.run(items, b, Big, None, t, Ctx))
      assert(rs.exists {
        case ItemResult.KeptUnresolved(_, c) => c == "LLM_INVALID_OUTPUT"; case _ => false
      })
      assertEquals((b.refusals, b.emptyResponses, s.invalidOutput), (1, 1, 1))
      assertEquals((b.reportedInputTokens, b.reportedOutputTokens), (2400L, 160L))
  }

  tmp.test("ER-G1 Bedrock: a transport failure or exception fails the run closed, never retried") {
    root =>
      val (_, items) = bandItems(root)
      val t = Fixtures.right(PromptTemplate.load())
      val b1 = BedrockAdjudicator(Model, ScriptedTransport(_ => Left("transport failure: X")))
      val r1 = AdjudicationRunner.run(items, b1, Big, None, t, Ctx)
      assert(r1.swap.exists(_.contains("bedrock")), r1.toString)
      assertEquals((b1.faults, b1.calls), (1, 1))
      val thrower = new MessagesTransport {
        def send(m: String, mt: Long, p: String): Either[String, TransportReply] =
          throw new IllegalStateException("SERVICE-TEXT-NEVER-ECHOED")
      }
      val b2 = BedrockAdjudicator(Model, thrower)
      val r2 = AdjudicationRunner.run(items, b2, Big, None, t, Ctx)
      assert(r2.isLeft && !r2.swap.exists(_.contains("SERVICE-TEXT-NEVER-ECHOED")), r2.toString)
      assertEquals(b2.faults, 1)
  }

  tmp.test("ER-G1 Bedrock: live() builds nothing outside mode live (no client in any test)") {
    root =>
      Vector(AdjudicationMode.Disabled, AdjudicationMode.Replay, AdjudicationMode.Fake).foreach {
        m =>
          val r = BedrockAdjudicator.live(settings(root, m))
          assert(r.swap.exists(_.contains("only settings mode live")), s"$m: $r")
      }
  }

  // --- ER-G1: the live and fake stages, and --adjudicate-only ------------------------------------

  tmp.test("ER-G1 stage: live mode uses the injected adjudicator, the cache and records usage") {
    root =>
      val (res, items) = bandItems(root)
      val st = liveSettings(root)
      val tr = ScriptedTransport(_ => reply(Some(ansFor(items.head, "ACCEPT"))))
      val r = Fixtures.right(
        ResolveRun.adjudicateStage(
          res,
          root.resolve("s.conf"),
          st,
          Ctx,
          None,
          _ => Right(BedrockAdjudicator(Model, tr))
        )
      )
      val stage = r.adjudication.get
      assertEquals((stage.permits, tr.sent.size), (1, 1))
      assert(Files.exists(root.resolve("cache").resolve("cache-manifest.json")))
      val ps = ResolveRun.adjudicationParameters(stage)
      assertEquals(ps("adjudication.mode"), "live")
      assert(ps("adjudication.live-usage").contains("\"reportedOutputTokens\":80"), ps.toString)
      assert(ps("adjudication.output.cache-manifest-sha256") != "absent")
      assertEquals(
        Fixtures.right(ProvenanceStore(st.provenanceDir).entries).map(_("adjudicatorKind").str),
        Vector("live")
      )
  }

  tmp.test("ER-G1 stage: an adjudicator whose kind does not match the mode fails closed") { root =>
    val (res, _) = bandItems(root)
    val live = liveSettings(root)
    val fake: AdjudicationSettings => Either[String, Adjudicator] =
      _ => Right(FakeAdjudicator(Model, FakeAdjudicator.abstainScript))
    val r = ResolveRun.adjudicateStage(res, root.resolve("s.conf"), live, Ctx, None, fake)
    assert(r.swap.exists(_.contains("does not match the settings mode")), r.toString)
    assert(!Files.exists(live.provenanceDir.resolve("provenance-manifest.json")))
  }

  private def fakeSettings(root: Path) =
    settings(root, AdjudicationMode.Fake).copy(modelId = "fake-abstain-v1")

  tmp.test("ER-G1 fake mode: end to end, ABSTAIN with a fake- model version and fake provenance") {
    root =>
      val curated = bandTree(root)
      val pol = bandPolicy(curated, Vector(bandPair))
      val st = fakeSettings(root)
      val (d, res) = runOk(args(curated, root.resolve("o"), pol, Some(st)))
      val b = bandDecision(decisions(d, "match-decisions"))
      assertEquals(b.decision, MatchOutcome.Unresolved)
      assert(b.reasonCodes.contains("LLM_ABSTAIN"), b.reasonCodes.toString)
      assert(b.modelVersion.exists(_.startsWith("fake-abstain-v1@")), b.modelVersion.toString)
      assertEquals(
        Fixtures.right(ProvenanceStore(st.provenanceDir).entries).map(_("adjudicatorKind").str),
        Vector("fake")
      )
      assertEquals(manifestOf(d)("parameters")("adjudication.mode").str, "fake")
      assert(!Files.exists(root.resolve("cache")), "a fake run never touches the cache")
      assertEquals(res.adjudication.map(_.summary.abstained), Some(1))
  }

  private def listFile(root: Path, name: String, text: String): Path = {
    val f = root.resolve(name)
    Files.writeString(f, text)
    f
  }

  tmp.test("ER-G1 adjudicate-only: the list rules (format, order, labels path)") { root =>
    val a = "mc1:" + "a" * 64
    val b = "mc1:" + "b" * 64
    val ok = Fixtures.right(ResolveRun.readTargetList(listFile(root, "ok.txt", s"$a\n$b\n")))
    assertEquals(ok.candidateIds, Vector(a, b))
    assertEquals(ok.sha256.length, 64)
    Vector(
      "unsorted.txt" -> s"$b\n$a\n",
      "dup.txt" -> s"$a\n$a\n",
      "bad.txt" -> s"$a\nmc1:XYZ\n",
      "nolf.txt" -> s"$a",
      "empty.txt" -> "",
      "blank.txt" -> s"$a\n\n"
    ).foreach { (n, t) =>
      assert(ResolveRun.readTargetList(listFile(root, n, t)).isLeft, n)
    }
    Files.createDirectories(root.resolve("labels"))
    val lab = listFile(root, "labels/list.txt", s"$a\n")
    val r = ResolveRun.readTargetList(lab)
    assert(r.swap.exists(_.contains("labels segment")), r.toString)
  }

  tmp.test("ER-G1 adjudicate-only: parseArgs takes it only after the settings flag") { root =>
    val f = root.resolve("a.conf")
    Files.writeString(f, text(conf(root.toString)))
    val l = listFile(root, "list.txt", "mc1:" + "a" * 64 + "\n")
    val six = Vector("/tmp/in", Fixtures.HadoopRun, "/tmp/out", ErRun, DecidedAt, "er-v1")
    val a = Fixtures.right(
      ResolveRun.parseArgs(six :+ s"--adjudication-settings=$f" :+ s"--adjudicate-only=$l")
    )
    assertEquals(a.adjudicateOnly.map(_.candidateIds.size), Some(1))
    Vector(
      six :+ s"--adjudicate-only=$l",
      six :+ s"--adjudication-settings=$f" :+ "--adjudicate-only=",
      six :+ s"--adjudicate-only=$l" :+ s"--adjudication-settings=$f"
    ).foreach { as =>
      val (code, _, err) = exec(as)
      assertEquals(code, 2, s"$as: $err")
    }
  }

  private val wc = paper("conf/x/WangC24", Vector(Au("Wei Wang 0001")), title = "Gamma Paths")
  private val twoPairs = Vector(mm(wa.mention(1), wb.mention(1)), mm(wb.mention(1), wc.mention(1)))

  tmp.test("ER-G1 adjudicate-only: only listed pairs are sent; the others stay exactly as built") {
    root =>
      val curated = tree(root, Vector(wa, wb, wc), twoPairs)
      val pol = bandPolicy(curated, twoPairs)
      val (d0, _) = runOk(args(curated, root.resolve("o0"), pol, None))
      val base = decisions(d0, "match-decisions")
      assertEquals(base.count(Adjudication.isSendable), 2)
      val target = twoPairs.map(_.candidateId).min
      val l = listFile(root, "list.txt", target + "\n")
      val t = Fixtures.right(ResolveRun.readTargetList(l))
      val a = args(curated, root.resolve("o1"), pol, Some(fakeSettings(root)))
        .copy(adjudicateOnly = Some(t))
      val (d1, res) = runOk(a)
      val md = decisions(d1, "match-decisions")
      val (changed, same) = md.partition(_.provenance.sourceRecordIds.contains(target))
      assertEquals(changed.size, 1)
      assert(changed.head.reasonCodes.contains("LLM_ABSTAIN"))
      // Every other decision is byte-identical to the run without the stage.
      assertEquals(
        same.map(Json.canonicalLine(_)),
        base.filterNot(_.provenance.sourceRecordIds.contains(target)).map(Json.canonicalLine(_))
      )
      val ps = manifestOf(d1)("parameters")
      assertEquals(ps("adjudication.adjudicate-only.listed").str, "1")
      assertEquals(ps("adjudication.adjudicate-only.sent").str, "1")
      assertEquals(ps("adjudication.input.adjudicate-only-sha256").str, t.sha256)
      assertEquals(res.adjudication.map(_.summary.sendable), Some(1))
  }

  tmp.test("ER-G1 adjudicate-only: a listed ID without a sendable decision fails the run") { root =>
    val curated = bandTree(root)
    val pol = bandPolicy(curated, Vector(bandPair))
    val t = Fixtures.right(
      ResolveRun.readTargetList(listFile(root, "list.txt", "mc1:" + "0" * 64 + "\n"))
    )
    val a = args(curated, root.resolve("o"), pol, Some(fakeSettings(root)))
      .copy(adjudicateOnly = Some(t))
    val r = ResolveRun.run(a, Clock0)
    assert(r.swap.exists(f => f.exitCode == 1 && f.message.contains("no sendable")), r.toString)
    assert(!Files.exists(root.resolve("prov").resolve("provenance-manifest.json")))
  }

  // --- ER-G1: QueueLlmBandList (read-only; selection by queue membership) ------------------------

  tmp.test("ER-G1 QueueLlmBandList: selects LLM-eligible primaries with a sendable decision") {
    root =>
      val (res, _) = bandItems(root)
      val strata = Vector(
        ujson.Obj("candidateId" -> bandPair.candidateId, "primary" -> "researcher|llm-eligible"),
        ujson.Obj("candidateId" -> ("mc1:" + "1" * 64), "primary" -> "researcher|llm-eligible"),
        ujson.Obj("candidateId" -> ("mc1:" + "2" * 64), "primary" -> "researcher|exact")
      ).map(ujson.write(_)).mkString("\n") + "\n"
      val sel = Fixtures.right(scholarchain.er.tools.QueueLlmBandList.select(strata, res.decisions))
      assertEquals(sel.ids, Vector(bandPair.candidateId))
      assertEquals((sel.queueItems, sel.llmPrimary, sel.noDecision), (3, 2, 1))
      assert(
        scholarchain.er.tools.QueueLlmBandList.select("{\"candidateId\":\"x\"}\n", Vector()).isLeft
      )
  }

  tmp.test("ER-G1 QueueLlmBandList: an output with a labels segment, or existing, is refused") {
    root =>
      def run(as: String*): Int =
        scholarchain.er.tools.QueueLlmBandList.execute(
          as,
          new PrintStream(new ByteArrayOutputStream()),
          new PrintStream(new ByteArrayOutputStream())
        )
      val s = root.resolve("strata.jsonl").toString
      assertEquals(
        run(s, root.toString, Fixtures.HadoopRun, root.resolve("labels/x.txt").toString),
        3
      )
      assertEquals(
        run(s, root.toString, Fixtures.HadoopRun, root.resolve("Labels/x.txt").toString),
        3
      )
      assert(!Files.exists(root.resolve("labels")))
      val existing = listFile(root, "exists.txt", "x")
      assertEquals(run(s, root.toString, Fixtures.HadoopRun, existing.toString), 3)
      assertEquals(run(s), 2)
      // An unreadable input is an input refusal (exit 1), and nothing is written.
      assertEquals(run(s, root.toString, Fixtures.HadoopRun, root.resolve("o.txt").toString), 1)
      assert(!Files.exists(root.resolve("o.txt")))
  }

  // --- ER-G2: HQ1 base run, HQ2 live needs the list, HQ3 cumulative cap, NIT-3 ------------------

  private val ErRun2: String = scholarchain.core.ids.RunIdGenerator.seeded(13L).nextRunId()

  tmp.test("ER-G2 HQ2: mode live without --adjudicate-only or --base-run is refused (exit 2)") {
    root =>
      val f = root.resolve("live.conf")
      Files.writeString(
        f,
        text(conf(root.toString).updated("mode", "live").updated("max-calls", "40"))
      )
      val six = Vector("/tmp/in", Fixtures.HadoopRun, "/tmp/out", ErRun, DecidedAt, "er-v1")
      val l = listFile(root, "list.txt", "mc1:" + "a" * 64 + "\n")
      val r7 = ResolveRun.parseArgs(six :+ s"--adjudication-settings=$f")
      assert(r7.swap.exists(_.contains("requires --adjudicate-only")), r7.toString)
      assertEquals(exec(six :+ s"--adjudication-settings=$f")._1, 2)
      val r8 = ResolveRun.parseArgs(six :+ s"--adjudication-settings=$f" :+ s"--adjudicate-only=$l")
      assert(r8.swap.exists(_.contains("requires --base-run")), r8.toString)
      assertEquals(exec(six :+ s"--adjudication-settings=$f" :+ s"--adjudicate-only=$l")._1, 2)
      // Other modes are unchanged: replay without a list still parses.
      val g = root.resolve("replay.conf")
      Files.writeString(g, text(conf(root.toString)))
      assert(ResolveRun.parseArgs(six :+ s"--adjudication-settings=$g").isRight)
  }

  tmp.test("ER-G2 HQ1: a targeted run with its own run ID records adjudication.base-run") { root =>
    val curated = tree(root, Vector(wa, wb, wc), twoPairs)
    val pol = bandPolicy(curated, twoPairs)
    val (d0, _) = runOk(args(curated, root.resolve("o0"), pol, None))
    val target = twoPairs.map(_.candidateId).min
    val t = Fixtures.right(ResolveRun.readTargetList(listFile(root, "list.txt", target + "\n")))
    val a0 = args(curated, root.resolve("o1"), pol, Some(fakeSettings(root)))
      .copy(runId = ErRun2, adjudicateOnly = Some(t))
    // The base run must not share the targeted run's ID.
    val same = ResolveRun.readBaseRun(a0.copy(runId = ErRun), d0)
    assert(same.swap.exists(_.contains("its own run ID")), same.toString)
    val b = Fixtures.right(ResolveRun.readBaseRun(a0, d0))
    val base =
      Fixtures.right(scholarchain.er.review.QueueRun.readResolution(d0, Fixtures.HadoopRun))
    assertEquals((b.runId, b.partSha256), (ErRun, base.partSha256))
    val (d1, _) = runOk(a0.copy(baseRun = Some(b)))
    val ps = manifestOf(d1)("parameters")
    assertEquals(
      ps("adjudication.base-run").str,
      ResolveRun.baseRunRecord(ErRun, base.partSha256)
    )
    assertEquals(manifestOf(d1)("runId").str, ErRun2)
    // The run-ID-derived fields are the only difference for every untargeted decision; md1: IDs
    // are recomputed for the new run, and every stable entity ID is unchanged.
    import scholarchain.er.eval.Compatibility
    Vector("match-decisions", "resolved-decisions").foreach { sub =>
      val bs = decisions(d0, sub)
      val as = decisions(d1, sub)
      val ids =
        bs.flatMap(d => Compatibility.movedId(d, ErRun, ErRun2).map(d.decisionId -> _)).toMap
      assertEquals(ids.size, bs.size, "every md1: ID is run-derived")
      val moved = bs.map(Compatibility.relabel(_, ErRun, ErRun2, ids))
      assertEquals(moved.map(_.decisionId).toSet, as.map(_.decisionId).toSet)
      assertEquals(moved.map(d => (d.sourceId, d.targetId)), bs.map(d => (d.sourceId, d.targetId)))
      val byId = as.map(d => d.decisionId -> d).toMap
      val untargeted = moved.filterNot(_.provenance.sourceRecordIds.contains(target))
      assert(untargeted.nonEmpty)
      untargeted.foreach(m =>
        assertEquals(Json.canonicalLine(byId(m.decisionId)), Json.canonicalLine(m))
      )
    }
    val researchers = (d: Path) =>
      gzLines(d.resolve("canonical-researchers/part-00000.jsonl.gz"))
        .map(l => ujson.read(l)("researcherId").str)
        .sorted
    assertEquals(researchers(d1), researchers(d0))
  }

  tmp.test("ER-G2 HQ3: recorded live calls are counted; going over the cumulative cap is refused") {
    root =>
      val (res, items) = bandItems(root)
      val st1 = liveSettings(root, 1)
      assertEquals(ResolveRun.recordedLiveCalls(st1), Right(0))
      val tr = ScriptedTransport(_ => reply(Some(ansFor(items.head, "ACCEPT"))))
      val r1 = Fixtures.right(
        ResolveRun.adjudicateStage(
          res,
          root.resolve("s.conf"),
          st1,
          Ctx,
          None,
          _ => Right(BedrockAdjudicator(Model, tr))
        )
      )
      val ps = ResolveRun.adjudicationParameters(r1.adjudication.get)
      assertEquals(ps("adjudication.live-calls-recorded-before"), "0")
      // The prior live call is counted from the cache and from the provenance store.
      assertEquals(ResolveRun.recordedLiveCalls(st1), Right(1))
      assertEquals(
        ResolveRun.recordedLiveCalls(st1.copy(cacheDir = root.resolve("fresh-cache"))),
        Right(1)
      )
      // 1 recorded + 39 = 40 is allowed; 1 + 40 is refused before the adjudicator is built.
      assertEquals(ResolveRun.cumulativeCap(liveSettings(root, 39)), Right(1))
      var built = 0
      val r2 = ResolveRun.adjudicateStage(
        res,
        root.resolve("s.conf"),
        liveSettings(root),
        Ctx,
        None,
        _ => {
          built += 1; Right(BedrockAdjudicator(Model, ScriptedTransport(_ => Left("never"))))
        }
      )
      assert(r2.swap.exists(_.contains("cumulative live cap")), r2.toString)
      assertEquals(built, 0)
      // A fresh cache and provenance directory resets the count (the documented reset).
      val fresh = liveSettings(root).copy(
        cacheDir = root.resolve("c2"),
        provenanceDir = root.resolve("p2")
      )
      assertEquals(ResolveRun.cumulativeCap(fresh), Right(0))
  }

  test("ER-G2 NIT-3: the SDK client is built with maxRetries(0) (inert stub backend, no call)") {
    val stub = new com.anthropic.backends.Backend {
      def baseUrl(): String = "http://127.0.0.1:9"
      def close(): Unit = ()
    }
    val c = BedrockAdjudicator.client(stub)
    try assertEquals(c.options().maxRetries(), 0)
    finally c.close()
  }

  // --- ER-J2 (H29): M1 transport failure text and the bearer-token refusal -----------------------

  test("ER-J2 M1: an SDK transport exception yields only its class, never its message") {
    val sentinel = "SERVICE-TEXT-SENTINEL-ER-J2"
    // An inert stub backend that throws before any request leaves the process.
    val stub = new com.anthropic.backends.Backend {
      def baseUrl(): String = "http://127.0.0.1:9"
      override def prepareRequest(
          r: com.anthropic.core.http.HttpRequest
      ): com.anthropic.core.http.HttpRequest = throw new IllegalStateException(sentinel)
      override def authorizeRequest(
          r: com.anthropic.core.http.HttpRequest
      ): com.anthropic.core.http.HttpRequest = throw new IllegalStateException(sentinel)
      def close(): Unit = ()
    }
    val c = BedrockAdjudicator.client(stub)
    try {
      val r = SdkMessagesTransport(c).send(Model, BedrockAdjudicator.MaxTokens, "P")
      assert(r.isLeft, r.toString)
      assert(r.swap.exists(_.startsWith("transport failure: ")), r.toString)
      assert(!r.swap.exists(_.contains(sentinel)), r.toString)
    } finally c.close()
  }

  test(
    "ER-J2 bearer token: a non-empty AWS_BEARER_TOKEN_BEDROCK is refused; unset or empty is not"
  ) {
    val v = BedrockAdjudicator.BearerTokenVar
    assertEquals(v, "AWS_BEARER_TOKEN_BEDROCK")
    val refused = BedrockAdjudicator.bearerTokenRefusal(Map(v -> "placeholder-not-a-token"))
    assert(refused.exists(m => m.contains(v) && m.contains("unset")), refused.toString)
    assert(!refused.exists(_.contains("placeholder-not-a-token")), refused.toString)
    assertEquals(BedrockAdjudicator.bearerTokenRefusal(Map.empty), None)
    assertEquals(BedrockAdjudicator.bearerTokenRefusal(Map(v -> "")), None)
    assertEquals(BedrockAdjudicator.bearerTokenRefusal(Map("OTHER" -> "x")), None)
  }

  tmp.test("ER-J2 bearer token: live mode refuses before any client, journal write or send") {
    root =>
      val st = liveSettings(root)
      val r = BedrockAdjudicator.liveWith(st, Map(BedrockAdjudicator.BearerTokenVar -> "x"))
      assert(r.swap.exists(_.contains("unset it before a live run")), r.toString)
      // No journal, cache or provenance directory is created by the refusal.
      assert(!Files.exists(st.provenanceDir), st.provenanceDir.toString)
      assert(!Files.exists(st.cacheDir), st.cacheDir.toString)
      // Outside mode live, the mode refusal still comes first, whatever the environment.
      val d = BedrockAdjudicator.liveWith(
        settings(root, AdjudicationMode.Replay),
        Map(BedrockAdjudicator.BearerTokenVar -> "x")
      )
      assert(d.swap.exists(_.contains("only settings mode live")), d.toString)
  }

  tmp.test("ER-J2 bearer token: the stage refuses in live mode before the journal is written") {
    root =>
      val (res, _) = bandItems(root)
      val st = liveSettings(root)
      val r = ResolveRun.adjudicateStage(
        res,
        root.resolve("s.conf"),
        st,
        Ctx,
        None,
        s => BedrockAdjudicator.liveWith(s, Map(BedrockAdjudicator.BearerTokenVar -> "x"))
      )
      assert(r.swap.exists(_.contains(BedrockAdjudicator.BearerTokenVar)), r.toString)
      assert(!Files.exists(st.provenanceDir.resolve(AttemptJournal.FileName)), "journal written")
  }

  // --- ER-G3 item 4 (MINOR-C, HQ-A): the attempt journal --------------------------------------

  tmp.test("ER-G3 journal: a faulted call is journaled before it is sent, and counts") { root =>
    val (_, items) = bandItems(root)
    val t = Fixtures.right(PromptTemplate.load())
    val j = AttemptJournal(root.resolve("prov"))
    var seenAtCall = -1
    val probe = new Adjudicator {
      val modelId: String = Model
      val billable: Boolean = true
      val kind: AdjudicatorKind = AdjudicatorKind.Live
      def call(r: AdjudicationRequest, p: String): Either[AdjudicatorFailure, String] = {
        seenAtCall = Fixtures.right(j.count)
        Left(AdjudicatorFailure.Fault("synthetic fault"))
      }
    }
    val r = AdjudicationRunner.run(items, probe, Big, None, t, Ctx, Some(j))
    assert(r.isLeft, r.toString)
    assertEquals(seenAtCall, 1, "the line is on disk before the request leaves")
    assertEquals(j.count, Right(1))
    val line = Files.readString(j.path).strip()
    assertEquals(ujson.read(line).obj.keySet.toSet, AttemptJournal.Keys)
    assertEquals(ujson.read(line)("decisionId").str, items.head.prior.decisionId)
    assertEquals(ujson.read(line)("attempt").num, 1.0)
    assert(!line.contains("Wei Wang"), "no prompt text in the journal")
    // A non-live adjudicator journals nothing.
    val j2 = AttemptJournal(root.resolve("prov2"))
    val fake = FakeAdjudicator("fake-abstain-v1", FakeAdjudicator.abstainScript)
    Fixtures.right(AdjudicationRunner.run(items, fake, Big, None, t, Ctx, Some(j2)))
    assertEquals(j2.count, Right(0))
  }

  tmp.test("ER-G3 journal: a failed live run leaves its lines; the cap counts them") { root =>
    val (res, _) = bandItems(root)
    val st = liveSettings(root, 1)
    val r = ResolveRun.adjudicateStage(
      res,
      root.resolve("s.conf"),
      st,
      Ctx,
      None,
      _ => Right(BedrockAdjudicator(Model, ScriptedTransport(_ => Left("synthetic fault"))))
    )
    assert(r.isLeft, r.toString)
    // Nothing reached the cache or the provenance store; the journal still counts the send.
    assertEquals(Fixtures.right(AdjudicationCache(st.cacheDir).entries).size, 0)
    assertEquals(Fixtures.right(ProvenanceStore(st.provenanceDir).entries).size, 0)
    assertEquals(ResolveRun.recordedLiveCalls(st), Right(1))
    assertEquals(ResolveRun.cumulativeCap(liveSettings(root, 39)), Right(1))
    assert(ResolveRun.cumulativeCap(liveSettings(root, 40)).isLeft)
  }

  tmp.test("ER-G3 journal: attempts of a crashed run count; over the cap is refused") { root =>
    val st = liveSettings(root, 10)
    // A crashed run: lines journaled, nothing else recorded anywhere.
    val j = AttemptJournal(st.provenanceDir)
    (1 to 31).foreach(i => assertEquals(j.append(s"md1:synthetic-$i", 1), Right(())))
    assertEquals(ResolveRun.recordedLiveCalls(st), Right(31))
    val over = ResolveRun.cumulativeCap(st)
    assert(over.swap.exists(_.contains("cumulative live cap")), over.toString)
    assertEquals(ResolveRun.cumulativeCap(liveSettings(root, 9)), Right(31))
  }

  tmp.test("ER-G3 journal: an unreadable or malformed journal, or a held lock, fails closed") {
    root =>
      val st = liveSettings(root, 1)
      val j = AttemptJournal(st.provenanceDir)
      Fixtures.right(j.append("md1:synthetic-a", 1))
      Files.writeString(j.path, "{\"attempt\":1}\n", java.nio.file.StandardOpenOption.APPEND)
      assert(j.count.isLeft)
      assert(ResolveRun.cumulativeCap(st).isLeft)
      val st2 = liveSettings(root, 1).copy(provenanceDir = root.resolve("p-lock"))
      val j2 = AttemptJournal(st2.provenanceDir)
      Files.createDirectories(st2.provenanceDir)
      Files.createFile(j2.lockFile)
      assert(j2.count.isLeft)
      assert(j2.append("md1:x", 1).isLeft)
      assert(Files.exists(j2.lockFile), "an existing lock is never broken")
      assert(AttemptJournal(root.resolve("p3")).append("md1:x", 0).isLeft)
  }

  // --- ER-G3 items 1, 2, 3, 6: er-eval-compat-v3 over real ResolveRun runs ---------------------

  private val AdjRunId = scholarchain.core.ids.RunIdGenerator.seeded(4242L).nextRunId()

  private def answerWith(r: AdjudicationRequest, decision: String, conf: Double): String =
    s"""{"decision":"$decision","candidateIds":["${r.candidateIds._1}","${r.candidateIds._2}"],""" +
      s""""citedFields":["left.name"],"confidence":$conf,"reasonCodes":["NAME_CONSISTENT"]}"""

  /**
   * SYNTHETIC: A (ORCID A) and B share a name only; B and C (ORCID B) share the name and two
   * co-authors. A-B sits in the LLM band; B-C is accepted. The base run (no adjudication) merges B
   * and C. The adjudicated run (replay of a live-kind cache entry, model `test-model-v0`, not
   * `fake-`) accepts A-B with confidence 1.0; the cluster stage applies it first and refuses B-C,
   * which is rewritten to CONFLICT: a cluster-caused change of an untargeted pair.
   */
  private final case class V3(
      q: scholarchain.er.eval.SealedQueue,
      base: Path,
      adj: Path,
      list: Path,
      ab: MatchCandidate,
      bc: MatchCandidate
  )

  private def v3(root: Path): V3 = {
    val ca = paper(
      "conf/x/V3A24",
      Vector(Au("Wei Wang 0001", orcid = Some(Fixtures.OrcidA))),
      title = "Alpha Graphs"
    )
    val cb = paper("conf/x/V3B24", team(Au("Wei Wang 0001")), title = "Beta Trees")
    val cc = paper(
      "conf/x/V3C24",
      team(Au("Wei Wang 0001", orcid = Some(Fixtures.OrcidB))),
      title = "Gamma Paths"
    )
    val ab = mm(ca.mention(1), cb.mention(1))
    val bc = mm(cb.mention(1), cc.mention(1))
    val curated = tree(root, Vector(ca, cb, cc), Vector(ab, bc))
    val idx = Fixtures.right(CuratedIndex.load(curated, Fixtures.HadoopRun))
    val ds0 = Fixtures.right(ResolveRun.resolve(idx, P, Ctx)).decisions
    def conf(c: MatchCandidate) =
      ds0.find(d => d.sourceId == c.leftId && d.targetId == c.rightId).get.confidence
    val (sAb, sBc) = (conf(ab), conf(bc))
    assert(sBc > sAb, s"fixture: B-C must score above A-B ($sBc, $sAb)")
    val t = Thresholds(math.nextUp(sAb), math.nextDown(sAb), sAb, math.nextUp(sAb))
    val pol = P.copy(version = "er-test-v3", researcher = P.researcher.copy(thresholds = t))
    // Seed the replay cache for the adjudicated run's request.
    val adjCtx = DecisionContext(AdjRunId, DecidedAt)
    val res = Fixtures.right(ResolveRun.resolve(idx, pol, adjCtx))
    val tpl = Fixtures.right(PromptTemplate.load())
    val items = ResolveRun.itemsOf(res).map(Fixtures.right)
    assertEquals(items.map(_.candidate.candidateId), Vector(ab.candidateId))
    items.foreach { it =>
      val req =
        Fixtures.right(Adjudication.buildRequest(it.candidate, it.prior, it.left, it.right, tpl))
      assertEquals(
        CacheSeed.record(
          AdjudicationCache(root.resolve("cache")),
          req,
          Model,
          answerWith(req, "ACCEPT", 1.0),
          AdjudicatorKind.Live
        ),
        Right(true)
      )
    }
    val (base, _) = runOk(args(curated, root.resolve("base-out"), pol, None))
    val listFile = root.resolve("list.txt")
    Files.writeString(listFile, ab.candidateId + "\n")
    val a0 =
      args(curated, root.resolve("adj-out"), pol, Some(settings(root, AdjudicationMode.Replay)))
        .copy(runId = AdjRunId)
    val a1 = a0.copy(
      adjudicateOnly = Some(Fixtures.right(ResolveRun.readTargetList(listFile))),
      baseRun = Some(Fixtures.right(ResolveRun.readBaseRun(a0, base)))
    )
    val (adj, _) = runOk(a1)
    val br =
      Fixtures.right(scholarchain.er.review.QueueRun.readResolution(base, Fixtures.HadoopRun))
    val item = (id: String, c: MatchCandidate, primary: String) =>
      scholarchain.er.eval.SealedItem(
        id,
        c.candidateId,
        "test",
        primary,
        Vector(c.leftId, c.rightId).sorted,
        primary = primary
      )
    val q = scholarchain.er.eval.SealedQueue(
      Vector(
        item("rq1:synthetic-ab", ab, "researcher|llm-eligible"),
        item("rq1:synthetic-bc", bc, "researcher|probabilistic-accepted")
      ),
      Vector.empty,
      Fixtures.HadoopRun,
      br.runId,
      br.partSha256.toMap
    )
    V3(q, base, adj, listFile, ab, bc)
  }

  private def pairOf(ds: Vector[MatchDecision], c: MatchCandidate): MatchDecision =
    ds.find(d => d.sourceId == c.leftId && d.targetId == c.rightId).get

  /** Copies a run directory and rewrites the decisions of `sub` with `f`. */
  private def edited(
      root: Path,
      run: Path,
      sub: String,
      f: MatchDecision => MatchDecision
  ): Path = {
    val to = Files.createTempDirectory(root, "edited-").resolve("run")
    Using.resource(Files.walk(run))(_.iterator().asScala.toVector).foreach { p =>
      val t = to.resolve(run.relativize(p).toString)
      if (Files.isDirectory(p)) Files.createDirectories(t) else Files.copy(p, t)
    }
    val file = to.resolve(s"$sub/part-00000.jsonl.gz")
    val out = decisions(to, sub).map(f)
    Using.resource(
      new java.io.BufferedWriter(
        new OutputStreamWriter(
          new GZIPOutputStream(Files.newOutputStream(file)),
          StandardCharsets.UTF_8
        )
      )
    )(w => out.foreach(d => { w.write(Json.canonicalLine(d)); w.write("\n") }))
    to
  }

  tmp.test("ER-G3 HQ-B: a targeted ACCEPT whose cluster rewrite changes another pair passes (v3)") {
    root =>
      val e = v3(root)
      val (bRes, aRes) =
        (decisions(e.base, "resolved-decisions"), decisions(e.adj, "resolved-decisions"))
      assertEquals(pairOf(bRes, e.bc).decision, MatchOutcome.Accepted)
      assertEquals(pairOf(aRes, e.bc).decision, MatchOutcome.Conflict)
      assertEquals(pairOf(aRes, e.ab).decision, MatchOutcome.Accepted)
      assert(pairOf(aRes, e.ab).rulesFired.contains("path:llm-adjudicated"))
      assertEquals(pairOf(aRes, e.ab).modelVersion.map(_.takeWhile(_ != '@')), Some(Model))
      val (_, rec) = scholarchain.er.eval.Compatibility
        .check(e.q, e.base, e.adj, e.list)
        .fold(m => fail(m), identity)
      assert(rec("rule").str.startsWith("er-eval-compat-v3"), rec.toString)
      assertEquals(rec("llmAdjudicated").num, 1.0)
      assertEquals(rec("fallback")("count").num, 0.0)
      assertEquals(rec("clusterCaused")("count").num, 1.0)
      assertEquals(rec("clusterCaused")("decisions")(0).str, pairOf(aRes, e.bc).decisionId)
      assertEquals(rec("clusterCaused")("reportedAs").str, "cluster-rewritten")
      val rc = rec("recomputation")
      assert(rc("performed").bool)
      assert(rc("resolvedDecisionsEqualRecomputation").bool)
      val diffs = rc("stableIdsDiffering")
      // Whether a researcher ID changes depends on the am1: anchors of the synthetic mentions (the
      // sr1: anchor is the members' smallest am1:), so only the record's consistency is pinned.
      assertEquals(diffs("count").num.toInt, diffs("ids").arr.size, diffs.toString)
      assert(diffs("ids").arr.forall(_("reason").str.nonEmpty))
      assert(rc("entityOutputsEqualRecomputation").bool)
      // ER-G4: the base run was reproduced by the current code, and the cluster report compared.
      assert(rc("baseRunReproduced")("performed").bool, rc.toString)
      assertEquals(rc("baseRunReproduced")("resolvedDecisions").num, bRes.size.toDouble)
      assert(rc("clusterReportEqualRecomputation").bool)
      assert(diffs("statement").str.startsWith("every other stable ID"))
      // MINOR-B: real md1 formula IDs on both sides, relabelled across the run IDs.
      assertEquals(rec("md1Relabelled").num, bRes.size.toDouble)
      assertNotEquals(pairOf(bRes, e.bc).decisionId, pairOf(aRes, e.bc).decisionId)
      assertEquals(
        scholarchain.er.eval.Compatibility
          .movedId(pairOf(bRes, e.bc), bRes.head.runId, AdjRunId),
        Some(pairOf(aRes, e.bc).decisionId)
      )
  }

  tmp.test("ER-G3 HQ-B: the same run with one extra unrelated change is refused") { root =>
    val e = v3(root)
    val check = (adj: Path) => scholarchain.er.eval.Compatibility.check(e.q, e.base, adj, e.list)
    val bcPair = (d: MatchDecision) => d.sourceId == e.bc.leftId && d.targetId == e.bc.rightId
    // A resolved decision beyond the recomputation.
    val r1 = check(
      edited(
        root,
        e.adj,
        "resolved-decisions",
        d => if (bcPair(d)) d.copy(reasonCodes = d.reasonCodes :+ "SYNTHETIC_EXTRA") else d
      )
    )
    assert(r1.swap.exists(_.contains("does not explain")), r1.toString)
    // An untargeted pre-cluster change.
    val r2 = check(
      edited(
        root,
        e.adj,
        "match-decisions",
        d => if (bcPair(d)) d.copy(confidence = math.nextDown(d.confidence)) else d
      )
    )
    assert(r2.swap.exists(_.contains("untargeted match-decision")), r2.toString)
    // MINOR-B: one relabelled field altered (provenance.runId back to the base run's).
    val r3 = check(
      edited(
        root,
        e.adj,
        "resolved-decisions",
        d => if (bcPair(d)) d.copy(provenance = d.provenance.copy(runId = Fixtures.ErRun)) else d
      )
    )
    assert(r3.isLeft, r3.toString)
    // NIT-3: the targeted LLM decision changed outside the toDecision fields.
    val abPair = (d: MatchDecision) => d.sourceId == e.ab.leftId && d.targetId == e.ab.rightId
    val r4 = check(
      edited(
        root,
        e.adj,
        "match-decisions",
        d => if (abPair(d)) d.copy(features = d.features + ("synthetic" -> 1.0)) else d
      )
    )
    assert(r4.swap.exists(_.contains("beyond toDecision")), r4.toString)
    // MINOR-A: a fake- modelVersion in a replay run is refused.
    val r5 = check(
      edited(
        root,
        e.adj,
        "resolved-decisions",
        d => if (abPair(d)) d.copy(modelVersion = Some("fake-abstain-v1@p")) else d
      )
    )
    assert(r5.swap.exists(_.contains("MINOR-A")), r5.toString)
  }

  // --- ER-G4: MAJOR-1 (base reproduction), MINOR-1 (declared outputs, cluster report), MINOR-2 --

  /** A copy of a run directory, with `edit` applied to the copy (synthetic, temporary). */
  private def copiedRun(root: Path, run: Path)(edit: Path => Unit): Path = {
    val to = Files.createTempDirectory(root, "copy-").resolve("run")
    Using.resource(Files.walk(run))(_.iterator().asScala.toVector).foreach { p =>
      val t = to.resolve(run.relativize(p).toString)
      if (Files.isDirectory(p)) Files.createDirectories(t) else Files.copy(p, t)
    }
    edit(to)
    to
  }

  /** Rewrites every line of the gzip JSON-lines file `rel` of `run` with `f`. */
  private def rewriteLines(run: Path, rel: String, f: ujson.Value => ujson.Value): Unit = {
    val file = run.resolve(rel)
    val in = Using.resource(
      new java.io.BufferedReader(
        new java.io.InputStreamReader(
          new java.util.zip.GZIPInputStream(Files.newInputStream(file)),
          StandardCharsets.UTF_8
        )
      )
    )(_.lines().iterator().asScala.toVector.filter(_.nonEmpty))
    Using.resource(
      new java.io.BufferedWriter(
        new OutputStreamWriter(
          new GZIPOutputStream(Files.newOutputStream(file)),
          StandardCharsets.UTF_8
        )
      )
    )(w => in.foreach(l => { w.write(ujson.write(f(ujson.read(l)))); w.write("\n") }))
  }

  private val Base = scholarchain.er.eval.Compatibility.BaseNotReproducible

  tmp.test("ER-G4 MAJOR-1: a base run whose match-decisions were hand-edited is refused") { root =>
    val e = v3(root)
    val bcPair = (d: MatchDecision) => d.sourceId == e.bc.leftId && d.targetId == e.bc.rightId
    // The sealed resolved-decisions are untouched, so the base still is the sealed run.
    val base = edited(
      root,
      e.base,
      "match-decisions",
      d => if (bcPair(d)) d.copy(confidence = math.nextDown(d.confidence)) else d
    )
    val r = scholarchain.er.eval.Compatibility.check(e.q, base, e.adj, e.list)
    assert(r.swap.exists(_.contains(Base)), r.toString)
  }

  tmp.test("ER-G4 MAJOR-1: base outputs the current cluster stage does not produce are refused") {
    root =>
      val e = v3(root)
      val check = (b: Path) => scholarchain.er.eval.Compatibility.check(e.q, b, e.adj, e.list)
      // Code drift, simulated: the base entity output differs from what the code now writes.
      val r1 = check(copiedRun(root, e.base) { d =>
        rewriteLines(
          d,
          "canonical-researchers/part-00000.jsonl.gz",
          v => { v("syntheticDrift") = true; v }
        )
      })
      assert(
        r1.swap.exists(m => m.contains(Base) && m.contains("canonical-researchers")),
        r1.toString
      )
      // The base cluster report differs.
      val r2 = check(copiedRun(root, e.base) { d =>
        val f = d.resolve("cluster-report.json")
        val v = ujson.read(Files.readString(f))
        v("canonicalResearchers") = v("canonicalResearchers").num + 1
        Files.writeString(f, ujson.write(v))
      })
      assert(r2.swap.exists(m => m.contains(Base) && m.contains("cluster-report")), r2.toString)
      // The unedited base still passes.
      assert(check(e.base).isRight)
  }

  tmp.test("ER-G4 MINOR-1: the cluster report and every declared output are compared") { root =>
    val e = v3(root)
    val check = (a: Path) => scholarchain.er.eval.Compatibility.check(e.q, e.base, a, e.list)
    val r1 = check(copiedRun(root, e.adj) { d =>
      val f = d.resolve("cluster-report.json")
      val v = ujson.read(Files.readString(f))
      v("authorships") = v("authorships").num + 1
      Files.writeString(f, ujson.write(v))
    })
    assert(r1.swap.exists(m => m.contains("cluster-report") && !m.contains(Base)), r1.toString)
    // A declared output that is missing is a refusal, never a skipped recomputation.
    val r2 = check(copiedRun(root, e.adj) { d =>
      Files.delete(d.resolve("canonical-researchers/part-00000.jsonl.gz"))
    })
    assert(r2.swap.exists(_.contains("cannot read output.canonical-researchers")), r2.toString)
    // The trigger is the manifest declaration, not the presence of a file.
    val man = (d: Path) =>
      upickle.default.read[scholarchain.core.model.RunManifest](
        Files.readString(d.resolve("run-manifest.json")).strip()
      )
    assert(scholarchain.er.eval.Compatibility.declaresClusterOutputs(man(e.adj)))
    val m0 = man(e.adj)
    assert(
      !scholarchain.er.eval.Compatibility.declaresClusterOutputs(
        m0.copy(parameters =
          m0.parameters -- scholarchain.er.eval.Compatibility.ClusterStageOutputs
        )
      )
    )
  }

  tmp.test("ER-G4 hardening: a programmatic run in live mode without the flags is refused") {
    root =>
      val a = args(root.resolve("no-curated"), root.resolve("out"), P, Some(liveSettings(root)))
      val r1 = ResolveRun.run(a, Clock0)
      assert(r1.swap.exists(_.message.contains("requires --adjudicate-only")), r1.toString)
      val list = root.resolve("list.txt")
      Files.writeString(list, "mc1:" + "a" * 64 + "\n")
      val withList = a.copy(adjudicateOnly = ResolveRun.readTargetList(list).toOption)
      assert(withList.adjudicateOnly.nonEmpty, "fixture: a valid target list")
      val r2 = ResolveRun.run(withList, Clock0)
      assert(r2.swap.exists(_.message.contains("requires --base-run")), r2.toString)
      assert(!Files.exists(root.resolve("out")), "nothing is written")
  }

  tmp.test("ER-G4 MINOR-2: a retried live call journals attempt 1, then attempt 2") { root =>
    val (_, items) = bandItems(root)
    val t = Fixtures.right(PromptTemplate.load())
    val j = AttemptJournal(root.resolve("prov"))
    val invalid = new Adjudicator {
      val modelId: String = Model
      val billable: Boolean = true
      val kind: AdjudicatorKind = AdjudicatorKind.Live
      def call(r: AdjudicationRequest, p: String): Either[AdjudicatorFailure, String] =
        Right("not a valid response")
    }
    val one = items.take(1)
    Fixtures.right(AdjudicationRunner.run(one, invalid, Big, None, t, Ctx, Some(j)))
    val ls = Files.readAllLines(j.path).asScala.toVector.filter(_.nonEmpty).map(ujson.read(_))
    assertEquals(ls.map(_("attempt").num), Vector(1.0, 2.0))
    assert(ls.forall(_("decisionId").str == one.head.prior.decisionId))
    assertEquals(j.count, Right(2))
  }
}
