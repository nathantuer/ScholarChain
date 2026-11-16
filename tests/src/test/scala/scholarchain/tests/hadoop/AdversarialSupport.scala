package scholarchain.tests.hadoop

import java.io.{BufferedReader, InputStreamReader}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.util.zip.GZIPInputStream

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import scholarchain.core.config.HadoopConfig
import scholarchain.core.ids.RunIdGenerator

/**
 * Local-runner helpers of the test-engineer adversarial Hadoop suites (work order TE1). Modelled on
 * the hadoop module's own `TestSupport`, which the `tests` project cannot see. Everything here is
 * test scratch space: inputs are synthetic strings written under a temporary directory, never under
 * `datasets/`.
 */
object AdversarialSupport {

  def runId(seed: Long): String = RunIdGenerator.seeded(seed).nextRunId()

  def tempDir(prefix: String): Path = Files.createTempDirectory(prefix)

  /** A `file://` root URI without a trailing slash (`CuratedLayout.validateRoot`). */
  def rootUri(dir: Path): String = s"file://${dir.toAbsolutePath}"

  /**
   * Local-runner configuration, every Hadoop scratch directory under `dir`. `splitMax` caps the
   * input split size so one uncompressed XML file is cut into many splits (record-boundary test).
   * `maxRecordBytes` lowers the DBLP per-record byte limit (`OVERSIZE_RECORD` test).
   */
  def localConf(dir: Path, splitMax: Option[Long], maxRecordBytes: Option[Int]): Configuration = {
    val conf = new Configuration()
    conf.set("mapreduce.framework.name", "local")
    conf.set("fs.defaultFS", "file:///")
    conf.set("hadoop.tmp.dir", dir.resolve("hadoop-tmp").toString)
    conf.set("mapreduce.cluster.local.dir", dir.resolve("local").toString)
    conf.set("mapreduce.jobtracker.staging.root.dir", dir.resolve("staging").toString)
    conf.setInt("mapreduce.client.completion.pollinterval", 100)
    conf.setInt("mapreduce.local.map.tasks.maximum", 4)
    conf.setInt("mapreduce.local.reduce.tasks.maximum", 4)
    conf.setInt("mapreduce.task.io.sort.mb", 16)
    splitMax.foreach { m =>
      conf.setLong("mapreduce.input.fileinputformat.split.maxsize", m)
      conf.setLong("mapreduce.input.fileinputformat.split.minsize", 1L)
    }
    maxRecordBytes.foreach(b => conf.setInt("scholarchain.hadoop.dblp.max-record-bytes", b))
    conf
  }

  def hadoopConfig(
      root: String,
      threshold: Int,
      maxBlockSize: Int,
      policy: String,
      reduces: Int = 2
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

  private val PartName = "part-r-[0-9]{5}\\.jsonl\\.gz"

  /** Every gzip part file under `dir` (any depth), as (path relative to `dir`, path), sorted. */
  def partFilesUnder(dir: Path): Vector[(String, Path)] =
    if (!Files.isDirectory(dir)) Vector.empty
    else
      Files
        .walk(dir)
        .iterator()
        .asScala
        .toVector
        .filter(p => Files.isRegularFile(p) && p.getFileName.toString.matches(PartName))
        .map(p => dir.relativize(p).toString.replace('\\', '/') -> p)
        .sortBy(_._1)

  /** Lines of every part file under `root` whose relative path contains every one of `parts`. */
  def linesWhere(root: Path, parts: String*): Vector[String] =
    partFilesUnder(root)
      .filter((rel, _) => parts.forall(rel.contains))
      .flatMap(p => readGzLines(p._2))

  def json(line: String): ujson.Value = ujson.read(line)

  def str(v: ujson.Value, k: String): Option[String] =
    v.obj.get(k).flatMap(x => if (x.isNull) None else Some(x.str))

  /** Deletes a test's temporary directory tree (test scratch space only). */
  def deleteTree(dir: Path): Unit =
    if (Files.exists(dir))
      Files.walk(dir).iterator().asScala.toVector.reverse.foreach(p => Files.deleteIfExists(p))
}
