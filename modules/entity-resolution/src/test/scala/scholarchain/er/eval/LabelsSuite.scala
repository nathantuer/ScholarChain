package scholarchain.er.eval

import java.nio.file.{Files, Path}

import scala.util.Using

import scholarchain.er.eval.synthetic.SyntheticEvalFixtures.*

/**
 * Work order ER-E2a item 1: the label reader. SYNTHETIC label files in temporary directories only;
 * no gold label is read, written or inferred.
 */
class LabelsSuite extends munit.FunSuite {

  private val tmp = FunFixture[Path](
    setup = _ => Files.createTempDirectory("er-e2a-synthetic-labels-"),
    teardown = dir =>
      Using.resource(Files.walk(dir))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(p => Files.deleteIfExists(p))
      )
  )

  private def bom: String = new String(Character.toChars(0xfeff))

  private def refused(dir: Path, fragment: String): Unit =
    Labels.read(dir) match {
      case Left(e) => assert(e.contains(fragment), e)
      case Right(v) => fail(s"expected a refusal containing '$fragment', got $v")
    }

  tmp.test("item 1: reads valid labels, counts blank template rows, accepts a UTF-8 BOM") { d =>
    writeText(
      d.resolve("a.csv"),
      bom + csv(
        Vector(
          row("rq1:a", "MATCH"),
          row("rq1:b", "NON_MATCH"),
          row("rq1:c", "UNSURE", "synthetic note"),
          Vector("rq1:d", "", "", "", "")
        )
      )
    )
    writeText(d.resolve("ignored.txt"), "not a label file")
    val ls = Labels.read(d).fold(e => fail(e), identity)
    assertEquals(ls.labels.map(_.itemId), Vector("rq1:a", "rq1:b", "rq1:c"))
    assertEquals(ls.blankRows, 1)
    assertEquals(ls.files.map(_._1), Vector("a.csv"))
    assert(!ls.manifestChecked)
  }

  tmp.test("item 1: a missing directory and a wrong header are refusals") { d =>
    refused(d.resolve("absent"), "labels directory not found")
    writeText(d.resolve("a.csv"), "itemId,label,labelerInitials,labelDate,note,split\r\n")
    refused(d, "header must be")
  }

  tmp.test("item 1: a label outside MATCH, NON_MATCH, UNSURE is a refusal") { d =>
    writeText(d.resolve("a.csv"), csv(Vector(row("rq1:a", "match"))))
    refused(d, "label must be one of")
  }

  tmp.test("item 1: an invalid or impossible date and empty initials are refusals") { d =>
    writeText(d.resolve("a.csv"), csv(Vector(Vector("rq1:a", "MATCH", "SY", "2026/11/18", ""))))
    refused(d, "labelDate")
    writeText(d.resolve("a.csv"), csv(Vector(Vector("rq1:a", "MATCH", "SY", "2026-02-30", ""))))
    refused(d, "labelDate")
    writeText(d.resolve("a.csv"), csv(Vector(Vector("rq1:a", "MATCH", " ", "2026-11-18", ""))))
    refused(d, "empty labelerInitials")
  }

  tmp.test("item 1: UNSURE without a note is a refusal (rule approved (H24 A2))") { d =>
    writeText(d.resolve("a.csv"), csv(Vector(row("rq1:a", "UNSURE"))))
    refused(d, "UNSURE needs a note")
  }

  tmp.test("item 1: a duplicate item ID across two files is a refusal") { d =>
    writeText(d.resolve("a.csv"), csv(Vector(row("rq1:a", "MATCH"))))
    writeText(d.resolve("b.csv"), csv(Vector(row("rq1:a", "NON_MATCH"))))
    refused(d, "duplicate label item IDs: rq1:a")
  }

  tmp.test("item 1: a matching label manifest is checked; a tampered file is a refusal") { d =>
    val text = csv(Vector(row("rq1:a", "MATCH")))
    writeText(d.resolve("a.csv"), text)
    val sha = Labels.sha256Hex(text.getBytes("UTF-8"))
    writeText(
      d.resolve(Labels.ManifestFile),
      ujson.write(ujson.Obj("files" -> ujson.Obj("a.csv" -> sha)))
    )
    assert(Labels.read(d).fold(e => fail(e), identity).manifestChecked)
    writeText(d.resolve("a.csv"), csv(Vector(row("rq1:a", "NON_MATCH"))))
    refused(d, "label manifest mismatch (frozen labels changed): a.csv")
  }

  tmp.test("item 1: an added, a missing or an unlisted file and a bad manifest are refusals") { d =>
    val text = csv(Vector(row("rq1:a", "MATCH")))
    writeText(d.resolve("a.csv"), text)
    val sha = Labels.sha256Hex(text.getBytes("UTF-8"))
    writeText(
      d.resolve(Labels.ManifestFile),
      ujson.write(ujson.Obj("files" -> ujson.Obj("a.csv" -> sha, "b.csv" -> sha)))
    )
    refused(d, "label manifest mismatch (frozen labels changed): b.csv")
    writeText(d.resolve(Labels.ManifestFile), ujson.write(ujson.Obj("files" -> ujson.Obj())))
    refused(d, "label manifest mismatch (frozen labels changed): a.csv")
    writeText(d.resolve(Labels.ManifestFile), "{not json")
    refused(d, "is unreadable")
  }

  tmp.test("item 1: reading leaves the labels directory byte-for-byte unchanged") { d =>
    writeText(d.resolve("a.csv"), csv(Vector(row("rq1:a", "MATCH"), row("rq1:b", "UNSURE", "n"))))
    writeText(d.resolve("b.csv"), csv(Vector(row("rq1:c", "MATCH"))))
    val before = snapshot(d)
    assert(Labels.read(d).isRight)
    assert(Labels.read(d.resolve("absent")).isLeft)
    assertEquals(snapshot(d), before)
  }
}
