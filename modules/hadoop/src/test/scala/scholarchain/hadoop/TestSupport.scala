package scholarchain.hadoop

import java.io.{BufferedReader, InputStreamReader}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.util.zip.GZIPInputStream

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import scholarchain.core.config.HadoopConfig
import scholarchain.core.ids.RunIdGenerator

/** Shared helpers of the hadoop test suites. */
object TestSupport {

  /** The repository root (the directory holding `build.sbt` and `datasets/`). */
  lazy val repoRoot: Path = {
    var p = Path.of(sys.props("user.dir")).toAbsolutePath
    while (
      p != null && !(Files
        .exists(p.resolve("build.sbt")) && Files.isDirectory(p.resolve("datasets")))
    )
      p = p.getParent
    require(p != null, "repository root not found")
    p
  }

  def sample(rel: String): Path = repoRoot.resolve("datasets/samples").resolve(rel)

  val Records = "dblp/phase4/dblp-phase4-records.synthetic.xml"
  val Giant = "dblp/phase4/dblp-phase4-giant-team.synthetic.xml"
  val CommonName = "dblp/phase4/dblp-phase4-common-name.synthetic.xml"
  val SplitStress = "dblp/phase4/dblp-phase4-split-stress.synthetic.xml"
  val Malformed4 = "dblp/phase4/malformed/dblp-phase4.synthetic.malformed.xml"

  /** Snapshot label given to the synthetic fixtures (they have none of their own). */
  val SyntheticSnapshot = "synthetic-phase4"

  def runId(seed: Long): String = RunIdGenerator.seeded(seed).nextRunId()

  def tempDir(prefix: String): Path = Files.createTempDirectory(prefix)

  /** A `file://` root URI without a trailing slash (CuratedLayout.validateRoot). */
  def rootUri(dir: Path): String = s"file://${dir.toAbsolutePath}"

  /** Local-runner configuration with every Hadoop scratch directory under `dir`. */
  def localConf(dir: Path): Configuration = {
    val conf = new Configuration()
    conf.set("mapreduce.framework.name", "local")
    conf.set("fs.defaultFS", "file:///")
    conf.set("hadoop.tmp.dir", dir.resolve("hadoop-tmp").toString)
    conf.set("mapreduce.cluster.local.dir", dir.resolve("local").toString)
    conf.set("mapreduce.jobtracker.staging.root.dir", dir.resolve("staging").toString)
    // Job.waitForCompletion polls every 5 s by default; local jobs finish in well under that.
    conf.setInt("mapreduce.client.completion.pollinterval", 100)
    // Review R9-MINOR-4 (test runtime): the local runner runs one map and one reduce task at a
    // time by default and gives every map task a 100 MB sort buffer; the test inputs are small,
    // so tasks run 4 at a time with a 16 MB buffer. Output is per partition and independent of
    // task scheduling, so the files are unchanged (the determinism tests compare bytes).
    conf.setInt("mapreduce.local.map.tasks.maximum", 4)
    conf.setInt("mapreduce.local.reduce.tasks.maximum", 4)
    conf.setInt("mapreduce.task.io.sort.mb", 16)
    conf
  }

  def hadoopConfig(
      root: String,
      threshold: Int = 100,
      reduces: Int = 2,
      maxBlockSize: Int = 500,
      policy: String = "chunk-sorted-v1"
  ): HadoopConfig =
    HadoopConfig(
      configVersion = 1,
      outputRoot = root,
      oversizeTeamThreshold = threshold,
      maxBlockSize = maxBlockSize,
      oversizeBlockPolicy = policy,
      reduceTasks = reduces,
      jobReduceTasks = Map.empty,
      titlePrefixTokens = 3,
      titleTokenMinLength = 4
    )

  def readGzLines(p: Path): Vector[String] = {
    val r = new BufferedReader(
      new InputStreamReader(new GZIPInputStream(Files.newInputStream(p)), StandardCharsets.UTF_8)
    )
    try Iterator.continually(r.readLine()).takeWhile(_ != null).toVector
    finally r.close()
  }

  /** `file:` URI (with or without trailing slash) to a local path. */
  def localPath(uri: String): Path = Path.of(java.net.URI.create(uri.stripSuffix("/")))

  /** Part files of an output directory, sorted by name. */
  def partFiles(dir: Path): Vector[Path] =
    if (!Files.isDirectory(dir)) Vector.empty
    else
      Files
        .list(dir)
        .iterator()
        .asScala
        .toVector
        .filter(_.getFileName.toString.matches("part-r-[0-9]{5}\\.jsonl\\.gz"))
        .sortBy(_.getFileName.toString)

  def linesOf(dirUri: String): Vector[String] = partFiles(localPath(dirUri)).flatMap(readGzLines)

  /**
   * (line count, lowercase hex sha256 of the lines, each followed by `\n`, in part-file order) of
   * an output directory: an output pin (work order HX4 item 2) that does not depend on gzip bytes.
   */
  def linesDigest(dir: Path): (Int, String) = {
    val md = java.security.MessageDigest.getInstance("SHA-256")
    val ls = partFiles(dir).flatMap(readGzLines)
    ls.foreach(l => md.update((l + "\n").getBytes(StandardCharsets.UTF_8)))
    (ls.size, md.digest().map(b => f"${b & 0xff}%02x").mkString)
  }

  /** Every regular file under `dir`, as relative path strings, sorted. */
  def allFiles(dir: Path): Vector[String] =
    Files
      .walk(dir)
      .iterator()
      .asScala
      .toVector
      .filter(Files.isRegularFile(_))
      .map(p => dir.relativize(p).toString)
      .sorted

  /**
   * Every directory under `dir` (not `dir` itself), as relative path strings, sorted; empty
   * directories included (review R3-MINOR-1(a)).
   */
  def allDirs(dir: Path): Vector[String] =
    Files
      .walk(dir)
      .iterator()
      .asScala
      .toVector
      .filter(p => Files.isDirectory(p) && p != dir)
      .map(p => dir.relativize(p).toString)
      .sorted

  /** Deletes a test's temporary directory tree (test scratch space only). */
  def deleteTree(dir: Path): Unit =
    if (Files.exists(dir))
      Files.walk(dir).iterator().asScala.toVector.reverse.foreach(p => Files.deleteIfExists(p))
}
