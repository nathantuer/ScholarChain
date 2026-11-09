import java.io.{ByteArrayOutputStream, InputStream}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, StandardCopyOption}
import java.security.MessageDigest
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

import scala.collection.mutable.ArrayBuffer

import org.scalafmt.sbt.ScalafmtPlugin.autoImport.{scalafmtCheckAll, scalafmtSbtCheck}
import sbt.Keys.{baseDirectory, streams, test}
import sbt.{Compile, Def, ScopeFilter, Test, inAnyProject, settingKey, taskKey}

/**
 * Writes `.claude/.last-test-run` in test marker format v1 (docs/agents.md section 8.1).
 *
 * The `inputs-sha256` value is computed byte-identically to the Stop hook
 * (`.claude/hooks/verify-tests-ran.sh`, functions `is_relevant`, `collect_relevant_all`,
 * `sha256_file`, `sha256_stdin`, and its hash block):
 *
 *   1. `git ls-files -co --exclude-standard -z` at the repository root;
 *   2. keep paths that name an existing regular file (`[ -f ]`, symlinks followed) and pass
 *      `is_relevant` (bash `case` glob semantics: `*` matches any characters, including `/`);
 *   3. sort the paths by unsigned byte order (`LC_ALL=C sort`), duplicates kept;
 *   4. emit one `shasum -a 256` line per file: `<64 hex>  <path>\n` (a path containing a backslash
 *      or newline is escaped and the line prefixed with a backslash, as shasum does);
 *   5. `inputs-sha256` is the lowercase hex sha256 of the concatenated lines.
 *
 * The hash is computed three times in one sbt invocation: when sbt evaluates the build's settings
 * (load or `reload`; `markTestRunLoadInputs`), at the start of `markTestRun` before anything is
 * compiled or tested, and again after every test task passed. The marker is written only when all
 * three are equal, so it never certifies a build definition or source that this sbt did not load
 * and test (review findings M2 and R2-L1).
 *
 * Writing is reachable only through the `markTestRun` task defined by [[rootSettings]]: the writer
 * methods are private, and that task itself requires the build policy, the format checks, every
 * `Test / test` task in the build, and the Python dataset checks (project/DatasetChecks.scala).
 * Residual: sbt `eval`, `consoleProject`, or any build code can still write the file directly with
 * java.nio; that is the "build tasks" residual risk in docs/agents.md section 8 and is controlled
 * by review of build code. It never writes the marker when hashing or git fails.
 */
object TestMarker {

  final val MarkerRelativePath = ".claude/.last-test-run"
  final val Format = "scholarchain-test-marker/v1"

  // is_relevant, first case arm group: excluded (return 1). Order matters, as in the hook.
  private val excluded: Seq[String] = Seq(
    ".git/*",
    ".claude/*",
    "target/*",
    "*/target/*",
    ".bsp/*",
    "*/.bsp/*",
    ".bloop/*",
    "*/.bloop/*",
    ".metals/*",
    "*/.metals/*",
    ".idea/*",
    "*/.idea/*"
  )

  // is_relevant, second case arm group: Markdown and documentation that tests read (return 0),
  // docs/agents.md section 8.1 rule 2 (review finding m5).
  private val testReadDocs: Seq[String] = Seq(
    "modules/core/CONTRACTS.md",
    "docs/agent-runs/phase-03/h1-spot-check-worksheet.md",
    "datasets/schemas/*.md",
    "datasets/samples/*",
    "datasets/evidence/*"
  )

  // is_relevant, third case arm group: the rest of docs/ and all other Markdown (return 1).
  private val excludedDocs: Seq[String] = Seq(
    "docs/*",
    "*.md",
    "*.MD",
    "*.markdown"
  )

  // is_relevant, fourth case arm group: relevant (return 0). Anything else is not relevant.
  private val included: Seq[String] = Seq(
    "build.sbt",
    "*.sbt",
    ".scalafmt.conf",
    "project/*",
    "modules/*",
    "tests/*",
    "datasets/*",
    "prompts/*",
    "*.scala",
    "*.sc",
    "*.java"
  )

  /**
   * bash `case` pattern match for patterns made of literals and `*` only. `*` matches any sequence
   * of characters, including `/` and a leading `.`.
   */
  private[this] def globMatches(pattern: String, s: String): Boolean = {
    val parts = pattern.split("\\*", -1)
    if (parts.length == 1) s == pattern
    else {
      val first = parts.head
      val last = parts.last
      if (!s.startsWith(first)) false
      else if (s.length < first.length + last.length) false
      else if (!s.endsWith(last)) false
      else {
        var pos = first.length
        val end = s.length - last.length
        var ok = true
        var i = 1
        while (ok && i < parts.length - 1) {
          val idx = s.indexOf(parts(i), pos)
          if (idx < 0 || idx + parts(i).length > end) ok = false
          else pos = idx + parts(i).length
          i += 1
        }
        ok
      }
    }
  }

  /**
   * Mirrors `is_relevant` in verify-tests-ran.sh. `p` is the path decoded as ISO-8859-1, so every
   * byte maps to exactly one character and ASCII patterns compare byte for byte.
   */
  def isRelevant(p: String): Boolean =
    if (excluded.exists(globMatches(_, p))) false
    else if (testReadDocs.exists(globMatches(_, p))) true
    else if (excludedDocs.exists(globMatches(_, p))) false
    else included.exists(globMatches(_, p))

  private[this] def hex(bytes: Array[Byte]): String = {
    val sb = new StringBuilder(bytes.length * 2)
    bytes.foreach(b => sb.append(f"${b & 0xff}%02x"))
    sb.toString
  }

  private[this] def readAll(in: InputStream): Array[Byte] = {
    val out = new ByteArrayOutputStream()
    val buf = new Array[Byte](65536)
    var n = in.read(buf)
    while (n >= 0) { out.write(buf, 0, n); n = in.read(buf) }
    out.toByteArray
  }

  private[this] def sha256OfFile(file: Path): Array[Byte] = {
    val md = MessageDigest.getInstance("SHA-256")
    val in = Files.newInputStream(file)
    try {
      val buf = new Array[Byte](65536)
      var n = in.read(buf)
      while (n >= 0) { md.update(buf, 0, n); n = in.read(buf) }
    } finally in.close()
    md.digest()
  }

  private[this] def compareUnsigned(a: Array[Byte], b: Array[Byte]): Int = {
    val n = math.min(a.length, b.length)
    var i = 0
    while (i < n) {
      val c = (a(i) & 0xff) - (b(i) & 0xff)
      if (c != 0) return c
      i += 1
    }
    a.length - b.length
  }

  /** `git ls-files -co --exclude-standard -z` in `root`, as raw path byte strings. */
  private[this] def gitLsFiles(root: Path): Seq[Array[Byte]] = {
    val pb = new ProcessBuilder("git", "ls-files", "-co", "--exclude-standard", "-z")
      .directory(root.toFile)
      .redirectError(ProcessBuilder.Redirect.INHERIT)
    val proc =
      try pb.start()
      catch {
        case e: java.io.IOException =>
          throw new IllegalStateException(s"markTestRun: cannot run git: ${e.getMessage}", e)
      }
    proc.getOutputStream.close()
    val out = readAll(proc.getInputStream)
    val rc = proc.waitFor()
    if (rc != 0)
      throw new IllegalStateException(
        s"markTestRun: 'git ls-files -co --exclude-standard -z' exited $rc in $root; " +
          "the marker requires a git work tree and was not written"
      )
    val paths = ArrayBuffer.empty[Array[Byte]]
    var start = 0
    var i = 0
    while (i < out.length) {
      if (out(i) == 0) {
        if (i > start) paths += java.util.Arrays.copyOfRange(out, start, i)
        start = i + 1
      }
      i += 1
    }
    if (start < out.length) paths += java.util.Arrays.copyOfRange(out, start, out.length)
    paths.toSeq
  }

  /** One `shasum -a 256 <path>` output line, as bytes. */
  private[this] def shasumLine(digestHex: String, pathBytes: Array[Byte]): Array[Byte] = {
    val needsEscape = pathBytes.exists(b => b == '\\'.toByte || b == '\n'.toByte)
    val out = new ByteArrayOutputStream()
    if (needsEscape) out.write('\\'.toInt)
    out.write(digestHex.getBytes(StandardCharsets.US_ASCII))
    out.write(' '.toInt)
    out.write(' '.toInt)
    pathBytes.foreach { b =>
      if (needsEscape && b == '\\'.toByte) { out.write('\\'.toInt); out.write('\\'.toInt) }
      else if (needsEscape && b == '\n'.toByte) { out.write('\\'.toInt); out.write('n'.toInt) }
      else out.write(b.toInt)
    }
    out.write('\n'.toInt)
    out.toByteArray
  }

  /** The section 8.1 `inputs-sha256` value for the work tree at `root`. */
  def inputsSha256(root: Path): (String, Int) = {
    val relevant = gitLsFiles(root).filter { bytes =>
      val asLatin1 = new String(bytes, StandardCharsets.ISO_8859_1)
      val file = root.resolve(new String(bytes, StandardCharsets.UTF_8))
      isRelevant(asLatin1) && Files.isRegularFile(file)
    }
    val sorted = relevant.sortWith((a, b) => compareUnsigned(a, b) < 0)
    val all = MessageDigest.getInstance("SHA-256")
    sorted.foreach { bytes =>
      val file = root.resolve(new String(bytes, StandardCharsets.UTF_8))
      all.update(shasumLine(hex(sha256OfFile(file)), bytes))
    }
    (hex(all.digest()), sorted.size)
  }

  /**
   * The inputs hash as computed when sbt evaluated this build's settings, with the UTC time of that
   * evaluation. `result` is Left(reason) when it could not be computed (for example outside a git
   * work tree): loading the build still succeeds, and only `markTestRun` fails.
   */
  final case class LoadedInputs(computedAt: String, result: Either[String, (String, Int)])

  private def nowUtc(): String =
    DateTimeFormatter.ISO_INSTANT.format(Instant.now().truncatedTo(ChronoUnit.SECONDS))

  private def loadInputs(root: Path): LoadedInputs = {
    val at = nowUtc()
    try LoadedInputs(at, Right(inputsSha256(root)))
    catch {
      case scala.util.control.NonFatal(e) =>
        LoadedInputs(at, Left(s"${e.getClass.getSimpleName}: ${e.getMessage}"))
    }
  }

  val markTestRunLoadInputs = settingKey[LoadedInputs](
    "Internal: section 8.1 inputs hash computed when sbt loaded this build (R2-L1)."
  )
  val markTestRun = taskKey[Unit](
    "Requires policy and format checks, hashes inputs, runs every test task and the Python " +
      "dataset checks and, only if all " +
      "pass and the inputs equal those sbt loaded, writes .claude/.last-test-run (v1)."
  )

  private def describe(h: (String, Int)): String = s"inputs-sha256=${h._1} over ${h._2} files"

  private def fail(msg: String): Nothing =
    throw new sbt.internal.util.MessageOnlyException(
      s"$msg The marker $MarkerRelativePath was NOT written."
    )

  /** Fails, writing nothing, unless the load-time hash exists and equals `current`. */
  private def requireLoaded(loaded: LoadedInputs, stage: String, current: (String, Int)): Unit =
    loaded.result match {
      case Left(reason) =>
        fail(
          s"markTestRun: the inputs hash could not be computed when sbt loaded the build " +
            s"(${loaded.computedAt}): $reason. The marker requires a git work tree."
        )
      case Right(atLoad) if atLoad != current =>
        fail(
          s"markTestRun: relevant inputs changed after sbt loaded the build (at load " +
            s"${loaded.computedAt}: ${describe(atLoad)}; $stage: ${describe(current)}). This sbt " +
            "may be running a build definition, or checking sources, that differ from the files " +
            "on disk. Stop editing relevant files, then `reload` (or start a new sbt) and rerun " +
            "`sbt check`."
        )
      case Right(_) => ()
    }

  /**
   * Recomputes the inputs hash after the tests passed and writes the marker only if it equals both
   * `before` (computed before compilation and testing started, review finding M2) and the load-time
   * hash (R2-L1). Any relevant file created, changed, or removed since sbt loaded the build
   * therefore fails the task and leaves any existing marker untouched.
   */
  private def writeIfUnchanged(
      root: Path,
      loaded: LoadedInputs,
      before: (String, Int),
      log: sbt.util.Logger
  ): String = {
    val after = inputsSha256(root)
    if (after != before)
      fail(
        s"markTestRun: relevant inputs changed while tests ran (before: ${describe(before)}; " +
          s"after: ${describe(after)}). Stop editing relevant files and rerun `sbt check`."
      )
    requireLoaded(loaded, "after tests", after)
    write(root, after, log)
  }

  /**
   * The only definition of `markTestRun`, for the aggregating root project. In one invocation and
   * in this order: 0. at build load, `markTestRunLoadInputs` hashes the inputs (R2-L1);
   *   1. verifyBuildPolicy, scalafmtSbtCheck and scalafmtCheckAll (all projects) must pass (L1),
   *      and so must datasetPythonEnv (python3 with the pinned PyYAML; D4, F3);
   *   2. the inputs are hashed again before anything is compiled or tested and must equal step 0;
   *   3. every Test / test task in the build runs (compiling as needed) and must pass, and so must
   *      the Python dataset checks datasetManifestValidation and datasetPythonTests (D4, F3);
   *   4. the inputs are hashed again; the marker is written only if steps 0, 2 and 4 are equal.
   * A failure at any step leaves the marker untouched. The outer task's dependencies (step 1)
   * finish before its body (step 2); the inner task (steps 3-4) exists only after that body ran.
   */
  def rootSettings: Seq[Def.Setting[_]] = Seq(
    markTestRunLoadInputs := loadInputs(baseDirectory.value.toPath),
    markTestRun := Def.taskDyn {
      val _ = (
        BuildPolicy.verifyBuildPolicy.value,
        (Compile / scalafmtSbtCheck).all(ScopeFilter(inAnyProject)).value,
        scalafmtCheckAll.all(ScopeFilter(inAnyProject)).value,
        DatasetChecks.datasetPythonEnv.value
      )
      val root = baseDirectory.value.toPath
      val loaded = markTestRunLoadInputs.value
      val before = inputsSha256(root)
      streams.value.log.info(
        s"markTestRun: ${describe(before)} before tests; " +
          loaded.result.fold(
            reason => s"load-time hash unavailable ($reason)",
            atLoad => s"at build load (${loaded.computedAt}): ${describe(atLoad)}"
          )
      )
      requireLoaded(loaded, "before tests", before)
      Def.task {
        val _ = (
          (Test / test).all(ScopeFilter(inAnyProject)).value,
          DatasetChecks.datasetManifestValidation.value,
          DatasetChecks.datasetPythonTests.value
        )
        writeIfUnchanged(root, loaded, before, streams.value.log)
        ()
      }
    }.value
  )

  /** Atomically replaces the marker with the given inputs hash. Returns the marker text. */
  private def write(root: Path, hashed: (String, Int), log: sbt.util.Logger): String = {
    val (inputs, count) = hashed
    val timestamp =
      DateTimeFormatter.ISO_INSTANT.format(Instant.now().truncatedTo(ChronoUnit.SECONDS))
    val content =
      s"format=$Format\n" +
        s"timestamp=$timestamp\n" +
        s"inputs-sha256=$inputs\n"
    val marker = root.resolve(MarkerRelativePath)
    Files.createDirectories(marker.getParent)
    val tmp = Files.createTempFile(marker.getParent, ".last-test-run.", ".tmp")
    try {
      Files.write(tmp, content.getBytes(StandardCharsets.US_ASCII))
      Files.move(
        tmp,
        marker,
        StandardCopyOption.ATOMIC_MOVE,
        StandardCopyOption.REPLACE_EXISTING
      )
    } finally Files.deleteIfExists(tmp)
    log.info(
      s"markTestRun: wrote $MarkerRelativePath (inputs-sha256=$inputs over $count relevant files)"
    )
    content
  }
}
