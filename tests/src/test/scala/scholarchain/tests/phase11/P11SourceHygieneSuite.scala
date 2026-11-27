package scholarchain.tests.phase11

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}

import scala.jdk.CollectionConverters.*

import munit.FunSuite
import scholarchain.tests.hadoop.AdversarialFixtures
import scholarchain.tests.phase11.P11.{fromCodePoints, isControlLike}

/**
 * AG-05 (docs/autograder-repair-backlog.md) and review R-P11-1A F1 and F5 (paths in tests/): the
 * adversarial fixtures keep their invisible and bidirectional characters at run time, but the
 * sources spell them as escapes. The expected values below are built from code points, an
 * independent spelling, so a change to an escape that changed a runtime value fails here.
 */
class P11SourceHygieneSuite extends FunSuite {
  import AdversarialFixtures.*

  private def cps(s: String): Vector[Int] = s.codePoints().toArray.toVector

  private def ascii(s: String): Vector[Int] = s.map(_.toInt).toVector

  test("AG-05: ZeroWidthName is Ali U+200B ce Zero U+200D Width, code point by code point") {
    assertEquals(
      cps(ZeroWidthName),
      ascii("Ali") ++ Vector(0x200b) ++ ascii("ce Zero") ++ Vector(0x200d) ++ ascii("Width")
    )
  }

  test("AG-05: BidiName is U+202E Bidi U+202C Override-Name, code point by code point") {
    assertEquals(
      cps(BidiName),
      Vector(0x202e) ++ ascii("Bidi") ++ Vector(0x202c) ++ ascii(" Override-Name")
    )
    assertEquals(BidiName.length, 20)
  }

  test("AG-05: the UniZero and UniBidi titles and the BOM keep their runtime values") {
    assertEquals(
      cps(UniZeroTitle),
      ascii("Zero") ++ Vector(0x200b) ++ ascii("Width Title Words")
    )
    assertEquals(
      cps(UniBidiTitle),
      ascii("Bidi ") ++ Vector(0x202e) ++ ascii("control") ++ Vector(0x202c) ++ ascii(" Title")
    )
    assertEquals(Bom, fromCodePoints(0xfeff))
  }

  test("AG-05: the fixture records still carry the same characters in their DBLP text") {
    val bidi = specials.find(_.key == key("UniBidi")).get.text
    assert(bidi.contains(s"<title>${fromCodePoints(0x42, 0x69, 0x64, 0x69, 0x20, 0x202e)}"))
    assert(bidi.contains(s"<author>${fromCodePoints(0x202e)}Bidi${fromCodePoints(0x202c)} "))
    val zero = specials.find(_.key == key("UniZero")).get.text
    assert(zero.contains(s"Zero${fromCodePoints(0x200b)}Width Title Words"))
    assert(zero.contains(s"Ali${fromCodePoints(0x200b)}ce Zero${fromCodePoints(0x200d)}Width"))
  }

  /** The repository root: the nearest ancestor of the working directory that has build.sbt. */
  private def root: Path = {
    var p = Paths.get("").toAbsolutePath
    while (p != null && !Files.exists(p.resolve("build.sbt"))) p = p.getParent
    assert(p != null, "repository root not found")
    p
  }

  test("AG-05: no file under tests/src holds a raw control, bidi, zero-width or BOM character") {
    val base = root.resolve("tests").resolve("src")
    val files = Files.walk(base).iterator().asScala.filter(Files.isRegularFile(_)).toVector
    assert(files.size > 30, s"precondition: tests/src scanned (${files.size} files)")
    val hits = files.flatMap { f =>
      val text = new String(Files.readAllBytes(f), StandardCharsets.UTF_8)
      text.split(P11.LF, -1).toVector.zipWithIndex.flatMap { (line, i) =>
        line
          .stripSuffix(P11.CR)
          .codePoints()
          .toArray
          .toVector
          .filter(cp => cp != '\t' && isControlLike(cp))
          .map(cp => f"${base.relativize(f)}:${i + 1}: U+$cp%04X")
      }
    }
    assertEquals(hits, Vector(), hits.mkString("\n"))
  }
}
