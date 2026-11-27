package scholarchain.tests.phase11

import scala.collection.mutable

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.*
import scholarchain.tests.phase11.P11.{LF, controlCodePoints}
import scholarchain.tests.runtime.T9Data.*
import scholarchain.tests.runtime.{T9Fixture, T9Oracle}

/** Helpers of the Phase 11 runtime suites (T9 fixture, deterministic synthesizer, no network). */
trait P11RuntimeHelpers { self: FunSuite =>

  val Trace = "run1:00000000-0000-4000-8000-0000000011a1"

  def ask(wf: RuntimeWorkflow, q: String): WorkflowResult =
    wf.run(q, Trace).fold(e => fail(s"refused: ${e.code}: ${e.message}"), identity)

  /** Numbers of the lines of `text` that start like a numbered claim (`[n] `). */
  def numberedLines(text: String): Vector[Int] =
    text
      .split(LF, -1)
      .toVector
      .flatMap(l => "^\\[([0-9]+)\\] ".r.findFirstMatchIn(l).map(_.group(1).toInt))

  /**
   * The rendered-answer invariant of review R-P11-1D MINOR-1: no claim text holds a control-like
   * character; the answer text holds none except the line feeds between its lines; and its numbered
   * lines are exactly [1]..[k], one per kept claim, in order (no fabricated claim line).
   */
  def renderedClean(r: WorkflowResult, fake: String): Unit = {
    r.answer.claims.foreach(c =>
      assertEquals(controlCodePoints(c.text), Vector(), s"claim text: ${c.text}")
    )
    val t = r.answer.answerText
    assertEquals(controlCodePoints(t.replace(LF, " ")), Vector(), s"answer text: $t")
    val nums = numberedLines(t)
    assertEquals(nums, (1 to r.answer.claims.size).toVector, s"numbered claim lines of: $t")
    assert(
      !t.split(LF, -1).exists(l => l.matches("^\\[[0-9]+\\] .*") && l.contains(fake)),
      s"a fabricated numbered claim line is in the answer text: $t"
    )
  }
}

/**
 * Review R-P11-1D MINOR-1 (owner rag-engineer): a work title or display name with an embedded line
 * feed followed by a fake "[2] ..." claim must never appear raw in a claim text or `answerText`.
 * Expected to FAIL until the owner repairs it. A refusal (fail closed) would also satisfy it.
 */
class P11RenderedTextInjectionSuite extends FunSuite with P11RuntimeHelpers {

  private val fake = "Mallory Moe"
  private val fakeLine =
    s"[2] $fake (${rid(77)}) in 2020-2024: publications 999."

  private val pairQ = "Have Nadia Novak and Omar Ortiz collaborated?"
  private val listQ = "Who are the direct coauthors of Priya Patel?"

  test("control: the clean fixture answers both questions with clean rendered text") {
    Vector(pairQ, listQ).foreach { q =>
      val r = ask(T9Fixture.workflow(T9Fixture.build()), q)
      assert(r.answer.claims.nonEmpty, q)
      renderedClean(r, fake)
    }
  }

  test("R-P11-1D MINOR-1: a title with a line feed and a fake claim never reaches answerText") {
    val hostile = "Adaptive query plans" + LF + fakeLine
    val fx = T9Fixture.build(titles = Map(K(2) -> hostile))
    T9Fixture.workflow(fx).run(pairQ, Trace) match {
      case Left(_) => () // a fail-closed refusal also keeps the text out
      case Right(r) =>
        // Precondition: the hostile work is one of the pair's supporting works.
        assert(
          r.answer.claims.flatMap(_.assertions).exists(_.value == K(2)) ||
            r.answer.claims.flatMap(_.assertions).exists(_.subjectId == K(2)),
          "precondition: the hostile work is cited"
        )
        renderedClean(r, fake)
    }
  }

  test(
    "R-P11-1D MINOR-1: a display name with a line feed and a fake claim never reaches answerText"
  ) {
    val hostile = "Quinn Quade" + LF + fakeLine
    val fx = T9Fixture.build(names = Map(Quinn -> hostile))
    T9Fixture.workflow(fx).run(listQ, Trace) match {
      case Left(_) => ()
      case Right(r) =>
        assert(
          r.answer.claims
            .flatMap(_.assertions)
            .exists(a => a.objectId.contains(Quinn) || a.subjectId == Quinn || a.value == Quinn),
          "precondition: the hostile coauthor is listed"
        )
        renderedClean(r, fake)
    }
  }
}

/**
 * Review R-P11-1D MINOR-2 (owner rag-engineer): one evidence ID must never stand for two different
 * contents. The neighbour listing and the pair-edge read draft the same `neptune:<run>:edge:<id>`
 * URN and graph path (so the same `ev1:` ID), one with no supporting works and one with them.
 */
class P11EvidenceIdContentSuite extends FunSuite with P11RuntimeHelpers {

  private def content(i: EvidenceItem): String =
    s"${i.evidenceType.wire}|${i.sourceUri}|${i.graphPath}|${i.workId}|${i.chunkId}|${i.text.getOrElse("")}"

  private val questions = Vector(
    "Who are the direct coauthors of Priya Patel?",
    "Have Nadia Novak and Priya Patel collaborated?",
    "Who are the direct coauthors of Nadia Novak?",
    "Have Nadia Novak and Omar Ortiz collaborated?",
    "What is the shortest path between Priya Patel and Wendy Wu?",
    "How many joint publications do Sami Salo and Tara Tate have?"
  )

  test(
    "R-P11-1D MINOR-2: across plans on one graph run, an edge evidence ID always has one content"
  ) {
    val wf = T9Fixture.workflow(T9Fixture.build())
    val seen = mutable.LinkedHashMap.empty[String, Set[String]]
    val from = mutable.LinkedHashMap.empty[String, Set[String]]
    questions.foreach { q =>
      wf.run(q, Trace).foreach { r =>
        r.bundle.items.filter(_.evidenceType == EvidenceType.CoauthorEdge).foreach { i =>
          seen(i.evidenceId) = seen.getOrElse(i.evidenceId, Set.empty) + content(i)
          from(i.evidenceId) = from.getOrElse(i.evidenceId, Set.empty) + q
        }
      }
    }
    assert(seen.nonEmpty, "precondition: edge evidence was produced")
    val multi = seen.filter(_._2.size > 1)
    assert(
      multi.isEmpty,
      multi
        .map((id, cs) => s"$id from ${from(id).mkString(" | ")}:\n  " + cs.mkString("\n  "))
        .mkString("\n")
    )
  }

  /**
   * Single-plan reachability (the reviewer's "not verified"): plans that list a researcher's
   * coauthors and also read a pair edge of that researcher in one run. When such a plan is
   * answered, the bundle item of the pair edge must carry the pair's supporting works.
   */
  test("R-P11-1D MINOR-2: within one plan, a pair-edge item carries its supporting works") {
    val compound = Vector(
      "Who are the direct coauthors of Nadia Novak, and have Nadia Novak and Omar Ortiz collaborated?",
      "Who are the direct coauthors of Nadia Novak and how many joint publications do Nadia Novak and Omar Ortiz have?",
      "Have Nadia Novak and Omar Ortiz collaborated, and who are the direct coauthors of Nadia Novak?",
      "Which ten researchers have the broadest coauthorship networks in graph mining since 2015, which of them have published papers with the largest author teams, and which of them are most important for connecting otherwise separate collaboration communities? Show direct collaboration counts, shortest-path or bridge evidence, representative papers, topics, institutions, and uncertainty in researcher identity resolution."
    )
    val wf = T9Fixture.workflow(T9Fixture.build())
    val wh = T9Oracle(Whole)
    val one = PlanParameters.ResearcherName
    val two = PlanParameters.SecondResearcherName
    var reachable = 0
    var answered = 0
    compound.foreach { q =>
      wf.run(q, Trace).foreach { r =>
        answered += 1
        val steps = r.plan.steps
        // A coauthor listing: DIRECT_COLLABORATION with one name; a pair read: two names.
        val listing = steps.exists(s =>
          s.operation == QueryOperation.DirectCollaboration && s.parameters.contains(one) &&
            !s.parameters.contains(two)
        )
        val pairRead = steps.exists(s =>
          (s.operation == QueryOperation.DirectCollaboration ||
            s.operation == QueryOperation.ShortestPath) && s.parameters.contains(two)
        )
        if (listing && pairRead) {
          reachable += 1
          r.bundle.items.filter(_.evidenceType == EvidenceType.CoauthorEdge).foreach { i =>
            val text = i.text.getOrElse("")
            val pair = i.graphPath.getOrElse(Vector.empty)
            if (pair.size == 2 && wh.jointWorks(pair(0), pair(1)).nonEmpty)
              assert(!text.contains("\"supportingWorkIds\":[]"), s"$q: ${i.evidenceId}: $text")
          }
        }
      }
    }
    // Reported, not asserted: the grammar planner builds a one-name or a two-name plan
    // (QueryPlanner named(1) / named(2)), so a listing and a pair read in one plan may be
    // unreachable; the cross-plan test above is the reproducing pin.
    println(
      s"T11-1 MINOR-2 single-plan reachability: $reachable of ${compound.size} compound questions " +
        s"($answered answered)"
    )
  }
}
