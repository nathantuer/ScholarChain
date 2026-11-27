package scholarchain.storage.repo

import java.time.Instant

import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.Json
import scholarchain.core.model.{ApiIdempotencyRecord, ExecutionMode}
import scholarchain.core.validation.ApiValidators.given
import scholarchain.storage.ports.*

/** Outcome of [[ApiIdempotency.put]]. */
enum IdempotencyPut {

  /** This writer's record was stored (first writer, or the earlier record had expired). */
  case Created(record: ApiIdempotencyRecord)

  /** A live record already holds the key; it is returned unchanged (the caller replays it). */
  case Existing(record: ApiIdempotencyRecord)
}

/** Outcome of an outcome update. */
enum IdempotencyUpdate {
  case Applied(record: ApiIdempotencyRecord, ambiguous: Boolean)

  /**
   * Refused without a write: `NOT_IN_PROGRESS` (the caller's `prev` is not a synchronous
   * in-progress record) or `VERSION_CONFLICT` (the stored record is not `prev`); `current` is the
   * stored record when it was read.
   */
  case Conflict(reason: String, current: Option[ApiIdempotencyRecord])
}

/**
 * API idempotency records (core `ApiIdempotencyRecord`, CONTRACTS.md section 5.18; STORAGE.md
 * section 18.3) in the existing `QuerySession` table: `pk` `IDEMPOTENCY#<keySha256>`, `sk`
 * `IDEMPOTENCY`. The raw key is never stored (only its hash, core `ApiHashes`).
 *
 * Expiry: every item carries `expiresAt` (N, epoch seconds) = `createdAt` + `retentionSeconds`
 * (default 24 h, 1 h..30 days). A record at or past its expiry is treated as absent by every read,
 * so it no longer replays and its key may be reused; once TTL is enabled on the table (Terraform,
 * infra-engineer) DynamoDB deletes it within days `[V7]`. An idempotency record is never cited by a
 * claim, so it may expire (section 4.3, ruling O9).
 */
final class ApiIdempotency(
    ops: KeyValueOps,
    itemThresholdBytes: Long,
    retentionSeconds: Long = ApiIdempotency.DefaultRetentionSeconds
) {

  import ApiIdempotency.*

  require(
    retentionSeconds >= MinRetentionSeconds && retentionSeconds <= MaxRetentionSeconds,
    s"retentionSeconds must be in $MinRetentionSeconds..$MaxRetentionSeconds"
  )

  private def item(r: ApiIdempotencyRecord): Either[StoreError, Item] =
    for {
      _ <- RecordItems.validated(r)
      created <- RecordItems.instant("createdAt", r.createdAt)
      json = Json.canonical(r)
      i <- ItemCodec.checkSize(
        ItemCodec.common(
          key(r.keySha256),
          json,
          r.schemaVersion,
          r.runId,
          r.provenance.sourceRecordIds
        ) ++ Map(
          "itemType" -> AttrValue.S(ItemType),
          "requestSha256" -> AttrValue.S(r.requestSha256),
          "queryId" -> AttrValue.S(r.queryId),
          QuerySessions.ExpiresAt -> ItemCodec.num(created.getEpochSecond + retentionSeconds)
        ),
        itemThresholdBytes
      )
    } yield i

  private def expired(i: Item, now: Instant): Either[StoreError, Boolean] =
    ItemRead.n(i, QuerySessions.ExpiresAt).map(e => now.getEpochSecond >= e)

  private def decode(i: Item, keySha256: String): Either[StoreError, ApiIdempotencyRecord] =
    RecordItems.decode[ApiIdempotencyRecord](i).flatMap { r =>
      if (r.keySha256 == keySha256) Right(r)
      else Left(RecordItems.corrupt("the idempotency item names another key"))
    }

  private def checkKey(keySha256: String): Either[StoreError, String] =
    if (IdEncoding.isSha256Hex(keySha256)) Right(keySha256)
    else Left(StoreError.validation("INVALID_KEY_HASH", "keySha256 is not 64 lowercase hex"))

  /**
   * First writer wins: a conditional put (`attribute_not_exists(pk)`). When the key is taken, the
   * stored record is read back (strongly consistent): live, it is returned as `Existing` (the
   * caller compares `requestSha256`: a different hash is the 409 idempotency conflict); expired at
   * `now`, it is replaced by a conditional update on its `contentSha256` (`Created`), so two
   * writers racing for an expired key still produce one winner.
   */
  def put(r: ApiIdempotencyRecord, now: Instant): Either[StoreError, Tracked[IdempotencyPut]] =
    item(r).flatMap { mine =>
      ops.putIdempotent(mine).flatMap { out =>
        out.value match {
          case IdempotentOutcome.Created => Right(Tracked(IdempotencyPut.Created(r), out.ambiguous))
          // An earlier attempt of this put was applied (ambiguous 500): the stored record is ours.
          case IdempotentOutcome.Unchanged if out.ambiguous =>
            Right(Tracked(IdempotencyPut.Created(r), true))
          case _ =>
            ops.get(key(r.keySha256), consistent = true).flatMap {
              case None =>
                Left(RecordItems.corrupt("the idempotency item vanished after a failed condition"))
              case Some(stored) =>
                expired(stored, now).flatMap {
                  case false =>
                    decode(stored, r.keySha256)
                      .map(e => Tracked(IdempotencyPut.Existing(e), out.ambiguous))
                  case true =>
                    val old = stored.getOrElse(Attr.ContentSha256, AttrValue.S(""))
                    ops
                      .updateWithReadBack(
                        key(r.keySha256),
                        Condition.Equals(Attr.ContentSha256, old),
                        mine -- Set(ItemKey.Pk, ItemKey.Sk),
                        Set.empty,
                        i => i.get(Attr.ContentSha256) == mine.get(Attr.ContentSha256)
                      )
                      .flatMap { u =>
                        u.value match {
                          case UpdateOutcome.Applied =>
                            Right(Tracked(IdempotencyPut.Created(r), u.ambiguous))
                          case UpdateOutcome.Refused(Some(now2)) =>
                            decode(now2, r.keySha256)
                              .map(e => Tracked(IdempotencyPut.Existing(e), u.ambiguous))
                          case UpdateOutcome.Refused(None) =>
                            Left(RecordItems.corrupt("the idempotency item vanished during reuse"))
                        }
                      }
                }
            }
        }
      }
    }

  /** The live record of a key hash, or `None` (absent or expired at `now`). */
  def get(keySha256: String, now: Instant): Either[StoreError, Option[ApiIdempotencyRecord]] =
    checkKey(keySha256).flatMap { k =>
      ops.get(key(k), consistent = true).flatMap {
        case None => Right(None)
        case Some(i) =>
          expired(i, now).flatMap(x => if (x) Right(None) else decode(i, k).map(Some(_)))
      }
    }

  private def outcome(
      prev: ApiIdempotencyRecord,
      next: ApiIdempotencyRecord
  ): Either[StoreError, IdempotencyUpdate] =
    if (prev.mode != ExecutionMode.Synchronous || prev.httpStatus.isDefined)
      Right(IdempotencyUpdate.Conflict("NOT_IN_PROGRESS", Some(prev)))
    else
      for {
        _ <- RecordItems.validated(prev)
        _ <- RecordItems.validated(next)
        json = Json.canonical(next)
        sha = ItemCodec.sha256(json)
        u <- ops.updateWithReadBack(
          key(prev.keySha256),
          Condition.Equals(Attr.ContentSha256, AttrValue.S(ItemCodec.sha256(Json.canonical(prev)))),
          Map(Attr.Record -> AttrValue.S(json), Attr.ContentSha256 -> AttrValue.S(sha)),
          Set.empty,
          i => i.get(Attr.ContentSha256).contains(AttrValue.S(sha))
        )
        r <- u.value match {
          case UpdateOutcome.Applied => Right(IdempotencyUpdate.Applied(next, u.ambiguous))
          case UpdateOutcome.Refused(None) =>
            Right(IdempotencyUpdate.Conflict("VERSION_CONFLICT", None))
          case UpdateOutcome.Refused(Some(i)) =>
            decode(i, prev.keySha256)
              .map(c => IdempotencyUpdate.Conflict("VERSION_CONFLICT", Some(c)))
        }
      } yield r

  /** In progress to answered (200 and the answer `an1:`), conditional on the stored `prev`. */
  def markAnswered(
      prev: ApiIdempotencyRecord,
      answerId: String
  ): Either[StoreError, IdempotencyUpdate] =
    outcome(prev, prev.copy(httpStatus = Some(200), answerId = Some(answerId)))

  /** In progress to failed (400..599 and the typed API error code), conditional on `prev`. */
  def markFailed(
      prev: ApiIdempotencyRecord,
      httpStatus: Int,
      errorCode: String
  ): Either[StoreError, IdempotencyUpdate] =
    if (httpStatus < 400 || httpStatus > 599)
      Left(
        StoreError.validation("INVALID_RECORD", s"a failed outcome is 400..599, got $httpStatus")
      )
    else outcome(prev, prev.copy(httpStatus = Some(httpStatus), errorCode = Some(errorCode)))
}

object ApiIdempotency {

  val PkPrefix: String = "IDEMPOTENCY#"
  val Sk: String = "IDEMPOTENCY"
  val ItemType: String = "API_IDEMPOTENCY"

  val DefaultRetentionSeconds: Long = 24L * 3600
  val MinRetentionSeconds: Long = 3600L
  val MaxRetentionSeconds: Long = 30L * 24 * 3600

  def key(keySha256: String): ItemKey = ItemKey(PkPrefix + keySha256, Sk)
}
