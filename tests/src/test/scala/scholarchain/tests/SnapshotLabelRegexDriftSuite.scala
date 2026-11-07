package scholarchain.tests

import java.util.regex.Pattern

import scholarchain.core.ids.StableIds

/**
 * NEW-L8 (3): the S3a snapshot-label regex literal in `datasets/scripts/dslib.py` equals core's
 * pattern, so the two cannot drift silently.
 *
 * Core keeps its pattern in a private value (`StableIds.SnapshotPattern`), so the core literal is
 * read from `modules/core/src/main/scala/scholarchain/core/ids/StableIds.scala` as text. As a
 * behavioural cross-check, the Python literal compiled by `java.util.regex` with full matching
 * (dslib uses `fullmatch`, which is what `Matcher.matches` does) must agree with
 * `StableIds.isSnapshotLabel` on a probe set.
 */
class SnapshotLabelRegexDriftSuite extends munit.FunSuite {

  import DatasetArtefacts.*

  private val DslibPath = "datasets/scripts/dslib.py"
  private val StableIdsPath = "modules/core/src/main/scala/scholarchain/core/ids/StableIds.scala"

  private val PyLiteral =
    """(?m)^SNAPSHOT_LABEL_RE\s*=\s*re\.compile\(\s*([rRbBuU]*)(["'])(.*?)\2\s*\)""".r
  private val ScalaLiteral =
    """(?m)^\s*private val SnapshotPattern\s*=\s*"((?:[^"\\]|\\.)*)"\.r\s*$""".r

  private def pythonPattern: String = {
    val ms = PyLiteral.findAllMatchIn(readUtf8(DslibPath)).toVector
    assertEquals(ms.size, 1, s"expected one SNAPSHOT_LABEL_RE = re.compile(...) in $DslibPath")
    val m = ms.head
    val prefix = m.group(1)
    val body = m.group(3)
    assert(
      prefix.toLowerCase.contains("r") || !body.contains("\\"),
      s"$DslibPath: non-raw Python literal with backslashes is not compared"
    )
    body
  }

  private def corePattern: String = {
    val ms = ScalaLiteral.findAllMatchIn(readUtf8(StableIdsPath)).toVector
    assertEquals(
      ms.size,
      1,
      s"expected one `private val SnapshotPattern = \"...\".r` in $StableIdsPath"
    )
    val lit = ms.head.group(1)
    // Scala (non-raw) string literal: only \\ and \" escapes are expected in a regex literal.
    assert(
      """\\[^\\"]""".r.findFirstIn(lit.replace("\\\\", "")).isEmpty,
      s"unexpected escape in $lit"
    )
    lit.replace("\\\"", "\"").replace("\\\\", "\\")
  }

  test("dslib.py SNAPSHOT_LABEL_RE literal equals core's StableIds snapshot pattern") {
    assert(corePattern.startsWith("^") && corePattern.endsWith("$"), corePattern)
    assertEquals(pythonPattern, corePattern)
  }

  test("both literals are the S3a pattern stated in CONTRACTS.md") {
    val contracts = readUtf8("modules/core/CONTRACTS.md")
    assert(
      contracts.contains(s"`$corePattern`"),
      s"CONTRACTS.md does not state core's pattern `$corePattern`"
    )
  }

  test("dslib.py applies SNAPSHOT_LABEL_RE only with fullmatch (same semantics as matches)") {
    val uses = """SNAPSHOT_LABEL_RE\.(\w+)""".r
      .findAllMatchIn(readUtf8(DslibPath))
      .map(_.group(1))
      .toSet
    assert(uses.contains("fullmatch"), s"$DslibPath never calls SNAPSHOT_LABEL_RE.fullmatch")
    assert(uses.subsetOf(Set("fullmatch", "pattern")), s"$DslibPath uses SNAPSHOT_LABEL_RE.$uses")
  }

  test("the Python literal, fully matched, agrees with StableIds.isSnapshotLabel on probes") {
    val py = Pattern.compile(pythonPattern)
    val probes = Seq(
      "2026-11-05",
      "rolling-2026-11-05",
      "api-2026-11-05",
      "orcid-public-data-file-2026",
      "run-3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21",
      "a",
      "Z9",
      "A.b_c-d",
      "-a",
      ".a",
      "_a",
      "a:b",
      "run1:3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21",
      "ds1:dblp:2026-11-05",
      "a b",
      "a/b",
      "",
      "a\n",
      "\na",
      "a\t",
      "été",
      "aé",
      "١٢",
      "a\u0000",
      "a*",
      "a+b"
    )
    for (p <- probes)
      assertEquals(
        StableIds.isSnapshotLabel(p),
        py.matcher(p).matches(),
        s"disagreement on ${p.map(c => f"\\u${c.toInt}%04x").mkString}"
      )
  }

  test("core rejects 'unresolved' in any case (the dslib rule beside the regex)") {
    for (u <- Seq("unresolved", "UNRESOLVED", "Unresolved"))
      assert(!StableIds.isSnapshotLabel(u), u)
    assert(readUtf8(DslibPath).contains("label.lower() == \"unresolved\""))
  }
}
