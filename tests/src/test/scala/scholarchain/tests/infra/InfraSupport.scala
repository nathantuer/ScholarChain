package scholarchain.tests.infra

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.attribute.PosixFilePermissions
import java.nio.file.{Files, Path, Paths}
import java.util.concurrent.TimeUnit

import scala.jdk.CollectionConverters.*

/**
 * Shared helpers of the T12-1 infrastructure and script safety suites (work order T12-1, Phase 12;
 * decisions H12-D and O12-3 in docs/agent-runs/phase-12/decision-register.md).
 *
 * Scripts are run only as `bash <script>` with a fake PATH whose first directory holds recording
 * stubs of aws, terraform, curl, git, docker and jq. The child environment is built from scratch:
 * no AWS_* variable is inherited, AWS_CONFIG_FILE and AWS_SHARED_CREDENTIALS_FILE name files that
 * do not exist inside the per-test sandbox, and instance metadata is disabled. No stub opens a
 * network connection. scripts/deploy.sh, scripts/rollback.sh and scripts/cleanup.sh are never
 * executed (guard policy, T12-1 amendment); they are read as text only.
 */
object InfraSupport {

  lazy val repoRoot: Path = {
    val start = Paths.get(System.getProperty("user.dir")).toAbsolutePath.normalize
    Iterator
      .iterate(start)(_.getParent)
      .takeWhile(_ != null)
      .find { d =>
        Files.isRegularFile(d.resolve("build.sbt")) &&
        Files.isDirectory(d.resolve("scripts")) &&
        Files.isDirectory(d.resolve("infra").resolve("terraform"))
      }
      .getOrElse(sys.error(s"repository root not found above $start"))
  }

  def path(relative: String): Path = repoRoot.resolve(relative)

  def read(p: Path): String = new String(Files.readAllBytes(p), StandardCharsets.UTF_8)

  def readRel(relative: String): String = read(path(relative))

  def write(p: Path, content: String): Path = {
    Files.createDirectories(p.getParent)
    Files.write(p, content.getBytes(StandardCharsets.UTF_8))
    p
  }

  /** Lines that are not blank and not full-line comments (`#` first after indentation). */
  def codeLines(text: String): Vector[(Int, String)] =
    text.linesIterator.zipWithIndex
      .map { case (l, i) => (i + 1, l) }
      .filter { case (_, l) =>
        val t = l.trim
        t.nonEmpty && !t.startsWith("#")
      }
      .toVector

  // --------------------------------------------------------------------------------------------
  // bash 4 or later (scripts/lib/common.sh refuses older bash)
  // --------------------------------------------------------------------------------------------

  private def bashMajor(b: Path): Option[Int] =
    if (!Files.isExecutable(b)) None
    else {
      val pb = new ProcessBuilder(b.toString, "-c", "echo ${BASH_VERSINFO[0]}")
      pb.environment().clear()
      pb.environment().put("PATH", "/usr/bin:/bin")
      pb.redirectErrorStream(true)
      val p = pb.start()
      val out = new String(p.getInputStream.readAllBytes(), StandardCharsets.UTF_8).trim
      if (p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0) out.toIntOption else None
    }

  /** The first bash of major version 4 or later among the usual locations and the JVM's PATH. */
  lazy val bash4: Path = {
    val fixed =
      Vector("/opt/homebrew/bin/bash", "/usr/local/bin/bash", "/bin/bash", "/usr/bin/bash")
    val fromPath = Option(System.getenv("PATH")).toVector
      .flatMap(_.split(File.pathSeparator).toVector)
      .filter(_.nonEmpty)
      .map(d => s"$d/bash")
    (fixed ++ fromPath).distinct
      .map(Paths.get(_))
      .find(b => bashMajor(b).exists(_ >= 4))
      .getOrElse(
        sys.error(
          "no bash 4 or later found; scripts/lib/common.sh requires it (tried " +
            (fixed ++ fromPath).distinct.mkString(", ") + ")"
        )
      )
  }

  /** A real jq for the recording jq stub to pass through to (smoke-test.sh parses JSON with it). */
  lazy val realJq: Option[Path] =
    Vector("/usr/bin/jq", "/opt/homebrew/bin/jq", "/usr/local/bin/jq", "/bin/jq")
      .map(Paths.get(_))
      .find(Files.isExecutable(_))

  // --------------------------------------------------------------------------------------------
  // Sandbox with recording stubs
  // --------------------------------------------------------------------------------------------

  /** Field separator between recorded arguments (ASCII unit separator). */
  val ArgSep: Char = '\u001f'

  /** The fake 12-digit account every aws stub answer carries; it must always be redacted. */
  val FakeAccount = "123456789012"

  final case class Sandbox(root: Path) {
    val bin: Path = root.resolve("bin")
    val logs: Path = root.resolve("logs")
    val tmp: Path = root.resolve("tmp")
    val home: Path = root.resolve("home")

    /** Every recorded call of one stub: one Vector of arguments per invocation. */
    def calls(stub: String): Vector[Vector[String]] = {
      val f = logs.resolve(s"$stub.calls")
      if (!Files.exists(f)) Vector.empty
      else
        read(f).split('\n').toVector.filter(_.nonEmpty).map { line =>
          line.split(ArgSep).toVector.filter(_.nonEmpty)
        }
    }

    def allCalls: Map[String, Vector[Vector[String]]] =
      Vector("aws", "terraform", "curl", "git", "docker", "jq", "sbt")
        .map(s => s -> calls(s))
        .toMap

    def logFile(name: String): Option[String] = {
      val f = logs.resolve(name)
      if (Files.exists(f)) Some(read(f)) else None
    }
  }

  private val recordPrelude: String =
    """#!/bin/sh
      |# T12-1 test stub (tests/**): records its arguments; never opens a network connection.
      |__log="${STUB_LOG_DIR:?STUB_LOG_DIR unset}/__NAME__.calls"
      |{ for __a in "$@"; do printf '%s\037' "$__a"; done; printf '\n'; } >> "$__log"
      |env | sed -n 's/^\(AWS_[A-Za-z0-9_]*\)=.*/\1/p' | sort -u >> "${STUB_LOG_DIR}/aws-env-names.txt"
      |""".stripMargin

  private def stub(name: String, body: String): String =
    recordPrelude.replace("__NAME__", name) + body

  private val failHook: String =
    """__self="$(basename "$0")"
      |if [ -n "${STUB_FAIL:-}" ]; then
      |  case " $__self $* " in
      |    *" $STUB_FAIL "*) echo "T12 stub failure: $__self $* (injected)" >&2; exit "${STUB_FAIL_EXIT:-1}" ;;
      |  esac
      |fi
      |""".stripMargin

  private val awsStub: String =
    stub(
      "aws",
      failHook +
        """q=""
          |prev=""
          |for a in "$@"; do
          |  if [ "$prev" = "--query" ]; then q="$a"; fi
          |  prev="$a"
          |done
          |acct="123456789012"
          |case "$1 $2" in
          |  "sts get-caller-identity")
          |    if [ "$q" = "Account" ]; then echo "$acct"; else echo "arn:aws:sts::$acct:assumed-role/t12-stub-role/t12-session"; fi ;;
          |  "emr describe-cluster")
          |    case "$q" in
          |      *starts_with*)
          |        printf 'scholarchain:stage\thadoop\nscholarchain:jar-sha256\t%s\nscholarchain:code-version\tt13stubcode\n' "${STUB_JAR_SHA:-ab987654321098cdef0123456789abcdef0123456789abcdef0123456789abcd}" ;;
          |      *Tags*) printf '%s\t%s\t%s\t%s\n' "${STUB_CLUSTER_STATE:-RUNNING}" "${STUB_CLUSTER_TAG:-scholarchain}" "s3n://scholarchain-emr-run-t12stub/emr-logs/" "scholarchain-hadoop-run-t12" ;;
          |      *) printf 'TERMINATED\tALL_STEPS_COMPLETED\t16\n' ;;
          |    esac ;;
          |  "emr get-auto-termination-policy") echo "900" ;;
          |  "emr list-instance-groups")
          |    printf 'MASTER\t%s\t1\nCORE\t%s\t2\n' "${STUB_INSTANCE_TYPE:-m5.xlarge}" "${STUB_INSTANCE_TYPE:-m5.xlarge}" ;;
          |  "emr get-managed-scaling-policy") echo "${STUB_SCALING_MAX:-4}" ;;
          |  "emr list-steps")
          |    case "$q" in
          |      "Steps[0]"*) printf 's-T12STUBSTEP01\thadoop-run-3f2a8c1e-5b7d-4e9f-a1c3-d5e7f9b1c3a5\tCOMPLETED\n' ;;
          |      *) printf 's-T12STUBSTEP01\thadoop-run-3f2a8c1e-5b7d-4e9f-a1c3-d5e7f9b1c3a5\tCOMPLETED\tNone\n' ;;
          |    esac ;;
          |  "emr describe-step")
          |    if [ "$q" = "Step.Config" ]; then
          |      if [ -n "${STUB_STEP_CONFIG:-}" ]; then cat "$STUB_STEP_CONFIG"
          |      else echo '{"Jar":"command-runner.jar","Args":["hadoop","jar","/mnt/scholarchain/scholarchain-hadoop.jar","scholarchain.hadoop.pipeline.HadoopDriver","--config","s3://scholarchain-emr-run-t12stub/config/hadoop.conf"]}'; fi
          |    else echo "COMPLETED"; fi ;;
          |  "s3 cp")
          |    last=""
          |    for a in "$@"; do last="$a"; done
          |    if [ "$last" != "-" ]; then echo "T13 aws stub: s3 cp only to standard output" >&2; exit 96; fi
          |    if [ -n "${STUB_RUN_MANIFEST:-}" ]; then cat "$STUB_RUN_MANIFEST"
          |    else printf '%s' '{"runId":"run1:3f2a8c1e-5b7d-4e9f-a1c3-d5e7f9b1c3a5","stage":"hadoop","codeVersion":"t13stubcode","startedAt":"2026-11-27T00:00:00Z","inputs":[{"sourceType":"dblp","snapshot":"dblp-2026-11-01","uri":"s3://scholarchain-emr-run-t12stub/raw/dblp/dblp.xml.gz"}],"parentRunIds":["run1:0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d"],"parameters":{"blocking.max-group":"500"}}'; fi ;;
          |  "stepfunctions start-execution")
          |    echo "arn:aws:states:us-east-2:$acct:execution:scholarchain-course-bounded-pipeline:hadoop-j-T12STUBCLUSTER" ;;
          |  "stepfunctions describe-execution")
          |    if [ "$q" = "status" ]; then echo "${STUB_EXEC_STATUS:-SUCCEEDED}"; else echo '["SUCCEEDED","{\"next\":{\"automated\":false}}",null,null]'; fi ;;
          |  "stepfunctions stop-execution") echo "{}" ;;
          |  "s3api head-object") printf '123\t2026-11-27T00:00:00Z\n' ;;
          |  "s3api list-objects-v2") echo "7" ;;
          |  "ecs describe-services")
          |    printf 'arn:aws:ecs:us-east-2:%s:task-definition/scholarchain-course-role:3\t1\n' "$acct" ;;
          |  "ecs describe-task-definition")
          |    echo "$acct.dkr.ecr.us-east-2.amazonaws.com/scholarchain-course-services:${STUB_IMAGE_SHA:-0000000000000000000000000000000000000000}" ;;
          |  *) echo "T12 aws stub: no canned answer for '$1 $2'" >&2; exit 99 ;;
          |esac
          |""".stripMargin
    )

  private val terraformStub: String =
    stub(
      "terraform",
      failHook +
        """sub=""
          |for a in "$@"; do
          |  case "$a" in -*) ;; *) sub="$a"; break ;; esac
          |done
          |case "$sub" in
          |  init) echo "Terraform has been successfully initialized! (T12 stub)" ;;
          |  plan)
          |    out=""
          |    for a in "$@"; do case "$a" in -out=*) out="${a#-out=}" ;; esac; done
          |    case "$out" in
          |      "$STUB_SANDBOX"/*) ;;
          |      *) echo "T12 terraform stub refuses to write outside the sandbox: '$out'" >&2; exit 97 ;;
          |    esac
          |    printf 'T12 stub plan binary %s\n' "$$" > "$out"
          |    cat "${STUB_PLAN_OUTPUT:?}" ;;
          |  show) cat "${STUB_SHOW_TEXT:?}" ;;
          |  *) echo "T12 terraform stub: unexpected subcommand '$sub'" >&2; exit 98 ;;
          |esac
          |""".stripMargin
    )

  private val curlStub: String =
    stub(
      "curl",
      failHook +
        """method=GET out="" hdr="" url="" auth=no hdrline="" wfmt="" idem="" data=""
          |while [ "$#" -gt 0 ]; do
          |  case "$1" in
          |    -X) method="$2"; shift 2 ;;
          |    -o) out="$2"; shift 2 ;;
          |    -D) hdr="$2"; shift 2 ;;
          |    -w) wfmt="$2"; shift 2 ;;
          |    --data-binary) data="${2#@}"; shift 2 ;;
          |    --max-time) shift 2 ;;
          |    -H)
          |      case "$2" in
          |        @-)
          |          auth=yes
          |          hdrline=$(cat)
          |          printf '%s\n' "$hdrline" >> "$STUB_LOG_DIR/curl.stdin" ;;
          |        Idempotency-Key:*) idem="${2#Idempotency-Key: }" ;;
          |      esac
          |      shift 2 ;;
          |    -*) shift ;;
          |    *) url="$1"; shift ;;
          |  esac
          |done
          |# Real curl sends a POST when --data-binary is given without -X (run-experiment.sh query load).
          |if [ -n "$data" ] && [ "$method" = GET ]; then method=POST; fi
          |if [ -n "${STUB_CURL_EXIT:-}" ]; then echo "curl: ($STUB_CURL_EXIT) T12 stub transport failure" >&2; exit "$STUB_CURL_EXIT"; fi
          |path=$(printf '%s' "$url" | sed -E 's#^https?://[^/]+##')
          |qid="qp1:ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12"
          |status=500 body='{"error":"T12 stub: unexpected request"}'
          |ops="${STUB_OPS:-routed}"
          |replayed=no
          |case "$method $path" in
          |  "GET /healthz") if [ "$ops" = routed ]; then status=200 body='{"status":"ok"}'; else status=404 body='{"message":"Not Found"}'; fi ;;
          |  "GET /readyz") if [ "$ops" = routed ]; then status=200 body='{"status":"ready"}'; else status=404 body='{"message":"Not Found"}'; fi ;;
          |  "GET /metrics") if [ "$ops" = routed ]; then status=401 body='{"error":"unauthorized"}'; else status=404 body='{"message":"Not Found"}'; fi ;;
          |  "POST /v1/query")
          |    if [ "$auth" = no ]; then status=401 body='{"error":"unauthorized"}'
          |    elif [ "${STUB_CURL_MODE:-ok}" = reflect ]; then status=500 body="{\"error\":\"server echoed: $hdrline\"}"
          |    elif [ -n "$idem" ]; then
          |      # T13-1: an in-memory model of the OpenAPI IdempotencyKey contract (state in the log dir).
          |      printf '%s\n' "$idem" >> "$STUB_LOG_DIR/curl.idempotency-keys"
          |      bodysum=$(cksum < "$data" | awk '{print $1}')
          |      st="$STUB_LOG_DIR/idem.$(printf '%s' "$idem" | cksum | awk '{print $1}')"
          |      if [ ! -f "$st" ]; then
          |        echo "$bodysum" > "$st"; status=200 body="{\"queryId\":\"$qid\"}"
          |      elif [ "$(cat "$st")" = "$bodysum" ]; then
          |        case "${STUB_IDEM:-ok}" in
          |          noreplay) status=200 body="{\"queryId\":\"$qid\"}" ;;
          |          otherid) status=200 replayed=yes body='{"queryId":"qp1:cd34cd34cd34cd34cd34cd34cd34cd34cd34cd34cd34cd34cd34cd34cd34cd34"}' ;;
          |          inprogress)
          |            if [ ! -f "$st.busy" ]; then : > "$st.busy"; status=409 body='{"error":"IDEMPOTENCY_IN_PROGRESS","retryable":true}'
          |            else status=200 replayed=yes body="{\"queryId\":\"$qid\"}"; fi ;;
          |          *) status=200 replayed=yes body="{\"queryId\":\"$qid\"}" ;;
          |        esac
          |      else
          |        case "${STUB_IDEM:-ok}" in
          |          conflictretryable) status=409 body='{"error":"IDEMPOTENCY_CONFLICT","retryable":true}' ;;
          |          conflictaccepted) status=200 body="{\"queryId\":\"$qid\"}" ;;
          |          *) status=409 body='{"error":"IDEMPOTENCY_CONFLICT","retryable":false}' ;;
          |        esac
          |      fi
          |    else status=200 body="{\"queryId\":\"$qid\"}"; fi ;;
          |  "GET /v1/queries/$qid/evidence") status=200 body="{\"queryId\":\"$qid\",\"evidence\":[{\"evidenceId\":\"ev1:t12stub\"}]}" ;;
          |  "GET /v1/evidence/ev1:t12stub") status=200 body='{"evidenceId":"ev1:t12stub"}' ;;
          |esac
          |if [ -n "$hdr" ]; then
          |  { printf 'HTTP/1.1 %s T12\r\nX-Trace-Id: run1:0f1e2d3c-4b5a-4968-8776-a5b4c3d2e1f0\r\nContent-Type: application/json\r\n' "$status"
          |    if [ "$replayed" = yes ]; then printf 'Idempotent-Replayed: true\r\n'; fi
          |    printf '\r\n'; } > "$hdr"
          |fi
          |if [ -n "$out" ]; then printf '%s' "$body" > "$out"; fi
          |case "$wfmt" in
          |  *time_total*) printf '%s,0.010,0.005' "$status" ;;
          |  *) printf '%s' "$status" ;;
          |esac
          |""".stripMargin
    )

  private def passOrRefuse(name: String): String =
    stub(name, failHook + s"""echo "T12 $name stub: no behaviour; recorded only" >&2\nexit 0\n""")

  private def jqStub(real: Option[Path]): String =
    stub(
      "jq",
      real match {
        case Some(j) => s"""exec "$j" "$$@"\n"""
        case None => """echo "T12 jq stub: no real jq on this machine" >&2; exit 127""" + "\n"
      }
    )

  /** Creates a sandbox (bin with stubs and a bash 4 link, logs, tmp, home) in a new temp dir. */
  def newSandbox(prefix: String): Sandbox = {
    val root = Files.createTempDirectory(s"t12-$prefix-").toRealPath()
    val sb = Sandbox(root)
    Vector(sb.bin, sb.logs, sb.tmp, sb.home).foreach(Files.createDirectories(_))
    val exec = PosixFilePermissions.fromString("rwx------")
    def put(name: String, content: String): Unit = {
      val p = write(sb.bin.resolve(name), content)
      Files.setPosixFilePermissions(p, exec)
    }
    put("aws", awsStub)
    put("terraform", terraformStub)
    put("curl", curlStub)
    put("git", passOrRefuse("git"))
    put("docker", passOrRefuse("docker"))
    put("sbt", passOrRefuse("sbt"))
    put("jq", jqStub(realJq))
    Files.createSymbolicLink(sb.bin.resolve("bash"), bash4)
    sb
  }

  final case class Run(exit: Int, stdout: String, stderr: String) {
    def all: String = stdout + "\n" + stderr
    def lines: Vector[String] = stdout.linesIterator.toVector
    def describe: String = s"exit=$exit\n--- stdout ---\n$stdout\n--- stderr ---\n$stderr"
  }

  /**
   * Runs `bash <script> <args>` in the sandbox with a scratch environment. Only scripts that the
   * T12-1 amendment allows are accepted.
   */
  def runScript(
      sb: Sandbox,
      script: String,
      args: Seq[String],
      extraEnv: Map[String, String] = Map.empty,
      timeoutSeconds: Long = 120
  ): Run = {
    val allowed = Set("plan.sh", "smoke-test.sh", "run-bounded-pipeline.sh")
    require(allowed.contains(script), s"T12-1 amendment: $script is never executed by tests")
    val scriptPath = repoRoot.resolve("scripts").resolve(script)
    val cmd = (Vector(bash4.toString, scriptPath.toString) ++ args).asJava
    val pb = new ProcessBuilder(cmd)
    val env = pb.environment()
    env.clear()
    env.put("PATH", s"${sb.bin}:/usr/bin:/bin:/usr/sbin:/sbin")
    env.put("HOME", sb.home.toString)
    env.put("TMPDIR", sb.tmp.toString)
    env.put("LANG", "C")
    env.put("LC_ALL", "C")
    env.put("AWS_CONFIG_FILE", sb.root.resolve("no-such-aws/config").toString)
    env.put("AWS_SHARED_CREDENTIALS_FILE", sb.root.resolve("no-such-aws/credentials").toString)
    env.put("AWS_EC2_METADATA_DISABLED", "true")
    env.put("STUB_LOG_DIR", sb.logs.toString)
    env.put("STUB_SANDBOX", sb.root.toString)
    extraEnv.foreach { case (k, v) => env.put(k, v) }
    pb.directory(sb.root.toFile)
    val out = sb.root.resolve(s"run-${System.nanoTime()}.out")
    val err = sb.root.resolve(s"run-${System.nanoTime()}.err")
    pb.redirectOutput(out.toFile)
    pb.redirectError(err.toFile)
    pb.redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")))
    val p = pb.start()
    if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
      p.descendants().forEach(h => { h.destroyForcibly(); () })
      p.destroyForcibly()
      throw new AssertionError(s"$script did not finish within $timeoutSeconds s")
    }
    Run(p.exitValue(), read(out), read(err))
  }

  /**
   * T12-2: runs a sandbox COPY of an allowed script (the script and scripts/lib/common.sh under
   * `<sandbox>/repo/scripts/`), so that scripts/lib/common.sh computes its repository root as
   * `<sandbox>/repo`. `layout` prepares that copied tree (for example files and symlinks under
   * `<sandbox>/repo/docs/agent-runs/`) before the run. Nothing is written under the real
   * repository. The same allowlist as [[runScript]] applies.
   */
  def runScriptCopy(
      sb: Sandbox,
      script: String,
      args: Seq[String],
      extraEnv: Map[String, String] = Map.empty,
      layout: Path => Unit = _ => (),
      timeoutSeconds: Long = 120
  ): Run = {
    val allowed = Set("plan.sh", "smoke-test.sh", "run-bounded-pipeline.sh")
    require(allowed.contains(script), s"T12-1 amendment: $script is never executed by tests")
    val repo = sb.root.resolve("repo")
    val scripts = repo.resolve("scripts")
    Files.createDirectories(scripts.resolve("lib"))
    Files.copy(
      repoRoot.resolve("scripts").resolve(script),
      scripts.resolve(script),
      java.nio.file.StandardCopyOption.REPLACE_EXISTING
    )
    Files.copy(
      repoRoot.resolve("scripts/lib/common.sh"),
      scripts.resolve("lib/common.sh"),
      java.nio.file.StandardCopyOption.REPLACE_EXISTING
    )
    layout(repo)
    val cmd = (Vector(bash4.toString, scripts.resolve(script).toString) ++ args).asJava
    val pb = new ProcessBuilder(cmd)
    val env = pb.environment()
    env.clear()
    env.put("PATH", s"${sb.bin}:/usr/bin:/bin:/usr/sbin:/sbin")
    env.put("HOME", sb.home.toString)
    env.put("TMPDIR", sb.tmp.toString)
    env.put("LANG", "C")
    env.put("LC_ALL", "C")
    env.put("AWS_CONFIG_FILE", sb.root.resolve("no-such-aws/config").toString)
    env.put("AWS_SHARED_CREDENTIALS_FILE", sb.root.resolve("no-such-aws/credentials").toString)
    env.put("AWS_EC2_METADATA_DISABLED", "true")
    env.put("STUB_LOG_DIR", sb.logs.toString)
    env.put("STUB_SANDBOX", sb.root.toString)
    extraEnv.foreach { case (k, v) => env.put(k, v) }
    pb.directory(sb.root.toFile)
    val out = sb.root.resolve(s"run-${System.nanoTime()}.out")
    val err = sb.root.resolve(s"run-${System.nanoTime()}.err")
    pb.redirectOutput(out.toFile)
    pb.redirectError(err.toFile)
    pb.redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")))
    val p = pb.start()
    if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
      p.descendants().forEach(h => { h.destroyForcibly(); () })
      p.destroyForcibly()
      throw new AssertionError(s"$script (sandbox copy) did not finish within $timeoutSeconds s")
    }
    Run(p.exitValue(), read(out), read(err))
  }

  /** Arguments of a recorded call joined for messages. */
  def show(call: Vector[String]): String = call.mkString(" ")

  // --------------------------------------------------------------------------------------------
  // Marker protocol (scripts/lib/common.sh header)
  // --------------------------------------------------------------------------------------------

  private val StepBegin = """^STEP (\S+) BEGIN.*$""".r
  private val StepFail = """^STEP (\S+) FAIL exit=(\d+)\b.*$""".r
  private val ResultLine = """^RESULT (\S+) (OK|FAIL) exit=(\d+)\b.*$""".r

  /**
   * Problems with the greppable marker protocol: a run that began a step ends with exactly one
   * RESULT line whose status and exit code match the process; a non-zero run carries a
   * `STEP <name> FAIL exit=<code>` line with the same code. Empty when the protocol holds.
   */
  def markerProblems(script: String, r: Run): Vector[String] = {
    val ls = r.lines
    val began = ls.collect { case StepBegin(n) => n }
    val results = ls.collect { case ResultLine(s, st, c) => (s, st, c.toInt) }
    val fails = ls.collect { case StepFail(n, c) => (n, c.toInt) }
    val problems = Vector.newBuilder[String]
    if (began.isEmpty) problems += "no STEP ... BEGIN marker"
    if (results.size != 1) problems += s"expected exactly one RESULT line, found ${results.size}"
    results.headOption.foreach { case (s, st, c) =>
      if (s != script) problems += s"RESULT names $s, not $script"
      if (c != r.exit) problems += s"RESULT exit=$c but the process exited ${r.exit}"
      if ((st == "OK") != (r.exit == 0)) problems += s"RESULT $st with process exit ${r.exit}"
    }
    if (r.exit != 0 && !fails.exists(_._2 == r.exit))
      problems += s"no 'STEP <name> FAIL exit=${r.exit}' marker"
    problems.result()
  }

  // --------------------------------------------------------------------------------------------
  // Terraform source (text scan; no Terraform execution)
  // --------------------------------------------------------------------------------------------

  lazy val tfDir: Path = path("infra/terraform")

  /** Every *.tf file under infra/terraform, excluding .terraform provider caches. */
  lazy val tfFiles: Vector[Path] = {
    val s = Files.walk(tfDir)
    try
      s.iterator()
        .asScala
        .filter(p => Files.isRegularFile(p) && p.getFileName.toString.endsWith(".tf"))
        .filterNot(p => tfDir.relativize(p).iterator().asScala.exists(_.toString == ".terraform"))
        .toVector
        .sortBy(_.toString)
    finally s.close()
  }

  def tfRel(p: Path): String = repoRoot.relativize(p).toString

  /** Root directories: every directory with *.tf files outside modules/. */
  lazy val tfRoots: Vector[String] =
    tfFiles
      .map(p => tfDir.relativize(p.getParent).toString)
      .filterNot(d => d == "modules" || d.startsWith("modules/"))
      .distinct
      .sorted

  /** Removes `#` and `//` comments outside strings and heredocs (block comments are not used). */
  def stripComments(text: String): String = {
    val sb = new StringBuilder
    var inHeredoc: Option[String] = None
    text.linesIterator.foreach { line =>
      inHeredoc match {
        case Some(tag) =>
          sb.append(line).append('\n')
          if (line.trim == tag) inHeredoc = None
        case None =>
          var i = 0
          var inStr = false
          var cut = line.length
          while (i < line.length && cut == line.length) {
            val c = line.charAt(i)
            if (inStr) {
              if (c == '\\') i += 1
              else if (c == '"') inStr = false
            } else if (c == '"') inStr = true
            else if (c == '#') cut = i
            else if (c == '/' && i + 1 < line.length && line.charAt(i + 1) == '/') cut = i
            i += 1
          }
          val kept = line.substring(0, cut)
          sb.append(kept).append('\n')
          """<<-?([A-Z_]+)\s*$""".r
            .findFirstMatchIn(kept)
            .foreach(m => inHeredoc = Some(m.group(1)))
      }
    }
    sb.toString
  }

  /** Index just past the `}` that closes the `{` at `open` (strings and heredocs skipped). */
  def matchBrace(text: String, open: Int): Int = {
    require(text.charAt(open) == '{')
    var depth = 0
    var i = open
    var inStr = false
    var interp = 0
    while (i < text.length) {
      val c = text.charAt(i)
      if (inStr) {
        if (c == '\\') i += 1
        else if (c == '$' && i + 1 < text.length && text.charAt(i + 1) == '{') {
          interp += 1; i += 1
        } else if (c == '}' && interp > 0) interp -= 1
        else if (c == '"' && interp == 0) inStr = false
      } else if (c == '"') inStr = true
      else if (c == '<' && text.startsWith("<<", i)) {
        val m = """<<-?([A-Z_]+)[ \t]*\n""".r.findPrefixMatchOf(text.substring(i))
        m.foreach { mm =>
          val tag = mm.group(1)
          val endRe = ("""(?m)^[ \t]*""" + tag + """[ \t]*$""").r
          endRe.findFirstMatchIn(text.substring(i + mm.end)) match {
            case Some(e) => i = i + mm.end + e.end - 1
            case None => i = text.length - 1
          }
        }
      } else if (c == '{') depth += 1
      else if (c == '}') {
        depth -= 1
        if (depth == 0) return i + 1
      }
      i += 1
    }
    sys.error(s"unbalanced brace at $open")
  }

  final case class Block(file: Path, kind: String, labels: Vector[String], body: String) {
    def root: String = tfDir.relativize(file.getParent).toString
    def tpe: String = labels.headOption.getOrElse("")
    def name: String = labels.lift(1).getOrElse("")
    def address: String = (kind match {
      case "resource" => labels.mkString(".")
      case k => (k +: labels).mkString(".")
    })
    def where: String = s"${tfRel(file)} $kind ${labels.mkString(" ")}"
  }

  private val Header =
    """(?m)^[ \t]*(resource|data|variable|module|output|locals)((?:[ \t]+"[^"]*")*)[ \t]*\{""".r

  /** Top-level blocks of one comment-stripped file. */
  def blocksOf(file: Path, text: String): Vector[Block] = {
    val clean = stripComments(text)
    val out = Vector.newBuilder[Block]
    var from = 0
    var more = true
    while (more) {
      Header.findFirstMatchIn(clean.substring(from)) match {
        case None => more = false
        case Some(m) =>
          val open = from + m.end - 1
          val close = matchBrace(clean, open)
          val labels = """"([^"]*)"""".r.findAllMatchIn(m.group(2)).map(_.group(1)).toVector
          out += Block(file, m.group(1), labels, clean.substring(open + 1, close - 1))
          from = close
      }
    }
    out.result()
  }

  lazy val allBlocks: Vector[Block] = tfFiles.flatMap(f => blocksOf(f, read(f)))

  def blocks(kind: String): Vector[Block] = allBlocks.filter(_.kind == kind)

  def resources(tpe: String): Vector[Block] = blocks("resource").filter(_.tpe == tpe)

  def variable(root: String, name: String): Option[Block] =
    blocks("variable").find(b => b.root == root && b.tpe == name)

  /** Nested blocks named `name` (for example `statement`) at any depth of a block body. */
  def nested(body: String, name: String): Vector[String] = {
    val re = ("""(?m)^[ \t]*""" + name + """[ \t]*\{""").r
    val out = Vector.newBuilder[String]
    var from = 0
    var go = true
    while (go) {
      re.findFirstMatchIn(body.substring(from)) match {
        case None => go = false
        case Some(m) =>
          val open = from + m.end - 1
          val close = matchBrace(body, open)
          out += body.substring(open + 1, close - 1)
          from = close
      }
    }
    out.result()
  }

  /** Top-level `name = value` of a block body (nested blocks removed first); single line only. */
  def attr(body: String, name: String): Option[String] = {
    val top = topLevel(body)
    ("""(?m)^[ \t]*""" + name + """[ \t]*=[ \t]*(.+?)[ \t]*$""").r
      .findFirstMatchIn(top)
      .map(_.group(1))
  }

  /** The body with every nested `{...}` block and multi-line value removed (depth-0 text only). */
  def topLevel(body: String): String = {
    val sb = new StringBuilder
    var i = 0
    var inStr = false
    while (i < body.length) {
      val c = body.charAt(i)
      if (inStr) {
        sb.append(c)
        if (c == '\\' && i + 1 < body.length) { sb.append(body.charAt(i + 1)); i += 1 }
        else if (c == '"') inStr = false
        i += 1
      } else if (c == '"') {
        inStr = true
        sb.append(c)
        i += 1
      } else if (c == '<' && body.startsWith("<<", i)) {
        """<<-?([A-Z_]+)[ \t]*\n""".r.findPrefixMatchOf(body.substring(i)) match {
          case Some(m) =>
            val endRe = ("""(?m)^[ \t]*""" + m.group(1) + """[ \t]*$""").r
            sb.append("<<HEREDOC\n")
            i = endRe.findFirstMatchIn(body.substring(i + m.end)) match {
              case Some(e) => i + m.end + e.end
              case None => body.length
            }
          case None =>
            sb.append(c)
            i += 1
        }
      } else if (c == '{') {
        val end = matchBrace(body, i)
        sb.append("{}")
        i = end
      } else {
        sb.append(c)
        i += 1
      }
    }
    sb.toString
  }

  /** String values of a `name = [ ... ]` list attribute at the top level of a block body. */
  def stringList(body: String, name: String): Option[Vector[String]] =
    ("""(?s)(?:^|\n)[ \t]*""" + name + """[ \t]*=[ \t]*\[(.*?)\]""").r
      .findFirstMatchIn(body)
      .map(m => """"([^"]*)"""".r.findAllMatchIn(m.group(1)).map(_.group(1)).toVector)

  /** Read-only `git` (show, ls-tree, cat-file); never a write. */
  def gitRead(args: String*): (Int, String) = {
    val allowed = Set("show", "ls-tree", "cat-file")
    require(args.headOption.exists(allowed.contains), s"read-only git only: ${args.mkString(" ")}")
    val pb = new ProcessBuilder((Vector("git", "-C", repoRoot.toString) ++ args).asJava)
    pb.redirectErrorStream(true)
    val p = pb.start()
    val out = new String(p.getInputStream.readAllBytes(), StandardCharsets.UTF_8)
    p.waitFor(60, TimeUnit.SECONDS)
    (p.exitValue(), out)
  }
}
