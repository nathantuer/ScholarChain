package scholarchain.tests.phase11

import munit.FunSuite
import scholarchain.services.auth.ApiKeys
import scholarchain.services.compose.ServiceConfig
import scholarchain.tests.services.ApiHarness
import scholarchain.tests.services.ApiHarness.*

/**
 * Review R-P11-1D MINOR-3 (owner service-engineer): when `auth.keys-env` names an environment
 * variable and that variable is absent, the service configuration must fail; it must never fall
 * back silently to the `auth.keys` hashes of the file (SERVICES.md "the services read only that
 * variable"; application.example.conf "Local only, when keys-env is unset"). The pin is expected to
 * FAIL until the owner repairs it; the controls pass today.
 */
class P11ServiceKeysEnvSuite extends FunSuite {

  private val fileKey = ApiKeys.sha256Hex("p11-local-development-key")
  private val envKey = ApiKeys.sha256Hex("p11-deployed-key")
  private val Var = "SCHOLARCHAIN_API_KEY_HASHES"

  private val fileKeys =
    s"""scholarchain.services.auth.keys = [
       |  { id = "p11-local", sha256 = "$fileKey", scopes = ["query", "read"] }
       |]
       |""".stripMargin

  private val withEnvName = Base + fileKeys + s"scholarchain.services.auth.keys-env = \"$Var\"\n"

  test("control: keys-env set and the variable present: only the variable's hashes are used") {
    val env = Map(Var -> s"""[{"id":"p11-deployed","sha256":"$envKey","scopes":["read"]}]""")
    val c = ServiceConfig.load(withEnvName, env).fold(es => fail(es.mkString("; ")), identity)
    assertEquals(c.keys.map(_.id), Vector("p11-deployed"))
  }

  test("control: keys-env unset: the file's local hashes are used") {
    val c =
      ServiceConfig.load(Base + fileKeys, Map.empty).fold(es => fail(es.mkString("; ")), identity)
    assertEquals(c.keys.map(_.id), Vector("p11-local"))
  }

  test("R-P11-1D MINOR-3: keys-env set but the variable absent fails; no fallback to auth.keys") {
    val out = ServiceConfig.load(withEnvName, Map("UNRELATED_VARIABLE" -> "x"))
    out match {
      case Left(es) =>
        // The error names the setting only, never a hash or a value.
        es.foreach(e => assert(!e.contains(fileKey), e))
      case Right(c) =>
        fail(
          s"configuration loaded with keys ${c.keys.map(_.id)} although $Var is absent " +
            "(silent fallback to the file's auth.keys)"
        )
    }
  }
}

/**
 * Review R-P11-1B MINOR-1 (test-engineer): an empty or blank `Idempotency-Key` sent on the wire is
 * a 400 INVALID_IDEMPOTENCY_KEY, never a 200 without idempotency. The raw client sends the header
 * octets exactly; the JDK client used elsewhere cannot send every such value.
 */
class P11IdempotencyKeyWireSuite extends FunSuite {

  override val munitTimeout = scala.concurrent.duration.Duration(120, "s")

  private def withHarness[A](f: ApiHarness => A): A = {
    val h = new ApiHarness()
    try f(h)
    finally h.close()
  }

  private val body = q(Breadth)

  test("control: the raw client gets 200 without the header and 200 with a valid key") {
    withHarness { h =>
      val plain = RawHttp.query(h, body, Vector.empty)
      assertEquals(plain.status, 200, plain.body)
      val keyed = RawHttp.query(h, body, Vector("Idempotency-Key: p11-valid-key-1"))
      assertEquals(keyed.status, 200, keyed.body)
    }
  }

  Vector(
    "empty" -> "Idempotency-Key:",
    "empty after the colon space" -> "Idempotency-Key: ",
    "three spaces" -> "Idempotency-Key:    ",
    "a tab" -> ("Idempotency-Key:" + 9.toChar.toString)
  ).foreach { (label, line) =>
    test(s"R-P11-1B MINOR-1: a $label Idempotency-Key is 400 INVALID_IDEMPOTENCY_KEY") {
      withHarness { h =>
        val before = h.outcomes.size
        val r = RawHttp.query(h, body, Vector(line))
        assertEquals(r.status, 400, s"$label: ${r.status} ${r.body}")
        assertEquals(r.code, "INVALID_IDEMPOTENCY_KEY", r.body)
        assertEquals(h.outcomes.size, before, "the workflow never ran")
      }
    }
  }

  test("R-P11-1B MINOR-1: a non-ASCII Idempotency-Key (UTF-8 octets) is 400") {
    withHarness { h =>
      val utf8 = new String("caf\u00e9".getBytes("UTF-8"), "ISO-8859-1")
      val r = RawHttp.query(h, body, Vector(s"Idempotency-Key: $utf8"))
      assertEquals(r.status, 400, r.body)
      assertEquals(r.code, "INVALID_IDEMPOTENCY_KEY", r.body)
    }
  }
}
