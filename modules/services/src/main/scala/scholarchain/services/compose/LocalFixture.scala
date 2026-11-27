package scholarchain.services.compose

import scholarchain.storage.testkit.RuntimeFixture
import scholarchain.storage.testkit.RuntimeFixture.{institutionId, researcherId, topicId, workId}

/**
 * The placeholder graph of the `local-fixture` backend (no AWS, no network): storage's in-memory
 * `RuntimeFixture`, built from the placeholder names and identifiers below. Nothing here is real
 * data. Windows `w2016-2020`, `w2021-2026`, `w2016-2026`; topics "databases" and "distributed
 * systems"; one institution. Used by the `local` role and by the services tests.
 */
object LocalFixture {

  val A: String = researcherId(1)
  val B: String = researcherId(2)
  val C: String = researcherId(3)
  val D: String = researcherId(4)
  val E: String = researcherId(5)
  val G: String = researcherId(7)
  val H: String = researcherId(8)
  val J: String = researcherId(11)

  val Whole = "w2016-2026"

  def build(): RuntimeFixture = {
    val t1 = topicId(1)
    val t2 = topicId(2)
    val i1 = institutionId(1)
    RuntimeFixture
      .builder()
      .researcher(A, "Alice Archer")
      .researcher(B, "Bob Baker")
      .researcher(C, "Carol Chen")
      .researcher(D, "Dan Diaz")
      .researcher(E, "Eve Evans")
      .researcher(G, "Grace Green")
      .researcher(H, "Henry Hill")
      .researcher(J, "Jill Jones")
      .topic(t1, "distributed systems")
      .topic(t2, "databases")
      .institution(i1, "Northfield University")
      .affiliation(A, i1)
      .work(workId(1), "Paper one", 2017, Vector(A, B, C), Vector(t2))
      .work(workId(2), "Paper two", 2018, Vector(A, B), Vector(t2))
      .work(workId(3), "Paper three", 2019, Vector(A, C, D, E), Vector(t2))
      .work(workId(4), "Paper four", 2022, Vector(C, D), Vector(t2))
      .work(workId(5), "Paper five", 2023, Vector(G, H), Vector(t1))
      .work(workId(6), "Paper six", 2024, Vector(G, J), Vector(t1))
      .window("w2016-2020")
      .window("w2021-2026")
      .window(Whole)
      .path(Whole, B, D)
      .build()
  }
}
