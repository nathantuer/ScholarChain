package scholarchain.rag.runtime

import scholarchain.storage.testkit.RuntimeFixture

/**
 * Work order T10-1R, item 1 (review R-P10-1 MIN-1): the test-only wiring of the offline workflow
 * with a scripted LLM planner. Since R10-2R the `LlmPlanner` constructor and
 * `OfflineRuntime.scriptedLlmWorkflow` are package-private (`private[runtime]`), so this file of
 * the `tests` project is declared in package `scholarchain.rag.runtime`. It holds only the wiring
 * moved out of `T9ClosingHelpers.llmWorkflow`, with the same arguments as before (retries 2, max
 * tokens 2000, the caller's settings, no semantic stage, the caller's synthesizer and clock).
 */
object T10ScriptedLlmWiring {

  def scriptedWorkflow(
      fx: RuntimeFixture,
      planner: ModelTransport,
      settings: RuntimeSettings,
      semantic: Option[SemanticContextStage],
      synthesizer: Synthesizer,
      clock: RuntimeClock
  ): RuntimeWorkflow =
    OfflineRuntime.scriptedLlmWorkflow(
      fx,
      new LlmPlanner(planner, 2, 2000),
      settings,
      semantic,
      synthesizer,
      clock
    )
}
