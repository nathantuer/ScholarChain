package scholarchain.tests.infra

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.attribute.PosixFilePermissions
import java.nio.file.{Files, Path, Paths, StandardCopyOption}
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.jar.{Attributes, JarOutputStream, Manifest}

import scala.jdk.CollectionConverters.*

/**
 * T13-1 (work order docs/agent-runs/phase-13/work-orders/T13-1.md): helpers for the Phase 13 script
 * suites. Scripts run only as `bash <script>` from a SANDBOX COPY of the repository
 * (`<sandbox>/repo`: the named scripts, scripts/lib and scripts/schemas), so `SC_REPO_ROOT` is the
 * sandbox and nothing is written under the real repository. The PATH starts with recording stubs
 * (aws, terraform, curl, git, docker, sbt, java, jq) from [[InfraSupport.newSandbox]], here
 * extended for git, sbt, docker, java and terraform. scripts/deploy.sh, scripts/rollback.sh and
 * scripts/cleanup.sh are never copied, executed or syntax-checked (T12-1 amendment, T13-1).
 */
object P13Support {
  import InfraSupport.*

  /** Scripts the tests may execute (never the three guarded ones). */
  val Runnable: Set[String] = Set(
    "plan.sh",
    "smoke-test.sh",
    "run-bounded-pipeline.sh",
    "check.sh",
    "package.sh",
    "run-experiment.sh",
    "archive-evidence.sh"
  )

  /** The fake HEAD of the sandbox repository (the git stub's answer). */
  val HeadSha: String = "1f2e3d4c5b6a79880123456789abcdef01234567"

  def sha256(bytes: Array[Byte]): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).map(b => f"${b & 0xff}%02x").mkString

  def sha256(p: Path): String = sha256(Files.readAllBytes(p))

  // ----------------------------------------------------------------------------------------------
  // python3 3.11 or later (check.sh requires it; run-experiment.sh runs the validator with it)
  // ----------------------------------------------------------------------------------------------

  private def pyOk(p: Path): Boolean =
    Files.isExecutable(p) && {
      val pb = new ProcessBuilder(
        p.toString,
        "-I",
        "-c",
        "import sys; sys.exit(0 if sys.version_info >= (3, 11) else 1)"
      )
      pb.environment().clear()
      pb.environment().put("PATH", "/usr/bin:/bin")
      pb.redirectErrorStream(true)
      val pr = pb.start()
      pr.getInputStream.readAllBytes()
      pr.waitFor(30, TimeUnit.SECONDS) && pr.exitValue() == 0
    }

  lazy val python311: Option[Path] = {
    val fixed = Vector(
      "/opt/homebrew/bin/python3",
      "/usr/local/bin/python3",
      "/Library/Frameworks/Python.framework/Versions/3.13/bin/python3",
      "/Library/Frameworks/Python.framework/Versions/3.12/bin/python3",
      "/Library/Frameworks/Python.framework/Versions/3.14/bin/python3",
      "/usr/bin/python3"
    )
    val fromPath = Option(System.getenv("PATH")).toVector
      .flatMap(_.split(File.pathSeparator).toVector)
      .filter(_.nonEmpty)
      .map(d => s"$d/python3")
    (fixed ++ fromPath).distinct.map(Paths.get(_)).find(pyOk)
  }

  // ----------------------------------------------------------------------------------------------
  // Stubs
  // ----------------------------------------------------------------------------------------------

  /** Same record format as InfraSupport (args joined by \037), plus per-stub AWS_* names. */
  private def prelude(name: String): String =
    s"""#!/bin/sh
       |# T13-1 test stub (tests/**): records its arguments; never opens a network connection.
       |__log="$${STUB_LOG_DIR:?STUB_LOG_DIR unset}/$name.calls"
       |{ for __a in "$$@"; do printf '%s\\037' "$$__a"; done; printf '\\n'; } >> "$$__log"
       |{ printf '%s\\t' "$$*"; env | sed -n 's/^\\(AWS_[A-Za-z0-9_]*\\)=.*/\\1/p' | sort -u | tr '\\n' ' '; printf '\\n'; } >> "$${STUB_LOG_DIR}/$name.aws-env"
       |""".stripMargin

  def put(sb: Sandbox, name: String, body: String): Path = {
    val p = write(sb.bin.resolve(name), prelude(name) + body)
    Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwx------"))
    p
  }

  private val gitBody: String =
    s"""while [ "$$#" -gt 0 ]; do case "$$1" in -C) shift 2 ;; *) break ;; esac; done
       |case "$$1 $${2:-}" in
       |  "rev-parse HEAD") echo "$${STUB_GIT_SHA:-$HeadSha}" ;;
       |  "status --porcelain") if [ -n "$${STUB_PORCELAIN:-}" ]; then printf '%s\\n' "$$STUB_PORCELAIN"; fi ;;
       |  *) echo "T13 git stub: unexpected git $$*" >&2; exit 98 ;;
       |esac
       |""".stripMargin

  private val sbtBody: String =
    """printf '%s\n' "${SCHOLARCHAIN_IMAGE_TAG:-<unset>}" >> "$STUB_LOG_DIR/sbt.image-tag"
      |case " $* " in
      |  *" dockerLocal "*)
      |    echo "[info] T13 sbt stub: docker build --tag scholarchain-services:${STUB_BUILT_TAG:-${SCHOLARCHAIN_IMAGE_TAG:-0.1.0-SNAPSHOT}} target/docker/services" ;;
      |  *) echo "[info] T13 sbt stub: $*" ;;
      |esac
      |exit "${STUB_SBT_EXIT:-0}"
      |""".stripMargin

  private val dockerBody: String =
    """case "$1 ${2:-}" in
      |  "info --format")
      |    if [ -n "${STUB_DOCKER_DOWN:-}" ]; then echo "Cannot connect to the Docker daemon (T13 stub)" >&2; exit 1; fi
      |    echo "27.3.1" ;;
      |  "image inspect") echo "sha256:0d1e2f3a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f6 amd64 456789012" ;;
      |  *) echo "T13 docker stub: recorded only: $*" >&2 ;;
      |esac
      |exit 0
      |""".stripMargin

  private val javaBody: String =
    """echo 'openjdk version "17.0.12" 2024-07-16 (T13 stub)' >&2
      |exit 0
      |""".stripMargin

  /** terraform for check.sh: version, fmt, init, validate; STUB_TF_FAIL_ROOT fails one validate. */
  private val terraformBody: String =
    """sub=""
      |for a in "$@"; do case "$a" in -*) ;; *) sub="$a"; break ;; esac; done
      |case "$sub" in
      |  version) echo "Terraform v${STUB_TF_VERSION:-1.17.0}"; echo "on darwin_arm64" ;;
      |  fmt) exit "${STUB_TF_FMT_EXIT:-0}" ;;
      |  init) echo "Terraform has been successfully initialized! (T13 stub)" ;;
      |  validate)
      |    case " $* " in
      |      *"-chdir=infra/terraform/${STUB_TF_FAIL_ROOT:-none} "*) echo "Error: T13 stub invalid root" >&2; exit 1 ;;
      |    esac
      |    echo "Success! The configuration is valid. (T13 stub)" ;;
      |  *) echo "T13 terraform stub: unexpected subcommand '$sub'" >&2; exit 98 ;;
      |esac
      |""".stripMargin

  /**
   * A sandbox with the InfraSupport stubs, plus T13 git, sbt, docker, java (and, with
   * `checkTerraform`, the check.sh terraform stub) and a python3 3.11+ link.
   */
  def sandbox(prefix: String, checkTerraform: Boolean = false, docker: Boolean = true): Sandbox = {
    val sb = newSandbox(s"t13-$prefix")
    put(sb, "git", gitBody)
    put(sb, "sbt", sbtBody)
    put(sb, "java", javaBody)
    if (docker) put(sb, "docker", dockerBody) else Files.delete(sb.bin.resolve("docker"))
    if (checkTerraform) put(sb, "terraform", terraformBody)
    python311.foreach(p => Files.createSymbolicLink(sb.bin.resolve("python3"), p))
    sb
  }

  def callsOf(sb: Sandbox, stub: String): Vector[Vector[String]] = sb.calls(stub)

  /** AWS_* variable names a stub saw, per call: (the call's arguments joined, names). */
  def stubAwsEnv(sb: Sandbox, stub: String): Vector[(String, Set[String])] =
    sb.logFile(s"$stub.aws-env")
      .getOrElse("")
      .linesIterator
      .filter(_.nonEmpty)
      .map { l =>
        val i = l.indexOf('\t')
        (l.take(i), l.drop(i + 1).split(' ').filter(_.nonEmpty).toSet)
      }
      .toVector

  // ----------------------------------------------------------------------------------------------
  // Sandbox repository copy
  // ----------------------------------------------------------------------------------------------

  private def copyTree(from: Path, to: Path): Unit = {
    val s = Files.walk(from)
    try
      s.iterator().asScala.foreach { p =>
        val t = to.resolve(from.relativize(p).toString)
        if (Files.isDirectory(p)) Files.createDirectories(t)
        else {
          Files.createDirectories(t.getParent)
          Files.copy(p, t, StandardCopyOption.REPLACE_EXISTING)
        }
      }
    finally s.close()
  }

  /** `<sandbox>/repo` with the named scripts, scripts/lib and scripts/schemas. */
  def repoCopy(sb: Sandbox, scripts: Seq[String]): Path = {
    val repo = sb.root.resolve("repo")
    val dir = Files.createDirectories(repo.resolve("scripts/lib"))
    scripts.foreach { s =>
      require(Runnable.contains(s), s"T13-1: $s is never copied or executed by tests")
      Files.copy(
        repoRoot.resolve("scripts").resolve(s),
        repo.resolve("scripts").resolve(s),
        StandardCopyOption.REPLACE_EXISTING
      )
    }
    Vector("common.sh", "manifest_validate.py").foreach { f =>
      Files.copy(
        repoRoot.resolve(s"scripts/lib/$f"),
        dir.resolve(f),
        StandardCopyOption.REPLACE_EXISTING
      )
    }
    copyTree(repoRoot.resolve("scripts/schemas"), repo.resolve("scripts/schemas"))
    repo
  }

  private def baseEnv(sb: Sandbox): Map[String, String] = Map(
    "PATH" -> s"${sb.bin}:/usr/bin:/bin:/usr/sbin:/sbin",
    "HOME" -> sb.home.toString,
    "TMPDIR" -> sb.tmp.toString,
    "LANG" -> "C",
    "LC_ALL" -> "C",
    "AWS_CONFIG_FILE" -> sb.root.resolve("no-such-aws/config").toString,
    "AWS_SHARED_CREDENTIALS_FILE" -> sb.root.resolve("no-such-aws/credentials").toString,
    "AWS_EC2_METADATA_DISABLED" -> "true",
    "STUB_LOG_DIR" -> sb.logs.toString,
    "STUB_SANDBOX" -> sb.root.toString
  )

  /** Runs any command (array form) in the sandbox with the scratch environment. */
  def runCmd(
      sb: Sandbox,
      cmd: Seq[String],
      env: Map[String, String] = Map.empty,
      cwd: Option[Path] = None,
      timeoutSeconds: Long = 180
  ): Run = {
    val pb = new ProcessBuilder(cmd.asJava)
    val e = pb.environment()
    e.clear()
    (baseEnv(sb) ++ env).foreach { case (k, v) => e.put(k, v) }
    pb.directory(cwd.getOrElse(sb.root).toFile)
    val out = sb.root.resolve(s"run-${System.nanoTime()}.out")
    val err = sb.root.resolve(s"run-${System.nanoTime()}.err")
    pb.redirectOutput(out.toFile)
    pb.redirectError(err.toFile)
    pb.redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")))
    val p = pb.start()
    if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
      p.descendants().forEach(h => { h.destroyForcibly(); () })
      p.destroyForcibly()
      throw new AssertionError(s"${cmd.mkString(" ")} did not finish within $timeoutSeconds s")
    }
    Run(p.exitValue(), read(out), read(err))
  }

  /** `bash <repo>/scripts/<script> <args>` (sandbox copy only). */
  def runCopy(
      sb: Sandbox,
      repo: Path,
      script: String,
      args: Seq[String],
      env: Map[String, String] = Map.empty,
      timeoutSeconds: Long = 180
  ): Run = {
    require(Runnable.contains(script), s"T13-1: $script is never executed by tests")
    require(repo.startsWith(sb.root), "only a sandbox repository copy is executed")
    val path = repo.resolve("scripts").resolve(script)
    require(Files.isRegularFile(path), s"$script was not copied into the sandbox")
    runCmd(sb, Vector(bash4.toString, path.toString) ++ args, env, None, timeoutSeconds)
  }

  /** A bash 4 driver that sources the sandbox copy of scripts/lib/common.sh, then runs `body`. */
  def runCommonDriver(sb: Sandbox, body: String, env: Map[String, String] = Map.empty): Run = {
    val repo = repoCopy(sb, Nil)
    val driver = write(
      repo.resolve("scripts/t13-driver.sh"),
      "set -Eeuo pipefail\n. \"" + repo.resolve("scripts/lib/common.sh") + "\"\n" + body + "\n"
    )
    runCmd(sb, Vector(bash4.toString, driver.toString), env)
  }

  // ----------------------------------------------------------------------------------------------
  // Fixtures
  // ----------------------------------------------------------------------------------------------

  /** A jar with an optional Main-Class (zip format readable by `unzip -p`). */
  def jar(p: Path, mainClass: Option[String], payload: String): Path = {
    Files.createDirectories(p.getParent)
    val m = new Manifest()
    m.getMainAttributes.put(Attributes.Name.MANIFEST_VERSION, "1.0")
    mainClass.foreach(c => m.getMainAttributes.put(Attributes.Name.MAIN_CLASS, c))
    val out = new JarOutputStream(Files.newOutputStream(p), m)
    try {
      out.putNextEntry(new java.util.zip.ZipEntry("t13/payload.txt"))
      out.write(payload.getBytes(StandardCharsets.UTF_8))
      out.closeEntry()
    } finally out.close()
    p
  }

  /** Removes write protection, then deletes nothing (temp dirs stay for inspection). */
  def writable(root: Path): Unit = {
    val s = Files.walk(root)
    try s.iterator().asScala.foreach(p => p.toFile.setWritable(true, true))
    finally s.close()
  }

  def filesUnder(root: Path): Vector[Path] =
    if (!Files.exists(root)) Vector.empty
    else {
      val s = Files.walk(root)
      try s.iterator().asScala.filter(Files.isRegularFile(_)).toVector.sortBy(_.toString)
      finally s.close()
    }
}
