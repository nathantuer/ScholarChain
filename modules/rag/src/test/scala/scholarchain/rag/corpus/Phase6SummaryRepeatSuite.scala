package scholarchain.rag.corpus

import munit.FunSuite
import scholarchain.rag.RagFixtures.*

/**
 * Review R-P11-1D NIT-5: repeated Phase 6 summaries are never hidden. Identical repeats are kept
 * once and counted; repeats with different content under one summary ID are rejected, every copy.
 */
class Phase6SummaryRepeatSuite extends FunSuite {

  private val base = new CorpusBuilder(tables(), CorpusRun).build()
  private val researcherP6 = p6Summaries.head

  private def p6Units(b: CorpusBuild) =
    b.units.filter(_.summary.templateVersion == "p6-summary-v1")

  test("baseline: no repeat is counted and no conflict is rejected") {
    assertEquals(base.exclusions("phase6SummaryRepeats"), 0L)
    assert(!base.rejected.exists(_.reason == "PHASE6_SUMMARY_CONFLICT"))
  }

  test("an identical repeat is kept once and counted") {
    val t = tables()
    val b = new CorpusBuilder(t.copy(summaries = t.summaries :+ researcherP6), CorpusRun).build()
    assertEquals(b.exclusions("phase6SummaryRepeats"), 1L)
    assertEquals(b.units, base.units)
    assertEquals(b.rejected, base.rejected)
  }

  test("a repeat with different content is a conflict: every copy is rejected, no unit") {
    val t = tables()
    val other = researcherP6.copy(row = researcherP6.row.copy(text = researcherP6.row.text + " X"))
    val b = new CorpusBuilder(t.copy(summaries = t.summaries :+ other), CorpusRun).build()
    val id = researcherP6.row.summaryId
    val conflicts = b.rejected.filter(_.reason == "PHASE6_SUMMARY_CONFLICT")
    assertEquals(conflicts.size, 2)
    assert(conflicts.forall(c => c.recordId.contains(id) && c.subjectId == A), conflicts.toString)
    assert(!b.units.exists(_.summary.summaryId == id))
    assertEquals(p6Units(b).size, p6Units(base).size - 1)
    assertEquals(b.exclusions("phase6SummaryRepeats"), 0L)
  }
}
