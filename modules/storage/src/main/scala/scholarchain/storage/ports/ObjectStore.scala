package scholarchain.storage.ports

import scholarchain.storage.uri.S3Location

/** Outcome of [[ObjectStore.putIfAbsent]] (STORAGE.md section 2.4). */
enum PutOutcome {

  /** The object did not exist and was written. */
  case Created

  /** An object exists with the same `scholarchain-sha256` (idempotent rerun): nothing written. */
  case AlreadyPresentSameContent

  /**
   * An object exists with a different or missing `scholarchain-sha256`: nothing written, never
   * overwritten. `existingSha256` is the stored value, if any.
   */
  case Conflict(existingSha256: Option[String])
}

/** User metadata storage writes on every object (section 2.3). */
object ObjectMetadataKeys {
  val Sha256: String = "scholarchain-sha256"
  val RunId: String = "scholarchain-run-id"
}

/** Head of an object: its size and user metadata. */
final case class ObjectHead(sizeBytes: Long, userMetadata: Map[String, String]) {
  def sha256: Option[String] = userMetadata.get(ObjectMetadataKeys.Sha256)
  def runId: Option[String] = userMetadata.get(ObjectMetadataKeys.RunId)
}

/** An object's bytes and head. */
final case class StoredObject(head: ObjectHead, bytes: Array[Byte])

/**
 * Size and lowercase hex SHA-256 of an object's bytes, measured by reading the object (section 2.4,
 * `S3ManifestVerifier`); not taken from metadata.
 */
final case class ObjectDigest(sizeBytes: Long, sha256: String)

/** One page of a key listing: keys in byte-wise UTF-8 order; `truncated` when more exist. */
final case class KeyListing(keys: Vector[String], truncated: Boolean)

/**
 * Ordinary S3 port (STORAGE.md sections 1, 2). Every location is an [[S3Location]]; the adapter
 * renders `s3://` at the SDK boundary.
 */
trait ObjectStore {

  /**
   * Conditional create (`If-None-Match: *`, section 2.4). `sha256` must be the lowercase hex
   * SHA-256 of `bytes`, else `Left` with code `SHA256_MISMATCH` (validation, nothing sent). On 412
   * the head is compared: same hash `AlreadyPresentSameContent`, else `Conflict`. A 409 is returned
   * as `Left` with class `ConditionalWriteRaced` (the caller retries, at most 3 attempts in all).
   */
  def putIfAbsent(
      loc: S3Location,
      bytes: Array[Byte],
      sha256: String,
      runId: String
  ): Either[StoreError, PutOutcome]

  /** Head of the object, or `None` when absent. */
  def head(loc: S3Location): Either[StoreError, Option[ObjectHead]]

  /** The object, or `None` when absent. */
  def get(loc: S3Location): Either[StoreError, Option[StoredObject]]

  /**
   * Streams the object and returns its byte count and SHA-256 (section 2.4), or `None` when absent.
   * The adapter never holds the whole object in memory for this.
   */
  def digest(loc: S3Location): Either[StoreError, Option[ObjectDigest]]

  /**
   * Keys that start with `prefix` in `bucket`, at most `maxKeys` (1-1,000), byte-wise sorted. Used
   * for the `SOURCE_PREFIX_NOT_UNIQUE` check (section 3.1).
   */
  def listKeys(bucket: String, prefix: String, maxKeys: Int): Either[StoreError, KeyListing]
}
