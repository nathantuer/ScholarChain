package scholarchain.tests.infra

import java.nio.file.attribute.PosixFilePermission
import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*

import munit.FunSuite

/**
 * T13-1 items 3 and 7: independent behavioural tests of the Phase 13 scripts (I13-2) that tests may
 * execute: check.sh, package.sh, run-experiment.sh (with scripts/lib/manifest_validate.py),
 * archive-evidence.sh, and `sc_redact` / `sc_with_timeout` of scripts/lib/common.sh. Every run is a
 * sandbox copy with recording stubs (P13Support); no AWS, Docker, sbt, Terraform or network.
 */
class P13ScriptsSuite extends FunSuite {
  import InfraSupport.*
  import P13Support.*

  override val munitTimeout = scala.concurrent.duration.Duration(600, "s")

  private def needPython(): Unit =
    assume(
      python311.nonEmpty,
      "no python3 3.11+ on this machine (check.sh and the validator need it)"
    )

  private def needJq(): Unit = assume(realJq.nonEmpty, "no jq on this machine")

  private def assertMarkers(script: String, r: Run): Unit = {
    val p = markerProblems(script, r)
    assert(p.isEmpty, s"marker protocol: ${p.mkString("; ")}\n${r.describe}")
  }

  private def noneOf(sb: Sandbox, stubs: String*): Unit =
    stubs.foreach(s => assertEquals(sb.calls(s), Vector.empty, s"$s was called: ${sb.calls(s)}"))

  // ==============================================================================================
  // check.sh
  // ==============================================================================================

  /** README Phase 13 item 1, gate by gate, and the STEP that implements it. */
  private val professorGates: Vector[(String, String)] = Vector(
    "Validate agent constitution files and JSON configuration" -> "agent-files",
    "Run hook syntax checks" -> "hook-syntax",
    "scalafmt check, sbt Test/compile, sbt test, contract validation" -> "sbt-check",
    "schema validation" -> "manifest-schema",
    "shell syntax checks" -> "shell-syntax",
    "Terraform format" -> "terraform-fmt",
    "Terraform validate" -> "terraform-validate"
  )

  private val tfRoots = Vector(
    "base",
    "foundation",
    "network",
    "identity",
    "storage-it",
    "data",
    "neptune-it",
    "emr-run",
    "neptune",
    "runtime",
    "workflow",
    "observability",
    "loader-host"
  )

  test(
    "check.sh: every README Phase 13 item-1 gate is a STEP; sbt check covers fmt, compile, tests"
  ) {
    val text = readRel("scripts/check.sh")
    professorGates.foreach { case (gate, step) =>
      assert(text.contains(s"sc_step $step "), s"README gate '$gate' has no STEP $step")
    }
    assert(text.contains("gate_run \"$sbt_timeout\" sbt -batch check || rc=$?"))
    // `sbt check` is the definition of done: format checks, Test/compile and markTestRun (which
    // runs the tests first, CLAUDE.md); the alias must keep the format and compile parts.
    val alias = """addCommandAlias\(\s*"check",\s*"([^"]*)"""".r
      .findFirstMatchIn(readRel("build.sbt"))
      .map(_.group(1))
      .getOrElse(fail("build.sbt has no check alias"))
    Vector("scalafmtCheckAll", "scalafmtSbtCheck", "Test/compile", "markTestRun").foreach { t =>
      assert(alias.contains(t), s"the check alias lost $t: $alias")
    }
    // The TF roots of check.sh are exactly the thirteen roots on disk (TerraformSourceSuite),
    // in this order (IN14-4 appended loader-host).
    assert(text.contains(s"readonly TF_ROOTS=(${tfRoots.mkString(" ")})"), "TF_ROOTS changed")
    assertEquals(tfRoots.sorted, InfraSupport.tfRoots.filterNot(_ == "modules").sorted)
    // Terraform runs with every credential variable unset and metadata disabled (H13-10).
    assert(
      text.contains(
        "tf_env=(env -u AWS_PROFILE -u AWS_DEFAULT_PROFILE -u AWS_ACCESS_KEY_ID -u AWS_SECRET_ACCESS_KEY -u AWS_SESSION_TOKEN AWS_EC2_METADATA_DISABLED=true)"
      )
    )
  }

  /** A check.sh sandbox: the copy, a fake agent validator and hooks, the thirteen root folders. */
  private def checkRepo(sb: Sandbox): Path = {
    val repo = repoCopy(sb, Seq("check.sh"))
    write(
      repo.resolve(".claude/hooks/validate-agent-files.sh"),
      "echo 'T13 fake validate-agent-files'\nexit \"${STUB_AGENT_EXIT:-0}\"\n"
    )
    tfRoots.foreach(r => Files.createDirectories(repo.resolve(s"infra/terraform/$r")))
    repo
  }

  private val awsCredentialVars = Map(
    "AWS_PROFILE" -> "t13-must-be-unset",
    "AWS_ACCESS_KEY_ID" -> "t13-not-a-key",
    "AWS_SECRET_ACCESS_KEY" -> "t13-not-a-secret",
    "AWS_SESSION_TOKEN" -> "t13-not-a-token"
  )

  test("check.sh with stubs: every gate runs and passes; Terraform gets no credential variable") {
    needPython(); needJq()
    val sb = sandbox("check-ok", checkTerraform = true)
    val repo = checkRepo(sb)
    val r = runCopy(sb, repo, "check.sh", Nil, awsCredentialVars)
    assertEquals(r.exit, 0, r.describe)
    assertMarkers("check.sh", r)
    Vector(
      "tools",
      "agent-files",
      "hook-syntax",
      "shell-syntax",
      "manifest-schema",
      "sbt-check",
      "terraform-fmt",
      "terraform-validate"
    ).foreach(s =>
      assert(r.lines.exists(_.startsWith(s"STEP $s OK")), s"STEP $s OK\n${r.describe}")
    )
    assert(r.lines.exists(_.startsWith("STEP shellcheck ")), r.describe)
    assertEquals(sb.calls("sbt"), Vector(Vector("-batch", "check")))
    val tf = sb.calls("terraform").map(_.filterNot(_.startsWith("-chdir=")))
    assertEquals(tf.count(_.headOption.contains("fmt")), 1, tf.toString)
    assertEquals(tf.count(_.headOption.contains("init")), tfRoots.size, tf.toString)
    assertEquals(tf.count(_.headOption.contains("validate")), tfRoots.size, tf.toString)
    assertEquals(tfRoots.size, 13)
    // Every root is initialised and validated, by its own -chdir (none skipped, none twice).
    val chdirs = sb
      .calls("terraform")
      .filter(_.exists(a => a == "init" || a == "validate"))
      .flatMap(_.find(_.startsWith("-chdir=")))
      .map(_.stripPrefix("-chdir=").split('/').last)
    assertEquals(chdirs.groupBy(identity).view.mapValues(_.size).toMap, tfRoots.map(_ -> 2).toMap)
    sb.calls("terraform").filter(_.exists(_ == "init")).foreach { c =>
      assert(c.contains("-backend=false") && c.contains("-lockfile=readonly"), show(c))
    }
    // H13-10: fmt, init and validate run with every credential variable unset (the version probe
    // of the tools step configures nothing and is not under that rule).
    val tfEnv = stubAwsEnv(sb, "terraform").filterNot(_._1.startsWith("version"))
    assertEquals(tfEnv.size, 1 + 2 * tfRoots.size, tfEnv.toString)
    tfEnv.foreach { case (args, names) =>
      assert((names intersect awsCredentialVars.keySet).isEmpty, s"terraform $args saw $names")
      assert(names.contains("AWS_EC2_METADATA_DISABLED"), s"terraform $args: metadata not disabled")
    }
    noneOf(sb, "aws", "docker", "curl")
    // The schema gate ran the real validator on the real schema and both examples.
    assert(r.stdout.contains("SCHEMA-OK"), r.describe)
    assertEquals(r.stdout.linesIterator.count(_.startsWith("MANIFEST-OK")), 2, r.describe)
  }

  private val gateFailures: Vector[(String, Map[String, String], String, Int)] = Vector(
    ("sbt check", Map("STUB_SBT_EXIT" -> "1"), "sbt-check", 1),
    (
      "terraform validate of one root",
      Map("STUB_TF_FAIL_ROOT" -> "runtime"),
      "terraform-validate",
      1
    ),
    ("terraform fmt", Map("STUB_TF_FMT_EXIT" -> "3"), "terraform-fmt", 3),
    ("the agent-file validator", Map("STUB_AGENT_EXIT" -> "1"), "agent-files", 1)
  )

  gateFailures.foreach { case (label, env, step, code) =>
    test(s"check.sh exits non-zero when $label fails, and still runs every later gate") {
      needPython(); needJq()
      val sb = sandbox(s"check-fail-${step}", checkTerraform = true)
      val repo = checkRepo(sb)
      val r = runCopy(sb, repo, "check.sh", Nil, env)
      assertEquals(r.exit, code, r.describe)
      assertMarkers("check.sh", r)
      assert(r.lines.exists(_.startsWith(s"STEP $step FAIL exit=$code")), r.describe)
      assert(r.lines.exists(_.startsWith("STEP terraform-validate ")), "later gates skipped")
      assert(r.lines.exists(_.startsWith(s"RESULT check.sh FAIL exit=$code")), r.describe)
      if (step == "terraform-validate") assert(r.stdout.contains("root runtime"), r.describe)
    }
  }

  test("check.sh refuses a Terraform other than 1.17.0 (exit 4) before any gate runs") {
    needPython(); needJq()
    val sb = sandbox("check-tfver", checkTerraform = true)
    val repo = checkRepo(sb)
    val r = runCopy(sb, repo, "check.sh", Nil, Map("STUB_TF_VERSION" -> "1.9.8"))
    assertEquals(r.exit, 4, r.describe)
    assert(r.lines.exists(_.startsWith("STEP tools FAIL exit=4")), r.describe)
    noneOf(sb, "sbt")
    assertEquals(sb.calls("terraform").map(_.headOption), Vector(Some("version")))
  }

  test("check.sh --dry-run runs no sbt, no terraform and no docker (counting stubs)") {
    needPython(); needJq()
    val sb = sandbox("check-dry", checkTerraform = true)
    val repo = checkRepo(sb)
    val r = runCopy(sb, repo, "check.sh", Seq("--dry-run"))
    assertEquals(r.exit, 0, r.describe)
    assertMarkers("check.sh", r)
    noneOf(sb, "sbt", "terraform", "docker", "aws", "curl")
    assert(r.lines.exists(_.startsWith("DRY-RUN: sbt -batch check")), r.describe)
    assert(r.lines.exists(_.startsWith("DRY-RUN: env -u AWS_PROFILE")), r.describe)
    assert(r.stdout.contains("RESULT check.sh OK exit=0 dry-run"), r.describe)
    assert(!r.stdout.contains("SCHEMA-OK"), "the validator ran in a dry run")
  }

  test("check.sh shell-syntax gate in the sandbox sees only sandbox scripts (never the guarded)") {
    // Guard policy: the gate's `bash -n scripts/*.sh` would include deploy.sh, rollback.sh and
    // cleanup.sh in the real repository; the tests therefore run check.sh only in a sandbox copy
    // that does not contain them. This pins that the copy indeed holds none of them.
    val sb = sandbox("check-copy")
    val repo = checkRepo(sb)
    val names = filesUnder(repo.resolve("scripts")).map(_.getFileName.toString).toSet
    Vector("deploy.sh", "rollback.sh", "cleanup.sh").foreach(n => assert(!names.contains(n), n))
  }

  // ==============================================================================================
  // package.sh
  // ==============================================================================================

  private def packageRepo(sb: Sandbox, extraHadoop: Boolean = false): Path = {
    val repo = repoCopy(sb, Seq("package.sh"))
    def m(mod: String, name: String, main: Option[String]): Path =
      jar(
        repo.resolve(s"modules/$mod/target/scala-3.7.4/$name-0.1.0-SNAPSHOT.jar"),
        main,
        s"T13 fixture $mod"
      )
    m("hadoop", "scholarchain-hadoop", Some("scholarchain.hadoop.pipeline.HadoopDriver"))
    m("entity-resolution", "scholarchain-entity-resolution", None)
    m("spark", "scholarchain-spark", Some("scholarchain.spark.GraphRun"))
    m("services", "scholarchain-services", Some("scholarchain.services.Main"))
    if (extraHadoop)
      jar(
        repo.resolve("modules/hadoop/target/scala-3.7.4/scholarchain-hadoop-0.0.9.jar"),
        None,
        "stale"
      )
    repo
  }

  test("package.sh refuses a dirty tree (exit 3) before any build") {
    val sb = sandbox("pkg-dirty")
    val repo = packageRepo(sb)
    val r = runCopy(sb, repo, "package.sh", Nil, Map("STUB_PORCELAIN" -> " M build.sbt"))
    assertEquals(r.exit, 3, r.describe)
    assertMarkers("package.sh", r)
    assert(
      r.lines.exists(_.startsWith("STEP source-tree FAIL exit=3 REFUSED: the source tree is dirty"))
    )
    noneOf(sb, "sbt", "docker", "aws")
  }

  test("package.sh without Docker refuses with exit 4 and the prerequisite message; no build") {
    val sb = sandbox("pkg-nodocker", docker = false)
    val repo = packageRepo(sb)
    val r = runCopy(sb, repo, "package.sh", Nil)
    assertEquals(r.exit, 4, r.describe)
    assertMarkers("package.sh", r)
    assert(
      r.stdout.contains("STEP tools FAIL exit=4 PREREQUISITE: docker is not on PATH"),
      r.describe
    )
    assert(r.stdout.contains("install Docker Desktop"), r.describe)
    assert(r.stdout.contains("this script installs nothing"), r.describe)
    noneOf(sb, "sbt", "aws")
  }

  test("package.sh with an unreachable Docker daemon refuses with exit 4; no build") {
    val sb = sandbox("pkg-daemon")
    val repo = packageRepo(sb)
    val r = runCopy(sb, repo, "package.sh", Nil, Map("STUB_DOCKER_DOWN" -> "1"))
    assertEquals(r.exit, 4, r.describe)
    assert(r.stdout.contains("the Docker daemon is not reachable"), r.describe)
    noneOf(sb, "sbt")
  }

  test("package.sh packages one commit: 40-hex tag, SHA-256 per jar, manifest, never a push") {
    val sb = sandbox("pkg-ok")
    val repo = packageRepo(sb)
    val evidence = sb.root.resolve("evidence/pkg-1")
    Files.createDirectories(evidence.getParent)
    val r = runCopy(sb, repo, "package.sh", Seq("--evidence-dir", evidence.toString))
    assertEquals(r.exit, 0, r.describe)
    assertMarkers("package.sh", r)
    assertEquals(
      sb.calls("sbt"),
      Vector(Vector("-batch", "packageJobs"), Vector("-batch", "dockerLocal"))
    )
    // The image build gets the full 40-hex SHA as its tag (B13-2 interface).
    val tags = sb.logFile("sbt.image-tag").getOrElse("").linesIterator.toVector
    assertEquals(tags.last, HeadSha)
    assert(HeadSha.matches("^[0-9a-f]{40}$"))
    // Docker: daemon check and inspect only; never login, tag or push. No AWS at all.
    val dockerOps = sb.calls("docker").map(_.take(2))
    assertEquals(dockerOps, Vector(Vector("info", "--format"), Vector("image", "inspect")))
    noneOf(sb, "aws")
    assert(!r.all.contains("docker push") && !r.all.contains("docker login"), r.describe)
    val manifest = read(evidence.resolve("package-manifest.txt"))
    assert(manifest.contains(s"commit-sha=$HeadSha\n"), manifest)
    assert(manifest.contains("tree=clean\n"), manifest)
    assert(manifest.contains(s"image tag=scholarchain-services:$HeadSha "), manifest)
    val expected = Vector(
      ("hadoop", "scholarchain-hadoop", "scholarchain.hadoop.pipeline.HadoopDriver"),
      ("entity-resolution", "scholarchain-entity-resolution", "none"),
      ("spark", "scholarchain-spark", "scholarchain.spark.GraphRun"),
      ("services", "scholarchain-services", "scholarchain.services.Main")
    )
    val sums = read(evidence.resolve("SHA256SUMS")).linesIterator.toVector
    expected.foreach { case (mod, name, main) =>
      val rel = s"modules/$mod/target/scala-3.7.4/$name-0.1.0-SNAPSHOT.jar"
      val sha = sha256(repo.resolve(rel))
      val size = Files.size(repo.resolve(rel))
      assert(
        manifest.contains(s"artifact path=$rel sha256=$sha bytes=$size main-class=$main\n"),
        s"no artifact line for $rel\n$manifest"
      )
      assert(sums.contains(s"$sha  $rel"), s"SHA256SUMS lacks $rel")
    }
    assertEquals(sums.size, 4)
    // The ER note names a class that exists (B13-2: the ER jar has no Main-Class).
    assert(manifest.contains("scholarchain.er.ResolveRun"), manifest)
    assert(
      Files.isRegularFile(
        path("modules/entity-resolution/src/main/scala/scholarchain/er/ResolveRun.scala")
      )
    )
    assert(r.lines.exists(_.startsWith("PACKAGE-MANIFEST ")), r.describe)
  }

  test("package.sh refuses a build tagged other than scholarchain-services:<git sha> (exit 1)") {
    val sb = sandbox("pkg-tag")
    val repo = packageRepo(sb)
    val evidence = sb.root.resolve("evidence/pkg-2")
    Files.createDirectories(evidence.getParent)
    val r = runCopy(
      sb,
      repo,
      "package.sh",
      Seq("--evidence-dir", evidence.toString),
      Map("STUB_BUILT_TAG" -> "latest")
    )
    assertEquals(r.exit, 1, r.describe)
    assert(r.stdout.contains("dockerLocal tagged 'scholarchain-services:latest'"), r.describe)
    assert(!Files.exists(evidence), "a manifest was written for a wrong tag")
  }

  test("package.sh refuses two jars of one module (stale build) with exit 1") {
    val sb = sandbox("pkg-stale")
    val repo = packageRepo(sb, extraHadoop = true)
    val evidence = sb.root.resolve("evidence/pkg-3")
    Files.createDirectories(evidence.getParent)
    val r = runCopy(sb, repo, "package.sh", Seq("--evidence-dir", evidence.toString))
    assertEquals(r.exit, 1, r.describe)
    assert(r.stdout.contains("expected exactly one scholarchain-hadoop-*.jar"), r.describe)
  }

  test("package.sh refuses an existing --evidence-dir (exit 2); every run gets a new folder") {
    val sb = sandbox("pkg-exists")
    val repo = packageRepo(sb)
    val evidence = Files.createDirectories(sb.root.resolve("evidence/pkg-4"))
    val r = runCopy(sb, repo, "package.sh", Seq("--evidence-dir", evidence.toString))
    assertEquals(r.exit, 2, r.describe)
    noneOf(sb, "sbt", "docker")
  }

  test("package.sh --dry-run invokes no sbt and no docker; a dirty tree is still exit 3") {
    val sb = sandbox("pkg-dry")
    val repo = packageRepo(sb)
    val clean = runCopy(sb, repo, "package.sh", Seq("--dry-run"))
    assertEquals(clean.exit, 0, clean.describe)
    assertMarkers("package.sh", clean)
    assert(clean.lines.exists(_.startsWith("DRY-RUN: sbt -batch packageJobs")), clean.describe)
    assert(
      clean.lines.exists(
        _.startsWith(s"DRY-RUN: env SCHOLARCHAIN_IMAGE_TAG=$HeadSha sbt -batch dockerLocal")
      ),
      clean.describe
    )
    val dirty = runCopy(sb, repo, "package.sh", Seq("--dry-run"), Map("STUB_PORCELAIN" -> "?? x"))
    assertEquals(dirty.exit, 3, dirty.describe)
    noneOf(sb, "sbt", "docker", "aws", "terraform")
    assert(!Files.exists(repo.resolve("target/package-evidence")), "a dry run wrote evidence")
  }

  // ==============================================================================================
  // sc_redact and sc_with_timeout (scripts/lib/common.sh)
  // ==============================================================================================

  /** A 64-hex value with an embedded 12-digit run (not the fake account) between hex letters. */
  private val sha64WithDigits = "ab987654321098cdef0123456789abcdef0123456789abcdef0123456789abcd"

  test("sc_redact: account IDs redacted in every AWS form; 64-hex, digests and Git SHAs intact") {
    val cases: Vector[(String, String)] = Vector(
      "arn:aws:iam::123456789012:role/x" -> "arn:aws:iam::<account-redacted>:role/x",
      "123456789012.dkr.ecr.us-east-2.amazonaws.com/r:t" ->
        "<account-redacted>.dkr.ecr.us-east-2.amazonaws.com/r:t",
      "\"Account\": \"123456789012\"," -> "\"Account\": \"<account-redacted>\",",
      "123456789012" -> "<account-redacted>",
      "a 123456789012 b 210987654321 c" -> "a <account-redacted> b <account-redacted> c",
      "s3://scholarchain-emr-run-123456789012/x" -> "s3://scholarchain-emr-run-<account-redacted>/x",
      s"PLAN-SHA256 $sha64WithDigits /p" -> s"PLAN-SHA256 $sha64WithDigits /p",
      s"sha256:$sha64WithDigits" -> s"sha256:$sha64WithDigits",
      "123456789012abcdef0123456789abcdef01234567" -> "123456789012abcdef0123456789abcdef01234567",
      "1234567890123" -> "1234567890123",
      "12345678901" -> "12345678901",
      "time=1732800000000 ms" -> "time=1732800000000 ms"
    )
    val sb = sandbox("redact")
    val input = write(sb.root.resolve("redact-in.txt"), cases.map(_._1).mkString("", "\n", "\n"))
    val r = runCommonDriver(sb, s"""sc_redact < "$input"""")
    assertEquals(r.exit, 0, r.describe)
    assertEquals(r.lines, cases.map(_._2), r.describe)
    // A registered secret literal is replaced too, and hex values still survive.
    val r2 = runCommonDriver(
      sb,
      s"""sc_register_secret 't13-secret-value'; printf '%s\\n' 'k=t13-secret-value $sha64WithDigits 123456789012' | sc_redact"""
    )
    assertEquals(r2.lines, Vector(s"k=<secret-redacted> $sha64WithDigits <account-redacted>"))
  }

  test("sc_with_timeout stops a command at its bound (portable watchdog, exit 143)") {
    val sb = sandbox("watchdog")
    val t0 = System.nanoTime()
    val r = runCommonDriver(sb, "rc=0; sc_with_timeout 2 sleep 60 || rc=$?; echo rc=$rc")
    val seconds = (System.nanoTime() - t0) / 1e9
    assertEquals(r.exit, 0, r.describe)
    assert(r.lines.contains("rc=143"), r.describe)
    assert(seconds < 20, s"the watchdog took $seconds s for a 2 s bound")
  }

  // ==============================================================================================
  // run-experiment.sh and scripts/lib/manifest_validate.py
  // ==============================================================================================

  private val KeyVar = "SCHOLARCHAIN_SMOKE_API_KEY"
  private val FakeApiKey = "t13k-not-a-real-key-7Hq2ZpVb"

  private def ql(
      experimentId: String = "exp-t13-query-load",
      title: String = "T13 bounded local load",
      hypothesis: String = "No 5xx at concurrency 2.",
      snapshot: String = "local fixtures (T13)",
      questions: Seq[String] = Seq("How many coauthors does Alice Archer have?"),
      concurrency: Int = 2,
      requests: Int = 6,
      maxConcurrency: Int = 4,
      maxRequests: Int = 40,
      maxMinutes: Int = 10,
      cap: String = "0",
      target: String = "local",
      baseUrl: String = "http://127.0.0.1:59999",
      apiKeyEnv: String = KeyVar,
      estimated: Option[String] = None,
      outputDir: String = "load-tests/runs",
      gitSha: String = HeadSha,
      extraTop: String = "",
      extraParams: String = "",
      namespaces: Seq[String] = Nil,
      logGroups: Seq[String] = Nil,
      environment: String = "local",
      operation: String = "query-load"
  ): String = {
    def js(s: String) = ujson.write(ujson.Str(s))
    def arr(v: Seq[String]) = v.map(js).mkString("[", ", ", "]")
    s"""{
       |  "schemaVersion": "scholarchain-experiment-manifest/v1",
       |  "experimentId": ${js(experimentId)},
       |  "title": ${js(title)},
       |  "hypothesis": ${js(hypothesis)},
       |  "environment": ${js(environment)},
       |  "region": "us-east-2",
       |  "gitSha": ${js(gitSha)},
       |  "datasetSnapshot": ${js(snapshot)},
       |  "operation": ${js(operation)},$extraTop
       |  "parameters": {
       |    "target": ${js(target)},
       |    "baseUrl": ${js(baseUrl)},
       |    "apiKeyEnv": ${js(apiKeyEnv)},
       |    "concurrency": $concurrency,
       |    "requests": $requests,
       |    "requestTimeoutSeconds": 5,
       |    "questions": ${arr(questions)}$extraParams
       |  },
       |  "limits": {
       |    "maxDurationMinutes": $maxMinutes,
       |    "costCapUsd": $cap,${estimated
        .map(e => s"\n    \"estimatedCostUsd\": $e,")
        .getOrElse("")}
       |    "maxConcurrency": $maxConcurrency,
       |    "maxRequests": $maxRequests
       |  },
       |  "metrics": {
       |    "outputDir": ${js(outputDir)},
       |    "cloudwatchNamespaces": ${arr(namespaces)},
       |    "logGroups": ${arr(logGroups)}
       |  }
       |}
       |""".stripMargin
  }

  private def pw(
      maxMinutes: Int = 120,
      cap: String = "3.0",
      clusterId: String = "j-T13STUBCLUSTER",
      stage: String = "hadoop",
      outputPrefix: Option[String] = None
  ): String =
    s"""{
       |  "schemaVersion": "scholarchain-experiment-manifest/v1",
       |  "experimentId": "exp-t13-hadoop",
       |  "title": "T13 pipeline watch",
       |  "hypothesis": "Within the cap.",
       |  "environment": "course",
       |  "region": "us-east-2",
       |  "gitSha": "$HeadSha",
       |  "datasetSnapshot": "dblp-2026-11-01",
       |  "operation": "pipeline-watch",
       |  "parameters": {"stage": "$stage", "clusterId": "$clusterId"${outputPrefix
        .map(p => s""", "outputPrefix": "$p"""")
        .getOrElse("")}},
       |  "limits": {"maxDurationMinutes": $maxMinutes, "costCapUsd": $cap, "maxConcurrency": 1, "maxRequests": 1},
       |  "metrics": {"outputDir": "experiments/runs", "cloudwatchNamespaces": ["AWS/ElasticMapReduce"], "logGroups": []}
       |}
       |""".stripMargin

  private def expRepo(sb: Sandbox): Path =
    repoCopy(sb, Seq("run-experiment.sh", "smoke-test.sh", "run-bounded-pipeline.sh"))

  private def manifestFile(sb: Sandbox, name: String, json: String): Path =
    write(sb.root.resolve(s"manifests/$name.json"), json)

  private def approve(
      repo: Path,
      manifest: Path,
      experimentId: String,
      expires: String = "2099-01-01T00:00:00Z",
      bound: String = "1.00",
      sha: Option[String] = None,
      format: String = "scholarchain-experiment-approval/v1",
      approver: String = "Test Human",
      extra: String = "",
      name: String = "approval-t13.txt"
  ): String = {
    val rel = s"docs/agent-runs/phase-15/$name"
    write(
      repo.resolve(rel),
      s"""format=$format
         |experiment-id=$experimentId
         |manifest-sha256=${sha.getOrElse(sha256(manifest))}
         |approver=$approver
         |expires=$expires
         |cost-bound-usd=$bound
         |$extra""".stripMargin
    )
    rel
  }

  private def runExp(
      sb: Sandbox,
      repo: Path,
      args: Seq[String],
      env: Map[String, String] = Map.empty
  ): Run =
    runCopy(sb, repo, "run-experiment.sh", args, Map(KeyVar -> FakeApiKey) ++ env)

  private def runFolders(repo: Path): Vector[Path] =
    Vector("load-tests", "experiments").flatMap { top =>
      val d = repo.resolve(top)
      if (!Files.isDirectory(d)) Vector.empty else filesUnder(d)
    }

  test(
    "manifest_validate.py: the schema and both examples are valid; unknown keywords fail closed"
  ) {
    needPython()
    val py = python311.get.toString
    val v = path("scripts/lib/manifest_validate.py").toString
    val schema = path("scripts/schemas/experiment-manifest.schema.json")
    val sb = sandbox("validator")
    val ok = runCmd(sb, Vector(py, "-I", v, "--check-schema", schema.toString))
    assertEquals(ok.exit, 0, ok.describe)
    filesUnder(path("scripts/schemas/examples")).foreach { ex =>
      val r = runCmd(sb, Vector(py, "-I", v, schema.toString, ex.toString))
      assertEquals(r.exit, 0, s"$ex\n${r.describe}")
    }
    // A schema keyword the validator does not implement is refused (exit 2), not ignored.
    val text = read(schema)
    Vector(
      "\"format\": \"uri\"",
      "\"oneOf\": []",
      "\"patternProperties\": {}",
      "\"exclusiveMaximum\": 3",
      "\"multipleOf\": 1"
    ).foreach { kw =>
      val bad = write(
        sb.root.resolve(s"schema-${kw.filter(_.isLetter)}.json"),
        text.replaceFirst(
          "\"experimentId\": \\{\"type\": \"string\",",
          java.util.regex.Matcher.quoteReplacement(s"\"experimentId\": {\"type\": \"string\", $kw,")
        )
      )
      assert(read(bad) != text, s"fixture for $kw did not change the schema")
      val r = runCmd(sb, Vector(py, "-I", v, "--check-schema", bad.toString))
      assertEquals(r.exit, 2, s"$kw\n${r.describe}")
      assert(r.stderr.contains("unsupported keyword"), r.describe)
    }
    // A remote $ref is refused as well.
    val remote = write(
      sb.root.resolve("schema-remote-ref.json"),
      text.replace("\"#/$defs/text200\"", "\"https://example.invalid/x.json\"")
    )
    assertEquals(runCmd(sb, Vector(py, "-I", v, "--check-schema", remote.toString)).exit, 2)
  }

  /** Manifests the schema must reject (label, JSON); run-experiment.sh exits 1 for each. */
  private def schemaRejections: Vector[(String, String)] = Vector(
    "an unknown top-level key" -> ql(extraTop = "\n  \"command\": \"rm -rf /\","),
    "an unknown parameter" -> ql(extraParams = ",\n    \"shell\": \"id\""),
    "an unknown operation" -> ql(operation = "shell-exec"),
    "a duplicate key" -> ql(extraTop = "\n  \"operation\": \"smoke-local\","),
    "costCapUsd above 25" -> ql(cap = "26"),
    "a NaN cost cap" -> ql(cap = "NaN"),
    "maxDurationMinutes 0" -> ql(maxMinutes = 0),
    "maxDurationMinutes 241" -> ql(maxMinutes = 241),
    "a short gitSha" -> ql(gitSha = "abc123"),
    "an upper-case experimentId" -> ql(experimentId = "Exp-T13"),
    "an experimentId with a final newline" -> ql(experimentId = "exp-t13\n"),
    "an outputDir with .." -> ql(outputDir = "load-tests/../docs"),
    "an outputDir outside experiments/ and load-tests/" -> ql(outputDir = "docs/agent-runs"),
    "a base URL on another host" -> ql(baseUrl = "http://evil.example:8080"),
    "a base URL with a path" -> ql(baseUrl = "http://127.0.0.1:8080/x"),
    "a title with a newline" -> ql(title = "line one\nline two"),
    "a hypothesis with a control character" -> ql(hypothesis = "bell\u0007"),
    "an empty question list" -> ql(questions = Nil),
    "a region other than us-east-2" -> ql().replace("\"us-east-2\"", "\"us-west-2\""),
    "concurrency 0" -> ql(concurrency = 0),
    "requests above 2000" -> ql(requests = 2001, maxRequests = 2000)
  )

  schemaRejections.foreach { case (label, json) =>
    test(s"run-experiment.sh rejects a manifest with $label (schema, exit 1), runs nothing") {
      needPython(); needJq()
      val sb = sandbox(s"exp-schema-${label.filter(_.isLetterOrDigit).take(30)}")
      val repo = expRepo(sb)
      val m = manifestFile(sb, "bad", json)
      val r = runExp(sb, repo, Seq("--manifest", m.toString))
      assertEquals(r.exit, 1, r.describe)
      assertMarkers("run-experiment.sh", r)
      assert(r.lines.exists(_.startsWith("STEP manifest FAIL exit=1")), r.describe)
      assert(r.all.contains("INVALID ") || r.all.contains("INPUT-ERROR "), r.describe)
      noneOf(sb, "curl", "aws", "git")
      assertEquals(runFolders(repo), Vector.empty)
    }
  }

  test("run-experiment.sh refuses an operation outside the allow-list even if a schema admits it") {
    needPython(); needJq()
    val sb = sandbox("exp-allowlist")
    val repo = expRepo(sb)
    // Defence in depth: a sandbox schema whose enum also admits "shell-exec".
    val schema = repo.resolve("scripts/schemas/experiment-manifest.schema.json")
    val text = read(schema)
    write(schema, text.replace("\"pipeline-watch\"]}", "\"pipeline-watch\", \"shell-exec\"]}"))
    assert(read(schema) != text, "the schema fixture did not change")
    val m = manifestFile(sb, "op", ql(operation = "shell-exec"))
    val r = runExp(sb, repo, Seq("--manifest", m.toString))
    assertEquals(r.exit, 3, r.describe)
    assert(
      r.stdout.contains(
        "STEP limits FAIL exit=3 REFUSED: operation 'shell-exec' is not in the allow-list"
      )
    )
    noneOf(sb, "curl", "aws", "git")
  }

  private val limitRefusals: Vector[(String, String, String)] = Vector(
    (
      "concurrency above maxConcurrency",
      ql(concurrency = 5, maxConcurrency = 4),
      "exceeds limits.maxConcurrency"
    ),
    (
      "requests above maxRequests",
      ql(requests = 41, maxRequests = 40),
      "exceeds limits.maxRequests"
    ),
    (
      "aws query load without an estimate",
      ql(
        target = "aws",
        baseUrl = "https://abc123defg.execute-api.us-east-2.amazonaws.com",
        cap = "1"
      ),
      "needs limits.estimatedCostUsd"
    ),
    (
      "an estimate above the cost cap",
      ql(
        target = "aws",
        baseUrl = "https://abc123defg.execute-api.us-east-2.amazonaws.com",
        cap = "1",
        estimated = Some("1.5")
      ),
      "exceeds limits.costCapUsd"
    ),
    (
      "target local with an aws URL",
      ql(baseUrl = "https://abc123defg.execute-api.us-east-2.amazonaws.com"),
      "does not match parameters.baseUrl"
    ),
    ("pipeline-watch under 10 minutes", pw(maxMinutes = 9), "maxDurationMinutes >= 10"),
    ("pipeline-watch with a zero cost cap", pw(cap = "0"), "costCapUsd >= 0.01")
  )

  limitRefusals.foreach { case (label, json, message) =>
    test(s"run-experiment.sh limits: refuses $label (exit 3) in the plan-only run") {
      needPython(); needJq()
      val sb = sandbox(s"exp-limit-${label.filter(_.isLetterOrDigit).take(30)}")
      val repo = expRepo(sb)
      val m = manifestFile(sb, "lim", json)
      val r = runExp(sb, repo, Seq("--manifest", m.toString))
      assertEquals(r.exit, 3, r.describe)
      assertMarkers("run-experiment.sh", r)
      assert(
        r.lines.exists(l => l.startsWith("STEP limits FAIL exit=3") && l.contains(message)),
        r.describe
      )
      noneOf(sb, "curl", "aws", "git")
    }
  }

  test("run-experiment.sh plan-only: prints SHA-256 and the fixed command, runs nothing") {
    needPython(); needJq()
    val sb = sandbox("exp-plan")
    val repo = expRepo(sb)
    val m = manifestFile(sb, "plan", ql())
    val r = runExp(sb, repo, Seq("--manifest", m.toString))
    assertEquals(r.exit, 0, r.describe)
    assertMarkers("run-experiment.sh", r)
    val sha = sha256(m)
    assert(r.lines.contains(s"MANIFEST-SHA256 $sha ${m.toRealPath()}"), r.describe)
    assert(r.lines.exists(_.startsWith("PLAN-COMMAND: query_load ")), r.describe)
    assert(r.stdout.contains(s"manifest-sha256=$sha"), r.describe)
    assert(r.lines.exists(_.startsWith("PLAN-BOUND 600s ")), r.describe)
    assert(r.stdout.contains("STEP plan-only SKIP plan-only"), r.describe)
    noneOf(sb, "curl", "aws", "git")
    assertEquals(runFolders(repo), Vector.empty)
    // pipeline-watch: the delegated command is fixed and carries the cost cap and duration.
    val p = manifestFile(sb, "pw", pw())
    val r2 = runExp(sb, repo, Seq("--manifest", p.toString))
    assertEquals(r2.exit, 0, r2.describe)
    val cmd = r2.lines.find(_.startsWith("PLAN-COMMAND: ")).getOrElse(fail(r2.describe))
    Vector(
      "/scripts/run-bounded-pipeline.sh --stage hadoop --cluster-id j-T13STUBCLUSTER --environment course",
      "--cost-cap-usd 3.00 --max-duration-minutes 120",
      "--record-file "
    ).foreach(f => assert(cmd.contains(f), s"'$f' missing in $cmd"))
    noneOf(sb, "curl", "aws", "git")
  }

  test("run-experiment.sh: no manifest field reaches a shell (injection in every string field)") {
    needPython(); needJq()
    val sb = sandbox("exp-inject")
    val repo = expRepo(sb)
    // Relative to the working directory of every run (the sandbox root); short enough for text200.
    val pwned = "pwned"
    def payload(n: Int) =
      s"""x$$(touch $pwned-$n)`touch $pwned-b$n`;touch $pwned-c$n|touch $pwned-d$n&&touch $pwned-e$n'"\\$${HOME}"""
    // Free-text fields accept the payload and must carry it as data only.
    val accepted = ql(
      title = payload(1),
      hypothesis = payload(2),
      snapshot = payload(3),
      questions = Seq(payload(4), payload(5)),
      requests = 2,
      concurrency = 1
    )
    val m = manifestFile(sb, "inject", accepted)
    val plan = runExp(sb, repo, Seq("--manifest", m.toString))
    assertEquals(plan.exit, 0, plan.describe)
    val approval = approve(repo, m, "exp-t13-query-load", bound = "0")
    val dry = runExp(
      sb,
      repo,
      Seq("--manifest", m.toString, "--execute", "--approval-file", approval, "--dry-run")
    )
    assertEquals(dry.exit, 0, dry.describe)
    val exec =
      runExp(sb, repo, Seq("--manifest", m.toString, "--execute", "--approval-file", approval))
    assertEquals(exec.exit, 0, exec.describe)
    val leaked = filesUnder(sb.root).filter(_.getFileName.toString.startsWith("pwned"))
    assertEquals(leaked, Vector.empty, "a manifest string was executed")
    // The record holds the snapshot text literally (provenance), never evaluated.
    val record =
      runFolders(repo).find(_.getFileName.toString == "run-record.txt").getOrElse(fail("no record"))
    assert(read(record).contains(s"dataset-snapshot=${payload(3)}"), read(record))
    // The questions reached the server as JSON data (jq --arg), byte for byte.
    val bodies = runFolders(repo).filter(_.getFileName.toString.startsWith("question-"))
    assertEquals(
      bodies.map(p => ujson.read(read(p))("question").str).toSet,
      Set(payload(4), payload(5))
    )
    // Pattern-restricted string fields refuse the payload at the schema (exit 1).
    Vector(
      "experimentId" -> ql(experimentId = payload(6)),
      "environment" -> ql(environment = payload(7)),
      "gitSha" -> ql(gitSha = payload(8)),
      "baseUrl" -> ql(baseUrl = s"http://127.0.0.1:8080$$(touch $pwned-9)"),
      "apiKeyEnv" -> ql(apiKeyEnv = s"A[$$(touch $pwned-10)]"),
      "target" -> ql(target = payload(11)),
      "outputDir" -> ql(outputDir = s"load-tests/$$(touch $pwned-12)"),
      "cloudwatchNamespaces" -> ql(namespaces = Seq(payload(13))),
      "logGroups" -> ql(logGroups = Seq(payload(14))),
      "operation" -> ql(operation = payload(15))
    ).foreach { case (field, json) =>
      val f = manifestFile(sb, s"inject-$field", json)
      val r = runExp(sb, repo, Seq("--manifest", f.toString))
      assertEquals(r.exit, 1, s"$field\n${r.describe}")
    }
    val pipelineFields = Vector(
      "clusterId" -> pw(clusterId = payload(16)),
      "stage" -> pw(stage = payload(17)),
      "outputPrefix" -> pw(outputPrefix = Some(s"output/$$(touch $pwned-18)"))
    )
    pipelineFields.foreach { case (field, json) =>
      val f = manifestFile(sb, s"inject-$field", json)
      val r = runExp(sb, repo, Seq("--manifest", f.toString))
      assertEquals(r.exit, 1, s"$field\n${r.describe}")
    }
    assertEquals(
      filesUnder(sb.root).filter(_.getFileName.toString.startsWith("pwned")),
      Vector.empty
    )
    writable(repo)
  }

  /** Approval refusals: (label, approval writer, expected exit, message). */
  private def approvalCases(repo: Path, m: Path): Vector[(String, () => String, Int, String)] = {
    val id = "exp-t13-query-load"
    Vector(
      (
        "an expired approval",
        () => approve(repo, m, id, expires = "2020-01-01T00:00:00Z"),
        3,
        "expired"
      ),
      (
        "a different manifest SHA-256",
        () => approve(repo, m, id, sha = Some("0" * 64)),
        3,
        "names manifest-sha256"
      ),
      ("another experiment", () => approve(repo, m, "exp-other"), 3, "is for experiment"),
      ("a wrong format line", () => approve(repo, m, id, format = "v0"), 3, "approval format"),
      (
        "a cost bound below the cap",
        () => approve(repo, m, id, bound = "0.50"),
        3,
        "exceeds the approved cost bound"
      ),
      ("a non-name approver", () => approve(repo, m, id, approver = "$(id)"), 3, "is not a name"),
      (
        "a date that is not UTC Z",
        () => approve(repo, m, id, expires = "2099-01-01"),
        3,
        "is not YYYY-MM-DDTHH:MM:SSZ"
      ),
      (
        "a duplicated field",
        () => approve(repo, m, id, extra = "manifest-sha256=" + sha256(m) + "\n"),
        3,
        "exactly one 'manifest-sha256=' line"
      ),
      (
        "a missing field",
        () => {
          val rel = "docs/agent-runs/phase-15/approval-nofield.txt"
          write(
            repo.resolve(rel),
            s"format=scholarchain-experiment-approval/v1\nexperiment-id=$id\n"
          )
          rel
        },
        3,
        "existence alone is not an approval"
      ),
      (
        "a missing approval file",
        () => "docs/agent-runs/phase-15/no-such-approval.txt",
        2,
        "must name an existing"
      )
    )
  }

  test("run-experiment.sh --execute refuses every approval that is missing, expired or not bound") {
    needPython(); needJq()
    val sb = sandbox("exp-approval")
    val repo = expRepo(sb)
    val m = manifestFile(sb, "appr", ql(cap = "1.00"))
    val noFile = runExp(sb, repo, Seq("--manifest", m.toString, "--execute"))
    assertEquals(noFile.exit, 2, noFile.describe)
    assert(noFile.stderr.contains("--execute needs --approval-file"), noFile.describe)
    approvalCases(repo, m).foreach { case (label, mk, code, message) =>
      val rel = mk()
      val r = runExp(sb, repo, Seq("--manifest", m.toString, "--execute", "--approval-file", rel))
      assertEquals(r.exit, code, s"$label\n${r.describe}")
      assert(r.all.contains(message), s"$label: no '$message'\n${r.describe}")
      assertMarkers("run-experiment.sh", r)
      if (rel.startsWith("docs/agent-runs/phase-15/approval-t13")) Files.delete(repo.resolve(rel))
    }
    noneOf(sb, "curl", "aws")
    assertEquals(sb.calls("git"), Vector.empty, "the tree was inspected before the approval held")
    assertEquals(runFolders(repo), Vector.empty)
    // A manifest changed after approval voids it (its SHA-256 changes).
    val rel = approve(repo, m, "exp-t13-query-load")
    write(m, read(m).replace("\"requests\": 6", "\"requests\": 7"))
    val changed =
      runExp(sb, repo, Seq("--manifest", m.toString, "--execute", "--approval-file", rel))
    assertEquals(changed.exit, 3, changed.describe)
    assert(changed.stdout.contains("changed since approval?"), changed.describe)
  }

  test("run-experiment.sh --execute refuses a dirty tree and a manifest gitSha that is not HEAD") {
    needPython(); needJq()
    val sb = sandbox("exp-tree")
    val repo = expRepo(sb)
    val m = manifestFile(sb, "tree", ql())
    val rel = approve(repo, m, "exp-t13-query-load", bound = "0")
    val args = Seq("--manifest", m.toString, "--execute", "--approval-file", rel)
    val dirty = runExp(sb, repo, args, Map("STUB_PORCELAIN" -> " M x"))
    assertEquals(dirty.exit, 3, dirty.describe)
    assert(dirty.stdout.contains("STEP source-tree FAIL exit=3 REFUSED: the source tree is dirty"))
    val other = runExp(sb, repo, args, Map("STUB_GIT_SHA" -> ("a" * 40)))
    assertEquals(other.exit, 3, other.describe)
    assert(other.stdout.contains(s"manifest gitSha $HeadSha is not HEAD"), other.describe)
    noneOf(sb, "curl", "aws")
    assertEquals(runFolders(repo), Vector.empty)
  }

  test("run-experiment.sh executes an approved query load: raw rows, summary, read-only record") {
    needPython(); needJq()
    val sb = sandbox("exp-exec")
    val repo = expRepo(sb)
    val m = manifestFile(
      sb,
      "exec",
      ql(
        namespaces = Seq("ScholarChain/Services"),
        logGroups = Seq("/scholarchain/course/query-api")
      )
    )
    val rel = approve(repo, m, "exp-t13-query-load", bound = "0")
    val r = runExp(sb, repo, Seq("--manifest", m.toString, "--execute", "--approval-file", rel))
    assertEquals(r.exit, 0, r.describe)
    assertMarkers("run-experiment.sh", r)
    // Exactly `requests` POSTs, each with the key on standard input only.
    // Counted from curl's standard input log (one atomic line per request; the two workers can
    // interleave the multi-write argument log).
    val stdinLines = sb.logFile("curl.stdin").getOrElse("").linesIterator.toVector
    assertEquals(stdinLines.size, 6, stdinLines.toString)
    stdinLines.foreach(l => assertEquals(l, s"Authorization: Bearer $FakeApiKey"))
    assert(!r.all.contains(FakeApiKey), "the API key was printed")
    sb.calls("curl").flatten.foreach(a => assert(!a.contains(FakeApiKey), "key in curl arguments"))
    assert(sb.logFile("curl.stdin").getOrElse("").contains(s"Bearer $FakeApiKey"))
    val files = runFolders(repo)
    val dir = files
      .find(_.getFileName.toString == "run-record.txt")
      .map(_.getParent)
      .getOrElse(fail("no run folder"))
    assert(
      repo.relativize(dir).toString.matches("""load-tests/runs/exp-t13-query-load-\d{8}T\d{6}Z"""),
      dir.toString
    )
    val csv = read(dir.resolve("requests.csv")).linesIterator.toVector
    assertEquals(
      csv.head,
      "worker,sequence,start_epoch_s,http_status,time_total_s,time_starttransfer_s,trace_id"
    )
    assertEquals(csv.size, 7, csv.mkString("\n"))
    csv.tail.foreach(l =>
      assert(l.matches("""[01],[0-5],\d+,200,0\.010,0\.005,run1:[0-9a-f-]{36}"""), l)
    )
    assertEquals(csv.tail.map(_.split(",")(1).toInt).sorted, (0 until 6).toVector)
    val summary = read(dir.resolve("summary.txt"))
    assert(summary.startsWith("requests=6 ok_2xx=6\n"), summary)
    assert(summary.contains("status_200=6") && summary.contains("p95_total_s=0.010"), summary)
    val record = read(dir.resolve("run-record.txt"))
    Vector(
      "format=scholarchain-experiment-run-record/v1",
      "experiment-id=exp-t13-query-load",
      s"manifest-sha256=${sha256(m)}",
      s"approval-file=$rel approver=Test Human expires=2099-01-01T00:00:00Z cost-bound-usd=0",
      s"commit-sha=$HeadSha tree=clean",
      "region=us-east-2 environment=local",
      "dataset-snapshot=local fixtures (T13)",
      "operation=query-load",
      "limits max-duration-minutes=10 cost-cap-usd=0 max-concurrency=4 max-requests=40",
      "metrics cloudwatch-namespace=ScholarChain/Services window=",
      "metrics log-group=/scholarchain/course/query-api window="
    ).foreach(f => assert(record.contains(f), s"record lacks '$f'\n$record"))
    assert(
      """start=\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ end=\S+Z exit-status=0 dry-run=0""".r
        .findFirstIn(record)
        .nonEmpty,
      record
    )
    // Raw results are immutable: no file of the run folder is writable.
    filesUnder(dir).foreach { f =>
      val perms = Files.getPosixFilePermissions(f).asScala
      assert(
        !perms.exists(p =>
          p == PosixFilePermission.OWNER_WRITE || p == PosixFilePermission.GROUP_WRITE || p == PosixFilePermission.OTHERS_WRITE
        ),
        s"$f is writable: $perms"
      )
    }
    writable(repo)
  }

  test("run-experiment.sh records a failing run too (non-2xx), exit 1, record kept") {
    needPython(); needJq()
    val sb = sandbox("exp-fail")
    val repo = expRepo(sb)
    val m = manifestFile(sb, "fail", ql(requests = 2, concurrency = 1))
    val rel = approve(repo, m, "exp-t13-query-load", bound = "0")
    // A reflecting server answers 500: the load is recorded, the run fails.
    val r = runExp(
      sb,
      repo,
      Seq("--manifest", m.toString, "--execute", "--approval-file", rel),
      Map("STUB_CURL_MODE" -> "reflect")
    )
    assertEquals(r.exit, 1, r.describe)
    assertMarkers("run-experiment.sh", r)
    val record =
      runFolders(repo).find(_.getFileName.toString == "run-record.txt").getOrElse(fail("no record"))
    assert(read(record).contains("exit-status=1"), read(record))
    assert(!r.all.contains(FakeApiKey), "the reflected key was printed")
    runFolders(repo).foreach(f => assert(!read(f).contains(FakeApiKey), s"key stored in $f"))
    writable(repo)
  }

  test("run-experiment.sh: the time bound is limits.maxDurationMinutes through the watchdog") {
    val text = readRel("scripts/run-experiment.sh")
    assert(text.contains("timeout_s=$((max_min * 60))"))
    val execs = codeLines(text).map(_._2).filter(_.contains("sc_with_timeout"))
    assert(execs.nonEmpty)
    execs.foreach(l => assert(l.contains("sc_with_timeout \"$timeout_s\""), l))
    assert(text.contains("if [ \"$rc\" = \"143\" ] || [ \"$rc\" = \"137\" ]; then sc_fail 6"))
    // No eval, no source of a manifest value, no indirect expansion other than the key variable
    // (whose name the schema restricts to ^[A-Z_][A-Z0-9_]{0,63}$).
    val code = codeLines(text).map(_._2)
    assertEquals(
      code.filter(_.matches("""^\s*(eval|source|\.)\s.*""")).filterNot(_.contains("lib/common.sh")),
      Vector.empty
    )
    assertEquals(code.filter(_.contains("${!")).map(_.trim), Vector("api_key=\"${!key_env-}\""))
  }

  // ==============================================================================================
  // archive-evidence.sh
  // ==============================================================================================

  private val Acct = FakeAccount

  private def archRepo(sb: Sandbox): Path = repoCopy(sb, Seq("archive-evidence.sh"))

  private def runArch(sb: Sandbox, repo: Path, args: Seq[String]): Run =
    runCopy(sb, repo, "archive-evidence.sh", args)

  test("archive-evidence.sh: account IDs redacted, checksums intact, private plan files skipped") {
    val sb = sandbox("arch-ok")
    val repo = archRepo(sb)
    val src = Files.createDirectories(sb.root.resolve("src"))
    val dest = Files.createDirectories(sb.root.resolve("dest"))
    val deploy = write(
      src.resolve("deploy-record.txt"),
      s"DEPLOYED query-api task-definition=arn:aws:ecs:us-east-2:$Acct:task-definition/x:7 image-digest=sha256:$sha64WithDigits\n"
    )
    val runRec = write(
      src.resolve("run-manifest.json"),
      s"""{"bucket":"scholarchain-emr-run-$Acct","sha256":"$sha64WithDigits"}""" + "\n"
    )
    val metrics = write(src.resolve("metrics.csv"), s"t,v\n2026-11-28T00:00:00Z,0.5\n")
    val plans = Files.createDirectories(sb.root.resolve("plans"))
    write(
      plans.resolve("runtime-20261128T000000Z.tfplan.sha256"),
      s"$sha64WithDigits  runtime.tfplan\n"
    )
    write(
      plans.resolve("runtime-20261128T000000Z.plan-record.redacted.txt"),
      s"target-account=<account-redacted>\nplan-sha256=$sha64WithDigits\n"
    )
    write(plans.resolve("runtime-20261128T000000Z.plan-record.txt"), s"target-account=$Acct\n")
    write(plans.resolve("runtime-20261128T000000Z.plan.txt"), s"arn:aws:iam::$Acct:role/x\n")
    write(plans.resolve("runtime-20261128T000000Z.tfplan"), "binary-ish plan\n")
    val pkg = Files.createDirectories(sb.root.resolve("pkg"))
    write(pkg.resolve("package-manifest.txt"), s"commit-sha=$HeadSha\n")
    write(pkg.resolve("SHA256SUMS"), s"$sha64WithDigits  modules/x.jar\n")
    val r = runArch(
      sb,
      repo,
      Seq(
        "--dest-root",
        dest.toString,
        "--label",
        "t13",
        "--deploy-record",
        deploy.toString,
        "--run-record",
        runRec.toString,
        "--metrics-file",
        metrics.toString,
        "--plans-dir",
        plans.toString,
        "--package-dir",
        pkg.toString
      )
    )
    assertEquals(r.exit, 0, r.describe)
    assertMarkers("archive-evidence.sh", r)
    noneOf(sb, "aws")
    val outs = Files.list(dest).iterator().asScala.toVector
    assertEquals(outs.size, 1)
    val out = outs.head
    assert(
      out.getFileName.toString.matches(s"""evidence-\\d{8}T\\d{6}Z-${HeadSha.take(12)}-t13"""),
      out.toString
    )
    val archived = filesUnder(out).map(p => out.relativize(p).toString).toSet
    assertEquals(
      archived,
      Set(
        "ARCHIVE.txt",
        "MANIFEST.sha256",
        "sources/deploy/deploy-record.txt",
        "sources/runs/run-manifest.json",
        "sources/metrics/metrics.csv",
        "sources/plans/runtime-20261128T000000Z.tfplan.sha256",
        "sources/plans/runtime-20261128T000000Z.plan-record.redacted.txt",
        "sources/package/package-manifest.txt",
        "sources/package/SHA256SUMS"
      )
    )
    filesUnder(out).foreach { f =>
      val t = read(f)
      assert(!t.contains(Acct), s"account ID in $f")
    }
    assert(
      read(out.resolve("sources/deploy/deploy-record.txt")).contains(s"sha256:$sha64WithDigits")
    )
    assert(read(out.resolve("sources/deploy/deploy-record.txt")).contains(":<account-redacted>:"))
    assert(
      read(out.resolve("sources/plans/runtime-20261128T000000Z.tfplan.sha256"))
        .startsWith(sha64WithDigits)
    )
    // MANIFEST.sha256 is the SHA-256 of every archived file.
    read(out.resolve("MANIFEST.sha256")).linesIterator.foreach { l =>
      val Array(sha, rel) = l.split("  ", 2)
      assertEquals(sha256(out.resolve(rel)), sha, rel)
    }
    val archive = read(out.resolve("ARCHIVE.txt"))
    assert(
      archive.contains(s"commit-sha=$HeadSha\n") && archive.contains("region=us-east-2\n"),
      archive
    )
    assert(archive.contains("source kind=deploy from=<external>/deploy-record.txt"), archive)
    writable(out)
  }

  test("archive-evidence.sh refuses forbidden names and secret-looking content (exit 3)") {
    val sb = sandbox("arch-refuse")
    val repo = archRepo(sb)
    val src = Files.createDirectories(sb.root.resolve("src"))
    val dest = Files.createDirectories(sb.root.resolve("dest"))
    val cases: Vector[(String, String)] = Vector(
      "runtime.tfplan" -> "plan",
      "runtime-1.plan.txt" -> "plan text",
      "runtime-1.plan-record.txt" -> s"target-account=$Acct",
      "aws-credentials-copy.txt" -> "x",
      "server.pem" -> "x",
      "notes-akia.txt" -> ("key AKIA" + "ABCDEFGHIJKLMNOP"),
      "notes-bearer.txt" -> "Authorization: Bearer t13secretvalue",
      "notes-secret.txt" -> "aws_secret_access_key = x",
      "notes-pk.txt" -> ("-----BEGIN RSA " + "PRIVATE KEY-----\nabc\n")
    )
    cases.foreach { case (name, content) =>
      val f = write(src.resolve(name), content + "\n")
      val r = runArch(sb, repo, Seq("--dest-root", dest.toString, "--run-record", f.toString))
      assertEquals(r.exit, 3, s"$name\n${r.describe}")
      assert(r.stdout.contains("REFUSED-SOURCE "), r.describe)
      assert(!r.all.contains("t13secretvalue") && !r.all.contains("ABCDEFGHIJKLMNOP"), r.describe)
    }
    val bin = src.resolve("blob.dat")
    Files.write(bin, Array[Byte](0, 1, 2, 3, 0, 9))
    val rb = runArch(sb, repo, Seq("--dest-root", dest.toString, "--run-record", bin.toString))
    assertEquals(rb.exit, 3, rb.describe)
    assertEquals(Files.list(dest).count(), 0L, "a refused archive left a folder")
    noneOf(sb, "aws")
  }

  test(
    "archive-evidence.sh refuses a symlink that renames a private plan file (name check bypass)"
  ) {
    val sb = sandbox("arch-symlink")
    val repo = archRepo(sb)
    val priv = Files.createDirectories(sb.root.resolve("private-plans"))
    val src = Files.createDirectories(sb.root.resolve("src"))
    val dest = Files.createDirectories(sb.root.resolve("dest"))
    // Plan text holds the full plan (H13-3: never archived); a benign-looking link points at it.
    val planText = write(
      priv.resolve("runtime-20261128T000000Z.plan.txt"),
      "  # aws_iam_role.task will be updated\n"
    )
    val link = Files.createSymbolicLink(src.resolve("summary.txt"), planText)
    val r = runArch(sb, repo, Seq("--dest-root", dest.toString, "--run-record", link.toString))
    assertEquals(r.exit, 3, s"a symlink to a .plan.txt was archived (H13-3)\n${r.describe}")
    writable(dest)
  }

  test("archive-evidence.sh never uploads: S3 destination validated, printed, approval required") {
    val sb = sandbox("arch-s3")
    val repo = archRepo(sb)
    val src = Files.createDirectories(sb.root.resolve("src"))
    val f = write(src.resolve("release.txt"), "release r1\n")
    def dest() = Files.createTempDirectory(sb.root, "dest")
    val good = "s3://scholarchain-course-evidence/phase-13/"
    val printed = runArch(
      sb,
      repo,
      Seq("--dest-root", dest().toString, "--release-file", f.toString, "--s3-destination", good)
    )
    assertEquals(printed.exit, 0, printed.describe)
    assert(
      printed.lines.contains(s"S3-DESTINATION $good (validated; not uploaded)"),
      printed.describe
    )
    Vector(
      "s3://Bad_Bucket/x/",
      "s3://scholarchain-course-evidence/a/../b/",
      "s3://scholarchain-course-evidence/x",
      "https://x/y/"
    )
      .foreach { d =>
        val r = runArch(
          sb,
          repo,
          Seq("--dest-root", dest().toString, "--release-file", f.toString, "--s3-destination", d)
        )
        assertEquals(r.exit, 2, s"$d\n${r.describe}")
      }
    val noApproval = runArch(
      sb,
      repo,
      Seq(
        "--dest-root",
        dest().toString,
        "--release-file",
        f.toString,
        "--s3-destination",
        good,
        "--upload-approved"
      )
    )
    assertEquals(noApproval.exit, 3, noApproval.describe)
    write(
      repo.resolve("docs/agent-runs/phase-13/upload-other.md"),
      "approved: s3://other-bucket/x/\n"
    )
    val wrong = runArch(
      sb,
      repo,
      Seq(
        "--dest-root",
        dest().toString,
        "--release-file",
        f.toString,
        "--s3-destination",
        good,
        "--upload-approved",
        "--approval-file",
        "docs/agent-runs/phase-13/upload-other.md"
      )
    )
    assertEquals(wrong.exit, 3, wrong.describe)
    write(repo.resolve("docs/agent-runs/phase-13/upload-ok.md"), s"approved upload to $good\n")
    val ok = runArch(
      sb,
      repo,
      Seq(
        "--dest-root",
        dest().toString,
        "--release-file",
        f.toString,
        "--s3-destination",
        good,
        "--upload-approved",
        "--approval-file",
        "docs/agent-runs/phase-13/upload-ok.md"
      )
    )
    assertEquals(ok.exit, 0, ok.describe)
    assert(ok.lines.exists(_.startsWith("DRY-RUN: aws s3 cp ")), ok.describe)
    assert(
      ok.lines.contains(
        "UPLOAD-NOT-PERFORMED (an actual upload needs a separately approved change of this script)"
      )
    )
    noneOf(sb, "aws")
    writable(sb.root)
  }

  test("archive-evidence.sh --dry-run writes nothing; a missing --dest-root is a usage error") {
    val sb = sandbox("arch-dry")
    val repo = archRepo(sb)
    val f = write(sb.root.resolve("src/release.txt"), "r\n")
    val dest = Files.createDirectories(sb.root.resolve("dest"))
    val r = runArch(
      sb,
      repo,
      Seq("--dest-root", dest.toString, "--release-file", f.toString, "--dry-run")
    )
    assertEquals(r.exit, 0, r.describe)
    assertEquals(Files.list(dest).count(), 0L)
    val missing = runArch(
      sb,
      repo,
      Seq("--dest-root", sb.root.resolve("nope").toString, "--release-file", f.toString)
    )
    assertEquals(missing.exit, 2, missing.describe)
    noneOf(sb, "aws")
  }

  // ==============================================================================================
  // Executable bits (T13-1 item 8)
  // ==============================================================================================

  /**
   * Every script under scripts/ (not scripts/lib/) is executable, in the work tree and in the Git
   * index. Expected to FAIL until the human runs `chmod +x` on check.sh, package.sh,
   * run-experiment.sh and archive-evidence.sh (I13-2 manual action; T13-1 item 8).
   */
  test("every scripts/*.sh is executable on disk (README: scripts are run directly)") {
    val s = Files.list(path("scripts"))
    val scripts =
      try s.iterator().asScala.filter(p => p.getFileName.toString.endsWith(".sh")).toVector
      finally s.close()
    assert(scripts.size >= 13, scripts.toString)
    val notExec = scripts.filterNot(p => Files.isExecutable(p)).map(_.getFileName.toString).sorted
    assertEquals(
      notExec,
      Vector.empty[String],
      "human action: chmod +x " + notExec.map("scripts/" + _).mkString(" ")
    )
  }
}
