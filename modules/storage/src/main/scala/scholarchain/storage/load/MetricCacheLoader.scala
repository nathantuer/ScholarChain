package scholarchain.storage.load

import scala.util.boundary
import scala.util.boundary.break

import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.Json
import scholarchain.core.model.{LoadFile, LoadTarget, ResearcherMetricsV2}
import scholarchain.storage.ports.ObjectStore
import scholarchain.storage.repo.*
import scholarchain.storage.retry.Retrier

/** Settings of [[MetricCacheLoader]]; `store` is `DYNAMODB#<table prefix>` (section 4.5). */
final case class MetricCacheLoaderConfig(
    storeRoot: String,
    graphRoot: String,
    store: StoreInstance,
    codeVersion: String
) {
  def parameters: Map[String, String] = Map(
    "dynamodb.store" -> store.pk,
    "dynamodb.table" -> "researcher-metric-cache",
    "dynamodb.write" -> "putIdempotent",
    "dynamodb.concurrency" -> "1"
  )
}

/**
 * `MetricCacheLoader` (STORAGE.md sections 3.5, 4.6): the `DYNAMODB` load manifest's
 * `ResearcherMetricsV2` rows into `ResearcherMetricCache`. Steps:
 *
 *   1. read the manifest (target `DYNAMODB`), write the run manifest, start the ledger header;
 *   1. verify the marker and every file (section 2.4);
 *   1. read every row through the [[RecordSource]] and validate it before any write: an undecodable
 *      row (its [[RowError]] reason), an invalid record or item (`INVALID_RECORD`,
 *      `ITEM_TOO_LARGE`, `KEY_TOO_LONG`, …), a record of another graph run (`GRAPH_RUN_MISMATCH`)
 *      and a file whose row count differs from `LoadFile.records` (`ROW_COUNT_MISMATCH`) are
 *      rejected; then in-run duplicate (researcherId, windowLabel) keys: identical repeats are
 *      counted in `duplicateSkipped` and written once, differing content rejects every copy
 *      (`DUPLICATE_KEY_CONFLICT`, R-P7 m5); any rejection fails the target with nothing written
 *      (`VALIDATION_FAILED`);
 *   1. register the run (`RUN#`), append this invocation to `loadRunIds`, `RUN#` state `LOADING`;
 *   1. `putIdempotent` per item in key order: `created`, `unchanged` (idempotent rerun), `conflict`
 *      (other content under the key: rejected `CONTENT_CONFLICT`, never overwritten; the target
 *      fails after the remaining items);
 *   1. `RUN#` state `LOADED` (or `FAILED`), ledger header, load report.
 *
 * Items are written one at a time (`dynamoDb.concurrency` is not used yet, a recorded deviation
 * from the section 4.6 default of 4 threads). `DYNAMODB` has no occupant: keys carry the graph run.
 */
final class MetricCacheLoader(
    objects: ObjectStore,
    cache: ResearcherMetricCache,
    registry: ArtifactRegistry,
    ledger: RunLedger,
    retrier: Retrier,
    now: () => String,
    config: MetricCacheLoaderConfig
) {

  def load(
      manifestUri: String,
      loadRunId: String,
      source: RecordSource[ResearcherMetricsV2]
  ): LoadResult = {
    val startedAt = now()
    ManifestReader.read(objects, retrier, manifestUri, Some(LoadTarget.DynamoDb)) match {
      case Left(e) => LoadBook.unreadable(e)
      case Right(read) =>
        val book = new LoadBook(
          objects,
          ledger,
          retrier,
          config.storeRoot,
          config.codeVersion,
          read,
          loadRunId,
          startedAt,
          config.parameters
        )
        var registered = false
        val result = boundary[Either[LoadStop, Unit]] {
          def ok[A](e: Either[LoadStop, A]): A = e.fold(s => break(Left(s)), identity)
          ok(book.begin())
          ok(book.verify(config.graphRoot))
          val items = ok(validated(book, source))
          val reg = RunRegistration(
            book.graphRunId,
            read.uri,
            read.sha256,
            read.manifest.files.size.toLong,
            read.manifest.files.map(_.records).sum,
            read.manifest.policyVersion
          )
          ok(book.store(registry.registerRun(config.store, reg)).map(book.tracked)) match {
            case IdempotentOutcome.Conflict(r, _) => break(Left(LoadStop("REGISTRY_CONFLICT", r)))
            case _ => ()
          }
          book.tracked(
            ok(book.refusal(registry.appendLoadRun(config.store, book.graphRunId, loadRunId)))
          )
          registered = true
          ok(outcome(book, RegistryRunState.Loading))
          var conflicts = 0L
          items.foreach { (file, m) =>
            book.tracked(ok(book.store(cache.put(m)))) match {
              case IdempotentOutcome.Created => book.count("created")
              case IdempotentOutcome.Unchanged => book.count("unchanged")
              case IdempotentOutcome.Conflict(reason, existing) =>
                book.count("conflict")
                conflicts += 1
                book.reject(
                  book.rejected(
                    file,
                    s"${m.researcherId}#${m.windowLabel}",
                    "CONTENT_CONFLICT",
                    s"$reason; stored contentSha256 ${existing.getOrElse("unknown")}"
                  )
                )
            }
          }
          if (conflicts > 0) break(Left(LoadStop("CONTENT_CONFLICT", s"$conflicts item(s)")))
          ok(outcome(book, RegistryRunState.Loaded))
          Right(())
        }
        if (result.isLeft && registered)
          outcome(book, RegistryRunState.Failed).left.foreach(stop =>
            book.cleanupIssue(
              true,
              "RUN_OUTCOME_NOT_RECORDED",
              LoadBook.runOutcomeDetail(
                config.store,
                book.graphRunId,
                RegistryRunState.Failed,
                s"${stop.code}: ${stop.detail}",
                LoadBook.RetryStep
              )
            )
          )
        book.finish(result, now())
    }
  }

  private def outcome(book: LoadBook, state: RegistryRunState): Either[LoadStop, Unit] =
    book.store(registry.registryRun(config.store, book.graphRunId)).flatMap {
      case None => Left(LoadStop("NOT_REGISTERED", s"no RUN#${book.graphRunId}"))
      case Some(r) =>
        book
          .refusal(registry.recordRunOutcome(config.store, book.graphRunId, state, r.version))
          .map(book.tracked)
    }

  /** Every row read and validated; sorted by (researcher, sort key), byte-wise. */
  private def validated(
      book: LoadBook,
      source: RecordSource[ResearcherMetricsV2]
  ): Either[LoadStop, Vector[(LoadFile, ResearcherMetricsV2)]] = boundary {
    val out = Vector.newBuilder[(LoadFile, ResearcherMetricsV2)]
    book.read.manifest.files.foreach { file =>
      val rows = source.read(file) match {
        case Left(e) => break(Left(LoadStop(e.code, e.detail)))
        case Right(rs) => rs
      }
      book.count("rowsRead", rows.size.toLong)
      if (rows.size.toLong != file.records)
        book.reject(
          book.rejected(
            file,
            "",
            "ROW_COUNT_MISMATCH",
            s"read ${rows.size}, manifest ${file.records}"
          )
        )
      rows.foreach {
        case Left(e) => book.reject(book.rejected(file, e.recordId, e.reason, e.detail))
        case Right(m) =>
          val id = s"${m.researcherId}#${m.windowLabel}"
          if (m.provenance.runId != book.graphRunId)
            book.reject(
              book.rejected(file, id, "GRAPH_RUN_MISMATCH", s"record run ${m.provenance.runId}")
            )
          else
            cache.item(m) match {
              case Left(e) =>
                book.reject(book.rejected(file, id, IssueCodes.code(e), IssueCodes.message(e)))
              case Right(_) => out += file -> m
            }
      }
    }
    // In-run duplicate keys (R-P7 m5), before any write: identical repeats are counted and
    // skipped; differing content under one (researcherId, windowLabel) rejects every copy.
    val rows = out.result()
    val byKey = rows.groupBy((_, m) => (m.researcherId, m.windowLabel))
    val conflictKeys =
      byKey.collect {
        case (k, xs) if xs.map((_, m) => Json.canonical(m)).distinct.size > 1 => k
      }.toSet
    val seen = scala.collection.mutable.Set.empty[(String, String)]
    val kept = Vector.newBuilder[(LoadFile, ResearcherMetricsV2)]
    rows.foreach { (file, m) =>
      val k = (m.researcherId, m.windowLabel)
      if (conflictKeys.contains(k))
        book.reject(
          book.rejected(
            file,
            s"${m.researcherId}#${m.windowLabel}",
            "DUPLICATE_KEY_CONFLICT",
            "the key appears with different content in this run"
          )
        )
      else if (seen.add(k)) kept += file -> m
      else book.count("duplicateSkipped")
    }
    if (book.rejectedSoFar > 0)
      Left(LoadStop("VALIDATION_FAILED", s"${book.rejectedSoFar} record(s) rejected"))
    else
      Right(kept.result().sortWith { (a, b) =>
        val c = IdEncoding.compareUtf8(a._2.researcherId, b._2.researcherId)
        if (c != 0) c < 0 else IdEncoding.compareUtf8(a._2.windowLabel, b._2.windowLabel) < 0
      })
  }
}
