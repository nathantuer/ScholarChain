package scholarchain.hadoop

import java.io.{ByteArrayOutputStream, PrintStream}
import java.nio.file.{Files, Path}

import org.apache.hadoop.conf.Configuration
import scholarchain.core.config.{ConfigSource, HadoopConfigLoader}
import scholarchain.hadoop.pipeline.HadoopDriver

/**
 * Work order HX5 (review R21 M3-NIT-3): the command-line arguments of `HadoopDriver.run`. Usage
 * errors exit 2 before any configuration is read: an odd argument count, a value where an option is
 * expected, an unknown option, a repeated single-valued option, a known option where a value is
 * expected (HX7). A missing `--config`, an unreadable configuration file, and (with a valid
 * configuration, HX7) a malformed `--input` or `--started-at` exit 1. No pipeline runs here.
 */
class HadoopDriverSuite extends munit.FunSuite {

  /** (exit status, stderr text) of one driver call. */
  private def run(args: String*): (Int, String) = {
    val err = new ByteArrayOutputStream()
    val saved = System.err
    System.setErr(new PrintStream(err, true, "UTF-8"))
    try {
      val d = new HadoopDriver
      d.setConf(new Configuration(false))
      val code = d.run(args.toArray)
      (code, err.toString("UTF-8"))
    } finally System.setErr(saved)
  }

  private val Missing = "/nonexistent/scholarchain-hx5/hadoop.conf"
  private val In = "dblp:synthetic-phase4:file:///nonexistent/x.xml"

  test("HX5 (R21 M3-NIT-3): HadoopDriver usage errors exit 2, run failures exit 1") {
    // usage errors (2)
    val (odd, oddErr) = run("--config")
    assertEquals(odd, 2)
    assert(oddErr.contains("usage: HadoopDriver"), oddErr)
    assertEquals(run("config", Missing)._1, 2)
    val (unk, unkErr) = run("--config", Missing, "--inptu", In, "--bogus", "1")
    assertEquals(unk, 2)
    assert(unkErr.contains("unknown option(s): --inptu --bogus"), unkErr)
    HadoopDriver.SingleValued.foreach { k =>
      val (rep, repErr) = run("--config", Missing, k, "a", k, "b")
      assertEquals(rep, 2, k)
      assert(repErr.contains(s"repeated option(s): $k"), repErr)
    }
    // --input may repeat: the error is then the missing configuration file (1), not usage
    val (two, twoErr) = run("--config", Missing, "--input", In, "--input", In)
    assertEquals(two, 1)
    assert(twoErr.startsWith("HadoopDriver failed: "), twoErr)
    assert(!twoErr.contains("usage:"), twoErr)
    // run failures (1)
    val (noCfg, noCfgErr) = run("--input", In)
    assertEquals(noCfg, 1)
    assert(noCfgErr.contains("HadoopDriver failed: usage: HadoopDriver"), noCfgErr)
    assertEquals(run()._1, 1)
    // the option set is exactly the documented one
    assertEquals(
      HadoopDriver.Options,
      Set("--config", "--input", "--run-id", "--started-at", "--code-version")
    )
  }

  /** Temp directories created by `validConfig()` in the current test (review R23-NIT-2). */
  private val tempDirs = scala.collection.mutable.ArrayBuffer.empty[Path]

  /** Deletes every temp directory the test created, deepest paths first (R23-NIT-2). */
  override def afterEach(context: AfterEach): Unit = {
    try
      tempDirs.foreach { dir =>
        if (Files.exists(dir)) {
          val walk = Files.walk(dir)
          try
            walk
              .sorted(java.util.Comparator.reverseOrder[Path]())
              .forEach(p => Files.delete(p))
          finally walk.close()
        }
      }
    finally {
      tempDirs.clear()
      super.afterEach(context)
    }
  }

  /** A valid Hadoop configuration file in a fresh temp directory (never used for a run here). */
  private def validConfig(): Path = {
    val dir = Files.createTempDirectory("scholarchain-hx7-driver")
    tempDirs += dir
    val out = dir.resolve("out").toUri.toString
    val f = dir.resolve("hadoop.conf")
    Files.writeString(
      f,
      s"""scholarchain {
         |  config-version = 1
         |  hadoop {
         |    output-root = "$out"
         |    oversize-team-threshold = 100
         |    max-block-size = 500
         |    oversize-block-policy = "chunk-sorted-v1"
         |    reduce-tasks = 1
         |    blocking {
         |      title-prefix-words = 3
         |      title-word-min-length = 4
         |    }
         |  }
         |}
         |""".stripMargin
    )
    f
  }

  test("HX7 (R22 F2-MINOR-1): with a valid configuration, a malformed --input exits 1") {
    val cfg = validConfig()
    // the configuration itself loads (so the failure below is the --input check, not the file)
    assert(
      HadoopConfigLoader.load(sys.env, ConfigSource.File(cfg)).isRight,
      HadoopConfigLoader.load(sys.env, ConfigSource.File(cfg))
    )
    val bad = "nosuchsource:s:file:///x"
    val (code, err) = run("--config", cfg.toString, "--input", bad)
    assertEquals(code, 1)
    assert(
      err.contains(
        s"HadoopDriver failed: malformed --input '$bad' (expected <source key>:<snapshot>:<uri>)"
      ),
      err
    )
    val (code2, err2) = run("--config", cfg.toString, "--input", "dblp-only")
    assertEquals(code2, 1)
    assert(err2.contains("malformed --input 'dblp-only'"), err2)
    assert(!Files.exists(cfg.getParent.resolve("out")))
  }

  test("HX7 (R22 F2-NIT-1): with a valid configuration, a malformed --started-at exits 1") {
    val cfg = validConfig()
    val (code, err) =
      run("--config", cfg.toString, "--input", In, "--started-at", "not-an-instant")
    assertEquals(code, 1)
    // the exact stderr text (R23-NIT-2): the java.time parse message of Instant.parse, one line
    assertEquals(
      err,
      "HadoopDriver failed: Text 'not-an-instant' could not be parsed at index 0" +
        System.lineSeparator()
    )
    assert(!Files.exists(cfg.getParent.resolve("out")))
  }

  test("HX7 (R22 F2-NIT-2): a known option in a value position is a usage error (exit 2)") {
    val cfg = validConfig().toString
    // before HX7 this was a malformed --input '--run-id' (exit 1)
    val (c2, e2) = run("--config", cfg, "--input", "--run-id")
    assertEquals(c2, 2)
    assert(e2.contains("option(s) in a value position: --run-id"), e2)
    assert(e2.contains("usage: HadoopDriver"), e2)
    assert(!e2.contains("HadoopDriver failed"), e2)
    HadoopDriver.Options.toVector.sorted.foreach { k =>
      val (c, e) = run("--config", cfg, "--input", In, "--code-version", k)
      assertEquals(c, 2, k)
      assert(e.contains(s"option(s) in a value position: $k"), e)
    }
  }
}
