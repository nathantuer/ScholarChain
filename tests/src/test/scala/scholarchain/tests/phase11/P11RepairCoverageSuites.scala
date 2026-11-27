package scholarchain.tests.phase11

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.*
import scholarchain.services.auth.ApiKeys
import scholarchain.services.compose.ServiceConfig
import scholarchain.tests.phase11.P11.fromCodePoints
import scholarchain.tests.runtime.T9Data.*
import scholarchain.tests.runtime.T9Fixture
import scholarchain.tests.services.ApiHarness
import scholarchain.tests.services.ApiHarness.*

/**
 * Work order T11-2 item 4: independent tests of behaviour that the Phase 11 repairs added and the
 * T11-1 pins do not cover. R11-1 (rag-engineer): display-name and title screening also covers
 * format characters and the line and paragraph separators (U+2028, U+2029), not only ISO controls;
 * the Q1 neighbour-listing edge is its own evidence kind (`edge-listing` URN, no supporting-work
 * list). Every hostile character is built from its code point. Local fixtures only; no network.
 */
class P11DisplayTextScreeningSuite extends FunSuite with P11RuntimeHelpers {

  private val fake = "Mallory Moe"
  private val fakeTail = s"[2] $fake (${rid(77)}) in 2020-2024: publications 999."

  private val pairQ = "Have Nadia Novak and Omar Ortiz collaborated?"
  private val listQ = "Who are the direct coauthors of Priya Patel?"

  /**
   * Code points that pass the ISO-control check (except U+0085) yet are control-like: the line and
   * paragraph separators, a bidi override, a zero-width space, a BOM, and the C1 next-line control.
   */
  private val hostile: Vector[Int] = Vector(0x2028, 0x2029, 0x202e, 0x200b, 0xfeff, 0x0085)

  private def hex(cp: Int): String = f"U+$cp%04X"

  private def mentioned(r: WorkflowResult, id: String): Boolean =
    r.answer.claims
      .flatMap(_.assertions)
      .exists(a => a.objectId.contains(id) || a.subjectId == id || a.value == id)

  hostile.foreach { cp =>
    test(s"R11-1: a display name with ${hex(cp)} and a fake claim is withheld; the ID stands") {
      val name = "Quinn Quade" + fromCodePoints(cp) + fakeTail
      val fx = T9Fixture.build(names = Map(Quinn -> name))
      T9Fixture.workflow(fx).run(listQ, Trace) match {
        // RAG.md / DisplayText: the name is withheld and the ID shown; the answer is not refused.
        case Left(e) => fail(s"${hex(cp)}: refused (${e.code}); R11-1 answers with the ID")
        case Right(r) =>
          assert(mentioned(r, Quinn), "precondition: the hostile coauthor is listed")
          renderedClean(r, fake)
          val t = r.answer.answerText
          assert(!t.contains(fake), s"${hex(cp)}: the hostile tail is shown: $t")
          assert(!t.contains("Quinn Quade"), s"${hex(cp)}: the unsafe name is shown: $t")
          assert(t.contains(Quinn), s"${hex(cp)}: the ID is shown instead: $t")
          r.answer.claims.foreach(c => assert(!c.text.contains(fake), c.text))
          assert(
            r.answer.uncertainty.exists(_.contains(DisplayText.WithheldNote)),
            s"${hex(cp)}: the withheld note is disclosed: ${r.answer.uncertainty}"
          )
      }
    }

    test(s"R11-1: a work title with ${hex(cp)} and a fake claim never reaches answerText") {
      val title = "Adaptive query plans" + fromCodePoints(cp) + fakeTail
      val fx = T9Fixture.build(titles = Map(K(2) -> title))
      T9Fixture.workflow(fx).run(pairQ, Trace) match {
        case Left(e) => fail(s"${hex(cp)}: refused (${e.code}); R11-1 answers without the title")
        case Right(r) =>
          assert(mentioned(r, K(2)), "precondition: the hostile work is cited")
          renderedClean(r, fake)
          assert(!r.answer.answerText.contains(fake), r.answer.answerText)
          r.answer.claims.foreach(c => assert(!c.text.contains(fake), c.text))
      }
    }
  }

  test("control R11-1: a clean name and title are shown, with no withheld note") {
    val r = ask(T9Fixture.workflow(T9Fixture.build()), listQ)
    assert(r.answer.answerText.contains("Quinn Quade"), r.answer.answerText)
    assert(!r.answer.uncertainty.exists(_.contains(DisplayText.WithheldNote)))
    val p = ask(T9Fixture.workflow(T9Fixture.build()), pairQ)
    renderedClean(p, fake)
  }

  test("control R11-1: a name with only a plain space and accents (NFC) is still shown") {
    val name = "Quinn Qu" + fromCodePoints(0x00e9) + "de"
    val r = ask(T9Fixture.workflow(T9Fixture.build(names = Map(Quinn -> name))), listQ)
    assert(r.answer.answerText.contains(name), r.answer.answerText)
    assert(!r.answer.uncertainty.exists(_.contains(DisplayText.WithheldNote)))
  }

  test("R11-1: a name that is not NFC (a combining mark) is withheld, never shown raw") {
    val name = "Quinn Que" + fromCodePoints(0x0301) + "de"
    val r = ask(T9Fixture.workflow(T9Fixture.build(names = Map(Quinn -> name))), listQ)
    assert(mentioned(r, Quinn), "precondition")
    assert(!r.answer.answerText.contains(name), r.answer.answerText)
    assert(r.answer.answerText.contains(Quinn), r.answer.answerText)
  }
}

/**
 * R11-1 (R-P11-1D MINOR-2 repair): the Q1 neighbour listing emits its own edge evidence kind. A
 * listing item uses the `edge-listing` URN and states no supporting-work list; a pair read of the
 * same edge uses the `edge` URN, carries the supporting works, and has another evidence ID.
 */
class P11ListingEdgeEvidenceSuite extends FunSuite with P11RuntimeHelpers {

  private val listQ = "Who are the direct coauthors of Priya Patel?"
  private val pairQ = "Have Nadia Novak and Priya Patel collaborated?"

  private def edges(r: WorkflowResult): Vector[EvidenceItem] =
    r.bundle.items.filter(_.evidenceType == EvidenceType.CoauthorEdge)

  private def pairOf(i: EvidenceItem): Set[String] = i.graphPath.getOrElse(Vector.empty).toSet

  test("R11-1: listing edges use the edge-listing URN and state no supporting-work list") {
    val r = ask(T9Fixture.workflow(T9Fixture.build()), listQ)
    val es = edges(r)
    assert(es.nonEmpty, "precondition: the listing produced edge evidence")
    es.foreach { i =>
      assert(i.sourceUri.contains(":edge-listing:"), i.sourceUri)
      assert(!i.text.getOrElse("").contains("supportingWorkIds"), s"${i.evidenceId}: ${i.text}")
      assert(pairOf(i).contains(Priya), i.graphPath.toString)
    }
  }

  test("R11-1: a pair read of the same edge uses the edge URN, has its works and another ID") {
    val wf = T9Fixture.workflow(T9Fixture.build())
    val listing = edges(ask(wf, listQ))
    val pair = edges(ask(wf, pairQ))
    val np = Set(Nadia, Priya)
    val l = listing.filter(pairOf(_) == np)
    val p = pair.filter(pairOf(_) == np)
    assertEquals(l.size, 1, s"precondition: one listing item for the pair: $listing")
    assertEquals(p.size, 1, s"precondition: one pair item: $pair")
    val (li, pi) = (l.head, p.head)
    assert(!pi.sourceUri.contains(":edge-listing:"), pi.sourceUri)
    assert(pi.sourceUri.contains(":edge:"), pi.sourceUri)
    val pt = pi.text.getOrElse("")
    assert(pt.contains("supportingWorkIds") && !pt.contains("\"supportingWorkIds\":[]"), pt)
    assertNotEquals(li.evidenceId, pi.evidenceId)
    assertNotEquals(li.sourceUri, pi.sourceUri)
  }

  test("R11-1: the listing evidence ID of an edge is stable across runs (one content per ID)") {
    val one = edges(ask(T9Fixture.workflow(T9Fixture.build()), listQ))
    val two = edges(ask(T9Fixture.workflow(T9Fixture.build()), listQ))
    def view(v: Vector[EvidenceItem]) =
      v.map(i => i.evidenceId -> (i.sourceUri, i.text)).toMap
    assertEquals(view(one), view(two))
  }
}

/**
 * SV11-1 (review R-P11-1B NIT-2 repair), independent of the module's own tests: a repeated
 * `Idempotency-Key` on `POST /v1/query` and a repeated `Authorization` are 400 DUPLICATE_HEADER
 * with fixed text and a trace ID, before any idempotency record or key is used. The raw socket
 * client sends separate header lines exactly as given (127.0.0.1 only).
 */
class P11DuplicateHeaderSuite extends FunSuite {

  override val munitTimeout = scala.concurrent.duration.Duration(180, "s")

  private val Fixed = "The Authorization and Idempotency-Key headers may each be sent at most once."

  private def withHarness[A](f: ApiHarness => A): A = {
    val h = new ApiHarness()
    try f(h)
    finally h.close()
  }

  private def assertDuplicate(r: RawHttp.Reply, label: String): Unit = {
    assertEquals(r.status, 400, s"$label: ${r.body}")
    assertEquals(r.code, "DUPLICATE_HEADER", s"$label: ${r.body}")
    assertEquals(r.json("message").str, Fixed, label)
    assertEquals(r.json("retryable").bool, false, label)
    val trace = r.json("traceId").str
    assert(trace.startsWith("run1:"), s"$label: $trace")
    assertEquals(r.headers.get("x-trace-id"), Some(trace), label)
  }

  private val body = q(Breadth)

  test("SV11-1: two different Idempotency-Key lines are 400; no workflow, no record kept") {
    withHarness { h =>
      val before = h.outcomes.size
      val r =
        RawHttp.query(h, body, Vector("Idempotency-Key: p11-dup-a", "Idempotency-Key: p11-dup-b"))
      assertDuplicate(r, "two keys")
      assert(!r.body.contains("p11-dup-a") && !r.body.contains("p11-dup-b"), r.body)
      assertEquals(h.outcomes.size, before, "the workflow never ran")
      // No idempotency record was written for either key: each now runs fresh (200, not 409).
      Vector("p11-dup-a", "p11-dup-b").foreach { k =>
        val one = RawHttp.query(h, body, Vector(s"Idempotency-Key: $k"))
        assertEquals(one.status, 200, s"$k: ${one.body}")
      }
      assertEquals(h.outcomes.size, before + 2)
    }
  }

  test("SV11-1: the same Idempotency-Key value sent twice is also 400 DUPLICATE_HEADER") {
    withHarness { h =>
      val before = h.outcomes.size
      val r =
        RawHttp.query(h, body, Vector("Idempotency-Key: p11-same", "Idempotency-Key: p11-same"))
      assertDuplicate(r, "same key twice")
      assertEquals(h.outcomes.size, before)
    }
  }

  test("control SV11-1: one Idempotency-Key line whose value holds a comma is one value (200)") {
    withHarness { h =>
      val r = RawHttp.query(h, body, Vector("Idempotency-Key: p11-a,p11-b"))
      assertEquals(r.status, 200, r.body)
      val again = RawHttp.query(h, body, Vector("Idempotency-Key: p11-a,p11-b"))
      assertEquals(again.status, 200, again.body)
    }
  }

  test("SV11-1: two Authorization lines are 400 before any key is read, even if both are wrong") {
    withHarness { h =>
      val bad = "Authorization: Bearer p11-not-a-key"
      Vector(
        "GET /metrics, two wrong keys" -> ("GET", "/metrics", Vector(bad, bad)),
        "GET evidence, one wrong one valid" -> (
          "GET",
          s"/v1/evidence/${scholarchain.tests.services.ApiSupport.UnknownEvidence}",
          Vector(bad, s"Authorization: Bearer ${h.keys.all}")
        )
      ).foreach { case (label, (m, p, lines)) =>
        val r = RawHttp.send(h.server.port, m, p, lines, "")
        assertDuplicate(r, label)
        assert(!r.body.contains("p11-not-a-key") && !r.body.contains(h.keys.all), r.body)
      }
      val before = h.outcomes.size
      val q2 = RawHttp.send(
        h.server.port,
        "POST",
        "/v1/query",
        Vector(
          s"Authorization: Bearer ${h.keys.query}",
          s"Authorization: Bearer ${h.keys.query}",
          "Content-Type: application/json"
        ),
        body
      )
      assertDuplicate(q2, "POST /v1/query, the same valid key twice")
      assertEquals(h.outcomes.size, before, "the workflow never ran")
    }
  }

  test("control SV11-1: a public route ignores a repeated Authorization header (200)") {
    withHarness { h =>
      val r = RawHttp.send(
        h.server.port,
        "GET",
        "/healthz",
        Vector("Authorization: Bearer x", "Authorization: Bearer y"),
        ""
      )
      assertEquals(r.status, 200, r.body)
    }
  }
}

/**
 * SV11-1 (review R-P11-1D MINOR-3 repair): once `auth.keys-env` is set, the file's `auth.keys` is
 * never used. Beyond the T11-1 pin: the error is the fixed text that names the setting only; a
 * blank, invalid or empty-valued variable also fails, never falling back.
 */
class P11KeysEnvFailClosedSuite extends FunSuite {

  private val fileKey = ApiKeys.sha256Hex("p11-local-file-key")
  private val Var = "SCHOLARCHAIN_API_KEY_HASHES"

  private val fileKeys =
    s"""scholarchain.services.auth.keys = [
       |  { id = "p11-file", sha256 = "$fileKey", scopes = ["query", "read"] }
       |]
       |""".stripMargin

  private def conf(keysEnv: String): String =
    Base + fileKeys + s"scholarchain.services.auth.keys-env = \"$keysEnv\"\n"

  private def refused(label: String, out: Either[Vector[String], ServiceConfig]): Vector[String] =
    out match {
      case Right(c) => fail(s"$label: loaded with keys ${c.keys.map(_.id)} (fallback to auth.keys)")
      case Left(es) =>
        es.foreach(e => assert(!e.contains(fileKey), s"$label: a hash is echoed: $e"))
        es
    }

  test("SV11-1: an absent variable gives exactly the fixed error, naming the setting only") {
    Vector(Map.empty[String, String], Map("OTHER" -> "x")).foreach { env =>
      val es = refused("absent", ServiceConfig.load(conf(Var), env))
      assertEquals(es, Vector(ServiceConfig.KeysEnvAbsent), es.toString)
      assert(es.head.contains("auth.keys-env"), es.head)
      assert(!es.head.contains(Var), s"the variable name is not echoed: ${es.head}")
    }
  }

  test("SV11-1: a blank or invalid keys-env name fails; no fallback to auth.keys") {
    Vector("", "   ", "lower_case", "1STARTS_WITH_DIGIT", "HAS-DASH").foreach { n =>
      refused(s"keys-env '$n'", ServiceConfig.load(conf(n), Map(Var -> "[]")))
    }
  }

  test("SV11-1: a present variable that is not a JSON array of entries fails; no fallback") {
    Vector("", "not json", "{}", "\"x\"").foreach { v =>
      refused(s"value '$v'", ServiceConfig.load(conf(Var), Map(Var -> v)))
    }
  }

  test("control SV11-1: the variable's keys are used and the file's are not") {
    val envKey = ApiKeys.sha256Hex("p11-env-key")
    val env = Map(Var -> s"""[{"id":"p11-env","sha256":"$envKey","scopes":["read"]}]""")
    val c = ServiceConfig.load(conf(Var), env).fold(es => fail(es.mkString("; ")), identity)
    assertEquals(c.keys.map(_.id), Vector("p11-env"))
    assert(!c.keys.exists(_.id == "p11-file"))
  }
}
