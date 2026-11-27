package scholarchain.rag

import munit.FunSuite
import scholarchain.rag.runtime.*

/**
 * R10-2R (MIN-1, L9-7): seen from outside package `scholarchain.rag.runtime` (as the services see
 * the runtime), no public construction accepts an LLM planner. Each forbidden form must fail to
 * compile here; the grammar-only forms compile.
 */
class LlmPlannerAccessSuite extends FunSuite {

  test("MIN-1: an LlmPlanner cannot be built outside the runtime package") {
    assert(
      compileErrors(
        "new LlmPlanner(null.asInstanceOf[ModelTransport], 2, 500)"
      ).nonEmpty
    )
  }

  test("MIN-1: no public QueryPlanner constructor accepts an LLM planner") {
    assert(
      compileErrors(
        "new QueryPlanner(Vector.empty, RuntimeBudgets(), Option.empty[LlmPlanner])"
      ).nonEmpty
    )
    assert(
      compileErrors(
        "new QueryPlanner(Vector.empty, RuntimeBudgets(), Some(null.asInstanceOf[LlmPlanner]))"
      ).nonEmpty
    )
    // The grammar-only constructions stay public.
    assert(!new QueryPlanner(Vector.empty, RuntimeBudgets()).holdsLlmPlanner)
    assert(!new QueryPlanner(Vector.empty, RuntimeBudgets(), None).holdsLlmPlanner)
  }

  test("MIN-1: the scripted LLM wiring and the scripted constructor are package-private") {
    assert(
      compileErrors(
        "OfflineRuntime.scriptedLlmWorkflow(null, null.asInstanceOf[LlmPlanner])"
      ).nonEmpty
    )
    assert(
      compileErrors(
        "OfflineRuntime.workflow(null, RuntimeSettings(), None, DeterministicSynthesizer, " +
          "RuntimeClock.System, Some(null.asInstanceOf[LlmPlanner]))"
      ).nonEmpty
    )
  }
}
