package scholarchain.services.auth

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

import scholarchain.services.http.{ApiError, ErrorCatalog}

/** API key scopes (decision D10-D2). */
enum Scope(val wire: String) {

  /** `POST /v1/query` and the caller's jobs. */
  case Query extends Scope("query")

  /** Read APIs: jobs, evidence, graph, `/metrics` (D10-D9). */
  case Read extends Scope("read")

  /** Explain and audit API. */
  case Audit extends Scope("audit")
}

object Scope {
  def fromWire(s: String): Option[Scope] = values.find(_.wire == s)
}

/**
 * One configured API key: a non-secret identifier, the SHA-256 (64 lowercase hex) of the key and
 * its scopes. The raw key is never configured, stored or logged; only its hash is.
 */
final case class ApiKeyEntry(id: String, sha256: String, scopes: Set[Scope])

object ApiKeyEntry {
  private val IdPattern = "^[a-z0-9][a-z0-9._-]{0,62}$".r
  private val HexPattern = "^[0-9a-f]{64}$".r

  /** The entry, or a fixed reason; the reason never contains the hash or a key. */
  def validated(id: String, sha256: String, scopes: Vector[String]): Either[String, ApiKeyEntry] =
    if (!IdPattern.matches(id)) Left("an API key id is 1..63 of a-z 0-9 . _ - (lower case)")
    else if (!HexPattern.matches(sha256)) Left(s"API key '$id': sha256 must be 64 lowercase hex")
    else if (scopes.isEmpty) Left(s"API key '$id': at least one scope is required")
    else {
      val parsed = scopes.map(s => Scope.fromWire(s))
      if (parsed.exists(_.isEmpty))
        Left(s"API key '$id': scopes must be among ${Scope.values.map(_.wire).mkString(", ")}")
      else Right(ApiKeyEntry(id, sha256, parsed.flatten.toSet))
    }
}

/** The authenticated caller: the key's non-secret ID (the idempotency caller scope) and scopes. */
final case class Principal(keyId: String, scopes: Set[Scope])

/**
 * Bearer API-key authentication (D10-D2). The presented key is hashed with SHA-256 and compared
 * with **every** configured hash in constant time ([[ApiKeys.constantTimeEquals]]), without an
 * early exit, so the response time does not depend on which entry or prefix matched. Missing or
 * invalid credentials are 401; a valid key without the route's scope is 403 (the route check).
 */
final class ApiKeys(entries: Vector[ApiKeyEntry]) {

  require(entries.map(_.id).distinct.size == entries.size, "API key ids must be distinct")

  private val hashes: Vector[(Array[Byte], ApiKeyEntry)] =
    entries.map(e => (e.sha256.getBytes(StandardCharsets.US_ASCII), e))

  def isEmpty: Boolean = entries.isEmpty

  /** The caller of an `Authorization` header value, or a 401. */
  def authenticate(authorization: Option[String]): Either[ApiError, Principal] =
    authorization match {
      case None => Left(ErrorCatalog("AUTH_REQUIRED"))
      case Some(h) =>
        ApiKeys.bearerToken(h) match {
          case None => Left(ErrorCatalog("AUTH_INVALID"))
          case Some(token) =>
            val presented = ApiKeys.sha256Hex(token).getBytes(StandardCharsets.US_ASCII)
            var found: Option[ApiKeyEntry] = None
            hashes.foreach { (h, e) =>
              if (ApiKeys.constantTimeEquals(presented, h) && found.isEmpty) found = Some(e)
            }
            found.map(e => Principal(e.id, e.scopes)).toRight(ErrorCatalog("AUTH_INVALID"))
        }
    }
}

object ApiKeys {

  /** Longest accepted bearer token, in characters. */
  val MaxTokenLength: Int = 512

  /** SHA-256 (64 lowercase hex) of the UTF-8 bytes of a key: the configured form of a key. */
  def sha256Hex(key: String): String =
    MessageDigest
      .getInstance("SHA-256")
      .digest(key.getBytes(StandardCharsets.UTF_8))
      .map(b => f"${b & 0xff}%02x")
      .mkString

  /** Constant-time comparison (`MessageDigest.isEqual`, time independent of the contents). */
  def constantTimeEquals(a: Array[Byte], b: Array[Byte]): Boolean = MessageDigest.isEqual(a, b)

  /** The token of `Bearer <token>` (1..512 visible ASCII), or `None`. */
  def bearerToken(header: String): Option[String] = {
    val prefix = "Bearer "
    if (header.length <= prefix.length || !header.regionMatches(true, 0, prefix, 0, prefix.length))
      None
    else {
      val t = header.substring(prefix.length)
      Option.when(t.length <= MaxTokenLength && t.forall(c => c >= '!' && c <= '~'))(t)
    }
  }
}
