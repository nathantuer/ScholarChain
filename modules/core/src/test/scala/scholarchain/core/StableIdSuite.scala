package scholarchain.core

import scholarchain.core.ids.IdEncoding.Field
import scholarchain.core.ids.*
import scholarchain.core.model.*

class StableIdSuite extends munit.FunSuite {

  private def get(e: Either[String, String]): String =
    e.fold(m => fail(s"unexpected error: $m"), identity)

  private val A = "r1:orcid:0000-0002-1825-0097"
  private val B = "sr1:acd8a31782d7458436d91d9fec9d1864393fce0e3769a8085866c8d762284d8f"
  private val CE = "ce1:0a376fff554688bf70c9bba38916212f0365e6dd9b7e161efbb2e5d6d9979f24"

  // Frozen values. Each is also recomputed independently by
  // src/test/python/stable_id_vectors.py (Python hashlib, no ScholarChain code); the vectors it
  // writes are checked by StableIdVectorSuite.
  test("frozen ScholarChain researcher ID (sr1) from a DBLP PID anchor") {
    assertEquals(StableIds.scholarChainResearcher(IdentityAnchor.DblpPerson("00/0001")), Right(B))
  }

  test("frozen coauthor edge ID (ce1)") {
    assertEquals(StableIds.coauthorEdge(A, B, 2020, 2025, "graph-policy-1"), Right(CE))
  }

  test("frozen author mention ID (am1)") {
    assertEquals(
      StableIds.authorMention(SourceType.Dblp, "conf/example/CarberryS24", 1),
      Right("am1:4be473c5ee8506cd85810ce70ffb6dfb826d57d061e0f5a60e62ceb7c3b8eb23")
    )
  }

  test("frozen fallback work ID (wf1)") {
    assertEquals(
      StableIds.workFallback(SourceType.Crossref, "10.5555/12345678"),
      Right("wf1:800650a7ff7b13c89f316a17fdd767a7fc1e41ff8f0dabeeff1dacc3d4936985")
    )
  }

  test("frozen text hash and chunk ID (ch1), with and without ordinal") {
    val th = IdEncoding.textHash("Synthetic abstract text about coauthorship contracts.")
    assertEquals(th, "3d71c6c32be9b1afe6a8c263059000a76694fc7f01e2a388048aca8ed8444a67")
    val w = "w1:doi:10.5555/12345678"
    assertEquals(
      StableIds.textUnit(w, "2026-10-01", DocumentType.WorkAbstract, Some(0), th),
      Right("ch1:3d9f9c84149189f525a247e2fee10c475e1488920134c3ebeba0cfa0620eafa4")
    )
    assertEquals(
      StableIds.textUnit(w, "2026-10-01", DocumentType.WorkAbstract, None, th),
      Right("ch1:724e678cf95e73774b2b32c14a798a8aed1437285dff8b51a61971ed9388e4e8")
    )
  }

  test("frozen graph edge ID (ge1); undirected endpoints and evidence order do not matter") {
    val expected = "ge1:f678f1b3658d216eb66f165e3588060da4d8ea75722821203a148ac095a964f6"
    assertEquals(
      StableIds.graphEdge(GraphEdgeType.CoauthoredWith, A, B, "graph-policy-1", Vector(CE)),
      Right(expected)
    )
    assertEquals(
      StableIds.graphEdge(GraphEdgeType.CoauthoredWith, B, A, "graph-policy-1", Vector(CE, CE)),
      Right(expected)
    )
  }

  private val AU = s"au1:${"a" * 64}"

  test("directed graph edges keep endpoint order; self-loops and empty evidence are rejected") {
    val w = "w1:doi:10.5555/12345678"
    val ab = StableIds.graphEdge(GraphEdgeType.Authored, A, w, "p", Vector(AU))
    val ba = StableIds.graphEdge(GraphEdgeType.Authored, w, A, "p", Vector(AU))
    assert(ab.isRight && ba.isRight)
    assertNotEquals(ab, ba)
    assert(StableIds.graphEdge(GraphEdgeType.Authored, A, A, "p", Vector(AU)).isLeft)
    assert(StableIds.graphEdge(GraphEdgeType.CoauthoredWith, A, A, "p", Vector(CE)).isLeft)
    assert(StableIds.graphEdge(GraphEdgeType.Authored, A, w, "p", Vector.empty).isLeft)
  }

  test("L6: graphEdge accepts exactly the source evidence the GraphEdge validator accepts") {
    val w = "w1:doi:10.5555/12345678"
    // Not a ScholarChain stable ID: rejected by both.
    Vector("e", "au1:x", "evidence-1", "ce1:nothex").foreach { bad =>
      val r = StableIds.graphEdge(GraphEdgeType.Authored, A, w, "p", Vector(bad))
      assert(r.left.exists(_.contains("not a ScholarChain stable ID")), s"$bad: $r")
      assert(StableIds.sourceEvidenceError(GraphEdgeType.Authored, bad).isDefined)
    }
    // COAUTHORED_WITH requires ce1: evidence; any other stable ID is rejected.
    val wrongKind = StableIds.graphEdge(GraphEdgeType.CoauthoredWith, A, B, "p", Vector(AU))
    assert(wrongKind.left.exists(_.contains("must be a CoauthorEdge")), wrongKind)
    assert(StableIds.graphEdge(GraphEdgeType.CoauthoredWith, A, B, "p", Vector(CE)).isRight)
    assert(StableIds.graphEdge(GraphEdgeType.Authored, A, w, "p", Vector(AU)).isRight)
    // The validator uses the same rule: a GraphEdge whose evidence fails it is rejected.
    import scholarchain.core.validation.Validation
    import scholarchain.core.validation.Validators.given
    val g = Samples.graphEdge.copy(sourceEvidenceIds = Vector(AU))
    assert(
      Validation.errors(g).exists(_.message.contains("must be a CoauthorEdge")),
      Validation.errors(g)
    )
  }

  test("namespaced IDs are rendered exactly") {
    assertEquals(
      StableIds.work(Namespace.Doi, "https://doi.org/10.5555/ABC.Def"),
      Right("w1:doi:10.5555/abc.def")
    )
    assertEquals(
      StableIds.work(Namespace.Arxiv, "arXiv:2401.01234v3"),
      Right("w1:arxiv:2401.01234")
    )
    assertEquals(
      StableIds.work(Namespace.Arxiv, "hep-th/9901001v2"),
      Right("w1:arxiv:hep-th/9901001")
    )
    assertEquals(
      StableIds.work(Namespace.Dblp, " conf/abc/Name24 "),
      Right("w1:dblp:conf/abc/Name24")
    )
    assertEquals(
      StableIds.work(Namespace.OpenAlex, "https://openalex.org/w123"),
      Right("w1:openalex:W123")
    )
    assertEquals(StableIds.venue(Namespace.OpenAlex, "S42"), Right("vn1:openalex:S42"))
    assertEquals(StableIds.institution("I7"), Right("in1:openalex:I7"))
    assertEquals(StableIds.topic("T9"), Right("tp1:openalex:T9"))
    assertEquals(
      StableIds.researcherFromOrcid("https://orcid.org/0000-0002-1694-233x"),
      Right("r1:orcid:0000-0002-1694-233X")
    )
    assertEquals(
      StableIds.datasetSnapshot(SourceType.Dblp, "2026-10-01"),
      Right("ds1:dblp:2026-10-01")
    )
  }

  test("namespaces that cannot identify an entity are rejected") {
    assert(StableIds.work(Namespace.Orcid, "0000-0002-1825-0097").isLeft)
    assert(StableIds.work(Namespace.OpenAlex, "A123").isLeft, "an author ID is not a work ID")
    assert(StableIds.venue(Namespace.Doi, "10.5555/x").isLeft)
    assert(StableIds.institution("W1").isLeft)
    assert(StableIds.datasetSnapshot(SourceType.Dblp, "unresolved").isLeft)
  }

  test(
    "determinism over generated inputs (fixed seed 42): repeated calls agree, order irrelevant"
  ) {
    val rnd = new scala.util.Random(42L)
    (1 to 200).foreach { _ =>
      val pidX = s"${rnd.nextInt(100)}/${rnd.nextInt(100000)}"
      val pidY = s"${rnd.nextInt(100)}/${rnd.nextInt(100000)}x"
      val x = get(StableIds.scholarChainResearcher(IdentityAnchor.DblpPerson(pidX)))
      val y = get(StableIds.scholarChainResearcher(IdentityAnchor.DblpPerson(pidY)))
      assertEquals(StableIds.scholarChainResearcher(IdentityAnchor.DblpPerson(pidX)), Right(x))
      val start = 1950 + rnd.nextInt(70)
      val end = start + rnd.nextInt(5)
      val xy = StableIds.coauthorEdge(x, y, start, end, "p1")
      assert(xy.isRight)
      assertEquals(StableIds.coauthorEdge(x, y, start, end, "p1"), xy)
      assertEquals(StableIds.coauthorEdge(y, x, start, end, "p1"), xy)
      assertNotEquals(StableIds.coauthorEdge(x, y, start, end, "p2"), xy)
      assertNotEquals(StableIds.coauthorEdge(x, y, start, end + 1, "p1"), xy)
    }
  }

  test("versioning: a different version tag gives a different hash for the same inputs") {
    val fields = Seq(Field.Str(A), Field.Str(B), Field.Num(2020), Field.Num(2025), Field.Str("p"))
    val v1 = IdEncoding.digest("scholarchain/ce1", fields)
    val v2 = IdEncoding.digest("scholarchain/ce2", fields)
    assertNotEquals(v1, v2)
    assertEquals(get(StableIds.coauthorEdge(A, B, 2020, 2025, "p")), s"ce1:$v1")
    assertEquals(IdKind.CoauthorEdge.prefix, "ce1:")
    assertEquals(IdKind.CoauthorEdge.tag, "scholarchain/ce1")
  }

  test("versioning: IDs with an unsupported version are rejected with a clear message") {
    val hex = "0" * 64
    assertEquals(StableIds.validate(IdKind.CoauthorEdge, s"ce1:$hex"), Right(()))
    val e = StableIds.validate(IdKind.CoauthorEdge, s"ce2:$hex")
    assert(e.left.exists(_.contains("unsupported CoauthorEdge ID version 2")), e)
    assert(e.left.exists(_.contains("supported: 1")), e)
    assert(
      StableIds.validate(IdKind.Work, "w2:doi:10.5555/x").left.exists(_.contains("unsupported"))
    )
    assert(StableIds.validate(IdKind.CoauthorEdge, s"ce01:$hex").isLeft)
  }

  test("encoding is unambiguous: length prefixes separate (ab, c) from (a, bc)") {
    val x = IdEncoding.encode("t", Seq(Field.Str("ab"), Field.Str("c")))
    val y = IdEncoding.encode("t", Seq(Field.Str("a"), Field.Str("bc")))
    assert(!java.util.Arrays.equals(x, y))
    assertNotEquals(
      IdEncoding.digest("t", Seq(Field.Str("ab"), Field.Str("c"))),
      IdEncoding.digest("t", Seq(Field.Str("a"), Field.Str("bc")))
    )
    // Exact bytes of one field: 4-byte big-endian length then UTF-8.
    val bytes = IdEncoding.encode("t", Seq(Field.Str("é")))
    assertEquals(
      bytes.toVector.map(_ & 0xff),
      Vector(0, 0, 0, 1, 't'.toInt, 0, 0, 0, 2, 0xc3, 0xa9)
    )
    // Absent optional, present empty optional, and empty list all differ.
    val none = IdEncoding.encode("t", Seq(Field.Opt(None)))
    val someEmpty = IdEncoding.encode("t", Seq(Field.Opt(Some(Field.Str("")))))
    val emptyList = IdEncoding.encode("t", Seq(Field.Many(Vector.empty)))
    assert(!java.util.Arrays.equals(none, someEmpty))
    assert(!java.util.Arrays.equals(someEmpty, emptyList))
    // Text-unit ID inputs that would collide under plain concatenation.
    val th = IdEncoding.textHash("t")
    assertNotEquals(
      StableIds.textUnit("ab", "c", DocumentType.WorkAbstract, None, th),
      StableIds.textUnit("a", "bc", DocumentType.WorkAbstract, None, th)
    )
  }

  test("Unicode NFC: composed and decomposed forms give the same IDs and text hash") {
    val composed = "Café résumé"
    val decomposed = "Café résumé"
    assertNotEquals(composed, decomposed)
    assertEquals(IdEncoding.textHash(composed), IdEncoding.textHash(decomposed))
    val th = IdEncoding.textHash(composed)
    assertEquals(
      StableIds.textUnit(s"wf1:$composed", "v", DocumentType.WorkAbstract, None, th),
      StableIds.textUnit(s"wf1:$decomposed", "v", DocumentType.WorkAbstract, None, th)
    )
    assertEquals(
      StableIds.workFallback(SourceType.Crossref, "10.5555/caf\u00e9"),
      StableIds.workFallback(SourceType.Crossref, "10.5555/cafe\u0301")
    )
    assert(StableIds.workFallback(SourceType.Crossref, "10.5555/caf\u00e9").isRight)
  }

  test("whitespace: identifier inputs with surrounding whitespace are rejected, not trimmed") {
    assert(StableIds.workFallback(SourceType.Crossref, " record-0001").isLeft)
    assert(StableIds.authorMention(SourceType.Dblp, "conf/x/Y ", 1).isLeft)
    assert(StableIds.coauthorEdge(A, B, 2020, 2025, " p").isLeft)
    // Text hashing keeps whitespace significant.
    assertNotEquals(IdEncoding.textHash("a b"), IdEncoding.textHash("a  b"))
  }

  test("coauthor edge ID rejects self-pairs, inverted windows and non-researcher IDs") {
    assert(StableIds.coauthorEdge(A, A, 2020, 2025, "p").left.exists(_.contains("self-pair")))
    assert(StableIds.coauthorEdge(A, B, 2026, 2025, "p").left.exists(_.contains("exceeds")))
    assert(StableIds.coauthorEdge(A, "w1:doi:10.5555/x", 2020, 2025, "p").isLeft)
  }

  test("validators accept every kind they produce and reject malformed IDs") {
    val produced = Vector(
      IdKind.Work -> "w1:doi:10.5555/12345678",
      IdKind.WorkFallback -> get(StableIds.workFallback(SourceType.Crossref, "10.5555/x")),
      IdKind.ScholarChainResearcher -> B,
      IdKind.OrcidResearcher -> A,
      IdKind.CoauthorEdge -> CE,
      IdKind.Run -> "run1:3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21",
      IdKind.DatasetSnapshot -> "ds1:openalex:2026-09-30"
    )
    produced.foreach((k, s) => assertEquals(StableIds.validate(k, s), Right(()), s))
    produced.foreach((k, s) => assertEquals(StableIds.kindOf(s), Some(k), s))
    val malformed = Vector(
      IdKind.CoauthorEdge -> "ce1:ABC",
      IdKind.CoauthorEdge -> s"ce1:${"A" * 64}",
      IdKind.CoauthorEdge -> s"ge1:${"0" * 64}",
      IdKind.CoauthorEdge -> "",
      IdKind.Work -> "w1:doi:10.5555/UPPER",
      IdKind.Work -> "w1:orcid:0000-0002-1825-0097",
      IdKind.Work -> "w1:doi",
      IdKind.OrcidResearcher -> "r1:orcid:0000-0002-1825-0098",
      IdKind.Run -> "run1:3f1c2a9e-5b7d-1c11-9e2a-6d8b0f4a7c21",
      IdKind.Run -> "run1:3F1C2A9E-5B7D-4C11-9E2A-6D8B0F4A7C21",
      IdKind.DatasetSnapshot -> "ds1:nosuchsource:2026-01-01"
    )
    malformed.foreach((k, s) => assert(StableIds.validate(k, s).isLeft, s"accepted '$s' as $k"))
  }

  test("ORCID ISO 7064 MOD 11-2 check character") {
    assertEquals(ExternalIds.orcidCheckCharacter("000000021825009"), '7')
    assertEquals(ExternalIds.orcidCheckCharacter("000000021694233"), 'X')
    assertEquals(ExternalIds.normalizeOrcid("0000000218250097"), Right("0000-0002-1825-0097"))
    assert(ExternalIds.normalizeOrcid("0000-0002-1825-0096").left.exists(_.contains("expected 7")))
    assert(ExternalIds.normalizeOrcid("0000-0002-1825-009").isLeft)
  }

  test("namespace normalizers are idempotent and reject malformed IDs") {
    val inputs = Vector(
      Namespace.Doi -> "DOI:10.5555/AbC",
      Namespace.Doi -> "http://dx.doi.org/10.1000.10/xyz",
      Namespace.Orcid -> "orcid.org/0000-0002-1825-0097",
      Namespace.OpenAlex -> "https://openalex.org/a5023888391",
      Namespace.Dblp -> "journals/corr/abs-1234-5678",
      Namespace.DblpPid -> "00/0001",
      Namespace.Arxiv -> "https://arxiv.org/abs/2401.01234v2"
    )
    inputs.foreach { (ns, raw) =>
      val once = ExternalIds.normalize(ns, raw)
      assert(once.isRight, s"$ns $raw: $once")
      assertEquals(once.flatMap(ExternalIds.normalize(ns, _)), once)
    }
    val bad = Vector(
      Namespace.Doi -> "11.5555/x",
      Namespace.Doi -> "10.5555/has space",
      Namespace.OpenAlex -> "W0123",
      Namespace.OpenAlex -> "X123",
      Namespace.Dblp -> "nokeyseparator",
      Namespace.Dblp -> "conf//x",
      Namespace.DblpPid -> "00/",
      Namespace.Arxiv -> "2401.123"
    )
    bad.foreach((ns, raw) => assert(ExternalIds.normalize(ns, raw).isLeft, s"$ns accepted '$raw'"))
  }

  test("NEW-N2: DOI whitespace rejection set is explicit, including U+2007 and U+202F") {
    // Java isWhitespace excludes these three non-breaking spaces; the DOI rule adds them.
    Vector(' ', ' ', ' ').foreach { c =>
      assert(!Character.isWhitespace(c), f"precondition: U+${c.toInt}%04X")
      assert(ExternalIds.isDoiRejectedWhitespace(c), f"U+${c.toInt}%04X")
      Vector(s"10.5555/ab${c}cd", s"10.5555/abcd$c", s"${c}10.5555/abcd").foreach { raw =>
        assert(
          ExternalIds.normalizeDoi(raw).left.exists(_.contains("contains whitespace")),
          f"U+${c.toInt}%04X accepted in '$raw'"
        )
        assert(StableIds.work(Namespace.Doi, raw).isLeft, f"w1 accepted U+${c.toInt}%04X")
        assert(
          SourceRecordIds.normalize(SourceType.Crossref, raw).isLeft,
          f"Crossref record ID accepted U+${c.toInt}%04X"
        )
      }
    }
    // Java isWhitespace members inside the DOI and ISO control characters are rejected too.
    Vector(' ', '\t', ' ', ' ', '\u0000', '\u007f', '\u0085', '\u009f').foreach { c =>
      assert(ExternalIds.isDoiRejectedWhitespace(c), f"U+${c.toInt}%04X")
      assert(ExternalIds.normalizeDoi(s"10.5555/ab${c}cd").isLeft, f"U+${c.toInt}%04X accepted")
    }
    // Surrounding Java whitespace is still stripped (String.strip), as before.
    assertEquals(ExternalIds.normalizeDoi("\t10.5555/ABCD "), Right("10.5555/abcd"))
    // Ordinary DOI characters are not in the set.
    "10.5555/a-b_c.d;e(f)<g>:h".foreach(c => assert(!ExternalIds.isDoiRejectedWhitespace(c), s"$c"))
  }

  test(
    "identity anchor selection is deterministic and prefers DBLP PID, then OpenAlex, then mention"
  ) {
    val m = IdentityAnchor.Mention(s"am1:${"1" * 64}")
    val o = IdentityAnchor.OpenAlexAuthor("A5")
    val d1 = IdentityAnchor.DblpPerson("00/0002")
    val d2 = IdentityAnchor.DblpPerson("00/0001")
    assertEquals(IdentityAnchor.select(Vector(m, o, d1, d2)), Some(d2))
    assertEquals(IdentityAnchor.select(Vector(d1, d2, o, m).reverse), Some(d2))
    assertEquals(IdentityAnchor.select(Vector(m, o)), Some(o))
    assertEquals(IdentityAnchor.select(Vector.empty), None)
    assert(IdentityAnchor.parse("openalex", "W5").isLeft)
    assert(IdentityAnchor.parse("email", "x").isLeft)
  }

  test("evidence ID ignores score, text and provenance but depends on its pointers") {
    val uri = "s3://example-bucket/derived/x.json"
    val a = StableIds.evidence(EvidenceType.TextChunk, uri, None, Some("ch1:x"), None)
    assertEquals(a, StableIds.evidence(EvidenceType.TextChunk, uri, None, Some("ch1:x"), None))
    assertNotEquals(a, StableIds.evidence(EvidenceType.TextChunk, uri, None, Some("ch1:y"), None))
    assertNotEquals(a, StableIds.evidence(EvidenceType.GraphPath, uri, None, Some("ch1:x"), None))
    val p1 = StableIds.evidence(EvidenceType.GraphPath, uri, None, None, Some(Vector(A, B)))
    val p2 = StableIds.evidence(EvidenceType.GraphPath, uri, None, None, Some(Vector(B, A)))
    assertNotEquals(p1, p2, "GRAPH_PATH paths are ordered (start node to end node)")
  }

  test("N4: COAUTHOR_EDGE evidence IDs do not depend on endpoint direction") {
    val uri = "s3://example-bucket/derived/x.json"
    val ab = StableIds.evidence(EvidenceType.CoauthorEdge, uri, None, None, Some(Vector(A, B)))
    val ba = StableIds.evidence(EvidenceType.CoauthorEdge, uri, None, None, Some(Vector(B, A)))
    assert(ab.isRight, ab)
    assertEquals(ba, ab)
    assert(
      StableIds.evidence(EvidenceType.CoauthorEdge, uri, None, None, Some(Vector(A, A))).isLeft,
      "self-pair"
    )
    assert(
      StableIds.evidence(EvidenceType.CoauthorEdge, uri, None, None, Some(Vector(A, B, A))).isLeft,
      "a COAUTHOR_EDGE path has exactly two endpoints"
    )
    // A stored COAUTHOR_EDGE item with reversed endpoints is rejected, never swapped.
    import scholarchain.core.validation.Validation
    import scholarchain.core.validation.Validators.given
    val e = Samples.edgeEvidence
    val reversed = e.copy(graphPath = e.graphPath.map(_.reverse))
    assert(
      Validation.errors(reversed).exists(_.message.contains("not in canonical order")),
      Validation.errors(reversed)
    )
  }

  test("M1: am1 and fallback IDs normalize the source record ID before hashing") {
    val bare = "W1000000001"
    val url = "https://openalex.org/W1000000001"
    val lower = "https://openalex.org/w1000000001"
    val am = get(StableIds.authorMention(SourceType.OpenAlex, bare, 2))
    assertEquals(StableIds.authorMention(SourceType.OpenAlex, url, 2), Right(am))
    assertEquals(StableIds.authorMention(SourceType.OpenAlex, lower, 2), Right(am))
    val doi = get(StableIds.workFallback(SourceType.Crossref, "10.5555/abc.def"))
    Vector("10.5555/ABC.Def", "https://doi.org/10.5555/AbC.DeF", "doi:10.5555/abc.def").foreach {
      raw =>
        assertEquals(StableIds.workFallback(SourceType.Crossref, raw), Right(doi), raw)
    }
    assertEquals(
      StableIds.authorMention(SourceType.Crossref, "HTTPS://DOI.ORG/10.5555/ABC.DEF", 1),
      StableIds.authorMention(SourceType.Crossref, "10.5555/abc.def", 1)
    )
    val orcid = get(StableIds.institutionFallback(SourceType.Orcid, "0000-0002-1694-233X"))
    assertEquals(
      StableIds.institutionFallback(SourceType.Orcid, "https://orcid.org/0000-0002-1694-233x"),
      Right(orcid)
    )
    assertEquals(
      StableIds.venueFallback(SourceType.OpenAlex, url),
      StableIds.venueFallback(SourceType.OpenAlex, bare)
    )
    assertEquals(
      StableIds.topicFallback(SourceType.OpenAlex, url),
      StableIds.topicFallback(SourceType.OpenAlex, bare)
    )
  }

  test("M1: source record IDs without a normal form are rejected, not hashed") {
    assert(StableIds.authorMention(SourceType.Dblp, "https://dblp.org/rec/conf/x/Y", 1).isLeft)
    assert(StableIds.workFallback(SourceType.Crossref, "record-0001").isLeft)
    assert(StableIds.workFallback(SourceType.OpenAlex, "openalex-1").isLeft)
    val s2 = StableIds.workFallback(SourceType.SemanticScholar, "abc123")
    assert(s2.left.exists(_.contains("no normalized source record ID form")), s2)
    assert(StableIds.workFallback(SourceType.OpenCitations, "abc123").isLeft)
    assert(StableIds.workFallback(SourceType.ScholarChain, "not-an-id").isLeft)
    assert(StableIds.workFallback(SourceType.ScholarChain, Samples.workId).isRight)
  }

  test("M1: SourceRecordIds.check accepts only the normal form") {
    assertEquals(SourceRecordIds.check(SourceType.OpenAlex, "W1"), None)
    val url = SourceRecordIds.check(SourceType.OpenAlex, "https://openalex.org/W1")
    assert(url.exists(_.contains("not in normalized form (expected 'W1')")), url)
    assertEquals(SourceRecordIds.check(SourceType.Crossref, "10.5555/abc"), None)
    assert(
      SourceRecordIds.check(SourceType.Crossref, "10.5555/ABC").exists(_.contains("'10.5555/abc'"))
    )
    assertEquals(SourceRecordIds.check(SourceType.Orcid, "0000-0002-1825-0097"), None)
    assert(
      SourceRecordIds.check(SourceType.Orcid, "https://orcid.org/0000-0002-1825-0097").isDefined
    )
    assertEquals(SourceRecordIds.check(SourceType.Dblp, "conf/example/CarberryS24"), None)
    assert(SourceRecordIds.check(SourceType.Dblp, " conf/example/CarberryS24").isDefined)
    assertEquals(SourceRecordIds.check(SourceType.Arxiv, "2401.01234"), None)
    assert(SourceRecordIds.check(SourceType.Arxiv, "2401.01234v2").isDefined)
    assertEquals(SourceRecordIds.check(SourceType.ScholarChain, Samples.workId), None)
    assert(SourceRecordIds.check(SourceType.ScholarChain, "s3://b/x").isDefined)
  }

  test("md1 accepts only ScholarChain stable IDs as source and target") {
    val run = "run1:3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21"
    assert(StableIds.matchDecision(Samples.mention2, B, "p", run).isRight)
    assert(StableIds.matchDecision("https://openalex.org/A1", B, "p", run).isLeft)
    assert(StableIds.matchDecision(Samples.mention2, "A1", "p", run).isLeft)
  }

  test("M2/M3: snapshot labels have no colon; derived records use run-<uuid>") {
    assert(StableIds.isSnapshotLabel("2026-10-14"))
    assert(StableIds.isSnapshotLabel("orcid-public-data-file-2026"))
    assert(StableIds.isSnapshotLabel("rolling-2026-11-05"))
    assert(StableIds.isSnapshotLabel("api-2026-11-05"))
    assert(StableIds.isSnapshotLabel("run-3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21"))
    Vector(
      "run1:3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21",
      "release:2026",
      "ORCID Public Data File 2026",
      "a/b",
      "-x",
      "",
      "unresolved",
      "UNRESOLVED"
    ).foreach(bad => assert(!StableIds.isSnapshotLabel(bad), s"accepted '$bad'"))
    assertEquals(
      RunIds.snapshotLabel("run1:3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21"),
      Right("run-3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21")
    )
    assert(RunIds.snapshotLabel("run-3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21").isLeft)
    assert(StableIds.datasetSnapshot(SourceType.Dblp, "run1:x").isLeft)
    assert(StableIds.validate(IdKind.DatasetSnapshot, "ds1:dblp:a:b").isLeft)
    assertEquals(
      StableIds.validate(
        IdKind.DatasetSnapshot,
        "ds1:scholarchain:run-3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21"
      ),
      Right(())
    )
  }

  test("N5: pair order and hashing agree for non-NFC input") {
    val composed = "\u00e9" // é as one code point (C3 A9)
    val decomposed = "e\u0301" // e + combining acute (65 CC 81)
    // The same identifier in two normalization forms is a self-pair (it hashes identically).
    assertEquals(IdEncoding.compareUtf8(composed, decomposed), 0)
    assert(
      Pairs.canonical(s"sr1:$composed", s"sr1:$decomposed").left.exists(_.contains("self-pair"))
    )
    // Raw bytes would put the decomposed form first (0x65 < 0xC3); NFC order puts 'éa' first.
    val x = s"${decomposed}x" // NFC: éx
    val y = s"${composed}a" // éa
    assert(Pairs.canonical(x, y).isRight)
    assertEquals(Pairs.canonical(x, y), Pairs.canonical(y, x))
    assertEquals(Pairs.canonical(x, y).map(_._1), Right(y))
    assert(Pairs.isCanonical(y, x) && !Pairs.isCanonical(x, y))
    assertEquals(
      IdEncoding.sortedDistinct(Vector(x, s"${composed}x", y)),
      Vector(y, s"${composed}x")
    )
    // An ID built from either form is the same.
    assertEquals(
      StableIds.workFallback(SourceType.Crossref, s"10.5555/$x"),
      StableIds.workFallback(SourceType.Crossref, s"10.5555/${composed}x")
    )
  }

  test("run IDs: seeded generator is deterministic, valid, and distinct across calls") {
    val g1 = RunIdGenerator.seeded(7L)
    val g2 = RunIdGenerator.seeded(7L)
    val xs = Vector.fill(50)(g1.nextRunId())
    assertEquals(Vector.fill(50)(g2.nextRunId()), xs)
    assertEquals(xs.distinct.size, 50)
    xs.foreach(r => assertEquals(StableIds.validate(IdKind.Run, r), Right(())))
    assertEquals(xs.head, RunIdGenerator.seeded(7L).nextRunId())
    val secure = RunIdGenerator.secureRandom.nextRunId()
    assert(RunIds.isValid(secure), secure)
    assertNotEquals(secure, RunIdGenerator.secureRandom.nextRunId())
  }

  test("frozen seeded run ID (seed 7)") {
    assertEquals(RunIdGenerator.seeded(7L).nextRunId(), FrozenRunId)
  }

  private val FrozenRunId = "run1:bb0f1798-a377-4418-bfc9-945a02770b39"

  test("R3-L1: src1: source record references (frozen form, validation, PID round trip)") {
    val ref = "src1:dblp:homepages/00/0001"
    assertEquals(IdKind.SourceRecord.prefix, "src1:")
    assertEquals(StableIds.sourceRecord(Namespace.Dblp, "homepages/00/0001"), Right(ref))
    assertEquals(StableIds.dblpPersonRecord("00/0001"), Right(ref))
    assertEquals(StableIds.dblpPidOfPersonRecord(ref), Right("00/0001"))
    assertEquals(StableIds.validate(IdKind.SourceRecord, ref), Right(()))
    assertEquals(StableIds.kindOf(ref), Some(IdKind.SourceRecord))
    // The body is the section 2.1 DBLP form: any DBLP record key, case preserved.
    val pub = get(StableIds.sourceRecord(Namespace.Dblp, "conf/example/CarberryS24"))
    assertEquals(pub, "src1:dblp:conf/example/CarberryS24")
    assertEquals(StableIds.validate(IdKind.SourceRecord, pub), Right(()))
    // A publication-record reference yields no PID.
    assert(StableIds.dblpPidOfPersonRecord(pub).left.exists(_.contains("DBLP person record")))
    // Rejected: URL forms, surrounding whitespace, other namespaces, a non-normalized PID.
    Vector(
      "src1:dblp:https://dblp.org/pid/00/0001",
      "src1:dblp: homepages/00/0001",
      "src1:dblp:homepages",
      "src1:doi:10.5555/12345678",
      "src2:dblp:homepages/00/0001",
      "src1:homepages/00/0001"
    ).foreach(s => assert(StableIds.validate(IdKind.SourceRecord, s).isLeft, s))
    assert(StableIds.sourceRecord(Namespace.Doi, "10.5555/12345678").isLeft)
    assert(StableIds.dblpPersonRecord(" 00/0001").isLeft)
    assert(StableIds.dblpPersonRecord("").isLeft)
    assert(StableIds.dblpPidOfPersonRecord("homepages/00/0001").isLeft)
    // src1: is distinct from sr1: (researcher) and every other kind.
    assertEquals(StableIds.kindOf(B), Some(IdKind.ScholarChainResearcher))
    assertEquals(IdKind.values.count(_.code == "src"), 1)
  }
}
