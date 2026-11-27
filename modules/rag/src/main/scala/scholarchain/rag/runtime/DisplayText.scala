package scholarchain.rag.runtime

import java.text.Normalizer

import scholarchain.core.model.ClaimValues

/**
 * Review R-P11-1D MINOR-1: stored display names and work titles are source text, so they are shown
 * in a claim text, a note or `answerText` only when they pass the same rule as a text assertion
 * value (core `RuntimeValidators.text`: non-blank, no surrounding whitespace, NFC, no ISO control
 * character, at most `ClaimValues.MaxTextLength` code units) and, in addition, hold no Unicode
 * format character (bidirectional controls, zero-width characters, BOM) and no line or paragraph
 * separator. A name that fails is never escaped or repaired: it is left out, and the ID alone is
 * shown, with the fixed note [[WithheldNote]] in the answer's uncertainty section.
 */
object DisplayText {

  /** The fixed uncertainty note of an answer that withheld a stored name or title. */
  val WithheldNote: String =
    "A stored display name or title contains control, format or line-separator characters, so " +
      "it is not shown; the record's ID is shown instead."

  private def controlLike(cp: Int): Boolean =
    Character.isISOControl(cp) || {
      val t = Character.getType(cp)
      t == Character.FORMAT || t == Character.LINE_SEPARATOR || t == Character.PARAGRAPH_SEPARATOR
    }

  /** True when `s` may be shown as a name or title. */
  def safe(s: String): Boolean =
    s.strip().nonEmpty && s == s.strip() && s.length <= ClaimValues.MaxTextLength &&
      Normalizer.isNormalized(s, Normalizer.Form.NFC) && !s.codePoints().anyMatch(controlLike(_))

  /** The names that may be shown, and whether any was withheld. */
  def screen(names: Map[String, String]): (Map[String, String], Boolean) = {
    val kept = names.filter((_, n) => safe(n))
    (kept, kept.size != names.size)
  }

  /** A stage output whose names are screened; a withheld name adds [[WithheldNote]]. */
  def screen(out: StageOutput): StageOutput = {
    val (kept, withheld) = screen(out.names)
    if (!withheld) out
    else out.copy(names = kept, notes = (out.notes :+ WithheldNote).distinct)
  }

  /** `name (id)` when the name may be shown, else the ID alone. */
  def label(id: String, name: Option[String]): String =
    name.filter(safe).fold(id)(n => s"$n ($id)")
}
