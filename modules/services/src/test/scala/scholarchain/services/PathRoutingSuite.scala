package scholarchain.services

import java.io.{BufferedReader, InputStreamReader}
import java.net.Socket
import java.nio.charset.StandardCharsets

import munit.FunSuite
import scholarchain.services.TestSupport.*
import scholarchain.services.compose.LocalFixture
import scholarchain.services.http.{PathSegment, Reply, Resolved, Route, Router}

/**
 * Review T10-2 F1: routing on the raw (percent-encoded) path. The path is split on literal `/`,
 * then each segment is decoded strictly, so an ID that contains `/` (every Work ID with a DOI or
 * DBLP key) is addressable as one `%2F`-encoded segment, an unencoded `/` inside an ID matches no
 * route, and malformed, non-UTF-8 or double encodings never reach a store as the intended ID.
 */
class PathRoutingSuite extends FunSuite {

  private val h = FunFixture[Harness](_ => new Harness(), _.close())

  private val A = LocalFixture.A
  private val UnknownEvidence = "ev1:" + "a" * 64
  private val UnknownQuery = "qp1:" + "b" * 64
  private val UnknownJob = "run1:00000000-0000-4000-8000-0000000000aa"

  /** A Work node of the local fixture whose ID contains `/` (a DOI). */
  private def doiWork(s: Harness): String = {
    val nb = s.get(s"/v1/graph/nodes/$A/neighbors?edgeTypes=AUTHORED&direction=out&limit=200")
    assertEquals(nb.status, 200, nb.raw)
    val works = nb.body("neighbors").arr.filter(_("label").str == "Work").map(_("nodeId").str)
    val w = works.find(_.contains("/"))
    assert(w.isDefined, s"no Work ID with a slash among $works")
    w.get
  }

  /** One raw HTTP/1.1 request over a socket (the JDK client refuses malformed URIs itself). */
  private def rawStatus(s: Harness, target: String, key: String): Int = {
    val socket = new Socket("127.0.0.1", s.server.port)
    try {
      socket.setSoTimeout(30000)
      val req = s"GET $target HTTP/1.1\r\nHost: 127.0.0.1\r\nAuthorization: Bearer $key\r\n" +
        "Connection: close\r\n\r\n"
      val out = socket.getOutputStream
      out.write(req.getBytes(StandardCharsets.US_ASCII))
      out.flush()
      val in = new BufferedReader(new InputStreamReader(socket.getInputStream, "US-ASCII"))
      val status = Option(in.readLine()).getOrElse("")
      status.split(" ").lift(1).flatMap(_.toIntOption).getOrElse(-1)
    } finally socket.close()
  }

  test("PathSegment decodes strictly once and encodes an ID as one segment") {
    assertEquals(PathSegment.decode("w1:doi:10.5555%2Ffixture-1"), Some("w1:doi:10.5555/fixture-1"))
    assertEquals(
      PathSegment.decode("w1%3Adoi%3A10.5555%2ffixture-1"),
      Some("w1:doi:10.5555/fixture-1")
    )
    assertEquals(PathSegment.decode("a+b"), Some("a+b"), "+ is not a space in a path")
    assertEquals(PathSegment.decode("%252F"), Some("%2F"), "decoded once only")
    assertEquals(PathSegment.decode("%C3%A9"), Some("é"))
    Vector("%", "%2", "%zz", "%G0", "%FF", "%C3%28", "%C3", "a b", "é", "%ED%A0%80")
      .foreach(s => assertEquals(PathSegment.decode(s), None, s))
    val id = "w1:doi:10.5555/fixture-1"
    assertEquals(PathSegment.encode(id), "w1:doi:10.5555%2Ffixture-1")
    assertEquals(PathSegment.encode("a%b?c#d eé"), "a%25b%3Fc%23d%20e%C3%A9")
    Vector(id, "a%2Fb", "x/y/z", "é/%", A).foreach { s =>
      assertEquals(PathSegment.decode(PathSegment.encode(s)), Some(s), s)
      assert(!PathSegment.encode(s).contains("/"), s)
    }
  }

  test("Router: parameters may hold an encoded slash; literals and segment counts are unchanged") {
    val ok: scholarchain.services.http.RequestContext => Reply = _ => Reply.error("NOT_FOUND")
    val router = new Router(
      Vector(
        Route("GET", "/v1/graph/nodes/{nodeId}", Set.empty, ok),
        Route("GET", "/v1/graph/nodes/{nodeId}/neighbors", Set.empty, ok)
      )
    )
    def params(p: String): Option[Map[String, String]] = router.resolve("GET", p) match {
      case Resolved.Found(_, ps) => Some(ps)
      case _ => None
    }
    assertEquals(params("/v1/graph/nodes/a%2Fb"), Some(Map("nodeId" -> "a/b")))
    assertEquals(params("/v1/graph/nodes/a%2Fb/neighbors"), Some(Map("nodeId" -> "a/b")))
    assertEquals(params("/v1/graph/nodes/a%252Fb"), Some(Map("nodeId" -> "a%2Fb")))
    // An encoded literal still matches (as when routing used the decoded path).
    assertEquals(params("/v1/graph/%6Eodes/a"), Some(Map("nodeId" -> "a")))
    // An unencoded slash adds a segment: no route.
    assertEquals(router.resolve("GET", "/v1/graph/nodes/a/b"), Resolved.NotFound)
    assertEquals(router.resolve("GET", "/v1/graph/nodes/a/b/neighbors"), Resolved.NotFound)
    // An encoded slash inside a literal is not a separator.
    assertEquals(router.resolve("GET", "/v1/graph%2Fnodes/a"), Resolved.NotFound)
    // An encoded "/neighbors" stays inside the ID: the node route, never the neighbour route.
    assertEquals(params("/v1/graph/nodes/a%2Fneighbors"), Some(Map("nodeId" -> "a/neighbors")))
    router.resolve("GET", "/v1/graph/nodes/a%2Fneighbors") match {
      case Resolved.Found(r, _) => assertEquals(r.template, "/v1/graph/nodes/{nodeId}")
      case other => fail(s"unexpected $other")
    }
    // An undecodable parameter still selects its route but is absent (the handler refuses it).
    assertEquals(params("/v1/graph/nodes/%FF"), Some(Map.empty))
    assertEquals(params("/v1/graph/nodes/%zz/neighbors"), Some(Map.empty))
    assertEquals(router.resolve("GET", "/v1/graph/nodes/"), Resolved.NotFound)
    assertEquals(
      router.resolve("POST", "/v1/graph/nodes/a%2Fb"),
      Resolved.WrongMethod(Vector("GET"))
    )
  }

  h.test("F1 a Work node with a DOI ID is addressable on both graph routes when / is encoded") {
    s =>
      val work = doiWork(s)
      val enc = PathSegment.encode(work)
      assert(enc.contains("%2F"), enc)
      // The java.net.URLEncoder form (":" as %3A as well) is accepted too.
      val form = java.net.URLEncoder.encode(work, "UTF-8")
      Vector(enc, form).foreach { id =>
        val n = s.get(s"/v1/graph/nodes/$id", Some(s.keys.read))
        assertEquals(n.status, 200, n.raw)
        assertEquals(n.body("nodeId").str, work)
        assertEquals(n.body("label").str, "Work")
        assertEquals(n.body("links")("neighbors").str, s"/v1/graph/nodes/$enc/neighbors")
        val nb = s.get(s"/v1/graph/nodes/$id/neighbors", Some(s.keys.read))
        assertEquals(nb.status, 200, nb.raw)
        assertEquals(nb.body("nodeId").str, work)
        assert(nb.body("neighbors").arr.map(_("nodeId").str).contains(A), nb.raw)
        assertEquals(nb.body("links")("node").str, s"/v1/graph/nodes/$enc")
      }
      // The advertised links are followable as given.
      val n = s.get(s"/v1/graph/nodes/$enc", Some(s.keys.read))
      assertEquals(s.get(n.body("links")("neighbors").str, Some(s.keys.read)).status, 200)
      // A paged neighbour list of the Work node carries an encoded next link.
      val page = s.get(s"/v1/graph/nodes/$enc/neighbors?limit=1", Some(s.keys.read))
      assertEquals(page.status, 200, page.raw)
      page.body("links")("next").strOpt.foreach { next =>
        assert(next.startsWith(s"/v1/graph/nodes/$enc/neighbors?"), next)
        assertEquals(s.get(next, Some(s.keys.read)).status, 200)
      }
  }

  h.test("an unencoded / inside an ID matches no route (404 NOT_FOUND)") { s =>
    val work = doiWork(s)
    Vector(s"/v1/graph/nodes/$work", s"/v1/graph/nodes/$work/neighbors").foreach { p =>
      val r = s.get(p, Some(s.keys.read))
      assertEquals(r.status, 404, r.raw)
      assertEquals(r.code, "NOT_FOUND")
    }
    Vector(
      s"/v1/evidence/$UnknownEvidence/x",
      s"/v1/queries/$UnknownQuery/x/evidence",
      s"/v1/jobs/$UnknownJob/x/result",
      s"/v1/explain/$UnknownQuery/x"
    ).foreach(p => assertEquals(s.get(p).code, "NOT_FOUND", p))
  }

  h.test(
    "an encoded %2F in the other ID routes reaches the route and is refused by its validator"
  ) { s =>
    Vector(
      s"/v1/evidence/$UnknownEvidence%2Fx" -> "INVALID_EVIDENCE_ID",
      s"/v1/evidence/..%2F..%2Fhealthz" -> "INVALID_EVIDENCE_ID",
      s"/v1/queries/$UnknownQuery%2Fx/evidence" -> "INVALID_QUERY_ID",
      s"/v1/explain/$UnknownQuery%2Fx" -> "INVALID_QUERY_ID",
      s"/v1/jobs/$UnknownJob%2Fx" -> "INVALID_JOB_ID",
      s"/v1/jobs/$UnknownJob%2Fx/result" -> "INVALID_JOB_ID",
      s"/v1/jobs/%2e%2e/result" -> "INVALID_JOB_ID",
      s"/v1/graph/nodes/$A%2Fx" -> "INVALID_NODE_ID"
    ).foreach { (p, code) =>
      val r = s.get(p)
      assertEquals(r.status, 400, s"$p: ${r.raw}")
      assertEquals(r.code, code, p)
    }
    // An encoded form of a well-formed ID behaves exactly as the raw ID.
    val encEv = PathSegment.encode(UnknownEvidence).replace(":", "%3A")
    assertEquals(s.get(s"/v1/evidence/$encEv").code, "EVIDENCE_NOT_FOUND")
    assertEquals(s.get(s"/v1/jobs/${UnknownJob.replace(":", "%3A")}").code, "JOB_NOT_FOUND")
    assertEquals(s.get(s"/v1/explain/${UnknownQuery.replace(":", "%3a")}").code, "QUERY_NOT_FOUND")
    val encA = A.replace(":", "%3A")
    assertEquals(s.get(s"/v1/graph/nodes/$encA").body("nodeId").str, A)
  }

  h.test("double-encoded and malformed encodings never resolve to the intended ID") { s =>
    val work = doiWork(s)
    val double = work.replace("/", "%252F")
    Vector(s"/v1/graph/nodes/$double", s"/v1/graph/nodes/$double/neighbors").foreach { p =>
      val r = s.get(p, Some(s.keys.read))
      assert(r.status == 400 || r.status == 404, s"$p: ${r.raw}")
      assert(Set("INVALID_NODE_ID", "NODE_NOT_FOUND").contains(r.code), s"$p: ${r.raw}")
    }
    // Percent-encoded bytes that are not UTF-8: 400 with each route's own ID code.
    Vector("%FF", "%C3%28", "w1:doi:10.5555%2F%FF").foreach { bad =>
      Vector(
        s"/v1/graph/nodes/$bad" -> "INVALID_NODE_ID",
        s"/v1/graph/nodes/$bad/neighbors" -> "INVALID_NODE_ID",
        s"/v1/evidence/$bad" -> "INVALID_EVIDENCE_ID",
        s"/v1/queries/$bad/evidence" -> "INVALID_QUERY_ID",
        s"/v1/explain/$bad" -> "INVALID_QUERY_ID",
        s"/v1/jobs/$bad" -> "INVALID_JOB_ID"
      ).foreach { (p, code) =>
        val r = s.get(p)
        assertEquals(r.status, 400, s"$p: ${r.raw}")
        assertEquals(r.code, code, p)
      }
    }
    // An undecodable ID is still behind authentication.
    assertEquals(s.get("/v1/graph/nodes/%FF", None).code, "AUTH_REQUIRED")
    // Malformed triplets (the JDK client refuses to send them): 400 over a raw socket.
    Vector("/v1/graph/nodes/%zz", "/v1/graph/nodes/%2", "/v1/evidence/ev1:%G0").foreach { t =>
      assertEquals(rawStatus(s, t, s.keys.read), 400, t)
    }
  }
}
