import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit

import sbt.Keys.{baseDirectory, streams}
import sbt.{Def, taskKey}

/**
 * Python dataset checks inside `sbt check` (Phase 3 human decision D4, follow-up F3).
 *
 *   - `datasetPythonEnv`: runs `python3` from PATH, requires PyYAML importable with
 *     `yaml.__version__` equal to `Versions.pyyaml` (the ledger pin), and logs the interpreter
 *     path, the Python version and the PyYAML location.
 *   - `datasetManifestValidation`: `python3 -B -P datasets/scripts/validate_manifest.py`.
 *   - `datasetPythonTests`: `python3 -B -P -m unittest discover -s datasets/tests`; it also fails
 *     when the output does not report `Ran N tests` with N > 0 and a final `OK` line, and when the
 *     unittest summary reports any skipped test (`OK (skipped=N)`, N > 0; review finding n2).
 *
 * Every child runs with `-B -P` (review finding n1): `-P` (Python 3.11+, the same as
 * PYTHONSAFEPATH) keeps the working directory (the repository root) or the script directory off the
 * front of sys.path, so a stray `yaml.py` or other module there cannot shadow PyYAML or the
 * standard library. Scripts and tests that need their own directory insert it themselves. `-I` is
 * not used: it would also drop PYTHONPATH and the user site directory, where PyYAML may
 * legitimately live. `datasetPythonEnv` first runs `python3 -I -c` (no PyYAML import, so nothing
 * can be shadowed) to require Python 3.11 or later and fails with a clear message otherwise, before
 * any `-P` command.
 *
 * Every child runs from the repository root with `PYTHONDONTWRITEBYTECODE=1` added to the inherited
 * environment, and fails the task on a non-zero exit or a timeout. Output goes to
 * target/dataset-checks/<task>.log (ignored by git, excluded from the test-marker hash) and is
 * replayed into the sbt log.
 *
 * Environment prerequisite outside sbt's control: a `python3` on PATH with PyYAML at exactly
 * `Versions.pyyaml`. The build never installs anything (no pip). Python's own environment variables
 * (PYTHONPATH, PYTHONHOME, PYTHONNOUSERSITE, PYTHONSAFEPATH, PYTHONWARNINGS, and the user site
 * directory) are inherited and can change what the interpreter imports.
 *
 * `markTestRun` (project/TestMarker.scala) requires `datasetPythonEnv` before it hashes the inputs
 * and requires the validation and the tests to pass, next to every Scala `Test / test`, before it
 * writes the marker.
 */
object DatasetChecks {

  val datasetPythonEnv = taskKey[String](
    "Checks python3 on PATH and that PyYAML equals the ledger pin Versions.pyyaml; returns a summary."
  )
  val datasetManifestValidation = taskKey[Unit](
    "Runs python3 -B -P datasets/scripts/validate_manifest.py from the repository root."
  )
  val datasetPythonTests = taskKey[Int](
    "Runs python3 -B -P -m unittest discover -s datasets/tests; returns the number of tests run."
  )

  final val Interpreter = "python3"

  /** Flags for every child that imports project or third-party code (n1). `-P` needs 3.11+. */
  final val PythonFlags: Seq[String] = Seq("-B", "-P")

  /** Minimum Python (major, minor): `-P` was added in Python 3.11. */
  final val MinPython: (Int, Int) = (3, 11)

  private val EnvTimeoutSeconds = 60L
  private val ValidationTimeoutSeconds = 300L
  private val TestsTimeoutSeconds = 600L

  // Prints "major.minor". Runs with -I (available since 3.4) and imports only sys.
  private val versionProbe: String = "import sys; print('%d.%d' % sys.version_info[:2])"

  // Prints key=value lines; exit 3 when PyYAML cannot be imported. No secret is read or printed.
  private val envProbe: String =
    Seq(
      "import sys",
      "print('executable=' + sys.executable)",
      "print('python=' + sys.version.split()[0])",
      "try:",
      "    import yaml",
      "except Exception as e:",
      "    print('pyyaml-error=' + type(e).__name__ + ': ' + str(e))",
      "    sys.exit(3)",
      "print('pyyaml=' + str(getattr(yaml, '__version__', '<no __version__>')))",
      "print('pyyaml-file=' + str(getattr(yaml, '__file__', '<unknown>')))"
    ).mkString("\n")

  private def fail(msg: String): Nothing =
    throw new sbt.internal.util.MessageOnlyException(msg)

  /** Runs `cmd` in `root`; returns (exit code, output lines). Fails on start error or timeout. */
  private def run(
      task: String,
      root: Path,
      cmd: Seq[String],
      timeoutSeconds: Long
  ): (Int, Seq[String]) = {
    val logDir = root.resolve("target").resolve("dataset-checks")
    Files.createDirectories(logDir)
    val logFile = logDir.resolve(s"$task.log")
    val pb = new ProcessBuilder(cmd: _*)
      .directory(root.toFile)
      .redirectErrorStream(true)
      .redirectOutput(logFile.toFile)
      .redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null")))
    pb.environment().put("PYTHONDONTWRITEBYTECODE", "1")
    val proc =
      try pb.start()
      catch {
        case e: java.io.IOException =>
          fail(
            s"$task: cannot start '${cmd.head}' (${e.getMessage}). Environment prerequisite: " +
              s"a $Interpreter on PATH with PyYAML ${Versions.pyyaml}; the build installs nothing."
          )
      }
    if (!proc.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
      proc.destroyForcibly()
      proc.waitFor(10, TimeUnit.SECONDS)
      fail(s"$task: '${cmd.mkString(" ")}' did not finish within $timeoutSeconds s (see $logFile)")
    }
    val lines =
      new String(Files.readAllBytes(logFile), StandardCharsets.UTF_8).split("\n", -1).toSeq
    (proc.exitValue(), if (lines.lastOption.contains("")) lines.init else lines)
  }

  private def replay(task: String, lines: Seq[String], log: sbt.util.Logger): Unit =
    lines.foreach(l => log.info(s"$task: $l"))

  private val RanLine = """^Ran ([0-9]+) tests? in .*$""".r
  // unittest's final summary: "OK", "OK (skipped=2)", "FAILED (failures=1, skipped=3)", ...
  private val SkippedCount = """\bskipped=([0-9]+)""".r

  /** Total skipped tests reported on unittest summary lines (`OK (...)` or `FAILED (...)`). */
  def skippedTests(lines: Seq[String]): Int =
    lines
      .filter(l => l.startsWith("OK (") || l.startsWith("FAILED ("))
      .flatMap(l => SkippedCount.findAllMatchIn(l).map(_.group(1).toInt))
      .sum

  def rootSettings: Seq[Def.Setting[_]] = Seq(
    datasetPythonEnv := {
      val log = streams.value.log
      val root = baseDirectory.value.toPath
      val task = "datasetPythonEnv"
      val (vrc, vlines) =
        run(task, root, Seq(Interpreter, "-B", "-I", "-c", versionProbe), EnvTimeoutSeconds)
      val found = vlines.mkString(" | ")
      val (minMajor, minMinor) = MinPython
      val versionOk = vlines.headOption.map(_.trim.split('.').toSeq) match {
        case Some(Seq(ma, mi)) if ma.nonEmpty && mi.nonEmpty && (ma + mi).forall(_.isDigit) =>
          ma.toInt > minMajor || (ma.toInt == minMajor && mi.toInt >= minMinor)
        case _ => false
      }
      if (vrc != 0 || !versionOk)
        fail(
          s"$task: Python $minMajor.$minMinor or later is required (the dataset checks run with " +
            s"${PythonFlags.mkString(" ")}; -P needs $minMajor.$minMinor+), but '$Interpreter' on " +
            s"PATH reported '$found' (exit $vrc). Put a Python $minMajor.$minMinor+ with " +
            s"PyYAML ${Versions.pyyaml} first on PATH."
        )
      val (rc, lines) =
        run(task, root, Seq(Interpreter) ++ PythonFlags ++ Seq("-c", envProbe), EnvTimeoutSeconds)
      val kv = lines.flatMap { l =>
        l.split("=", 2) match {
          case Array(k, v) => Seq(k -> v)
          case _ => Nil
        }
      }.toMap
      replay(task, lines, log)
      if (rc != 0)
        fail(
          s"$task: PyYAML ${Versions.pyyaml} is required (Versions.pyyaml) but '$Interpreter' " +
            s"exited $rc: ${kv.getOrElse("pyyaml-error", lines.mkString(" | "))}. Install " +
            s"PyYAML==${Versions.pyyaml} into the $Interpreter on PATH; the build does not install it."
        )
      kv.get("pyyaml") match {
        case Some(v) if v == Versions.pyyaml => ()
        case found =>
          fail(
            s"$task: PyYAML version mismatch: Versions.pyyaml pins ${Versions.pyyaml}, but " +
              s"${kv.getOrElse("executable", Interpreter)} imports " +
              s"${found.getOrElse("<unknown>")} from ${kv.getOrElse("pyyaml-file", "<unknown>")}."
          )
      }
      val summary =
        s"${kv.getOrElse("executable", Interpreter)} (Python ${kv.getOrElse("python", "?")}), " +
          s"PyYAML ${Versions.pyyaml} at ${kv.getOrElse("pyyaml-file", "?")}"
      log.info(s"$task: OK: $summary")
      summary
    },
    datasetManifestValidation := {
      val _ = datasetPythonEnv.value
      val log = streams.value.log
      val root = baseDirectory.value.toPath
      val task = "datasetManifestValidation"
      val cmd = Seq(Interpreter) ++ PythonFlags :+ "datasets/scripts/validate_manifest.py"
      log.info(s"$task: ${cmd.mkString(" ")}")
      val (rc, lines) = run(task, root, cmd, ValidationTimeoutSeconds)
      replay(task, lines, log)
      if (rc != 0) fail(s"$task: '${cmd.mkString(" ")}' exited $rc")
      log.info(s"$task: OK (exit 0)")
    },
    datasetPythonTests := {
      val _ = datasetPythonEnv.value
      val log = streams.value.log
      val root = baseDirectory.value.toPath
      val task = "datasetPythonTests"
      val cmd =
        Seq(Interpreter) ++ PythonFlags ++ Seq("-m", "unittest", "discover", "-s", "datasets/tests")
      log.info(s"$task: ${cmd.mkString(" ")}")
      val (rc, lines) = run(task, root, cmd, TestsTimeoutSeconds)
      replay(task, lines, log)
      if (rc != 0) fail(s"$task: '${cmd.mkString(" ")}' exited $rc")
      val ran = lines.collect { case RanLine(n) => n.toInt }
      val ok = lines.exists(l => l == "OK" || l.startsWith("OK ("))
      val skipped = skippedTests(lines)
      if (skipped > 0)
        fail(
          s"$task: the unittest summary reports $skipped skipped test(s); skips are not allowed " +
            "(every dataset check must run). Remove the skip or fix its precondition."
        )
      ran match {
        case Seq(n) if n > 0 && ok =>
          log.info(s"$task: OK: Ran $n Python tests (exit 0)")
          n
        case _ =>
          fail(
            s"$task: exit 0 but the output does not report 'Ran N tests' with N > 0 and 'OK' " +
              s"(found ${ran.mkString("[", ", ", "]")})"
          )
      }
    }
  )
}
