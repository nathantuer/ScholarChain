package scholarchain.core.ids

/**
 * The single undirected-pair canonicalization (CONTRACTS.md section 4). Used by
 * CoauthorPairCandidate, CoauthorEdge, the coauthor edge ID, and the graph edge ID of every
 * undirected edge type. Status: approved by the human 2026-11-07 (D1, CONTRACTS.md section 10 items
 * 4 and 10).
 *
 * Total order: unsigned byte-wise comparison of the UTF-8 encodings ([[IdEncoding.compareUtf8]]),
 * which is locale-independent. The canonical pair is (smaller, larger). Equal IDs (a self-pair) are
 * rejected.
 */
object Pairs {

  /** Returns the pair in canonical order, or an error for a self-pair. */
  def canonical(a: String, b: String): Either[String, (String, String)] = {
    val c = IdEncoding.compareUtf8(a, b)
    if (c == 0) Left(s"self-pair is not allowed: '$a'")
    else if (c < 0) Right((a, b))
    else Right((b, a))
  }

  /** True when (a, b) is already in canonical order (strictly a < b). */
  def isCanonical(a: String, b: String): Boolean = IdEncoding.compareUtf8(a, b) < 0

  /** Validation message for a stored pair, or None when it is canonical. Never swaps. */
  def check(a: String, b: String): Option[String] = {
    val c = IdEncoding.compareUtf8(a, b)
    if (c == 0) Some(s"self-pair is not allowed: '$a'")
    else if (c > 0) Some(s"pair is not in canonical order: '$a' must sort before '$b'")
    else None
  }
}
