package scholarchain.storage.graph

import munit.FunSuite
import scholarchain.core.model.{LoadManifest, NeptuneCsv}
import scholarchain.storage.fixtures.NeptuneFixtures.*
import scholarchain.storage.fixtures.StorageFixtures.{GraphRunId, LoadRunA, OtherGraphRunId, utf8}

/** `NeptuneCsvValidator` (STORAGE.md section 3.7; section 9 `NeptuneCsvValidatorSuite`). */
class NeptuneCsvValidatorSuite extends FunSuite {

  private def validate(
      files: Vector[ExportFile],
      manifest: Option[LoadManifest] = None,
      s3: Option[LoadManifest] = Some(s3Manifest),
      bytes: Map[String, Array[Byte]] = Map.empty
  ): CsvValidation = {
    val m = manifest.getOrElse(neptuneManifest(files))
    val byPath = files.map(f => f.path -> f).toMap
    val csv = m.files.zipWithIndex.flatMap { (lf, i) =>
      byPath.get(lf.path).map(f => CsvFile(i, lf, bytes.getOrElse(f.path, utf8(f.text))))
    }
    NeptuneCsvValidator.validate(m, csv, s3, LoadRunA)
  }

  private def reasons(v: CsvValidation): Vector[String] = v.rejected.map(_.reason).distinct.sorted

  private def replace(set: String, part: String = "part-00000.csv")(
      text: String
  ): Vector[ExportFile] =
    defaultFiles().map(f => if (f.set == set && f.part == part) f.copy(text = text) else f)

  private def withCoauthored(row: Vector[String]): Vector[ExportFile] =
    replace("edges-coauthored-with")(csv(NeptuneCsv.CoauthoredWithEdgeHeader, Vector(row)))

  test("the Spark-shaped fixture passes; element counts per label are the data rows") {
    val v = validate(defaultFiles())
    assertEquals(v.rejected, Vector.empty)
    assertEquals(
      v.elementCounts,
      Map("Researcher" -> 2L, "Work" -> 1L, "AUTHORED" -> 2L, "COAUTHORED_WITH" -> 1L)
    )
    assertEquals(
      v.counters,
      Map("filesChecked" -> 5L, "rowsChecked" -> 6L, "rejectedRecords" -> 0L)
    )
  }

  test("Rfc4180: quotes, doubled quotes, CRLF, an embedded line break; malformed quoting") {
    assertEquals(
      Rfc4180.parse("a,\"b,\"\"c\"\"\"\r\n\"x\ny\",\r\n"),
      Right(Vector(Vector("a", "b,\"c\""), Vector("x\ny", "")))
    )
    assertEquals(Rfc4180.parse("a,b"), Right(Vector(Vector("a", "b"))))
    assert(Rfc4180.parse("a,\"b").isLeft)
    assert(Rfc4180.parse("a,b\"c\r\n").isLeft)
    assert(Rfc4180.parse("\"a\"b\r\n").isLeft)
  }

  test("HEADER_MISMATCH: a column renamed") {
    val text =
      NeptuneCsv.row(NeptuneCsv.CoauthoredWithEdgeHeader.updated(4, "window:String"))
    assertEquals(
      reasons(validate(replace("edges-coauthored-with", "part-00001.csv")(text))),
      Vector("HEADER_MISMATCH")
    )
  }

  test("BOM_PRESENT, INVALID_UTF8, CSV_MALFORMED, EMPTY_FILE") {
    val f = defaultFiles().last
    val bom = Array(0xef.toByte, 0xbb.toByte, 0xbf.toByte) ++ utf8(f.text)
    val badUtf8 = utf8(f.text).updated(10, 0xff.toByte)
    def withBytes(b: Array[Byte]) = {
      val m = neptuneManifest(defaultFiles())
      val fixed = m.copy(files =
        m.files.map(lf =>
          if (lf.path == f.path)
            lf.copy(sha256 = scholarchain.core.ids.IdEncoding.sha256Hex(b), bytes = b.length.toLong)
          else lf
        )
      )
      reasons(validate(defaultFiles(), Some(fixed), bytes = Map(f.path -> b)))
    }
    assertEquals(withBytes(bom), Vector("BOM_PRESENT"))
    assertEquals(withBytes(badUtf8), Vector("INVALID_UTF8"))
    assertEquals(
      reasons(validate(replace("edges-coauthored-with", "part-00001.csv")("~id,\"open\r\n"))),
      Vector("CSV_MALFORMED")
    )
    assertEquals(
      reasons(validate(replace("edges-coauthored-with", "part-00001.csv")(""))),
      Vector("EMPTY_FILE")
    )
  }

  test("ROW_COUNT_MISMATCH, SIZE_MISMATCH and HASH_MISMATCH against the manifest") {
    val m = neptuneManifest(defaultFiles())
    def alter(f: scholarchain.core.model.LoadFile => scholarchain.core.model.LoadFile) =
      m.copy(files = m.files.map(lf => if (lf.path.contains("part-00001")) f(lf) else lf))
    assertEquals(
      reasons(validate(defaultFiles(), Some(alter(_.copy(records = 2L))))),
      Vector("ROW_COUNT_MISMATCH")
    )
    assertEquals(
      reasons(validate(defaultFiles(), Some(alter(lf => lf.copy(bytes = lf.bytes + 1))))),
      Vector("SIZE_MISMATCH")
    )
    assertEquals(
      reasons(validate(defaultFiles(), Some(alter(_.copy(sha256 = "0" * 64))))),
      Vector("HASH_MISMATCH")
    )
  }

  test("UNKNOWN_FILE_SET: an author-mention file (H7-1 open) and FILE_NOT_DOWNLOADED") {
    val mention = ExportFile("vertices-author-mention", "part-00000.csv", "~id\r\n")
    val v = validate(defaultFiles() :+ mention)
    assertEquals(reasons(v), Vector("UNKNOWN_FILE_SET"))
    assertEquals(v.rejected.head.recordId, mention.path)
    val m = neptuneManifest(defaultFiles())
    val missing = NeptuneCsvValidator.validate(m, Vector.empty, None, LoadRunA)
    assertEquals(reasons(missing), Vector("FILE_NOT_DOWNLOADED"))
  }

  test("COLUMN_COUNT_MISMATCH, LABEL_MISMATCH, INVALID_ID, INVALID_TYPED_VALUE") {
    val short = csv(NeptuneCsv.WorkVertexHeader, Vector(workRows().head.dropRight(1)))
    assert(reasons(validate(replace("vertices-work")(short))).contains("COLUMN_COUNT_MISMATCH"))
    val label = csv(NeptuneCsv.WorkVertexHeader, Vector(workRows().head.updated(1, "Paper")))
    assertEquals(reasons(validate(replace("vertices-work")(label))), Vector("LABEL_MISMATCH"))
    val badId = csv(NeptuneCsv.WorkVertexHeader, Vector(workRows().head.updated(0, ResearcherA)))
    assert(reasons(validate(replace("vertices-work")(badId))).contains("INVALID_ID"))
    val year = csv(NeptuneCsv.WorkVertexHeader, Vector(workRows().head.updated(3, "MMXXI")))
    assertEquals(reasons(validate(replace("vertices-work")(year))), Vector("INVALID_TYPED_VALUE"))
  }

  test("DUPLICATE_ID across vertex files and across edge files") {
    val twice = csv(NeptuneCsv.ResearcherVertexHeader, researcherRows() :+ researcherRows().head)
    assertEquals(reasons(validate(replace("vertices-researcher")(twice))), Vector("DUPLICATE_ID"))
    val edge = csv(NeptuneCsv.CoauthoredWithEdgeHeader, Vector(coauthoredRow()))
    val v = validate(replace("edges-coauthored-with", "part-00001.csv")(edge))
    assertEquals(reasons(v), Vector("DUPLICATE_ID"))
  }

  test("RUN_ID_MISMATCH and POLICY_VERSION_MISMATCH on every row") {
    val other = csv(NeptuneCsv.WorkVertexHeader, workRows(OtherGraphRunId))
    assertEquals(reasons(validate(replace("vertices-work")(other))), Vector("RUN_ID_MISMATCH"))
    val pol = csv(NeptuneCsv.WorkVertexHeader, Vector(workRows().head.updated(6, "other-policy")))
    assertEquals(
      reasons(validate(replace("vertices-work")(pol))),
      Vector("POLICY_VERSION_MISMATCH")
    )
  }

  test("EDGE_ENDPOINT_MISSING and EDGE_ENDPOINT_WRONG_LABEL") {
    val ghost = s"sr1:${"a" * 64}"
    val missing = csv(
      NeptuneCsv.AuthoredEdgeHeader,
      Vector(authoredRows()(0).updated(1, ghost), authoredRows()(1))
    )
    val v = validate(replace("edges-authored")(missing))
    assert(reasons(v).contains("EDGE_ENDPOINT_MISSING"), reasons(v))
    val wrong = csv(
      NeptuneCsv.AuthoredEdgeHeader,
      Vector(authoredRows()(0).updated(2, ResearcherB), authoredRows()(1))
    )
    assert(
      reasons(validate(replace("edges-authored")(wrong))).contains("EDGE_ENDPOINT_WRONG_LABEL")
    )
  }

  test("NON_CANONICAL_PAIR: reversed and equal endpoints") {
    assert(
      reasons(validate(withCoauthored(coauthoredRow(from = ResearcherB, to = ResearcherA))))
        .contains("NON_CANONICAL_PAIR")
    )
    assert(
      reasons(validate(withCoauthored(coauthoredRow(to = ResearcherA))))
        .contains("NON_CANONICAL_PAIR")
    )
  }

  test("INVALID_COAUTHOR_EDGE_ID, INVALID_WINDOW_LABEL, INVALID_COAUTHOR_COUNTS") {
    assertEquals(
      reasons(validate(withCoauthored(coauthoredRow().updated(12, Work)))),
      Vector("INVALID_COAUTHOR_EDGE_ID")
    )
    assertEquals(
      reasons(validate(withCoauthored(coauthoredRow().updated(4, "all")))),
      Vector("INVALID_WINDOW_LABEL")
    )
    assertEquals(
      reasons(validate(withCoauthored(coauthoredRow().updated(6, "2022")))),
      Vector("INVALID_COAUTHOR_COUNTS")
    )
    assertEquals(
      reasons(validate(withCoauthored(coauthoredRow().updated(10, "2")))),
      Vector("INVALID_COAUTHOR_COUNTS")
    )
    assert(
      reasons(validate(withCoauthored(coauthoredRow(joint = "0", works = ""))))
        .contains("INVALID_COAUTHOR_COUNTS")
    )
  }

  test("supportingWorkIds: unsorted or invalid, above the count, short list without a ref") {
    assert(
      reasons(
        validate(
          withCoauthored(coauthoredRow(works = s"$Work $Work", joint = "2", ref = CandidatesRef))
        )
      )
        .contains("SUPPORTING_WORKS_INVALID")
    )
    assertEquals(
      reasons(validate(withCoauthored(coauthoredRow(works = "x1:y")))),
      Vector("SUPPORTING_WORKS_INVALID")
    )
    val other = scholarchain.storage.fixtures.StorageFixtures.get(
      scholarchain.core.ids.StableIds.work(scholarchain.core.ids.Namespace.Doi, "10.5555/99999999")
    )
    val two = scholarchain.core.ids.IdEncoding.sortedDistinct(Vector(Work, other)).mkString(" ")
    assert(
      reasons(validate(withCoauthored(coauthoredRow(works = two))))
        .contains("SUPPORTING_WORKS_ABOVE_COUNT")
    )
    assertEquals(
      reasons(validate(withCoauthored(coauthoredRow(joint = "2")))),
      Vector("SUPPORTING_WORKS_REF_MISSING")
    )
  }

  test("a short list with a ref inside a coauthor-candidates folder of the S3 manifest passes") {
    val v = validate(withCoauthored(coauthoredRow(joint = "2", ref = CandidatesRef)))
    assertEquals(v.rejected, Vector.empty)
  }

  test(
    "SUPPORTING_WORKS_REF_INVALID: unparsable, not a candidates folder, not listed, no S3 manifest"
  ) {
    def r(ref: String, s3: Option[LoadManifest] = Some(s3Manifest)) =
      reasons(validate(withCoauthored(coauthoredRow(joint = "2", ref = ref)), s3 = s3))
    assertEquals(r("file:///tmp/x/"), Vector("SUPPORTING_WORKS_REF_INVALID"))
    assertEquals(
      r(CandidatesRef.replace("coauthor-candidates", "coauthor-edge")),
      Vector("SUPPORTING_WORKS_REF_INVALID")
    )
    assertEquals(
      r(CandidatesRef.replace("w2020-2025", "w1985-2026")),
      Vector("SUPPORTING_WORKS_REF_INVALID")
    )
    assertEquals(r(CandidatesRef, None), Vector("SUPPORTING_WORKS_REF_INVALID"))
  }

  test(
    "COAUTHOR_EVIDENCE_MISSING: supporting work not a Work vertex, or an AUTHORED edge missing"
  ) {
    val noWork = replace("vertices-work")(csv(NeptuneCsv.WorkVertexHeader, Vector.empty))
    val v1 = validate(noWork)
    assert(reasons(v1).contains("COAUTHOR_EVIDENCE_MISSING"), reasons(v1))
    val oneAuthored =
      replace("edges-authored")(csv(NeptuneCsv.AuthoredEdgeHeader, Vector(authoredRows().head)))
    val v2 = validate(oneAuthored)
    assertEquals(reasons(v2), Vector("COAUTHOR_EVIDENCE_MISSING"))
    assertEquals(v2.rejected.head.recordId, Coauthored)
    assertEquals(v2.rejected.head.detail, s"no AUTHORED edge from $ResearcherB to $Work")
  }

  test(
    "every rejected record carries the source path, its SHA-256, the graph run and the load run"
  ) {
    val v = validate(
      replace("vertices-work")(csv(NeptuneCsv.WorkVertexHeader, workRows(OtherGraphRunId)))
    )
    val r = v.rejected.head
    assertEquals((r.recordId, r.graphRunId, r.loadRunId), (Work, GraphRunId, LoadRunA))
    assert(r.sourcePath.endsWith("vertices-work/part-00000.csv"))
    assertEquals(scholarchain.storage.load.RejectedRecord.errors(r), Vector.empty)
  }
}
