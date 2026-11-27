package scholarchain.storage.repo

import scholarchain.core.ids.{IdEncoding, IdKind}
import scholarchain.core.json.Json
import scholarchain.core.model.{EvidenceBundle, EvidenceIndexEntry, Provenance, SourceType}
import scholarchain.core.validation.ApiValidators
import scholarchain.core.validation.ApiValidators.given
import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass

/** Counts of one [[EvidenceIndex.putBundle]]. */
final case class EvidenceIndexWrite(created: Int, kept: Int, ambiguousRetries: Int)

/**
 * Evidence index (core `EvidenceIndexEntry`, CONTRACTS.md section 5.18; STORAGE.md section 18.4) in
 * the existing `EvidenceBundle` table, one item per occurrence: `pk` `EVIDENCE#<ev1:…>`, `sk`
 * `QUERY#<qp1:…>#<eb1:…>`. Every bundle that holds an evidence ID gets its own entry, so the
 * Evidence API always names the query and bundle whose copy it shows (a score or provenance is
 * never taken from another query). Each entry is written with a conditional put (first writer wins
 * per occurrence key); a rerun with another `recordedAt` keeps the stored entry (`kept`).
 */
final class EvidenceIndex(
    ops: KeyValueOps,
    itemThresholdBytes: Long,
    maxEntries: Int = EvidenceIndex.DefaultMaxEntries
) {

  import EvidenceIndex.*

  require(maxEntries >= 1 && maxEntries <= 10000, "maxEntries must be in 1..10000")

  /**
   * The entries of `bundle` (one per distinct evidence ID, in byte-wise ID order), each validated
   * on its own and against the bundle (`ApiValidators.evidenceIndexAgainstBundle`). Provenance: the
   * bundle's run and snapshots, citing the bundle ID.
   */
  def entriesFor(
      bundle: EvidenceBundle,
      recordedAt: String
  ): Either[StoreError, Vector[EvidenceIndexEntry]] = {
    val ids = IdEncoding.sortedDistinct(bundle.items.map(_.evidenceId))
    if (ids.size > maxEntries)
      Left(
        StoreError(
          ErrorClass.Validation,
          "RESULT_BOUND_EXCEEDED",
          s"bundle has ${ids.size} evidence IDs > $maxEntries"
        )
      )
    else {
      val p = bundle.provenance
      val entries = ids.map(id =>
        EvidenceIndexEntry(
          evidenceId = id,
          schemaVersion = 1,
          queryId = bundle.queryId,
          bundleId = bundle.bundleId,
          recordedAt = recordedAt,
          provenance = Provenance(
            SourceType.ScholarChain,
            p.snapshot,
            Vector(bundle.bundleId),
            p.runId,
            1,
            p.upstreamSnapshots,
            p.policyVersion
          )
        )
      )
      entries.foldLeft[Either[StoreError, Vector[EvidenceIndexEntry]]](Right(Vector.empty)) {
        (acc, e) =>
          acc.flatMap { v =>
            val against = ApiValidators.evidenceIndexAgainstBundle(e, bundle)
            if (against.nonEmpty) Left(RecordItems.invalid(against))
            else RecordItems.validated(e).map(v :+ _)
          }
      }
    }
  }

  private def item(e: EvidenceIndexEntry): Either[StoreError, Item] =
    ItemCodec.checkSize(
      ItemCodec.common(
        key(e.evidenceId, e.queryId, e.bundleId),
        Json.canonical(e),
        e.schemaVersion,
        e.provenance.runId,
        e.provenance.sourceRecordIds
      ) ++ Map(
        "itemType" -> AttrValue.S(ItemType),
        "evidenceId" -> AttrValue.S(e.evidenceId),
        "queryId" -> AttrValue.S(e.queryId),
        "bundleId" -> AttrValue.S(e.bundleId)
      ),
      itemThresholdBytes
    )

  private def decode(i: Item, evidenceId: String): Either[StoreError, EvidenceIndexEntry] =
    RecordItems.decode[EvidenceIndexEntry](i).flatMap { e =>
      if (
        e.evidenceId == evidenceId && ItemKey
          .of(i)
          .contains(key(e.evidenceId, e.queryId, e.bundleId))
      )
        Right(e)
      else Left(RecordItems.corrupt("the index item does not match its key"))
    }

  /**
   * Writes every entry of `bundle` (one conditional `PutItem` each, at most `maxEntries`). Each
   * entry is valid on its own, so a failure part-way leaves only valid entries and a rerun
   * completes the index. The bundle itself must be stored first (`EvidenceBundles.put`).
   */
  def putBundle(
      bundle: EvidenceBundle,
      recordedAt: String
  ): Either[StoreError, EvidenceIndexWrite] =
    entriesFor(bundle, recordedAt).flatMap { es =>
      es.foldLeft[Either[StoreError, EvidenceIndexWrite]](Right(EvidenceIndexWrite(0, 0, 0))) {
        (acc, e) =>
          for {
            w <- acc
            i <- item(e)
            out <- ops.putIdempotent(i)
            amb = w.ambiguousRetries + (if (out.ambiguous) 1 else 0)
            next <- out.value match {
              case IdempotentOutcome.Created =>
                Right(w.copy(created = w.created + 1, ambiguousRetries = amb))
              case IdempotentOutcome.Unchanged =>
                Right(w.copy(kept = w.kept + 1, ambiguousRetries = amb))
              case IdempotentOutcome.Conflict(_, _) =>
                // Same occurrence key, another recordedAt: the first writer's entry stays.
                ops.get(ItemKey.of(i).get, consistent = true).flatMap {
                  case Some(stored) =>
                    decode(stored, e.evidenceId)
                      .map(_ => w.copy(kept = w.kept + 1, ambiguousRetries = amb))
                  case None => Left(RecordItems.corrupt("the index item vanished"))
                }
            }
          } yield next
      }
    }

  /**
   * The entry of `evidenceId` with the byte-wise smallest (`queryId`, `bundleId`): one `Query` with
   * `Limit` 1, strongly consistent. Deterministic for a given set of stored occurrences. The caller
   * loads the item from that bundle and presents it as that bundle's and query's.
   */
  def lookup(evidenceId: String): Either[StoreError, Option[EvidenceIndexEntry]] =
    RecordItems.requireId("INVALID_EVIDENCE_ID", IdKind.Evidence, evidenceId).flatMap { _ =>
      first(evidenceId, OccurrencePrefix)
    }

  /** The entry of `evidenceId` in the query `queryId` (smallest bundle ID), or `None`. */
  def lookupInQuery(
      evidenceId: String,
      queryId: String
  ): Either[StoreError, Option[EvidenceIndexEntry]] =
    for {
      _ <- RecordItems.requireId("INVALID_EVIDENCE_ID", IdKind.Evidence, evidenceId)
      _ <- RecordItems.requireId("INVALID_QUERY_ID", IdKind.QueryPlan, queryId)
      e <- first(evidenceId, s"$OccurrencePrefix$queryId#")
    } yield e

  private def first(
      evidenceId: String,
      prefix: String
  ): Either[StoreError, Option[EvidenceIndexEntry]] =
    ops
      .retrier(ops.table.query(PkPrefix + evidenceId, Some(prefix), 1, None, consistent = true))
      .flatMap(p => p.items.headOption.fold(Right(None))(i => decode(i, evidenceId).map(Some(_))))
}

object EvidenceIndex {

  val PkPrefix: String = "EVIDENCE#"
  val OccurrencePrefix: String = "QUERY#"
  val ItemType: String = "EVIDENCE_INDEX"

  /** Most entries written for one bundle. */
  val DefaultMaxEntries: Int = 1000

  def key(evidenceId: String, queryId: String, bundleId: String): ItemKey =
    ItemKey(PkPrefix + evidenceId, s"$OccurrencePrefix$queryId#$bundleId")
}
