package scholarchain.er.eval

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.util.zip.ZipFile

import scala.jdk.CollectionConverters.*
import scala.util.Using

import scholarchain.er.review.QueueRun

/**
 * Work order ER-E2a item 6 (parent ER-E deliverable 4): labels exist only on the evaluation path.
 * Two scans, each with a positive control so that neither can pass vacuously:
 *   - a source scan of every main source outside `scholarchain/er/eval/` for references to the
 *     evaluation package, the label reader or a labels path;
 *   - a byte scan of every compiled main `.class` file outside `scholarchain/er/eval/` for the
 *     internal name `scholarchain/er/eval` (a reference to any eval class or member puts that name
 *     into the class constant pool).
 */
class LeakageGuardSuite extends munit.FunSuite {

  private val EvalPrefix = "scholarchain/er/eval/"

  private val Forbidden: Vector[String] = Vector(
    "scholarchain.er.eval",
    "er.eval.",
    "scholarchain/er/eval",
    "gold-set/labels",
    "labels-manifest",
    "LabelSet",
    "Labels.read",
    "EvaluateRun",
    "Evaluation."
  )

  /** The main classes location (a directory or a jar), found from a main class. */
  private def mainLocation: Path =
    Paths.get(classOf[QueueRun.Args].getProtectionDomain.getCodeSource.getLocation.toURI)

  /** The module root: the nearest ancestor of the main classes that holds the main sources. */
  private def moduleRoot: Path =
    Iterator
      .iterate(mainLocation.toAbsolutePath)(_.getParent)
      .takeWhile(_ != null)
      .find(p => Files.isDirectory(p.resolve("src/main/scala/scholarchain/er")))
      .getOrElse(fail(s"module root not found above $mainLocation"))

  private def sources: Vector[(String, String)] = {
    val base = moduleRoot.resolve("src/main/scala")
    Using
      .resource(Files.walk(base))(_.iterator().asScala.toVector)
      .filter(p => Files.isRegularFile(p) && p.getFileName.toString.endsWith(".scala"))
      .map(p => base.relativize(p).toString.replace('\\', '/') -> Files.readString(p))
  }

  private def classes: Vector[(String, Array[Byte])] = {
    val loc = mainLocation
    if (Files.isDirectory(loc))
      Using
        .resource(Files.walk(loc))(_.iterator().asScala.toVector)
        .filter(p => Files.isRegularFile(p) && p.getFileName.toString.endsWith(".class"))
        .map(p => loc.relativize(p).toString.replace('\\', '/') -> Files.readAllBytes(p))
    else
      Using.resource(new ZipFile(loc.toFile)) { z =>
        z.entries()
          .asScala
          .filter(e => !e.isDirectory && e.getName.endsWith(".class"))
          .map(e => e.getName -> Using.resource(z.getInputStream(e))(_.readAllBytes()))
          .toVector
      }
  }

  test("item 6: no main source outside eval/ references the evaluation or a labels path") {
    val all = sources
    val (eval, rest) = all.partition(_._1.startsWith(EvalPrefix))
    assert(eval.exists(_._2.contains("package scholarchain.er.eval")), "positive control")
    // NIT 4 (R-ER-E2a): the floor leaves headroom (21 scanned when written); the required
    // packages below keep the scan from passing vacuously.
    assert(rest.size > 15, s"too few sources scanned: ${rest.size}")
    val dirs = rest.map(_._1.split('/').dropRight(1).mkString("/")).toSet
    Vector("scoring", "cluster", "decision", "adjudication", "resolve", "review").foreach { d =>
      assert(dirs.contains(s"scholarchain/er/$d"), s"package $d not scanned")
    }
    def hitsOf(xs: Vector[(String, String)]): Vector[String] = for {
      (f, text) <- xs
      t <- Forbidden
      if text.contains(t)
    } yield s"$f: $t"
    // NIT 4: a planted reference in a synthetic, in-memory source is found (positive control).
    val planted = "scholarchain/er/review/Planted.scala" -> "import scholarchain.er.eval.Labels"
    assert(hitsOf(Vector(planted)).nonEmpty, "planted reference not detected")
    assertEquals(hitsOf(rest), Vector.empty[String])
  }

  test("item 6: no compiled main class outside eval/ refers to scholarchain/er/eval") {
    val needle = "scholarchain/er/eval".getBytes(StandardCharsets.UTF_8)
    def has(b: Array[Byte]): Boolean =
      b.indices.exists(i =>
        i + needle.length <= b.length && needle.indices.forall(j => b(i + j) == needle(j))
      )
    val all = classes
    val (eval, rest) = all.partition(_._1.startsWith(EvalPrefix))
    assert(eval.exists((n, b) => n.contains("EvaluateRun") && has(b)), "positive control")
    assert(rest.size > 20, s"too few classes scanned: ${rest.size}")
    assertEquals(rest.filter((_, b) => has(b)).map(_._1), Vector.empty[String])
  }
}
