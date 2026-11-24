package scholarchain.rag.corpus

import java.text.Normalizer

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.model.SemanticSummary
import scholarchain.storage.embedding.{ChunkSpec, Corpus}

/**
 * The chunking policy `chunk-v1` (RAG.md section 3; ruling O9 M1; review R-D8-2 MINOR-2).
 *
 * A text of at most `maxChars` code points is one unit (no `ch1:`). A longer text is cut into
 * chunks that are **exact substrings** `[startChar, endChar)` of `summary.text` as stored, offsets
 * in Unicode code points; nothing is normalized, prefixed or trimmed. From start `s`, the end `e`
 * is the last sentence end (the position after `". "`) in `(s, s + max]`, else the last position
 * after a whitespace there, else `s + max`; the last chunk ends at the text length. The next start
 * is the first sentence end in `[e - overlap, e)` that is greater than `s`, else `e`. A text that
 * is not already NFC is not chunked (`TEXT_NOT_NFC`): core hashes NFC, so offsets would not be
 * stable.
 */
final case class ChunkPolicy(maxChars: Int = 8000, overlapChars: Int = 200) {
  require(maxChars >= 2 && overlapChars >= 0 && overlapChars < maxChars, "invalid chunk policy")
  def sourceVersion: String = s"chunk-v1-$maxChars-$overlapChars"
}

object Chunker {

  val TextNotNfc: String = "TEXT_NOT_NFC"

  def codePoints(s: String): Int = s.codePointCount(0, s.length)

  /** The `[start, end)` code-point ranges of the chunks of `text` (empty when one unit). */
  def ranges(text: String, policy: ChunkPolicy): Vector[(Int, Int)] = {
    val cps = text.codePoints.toArray
    val n = cps.length
    if (n <= policy.maxChars) Vector.empty
    else {
      def sentenceEnd(p: Int): Boolean = p >= 2 && cps(p - 2) == '.' && cps(p - 1) == ' '
      def spaceEnd(p: Int): Boolean = p >= 1 && Character.isWhitespace(cps(p - 1))
      val out = Vector.newBuilder[(Int, Int)]
      var s = 0
      var done = false
      while (!done) {
        val limit = s + policy.maxChars
        if (limit >= n) { out += s -> n; done = true }
        else {
          val e = ((limit until s by -1)
            .find(sentenceEnd))
            .orElse((limit until s by -1).find(spaceEnd))
            .getOrElse(limit)
          out += s -> e
          val next = (math.max(e - policy.overlapChars, s + 1) until e).find(sentenceEnd)
          s = next.getOrElse(e)
        }
      }
      out.result()
    }
  }

  /**
   * The chunks of `summary` (empty for a single unit), or `Left(TEXT_NOT_NFC)` for a text that
   * would need chunking but is not NFC. `documentType` comes from storage's subject mapping.
   */
  def chunks(summary: SemanticSummary, policy: ChunkPolicy): Either[String, Vector[ChunkSpec]] = {
    val text = summary.text
    val rs = ranges(text, policy)
    if (rs.isEmpty) Right(Vector.empty)
    else if (Normalizer.normalize(text, Normalizer.Form.NFC) != text) Left(TextNotNfc)
    else {
      val dt = Corpus.chunkDocumentType(summary.subjectType)
      rs.zipWithIndex.foldLeft[Either[String, Vector[ChunkSpec]]](Right(Vector.empty)) {
        case (acc, ((a, b), i)) =>
          acc.flatMap { v =>
            val piece = Corpus.codePointSlice(text, a, b).getOrElse("")
            StableIds
              .textUnit(
                summary.summaryId,
                policy.sourceVersion,
                dt,
                Some(i),
                IdEncoding.textHash(piece)
              )
              .map(id =>
                v :+ ChunkSpec(id, summary.summaryId, policy.sourceVersion, dt, i, a, b, piece)
              )
          }
      }
    }
  }
}
