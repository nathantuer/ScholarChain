package scholarchain.core

import scholarchain.core.ids.{AbstractRefs, IdEncoding}
import scholarchain.core.json.Json
import scholarchain.core.layout.{
  CuratedLayout,
  GraphLayout,
  JsonLinesFiles,
  RecordKeys,
  ResolutionLayout
}
import scholarchain.core.model.*
import scholarchain.core.validation.Validators

/**
 * Curated output layout, JSON Lines envelope and abstract references (CONTRACTS.md sections 5.4,
 * 6.1 and 6.2; Phase 4 proposals).
 */
class LayoutSuite extends munit.FunSuite {

  private val Run = Samples.BatchRunId
  private val RunLabel = Samples.BatchRunSnapshot
  private val RT = CuratedLayout.RecordTypes

  // ---------------------------------------------------------------------------------------------
  // Layout.
  // ---------------------------------------------------------------------------------------------

  test("source-normalized and derived paths, local and S3A roots") {
    assertEquals(
      CuratedLayout
        .sourceNormalized("file:///tmp/sc-out", RT.Works, SourceType.Dblp, "2026-10-01", Run),
      Right(s"file:///tmp/sc-out/curated/works/source=dblp/snapshot=2026-10-01/run=$RunLabel/")
    )
    assertEquals(
      CuratedLayout
        .derived("s3a://example-curated-bucket-placeholder", RT.MentionPairCandidates, Run),
      Right(
        "s3a://example-curated-bucket-placeholder/curated/mention-pair-candidates/" +
          s"source=scholarchain/snapshot=$RunLabel/run=$RunLabel/"
      )
    )
    assertEquals(
      CuratedLayout.runManifest("hdfs://namenode:8020/sc", Run),
      Right(
        s"hdfs://namenode:8020/sc/curated/run-manifests/source=scholarchain/snapshot=$RunLabel/" +
          s"run=$RunLabel/run-manifest.json"
      )
    )
  }

  test("the same inputs always render the same path, and added segments are colon-free") {
    val roots = Vector("file:///tmp/a", "s3a://example-bucket", "hdfs://nn:8020/x/y", "file:/tmp/b")
    for (root <- roots; rt <- RT.All) {
      val a = CuratedLayout.derived(root, rt, Run)
      assertEquals(a, CuratedLayout.derived(root, rt, Run))
      val added = a.toOption.get.stripPrefix(root)
      assert(!added.contains(":"), added)
      val s = CuratedLayout.sourceNormalized(root, rt, SourceType.OpenAlex, "2026-09-30", Run)
      assert(!s.toOption.get.stripPrefix(root).contains(":"), s.toString)
    }
  }

  test("invalid roots, record types, sources, snapshots and run IDs are rejected") {
    Vector(
      "",
      "relative/path",
      "file:///tmp/out/",
      "s3a://bucket/",
      "file:///tmp/a b",
      "file:///tmp/x?y=1",
      "file:///tmp/x#f",
      "file:///tmp/a:b",
      "file:///tmp//x",
      "file:///tmp/../x",
      "S3A://bucket",
      "mailto:someone"
    ).foreach(r => assert(CuratedLayout.validateRoot(r).isLeft, r))
    assert(CuratedLayout.derived("file:///tmp/x", "Works", Run).isLeft)
    assert(CuratedLayout.derived("file:///tmp/x", "works/x", Run).isLeft)
    assert(
      CuratedLayout
        .sourceNormalized("file:///x", RT.Works, SourceType.ScholarChain, RunLabel, Run)
        .isLeft
    )
    assert(
      CuratedLayout.sourceNormalized("file:///x", RT.Works, SourceType.Dblp, "a:b", Run).isLeft
    )
    assert(
      CuratedLayout
        .sourceNormalized("file:///x", RT.Works, SourceType.Dblp, "unresolved", Run)
        .isLeft
    )
    assert(
      CuratedLayout.derived("file:///x", RT.Works, RunLabel).isLeft,
      "run label is not a run ID"
    )
  }

  test("C1C2R3: a root cannot hide a dot segment or a separator behind percent-encoding") {
    val hidden = Vector(
      "file:///tmp/%2E%2E/x",
      "file:///tmp/%2e%2e/x",
      "file:///tmp/.%2E/x",
      "file:///tmp/%2E./x",
      "file:///tmp/%2E/x",
      "file:///tmp/%2E%2E",
      "s3a://bucket/%2E%2E/secret",
      "file:///tmp/..%2Fetc",
      "file:///tmp/a%2fb",
      "file:///tmp/..%5Cetc"
    )
    hidden.foreach { r =>
      val e = CuratedLayout.validateRoot(r)
      assert(e.left.exists(_.contains("percent-encoded")), s"$r: $e")
      // every layout renderer goes through validateRoot
      assert(CuratedLayout.derived(r, RT.Works, Run).isLeft, r)
      assert(ResolutionLayout.runDir(r, Run).isLeft, r)
      assert(GraphLayout.runDir(r, Run).isLeft, r)
      assert(GraphLayout.markerBase(r).isLeft, r)
    }
    // Other percent-encodings stay legal (a space or a percent sign in a local directory name,
    // as in the Hadoop R3-NIT-1 end-to-end test), and dots inside a segment are ordinary.
    Vector("file:///tmp/dir%20with%20space", "file:///tmp/a%25b", "file:///tmp/a..b/.hidden")
      .foreach(r => assertEquals(CuratedLayout.validateRoot(r), Right(r)))
  }

  test("record-type names are distinct and syntactically valid") {
    assertEquals(RT.All.distinct.size, RT.All.size)
    RT.All.foreach(t => assert(t.matches("^[a-z][a-z0-9-]*$"), t))
  }

  test("part files: five-digit, zero-padded, .jsonl.gz; the _SUCCESS marker") {
    assertEquals(JsonLinesFiles.partFile(0), Right("part-r-00000.jsonl.gz"))
    assertEquals(JsonLinesFiles.partFile(42), Right("part-r-00042.jsonl.gz"))
    assertEquals(JsonLinesFiles.partFile(99999), Right("part-r-99999.jsonl.gz"))
    assert(JsonLinesFiles.partFile(100000).isLeft)
    assert(JsonLinesFiles.partFile(-1).isLeft)
    assertEquals(JsonLinesFiles.partitionOf("part-r-00042.jsonl.gz"), Some(42))
    assertEquals(JsonLinesFiles.partitionOf("part-r-42.jsonl.gz"), None)
    assertEquals(JsonLinesFiles.partitionOf("_SUCCESS"), None)
    assertEquals(JsonLinesFiles.SuccessMarker, "_SUCCESS")
  }

  test("record keys are the documented stable IDs or keys") {
    assertEquals(RecordKeys.work(Samples.workRecord), Samples.DblpKey)
    assertEquals(RecordKeys.authorMention(Samples.authorMention1), Samples.mention1)
    assertEquals(RecordKeys.mentionTeam(Phase4Samples.mentionTeam), Phase4Samples.sourceWorkId)
    assertEquals(RecordKeys.mentionAuthorship(Phase4Samples.mentionAuthorship), Samples.mention2)
    assertEquals(
      RecordKeys.mentionPair(Phase4Samples.mentionPair),
      Phase4Samples.mentionPair.pairId
    )
    assertEquals(
      RecordKeys.matchCandidate(Phase4Samples.matchCandidate),
      Phase4Samples.matchCandidate.candidateId
    )
  }

  // ---------------------------------------------------------------------------------------------
  // Single-line canonical JSON.
  // ---------------------------------------------------------------------------------------------

  private def roundTripLine[A](c: Contract[A]): Unit = {
    given upickle.default.ReadWriter[A] = c.rw
    val line = Json.canonicalLine(c.sample)
    assert(!line.contains('\n') && !line.contains('\r'), c.file)
    assertEquals(Json.parse[A](line), Right(c.sample), c.file)
    assertEquals(Json.canonicalLine(Json.parse[A](line).toOption.get), line, c.file)
    // The line is the pretty canonical rendering without insignificant whitespace.
    assertEquals(ujson.read(line), ujson.read(Json.canonical(c.sample)), c.file)
    assertEquals(ujson.write(ujson.read(Json.canonical(c.sample))), line, c.file)
  }

  Contracts.all.foreach(c => test(s"canonical JSON line round-trips ${c.file}")(roundTripLine(c)))

  test("canonical JSON line: sorted keys, no whitespace, control characters escaped, UTF-8 kept") {
    val v = Samples.venue.copy(name = "Caf\u00e9\nLine\r\tTab \u2028 end")
    val line = Json.canonicalLine(v)
    assert(line.startsWith("""{"externalIds":"""), line)
    assert(!line.contains("\n") && !line.contains("\r") && !line.contains("\t"), line)
    assert(line.contains("Caf\u00e9\\nLine\\r\\tTab"), line)
    assert(!line.contains(": ") && !line.contains(", "), line)
    assertEquals(Json.parse[Venue](line), Right(v))
    val keys = ujson.read(line).obj.keys.toVector
    assertEquals(keys, keys.sorted)
  }

  // ---------------------------------------------------------------------------------------------
  // Abstract references.
  // ---------------------------------------------------------------------------------------------

  private val Input =
    "s3a://example-raw-bucket-placeholder/raw/crossref/snapshot=2026-09-01/part-0001.jsonl.gz"

  test("abstract reference: rendered form, parse round trip, canonical percent-encoding") {
    val ref =
      AbstractRefs.render(Input, SourceType.Crossref, "10.5555/abc(1)", "abstract").toOption.get
    assertEquals(
      ref,
      s"$Input#abstract-ref-v1;source=CROSSREF;record=10.5555%2Fabc%281%29;field=abstract"
    )
    assertEquals(
      AbstractRefs.parse(ref),
      Right(AbstractRefs.AbstractRef(Input, SourceType.Crossref, "10.5555/abc(1)", "abstract"))
    )
    val oa = AbstractRefs
      .render(
        "file:///data/openalex/works.jsonl",
        SourceType.OpenAlex,
        "W1000000001",
        "abstract_inverted_index"
      )
      .toOption
      .get
    assert(oa.endsWith("record=W1000000001;field=abstract_inverted_index"), oa)
    assert(AbstractRefs.parse(oa).isRight)
    // Non-ASCII is encoded as UTF-8 bytes.
    assertEquals(AbstractRefs.pct("caf\u00e9"), "caf%C3%A9")
    assertEquals(AbstractRefs.unpct("caf%C3%A9"), Right("caf\u00e9"))
  }

  test("abstract reference: malformed, non-canonical and non-source references are rejected") {
    val good =
      AbstractRefs.render(Input, SourceType.Crossref, "10.5555/abc", "abstract").toOption.get
    Vector(
      Input,
      good.replace("abstract-ref-v1", "abstract-ref-v2"),
      good.replace("%2F", "%2f"),
      good.replace("%2F", "/"),
      good.replace("CROSSREF", "NOPE"),
      good.replace("10.5555%2Fabc", "10.5555%2FABC"),
      good.replace("record=10.5555%2Fabc", "record=10.5555%2"),
      good.replace("abstract", "abstract%"),
      "relative/file#abstract-ref-v1;source=CROSSREF;record=10.5555%2Fabc;field=abstract"
    ).foreach(r => assert(AbstractRefs.parse(r).isLeft, r))
    assert(AbstractRefs.unpct("%C3").isLeft, "invalid UTF-8")
    assert(AbstractRefs.render(Input, SourceType.ScholarChain, Samples.mention1, "abstract").isLeft)
    assert(AbstractRefs.render(Input + "#x", SourceType.Crossref, "10.5555/abc", "abstract").isLeft)
    assert(AbstractRefs.render(Input, SourceType.Crossref, "10.5555/abc", " abstract").isLeft)
    assert(
      AbstractRefs
        .render(Input, SourceType.Crossref, "https://doi.org/10.5555/abc", "abstract")
        .isLeft,
      "the record ID must already be in normalized form"
    )
  }

  test("abstract reference: it must name the work's own record and an input of the run") {
    val ref =
      AbstractRefs.render(Input, SourceType.Crossref, "10.5555/abc", "abstract").toOption.get
    assertEquals(AbstractRefs.recordError(ref, SourceType.Crossref, "10.5555/abc"), None)
    assert(AbstractRefs.recordError(ref, SourceType.Crossref, "10.5555/other").isDefined)
    assert(AbstractRefs.recordError(ref, SourceType.OpenAlex, "10.5555/abc").isDefined)
    val dir = RunInput(
      SourceType.Crossref,
      "2026-09-01",
      "s3a://example-raw-bucket-placeholder/raw/crossref/snapshot=2026-09-01/"
    )
    assertEquals(AbstractRefs.inputError(ref, Vector(dir)), None)
    assertEquals(AbstractRefs.inputError(ref, Vector(dir.copy(uri = Input))), None)
    val elsewhere =
      dir.copy(uri = "s3a://example-raw-bucket-placeholder/raw/crossref/snapshot=2026-09")
    assert(AbstractRefs.inputError(ref, Vector(elsewhere)).isDefined, "prefix must end at a /")
    assert(AbstractRefs.inputError(ref, Vector.empty).isDefined)
  }

  test("m2: dot segments never count as under an input, also when percent-encoded") {
    val in = RunInput(SourceType.Crossref, "2026-09-01", "file:///in")
    def ref(uri: String) = AbstractRefs.render(uri, SourceType.Crossref, "10.5555/abc", "abstract")
    // The plain case is accepted.
    val good = ref("file:///in/x").toOption.get
    assertEquals(AbstractRefs.inputError(good, Vector(in)), None)
    // The review case and its variants are rejected when rendered and when parsed.
    val traversals = Vector(
      "file:///in/../etc/x",
      "file:///in/./x",
      "file:///in/..",
      "file:///in/%2E%2E/etc/x",
      "file:///in/%2e%2e/etc/x",
      "file:///in/.%2E/etc/x",
      "file:///in/%2E/x",
      "file:///in/..%2Fetc/x",
      "file:///in/..%2fetc/x",
      "file:///in/..%5Cetc/x",
      "s3a://bucket/raw/../secret/x",
      "file:///in/../etc/x?q=1"
    )
    traversals.foreach { uri =>
      assert(ref(uri).isLeft, s"render accepted $uri")
      val forged =
        s"$uri#abstract-ref-v1;source=CROSSREF;record=10.5555%2Fabc;field=abstract"
      assert(AbstractRefs.parse(forged).isLeft, s"parse accepted $forged")
      assert(AbstractRefs.inputError(forged, Vector(in)).isDefined, s"under the input: $forged")
    }
    // A run input with a dot segment matches nothing.
    val badInput = in.copy(uri = "file:///in/..")
    assert(AbstractRefs.inputError(good, Vector(badInput)).isDefined)
    // Dots inside a segment, or in the fragment, are ordinary characters.
    assert(ref("file:///in/a..b/.hidden/x.jsonl.gz").isRight)
    assertEquals(AbstractRefs.dotSegmentError("file:///in/x...y"), None)
    assert(AbstractRefs.dotSegmentError("file:///in/../x").isDefined)
  }

  test("n3: field paths are dotted source names; a leading '/' is rejected") {
    val oa = AbstractRefs.render(
      "file:///data/openalex/works.jsonl",
      SourceType.OpenAlex,
      "W1000000001",
      "abstract_inverted_index"
    )
    assert(oa.isRight, oa.toString)
    assert(
      AbstractRefs
        .render(
          "file:///data/openalex/works.jsonl",
          SourceType.OpenAlex,
          "W1000000001",
          "/abstract_inverted_index"
        )
        .isLeft
    )
    val pointer = "file:///data/openalex/works.jsonl#abstract-ref-v1;source=OPENALEX;" +
      "record=W1000000001;field=%2Fabstract_inverted_index"
    assert(AbstractRefs.parse(pointer).isLeft)
  }

  test("abstract reference: the v1 WorkRecord validator is unchanged (absolute URI only)") {
    import Validators.given
    val ref = AbstractRefs
      .render(Input, SourceType.Dblp, Samples.DblpKey, "abstract")
      .toOption
      .get
    val w = Samples.workRecord.copy(abstractTextRef = Some(ref))
    assertEquals(scholarchain.core.validation.Validation.errors(w), Vector.empty)
    assertEquals(AbstractRefs.recordError(ref, w.source, w.sourceRecordId), None)
    // A plain absolute URI still passes the accepted v1 rule; the new syntax check flags it.
    val plain = Samples.workRecord.copy(abstractTextRef = Some("s3a://bucket/x"))
    assertEquals(scholarchain.core.validation.Validation.errors(plain), Vector.empty)
    assert(AbstractRefs.parse("s3a://bucket/x").isLeft)
  }

  test("sorting lines by key uses byte-wise UTF-8 order") {
    val pairs =
      Vector(Phase4Samples.mentionPair, Phase4Samples.mentionPair.copy(pairId = "mp1:" + "0" * 64))
    val sorted = pairs.sortWith((a, b) =>
      IdEncoding.compareUtf8(RecordKeys.mentionPair(a), RecordKeys.mentionPair(b)) < 0
    )
    assertEquals(sorted.head.pairId, "mp1:" + "0" * 64)
  }
}
