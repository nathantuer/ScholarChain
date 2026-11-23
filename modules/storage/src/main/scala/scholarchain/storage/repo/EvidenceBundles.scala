package scholarchain.storage.repo

import java.nio.charset.StandardCharsets

import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.Json
import scholarchain.core.model.EvidenceBundle
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.storage.layout.StorageLayout
import scholarchain.storage.ports.*
import scholarchain.storage.retry.{ErrorClass, Retrier}
import scholarchain.storage.uri.S3Uri

/** Where a bundle is stored (section 4.4). */
enum BundleStorage(val wire: String) {
  case Inline extends BundleStorage("INLINE")
  case S3 extends BundleStorage("S3")
}

/**
 * `EvidenceBundle` (STORAGE.md section 4.4): the evidence behind every answer; audit, never
 * disposable, no TTL. `pk` the query plan ID (`qp1:`), `sk` the bundle ID (`eb1:`). Canonical JSON
 * of at most `thresholdBytes` (default 300 KB) is stored inline; a larger bundle is written first
 * with `putIfAbsent` to `{root}/reports/evidence-bundles/<eb1 hex>.json`, then a pointer item with
 * `bundleS3Uri` and `bundleSha256` is written. A reader verifies the hash of what it read
 * (`BUNDLE_HASH_MISMATCH`) and the core validator.
 */
final class EvidenceBundles(
    ops: KeyValueOps,
    objects: ObjectStore,
    objectRetrier: Retrier,
    storeRoot: String,
    thresholdBytes: Long,
    resultBound: Int
) {

  /** Writes a bundle; returns where it went and the item outcome. */
  def put(b: EvidenceBundle): Either[StoreError, (BundleStorage, Tracked[IdempotentOutcome])] =
    Validation.validate(b) match {
      case Left(es) =>
        Left(StoreError.validation("INVALID_RECORD", es.map(_.toString).mkString("; ")))
      case Right(_) =>
        val json = Json.canonical(b)
        val bytes = json.getBytes(StandardCharsets.UTF_8)
        val sha = IdEncoding.sha256Hex(bytes)
        val key = ItemKey(b.queryId, b.bundleId)
        val evidenceIds = b.items.map(_.evidenceId)
        val idsAttr = ItemCodec.strList(evidenceIds)
        val keepIds = ItemSize.value(idsAttr) <= thresholdBytes
        val base = ItemCodec.key(key) ++ Map(
          Attr.ContentSha256 -> AttrValue.S(sha),
          Attr.SchemaVersion -> ItemCodec.num(b.schemaVersion.toLong),
          Attr.RunId -> AttrValue.S(b.provenance.runId),
          Attr.ProvenanceIds -> ItemCodec.strList(b.provenance.sourceRecordIds),
          "itemCount" -> ItemCodec.num(b.items.size.toLong)
        ) ++ (if (keepIds) Map("evidenceIds" -> idsAttr) else Map.empty)
        if (bytes.length.toLong <= thresholdBytes) {
          val item = base ++ Map(
            "storage" -> AttrValue.S(BundleStorage.Inline.wire),
            Attr.Record -> AttrValue.S(json)
          )
          ItemCodec
            .checkSize(item, ItemSize.MaxItemBytes.toLong)
            .flatMap(ops.putIdempotent)
            .map(BundleStorage.Inline -> _)
        } else
          for {
            uri <- StorageLayout
              .evidenceBundle(storeRoot, b.bundleId)
              .left
              .map(m => StoreError.validation("INVALID_OBJECT_KEY", m))
            loc <- S3Uri
              .parse(uri)
              .left
              .map(e => StoreError.validation("INVALID_OBJECT_KEY", e.message))
            put <- objectRetrier(objects.putIfAbsent(loc, bytes, sha, b.provenance.runId))
            _ <- put match {
              case PutOutcome.Conflict(h) =>
                Left(
                  StoreError(
                    ErrorClass.ConditionalCheckFailed,
                    "BUNDLE_OBJECT_CONFLICT",
                    s"$uri holds other content (sha256 ${h.getOrElse("absent")})"
                  )
                )
              case _ => Right(())
            }
            item = base ++ Map(
              "storage" -> AttrValue.S(BundleStorage.S3.wire),
              "bundleS3Uri" -> AttrValue.S(uri),
              "bundleSha256" -> AttrValue.S(sha)
            )
            checked <- ItemCodec.checkSize(item, ItemSize.MaxItemBytes.toLong)
            out <- ops.putIdempotent(checked)
          } yield BundleStorage.S3 -> out
    }

  /** `GetItem (qp1, eb1)`, then the inline record or the S3 object, hash-checked and validated. */
  def get(queryId: String, bundleId: String): Either[StoreError, Option[EvidenceBundle]] =
    ops.get(ItemKey(queryId, bundleId)).flatMap {
      case None => Right(None)
      case Some(i) => decode(i).map(Some(_))
    }

  /** Every bundle of a query: `Query pk = :qp1`, paged (bound from configuration). */
  def forQuery(queryId: String): Either[StoreError, Vector[EvidenceBundle]] =
    ops.queryAll(queryId, None, resultBound).flatMap { items =>
      val bs = items.map(decode)
      bs.collectFirst { case Left(e) => e }.toLeft(bs.collect { case Right(b) => b })
    }

  private def decode(i: Item): Either[StoreError, EvidenceBundle] =
    for {
      storage <- ItemRead.s(i, "storage")
      json <- storage match {
        case "INLINE" => ItemCodec.verifiedRecord(i)
        case "S3" =>
          for {
            uri <- ItemRead.s(i, "bundleS3Uri")
            sha <- ItemRead.s(i, "bundleSha256")
            loc <- S3Uri.parse(uri).left.map(e => StoreError.validation("CORRUPT_ITEM", e.message))
            obj <- objectRetrier(objects.get(loc))
            o <- obj.toRight(StoreError.missing("BUNDLE_OBJECT_MISSING", s"$uri is absent"))
            _ <-
              if (IdEncoding.sha256Hex(o.bytes) == sha) Right(())
              else
                Left(
                  StoreError.validation(
                    "BUNDLE_HASH_MISMATCH",
                    s"$uri does not match bundleSha256 $sha"
                  )
                )
          } yield new String(o.bytes, StandardCharsets.UTF_8)
        case other =>
          Left(StoreError.validation("CORRUPT_ITEM", s"unknown bundle storage '$other'"))
      }
      b <- Json.parse[EvidenceBundle](json).left.map(m => StoreError.validation("CORRUPT_ITEM", m))
      _ <- Validation
        .validate(b)
        .left
        .map(es => StoreError.validation("INVALID_RECORD", es.map(_.toString).mkString("; ")))
    } yield b
}
