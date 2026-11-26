package scholarchain.rag.runtime

import java.time.Instant

import scholarchain.storage.testkit.RuntimeFixture
import scholarchain.storage.testkit.RuntimeFixture.{
  researcherId,
  topicId,
  venueId,
  institutionId,
  workId
}

/**
 * The rag runtime test graph (placeholders only), built with storage's `RuntimeFixture`.
 *
 *   - Windows `w2016-2020`, `w2021-2026`, `w2016-2026`.
 *   - Group 1 (2016-2020, topic "databases"): Alice Archer, Bob Baker, Carol Chen, Dan Diaz, Eve
 *     Evans, Frank Fox; work 3 has five authors (Alice's largest team: 4 coauthors).
 *   - Group 2 (2021-2026, topic "distributed systems"): Grace Green with Henry Hill (8) and Jill
 *     Jones; a second component Ivan Ives with the other Henry Hill (9). Two researchers named
 *     Henry Hill make that name ambiguous.
 *   - The global top 3 by distinct coauthors in `w2016-2026` hold no "distributed systems"
 *     researcher; the filtered ranking's top researcher (Grace Green) is outside it.
 */
object RuntimeTestFixture {

  val A: String = researcherId(1)
  val B: String = researcherId(2)
  val C: String = researcherId(3)
  val D: String = researcherId(4)
  val E: String = researcherId(5)
  val F: String = researcherId(6)
  val G: String = researcherId(7)
  val H8: String = researcherId(8)
  val H9: String = researcherId(9)
  val I: String = researcherId(10)
  val J: String = researcherId(11)

  val T1: String = topicId(1)
  val T2: String = topicId(2)
  val V1: String = venueId(1)
  val I1: String = institutionId(1)

  val W1: String = workId(1)
  val W2: String = workId(2)
  val W3: String = workId(3)
  val W4: String = workId(4)
  val W5: String = workId(5)
  val W6: String = workId(6)
  val W7: String = workId(7)

  val Whole = "w2016-2026"
  val Early = "w2016-2020"
  val Late = "w2021-2026"

  val TraceId = "run1:00000000-0000-4000-8000-00000000a901"
  def trace(n: Int): String = f"run1:00000000-0000-4000-8000-0000000${n}%05d"

  val Now: Instant = Instant.parse("2026-11-24T12:00:00Z")

  lazy val fixture: RuntimeFixture = build()

  def build(): RuntimeFixture =
    RuntimeFixture
      .builder()
      .researcher(A, "Alice Archer")
      .researcher(B, "Bob Baker")
      .researcher(C, "Carol Chen")
      .researcher(D, "Dan Diaz")
      .researcher(E, "Eve Evans")
      .researcher(F, "Frank Fox")
      .researcher(G, "Grace Green")
      .researcher(H8, "Henry Hill")
      .researcher(H9, "Henry Hill")
      .researcher(I, "Ivan Ives")
      .researcher(J, "Jill Jones")
      .topic(T1, "distributed systems")
      .topic(T2, "databases")
      .venue(V1, "Journal of Graphs")
      .institution(I1, "Northfield University")
      .affiliation(A, I1)
      .affiliation(G, I1)
      .work(W1, "Paper one", 2017, Vector(A, B, C), Vector(T2), Some(V1))
      .work(W2, "Paper two", 2018, Vector(A, B), Vector(T2))
      .work(W3, "Paper three", 2019, Vector(A, C, D, E, F), Vector(T2))
      .work(W4, "Paper four", 2022, Vector(C, D), Vector(T2))
      .work(W5, "Paper five", 2023, Vector(G, H8), Vector(T1))
      .work(W6, "Paper six", 2024, Vector(G, J), Vector(T1), Some(V1))
      .work(W7, "Paper seven", 2021, Vector(I, H9), Vector(T1))
      .window(Early)
      .window(Late)
      .window(Whole)
      .communities(Whole, Vector(Set(A, B, C), Set(D, E, F), Set(G, H8, J), Set(I, H9)))
      .path(Whole, B, D)
      .path(Whole, G, I)
      .build()

  def workflow(
      fx: RuntimeFixture = fixture,
      settings: RuntimeSettings = RuntimeSettings(),
      semantic: Option[SemanticContextStage] = None,
      synthesizer: Synthesizer = DeterministicSynthesizer
  ): RuntimeWorkflow =
    OfflineRuntime.workflow(fx, settings, semantic, synthesizer, RuntimeClock.fixed(Now))

  /** A fresh fixture per call, so audit put-if-absent never sees an earlier run's record. */
  def fresh(): RuntimeWorkflow = workflow(build())
}
