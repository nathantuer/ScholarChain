package scholarchain.er.features

/**
 * String and set similarity measures of `er-features-v1` (ER.md section 8.2). Pure and
 * deterministic; strings are compared by Unicode code point, so inputs should be comparison forms
 * (`CompareNormalization`).
 */
object Similarity {

  private def codePoints(s: String): Array[Int] = s.codePoints().toArray

  /**
   * Jaro similarity in [0, 1]: matches are equal code points no further apart than
   * `max(|a|, |b|) / 2 - 1`; `t` is half the number of matched code points out of order; the value
   * is `(m/|a| + m/|b| + (m - t)/m) / 3`, and 0 when `m` is 0. Two empty strings give 1.
   */
  def jaro(a: String, b: String): Double = {
    val x = codePoints(a)
    val y = codePoints(b)
    if (x.isEmpty && y.isEmpty) 1.0
    else if (x.isEmpty || y.isEmpty) 0.0
    else {
      val window = math.max(0, math.max(x.length, y.length) / 2 - 1)
      val xm = Array.fill(x.length)(false)
      val ym = Array.fill(y.length)(false)
      var m = 0
      for (i <- x.indices) {
        val lo = math.max(0, i - window)
        val hi = math.min(y.length - 1, i + window)
        var j = lo
        var found = false
        while (!found && j <= hi) {
          if (!ym(j) && x(i) == y(j)) {
            xm(i) = true; ym(j) = true; m += 1; found = true
          }
          j += 1
        }
      }
      if (m == 0) 0.0
      else {
        val xs = x.indices.filter(xm).map(x)
        val ys = y.indices.filter(ym).map(y)
        val t = xs.zip(ys).count((p, q) => p != q) / 2.0
        (m.toDouble / x.length + m.toDouble / y.length + (m - t) / m) / 3.0
      }
    }
  }

  /**
   * Jaro-Winkler similarity in [0, 1]: `jaro + l * 0.1 * (1 - jaro)`, where `l` is the length of
   * the common prefix, at most 4 (Winkler's standard constants).
   */
  def jaroWinkler(a: String, b: String): Double = {
    val j = jaro(a, b)
    val x = codePoints(a)
    val y = codePoints(b)
    val l = x.zip(y).take(4).takeWhile((p, q) => p == q).length
    math.min(1.0, j + l * 0.1 * (1.0 - j))
  }

  /** Levenshtein edit distance over code points (insert, delete, substitute, each cost 1). */
  def levenshtein(a: String, b: String): Int = {
    val x = codePoints(a)
    val y = codePoints(b)
    var prev = Array.tabulate(y.length + 1)(identity)
    for (i <- 1 to x.length) {
      val cur = new Array[Int](y.length + 1)
      cur(0) = i
      for (j <- 1 to y.length) {
        val sub = prev(j - 1) + (if (x(i - 1) == y(j - 1)) 0 else 1)
        cur(j) = math.min(sub, math.min(prev(j) + 1, cur(j - 1) + 1))
      }
      prev = cur
    }
    prev(y.length)
  }

  /** `1 - levenshtein / max(|a|, |b|)` in [0, 1]; two empty strings give 1. */
  def levenshteinSimilarity(a: String, b: String): Double = {
    val n = math.max(a.codePointCount(0, a.length), b.codePointCount(0, b.length))
    if (n == 0) 1.0 else 1.0 - levenshtein(a, b).toDouble / n
  }

  /** `|A ∩ B| / |A ∪ B|`; None when both sets are empty (no evidence). */
  def jaccard[A](a: Set[A], b: Set[A]): Option[Double] = {
    val u = (a ++ b).size
    if (u == 0) None else Some((a intersect b).size.toDouble / u)
  }
}
