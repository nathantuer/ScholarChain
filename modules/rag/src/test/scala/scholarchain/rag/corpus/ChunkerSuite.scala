package scholarchain.rag.corpus

import munit.FunSuite
import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.model.*
import scholarchain.rag.RagFixtures
import scholarchain.storage.embedding.Corpus

/** RAG.md section 3, ruling O9 M1, R-D8-2 MINOR-2. */
class ChunkerSuite extends FunSuite {

  private def summary(text: String): SemanticSummary = {
    val ev = Vector(RagFixtures.A)
    val id = StableIds
      .semanticSummary(
        SummarySubjectType.Researcher,
        RagFixtures.A,
        2016,
        2020,
        "rag-summary-v1",
        IdEncoding.textHash(text),
        ev
      )
      .toOption
      .get
    SemanticSummary(
      id,
      1,
      "w2016-2020",
      SummarySubjectType.Researcher,
      RagFixtures.A,
      text,
      None,
      ev,
      Map(),
      "rag-summary-v1",
      "p",
      RagFixtures.prov
    )
  }

  private val policy = ChunkPolicy(maxChars = 20, overlapChars = 8)

  test("single unit at max; chunks at max + 1") {
    assertEquals(Chunker.chunks(summary("a" * 20), policy), Right(Vector()))
    assertEquals(
      Chunker.chunks(summary("a" * 21), policy).map(_.map(c => c.startChar -> c.endChar)),
      Right(Vector(0 -> 20, 20 -> 21))
    )
  }

  test(
    "sentence cut, overlap from a sentence end, full coverage; exact code-point substrings with a non-BMP character"
  ) {
    // "𝔸" (U+1D538) is one code point and two UTF-16 units.
    val text = "𝔸 one. Two three. Four five six. Seven."
    val s = summary(text)
    val cs = Chunker.chunks(s, ChunkPolicy(20, 12)).toOption.get
    val n = text.codePointCount(0, text.length)
    assertEquals(
      cs.map(c => (c.ordinal, c.startChar, c.endChar)),
      Vector((0, 0, 18), (1, 7, 18), (2, 18, 33), (3, 33, n))
    )
    cs.foreach { c =>
      assertEquals(Corpus.codePointSlice(text, c.startChar, c.endChar), Some(c.text))
      assertEquals(Corpus.chunkId(c), Right(c.chunkId))
      assertEquals(c.entityId, s.summaryId)
      assertEquals(c.sourceVersion, "chunk-v1-20-12")
      assertEquals(c.documentType, DocumentType.ResearcherProfile)
    }
    assertEquals(cs.head.text, "𝔸 one. Two three. ")
    // starts strictly increase, coverage is complete
    assert(
      cs.zip(cs.drop(1)).forall((a, b) => b.startChar > a.startChar && b.startChar <= a.endChar)
    )
    assertEquals(cs.last.endChar, n)
  }

  test("whitespace cut and hard cut") {
    assertEquals(
      Chunker.ranges("aaaa bbbb cccc dddd eeee", ChunkPolicy(10, 0)),
      Vector(0 -> 10, 10 -> 20, 20 -> 24)
    )
    assertEquals(Chunker.ranges("x" * 25, ChunkPolicy(10, 3)), Vector(0 -> 10, 10 -> 20, 20 -> 25))
  }

  test("deterministic: the same text gives the same ch1: IDs") {
    val s = summary("Alpha beta. Gamma delta epsilon. Zeta eta theta iota.")
    assertEquals(Chunker.chunks(s, policy), Chunker.chunks(s, policy))
  }

  test("MINOR-2: a non-NFC text that needs chunking is not chunked (TEXT_NOT_NFC)") {
    val decomposed = "é" * 15 // NFD, 30 code points
    assertEquals(Chunker.chunks(summary(decomposed), policy), Left("TEXT_NOT_NFC"))
    // a short non-NFC text is one unit (nothing is cut, nothing normalized)
    assertEquals(Chunker.chunks(summary("é"), policy), Right(Vector()))
  }
}
