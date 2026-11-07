package scholarchain.tests

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*

/**
 * Read-only access to committed repository artefacts for cross-module contract tests (review 02
 * NEW-L8). Nothing here writes, and nothing touches the network or AWS.
 *
 * The forked test JVM's working directory may be `tests/` or the repository root, so the root is
 * found by walking up from `user.dir` to the first directory that holds `build.sbt`, `datasets/`
 * and `modules/core/`.
 */
object DatasetArtefacts {

  lazy val repoRoot: Path = {
    val start = Paths.get(System.getProperty("user.dir")).toAbsolutePath.normalize
    Iterator
      .iterate(start)(_.getParent)
      .takeWhile(_ != null)
      .find { d =>
        Files.isRegularFile(d.resolve("build.sbt")) &&
        Files.isDirectory(d.resolve("datasets")) &&
        Files.isDirectory(d.resolve("modules").resolve("core"))
      }
      .getOrElse(
        throw new AssertionError(
          s"repository root (build.sbt + datasets/ + modules/core/) not found above $start"
        )
      )
  }

  def path(relative: String): Path = repoRoot.resolve(relative)

  def readUtf8(relative: String): String =
    new String(Files.readAllBytes(path(relative)), StandardCharsets.UTF_8)

  def readUtf8(p: Path): String = new String(Files.readAllBytes(p), StandardCharsets.UTF_8)

  def rel(p: Path): String = repoRoot.relativize(p).toString.replace('\\', '/')

  // File-name part of the work-order glob: any depth under datasets/samples, name
  // <anything>.real.<anything>.provenance.json.
  private val RealSidecarName = """^[^/]*\.real\.[^/]*\.provenance\.json$""".r

  /** Every real-sample provenance sidecar under `datasets/samples/`, sorted by path. */
  lazy val realSidecars: Vector[Path] = {
    val samples = path("datasets/samples")
    val s = Files.walk(samples)
    try
      s.iterator()
        .asScala
        .filter(Files.isRegularFile(_))
        .filter(p => RealSidecarName.matches(p.getFileName.toString))
        .toVector
        .sortBy(_.toString)
    finally s.close()
  }

  /** A parsed real-sample sidecar together with the sample file it describes. */
  final case class Sidecar(file: Path, json: ujson.Value) {
    def name: String = rel(file)
    def sourceKey: String = json("source_key").str
    def label: String = json("snapshot")("label").str
    def labelKind: String = json("snapshot")("label_kind").str
    def retrievalDate: String = json("retrieval_date").str
    def recordIds: Vector[String] = json("record_ids").arr.map(_.str).toVector
    def sampleFile: Path = {
      val n = file.getFileName.toString
      file.resolveSibling(n.stripSuffix(".provenance.json"))
    }
  }

  lazy val sidecars: Vector[Sidecar] =
    realSidecars.map(p => Sidecar(p, ujson.read(readUtf8(p))))
}
