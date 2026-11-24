package scholarchain.rag.templates

/**
 * Number and phrase formatting of the `rag-summary-v1` templates (RAG.md section 2). The rules are
 * Phase 6's `SummariesJob.num`, `counted`, `countedNum`, `years` and `titled`, re-implemented here
 * because rag cannot depend on spark; `TextFormatSuite` pins the same literal vectors as
 * `SummariesSuite`, so both modules render one number the same way.
 */
object TextFormat {

  /** A number as written in a text: whole values without a fraction, others HALF_UP to 4 places. */
  def num(d: Double): String =
    if (d.isWhole && math.abs(d) < 1e15) d.toLong.toString
    else
      BigDecimal(d)
        .setScale(4, BigDecimal.RoundingMode.HALF_UP)
        .bigDecimal
        .stripTrailingZeros
        .toPlainString

  /** A count with its noun: singular for exactly 1. */
  def counted(n: Long, one: String, many: String): String =
    if (n == 1L) s"1 $one" else s"$n $many"

  /** As [[counted]] for a number rendered with [[num]]. */
  def countedNum(d: Double, one: String, many: String): String = {
    val s = num(d)
    if (s == "1") s"1 $one" else s"$s $many"
  }

  /** `, first to last` when both years are known, else nothing (Phase 6 `years`). */
  def years(first: Option[Int], last: Option[Int]): String =
    (first, last) match {
      case (Some(f), Some(l)) => s", $f to $l"
      case _ => ""
    }

  /** `"title" (id, year)`; the ID stands in for a missing title (Phase 6 `titled`). */
  def titled(id: String, title: Option[String], year: Option[Int]): String =
    s"\"${title.getOrElse(id)}\" ($id${year.fold("")(y => s", $y")})"
}
