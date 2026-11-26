package scholarchain.storage.runtime

import scala.collection.concurrent.TrieMap

import scholarchain.core.layout.GraphLayout
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validator}
import scholarchain.core.validation.GraphValidators.given
import scholarchain.storage.load.{LoadError, RecordSource}
import scholarchain.storage.ports.StoreError
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.uri.S3Uri

/**
 * A Phase 6 per-window Parquet table that the runtime reads from S3 (STORAGE.md section 17.6): its
 * `GraphLayout` family and type folder.
 */
enum GraphTable(val family: String, val tpe: String) {
  case ResearcherMetrics
      extends GraphTable(GraphLayout.Families.Metrics, GraphLayout.Types.ResearcherCollaboration)
  case Components extends GraphTable(GraphLayout.Families.Metrics, GraphLayout.Types.Components)
  case Communities extends GraphTable(GraphLayout.Families.Metrics, GraphLayout.Types.Communities)
  case CrossCommunityEdges
      extends GraphTable(GraphLayout.Families.Metrics, GraphLayout.Types.CrossCommunityEdges)
  case Bridges extends GraphTable(GraphLayout.Families.Metrics, GraphLayout.Types.Bridges)
  case Kcore extends GraphTable(GraphLayout.Families.Metrics, GraphLayout.Types.Kcore)
  case PathEvidenceTable extends GraphTable(GraphLayout.Families.PathEvidence, "path-evidence")
}

/**
 * The row readers of each table, keyed by manifest file. Production wiring uses
 * `parquet.ParquetGraphTables.sources` (parquet-mr, downloaded and hash-checked files); tests and
 * the offline runtime use `RecordSource.fromMap` (testkit `RuntimeFixture`). This keeps every
 * runtime class free of Parquet and Hadoop types (section 1).
 */
final case class GraphTableSources(
    metrics: RecordSource[ResearcherMetricsV2],
    components: RecordSource[ComponentMembership],
    communities: RecordSource[CommunityMembership],
    crossCommunityEdges: RecordSource[CrossCommunityEdge],
    bridges: RecordSource[BridgeMetric],
    kcore: RecordSource[Coreness],
    pathEvidence: RecordSource[PathEvidence]
)

/** Where a row came from: the manifest file (as written) and its SHA-256 (section 17.2). */
final case class TableFileRef(path: String, sha256: String)

/** One validated row with the manifest file it was read from. */
final case class TableRow[A](record: A, file: TableFileRef)

/**
 * Reads whole per-window tables of one graph run from its `S3` load manifest (STORAGE.md section
 * 17.6). The caller passes the manifest already read and verified (`load.ManifestReader`, marker
 * and hashes, section 2.4); each file is read through `sources`, whose production readers check the
 * file's SHA-256 against the manifest again after the download. Every row is decoded with the core
 * codec, validated with the core validator, and must carry the manifest's graph run and the
 * requested window (`GRAPH_RUN_MISMATCH`, `WINDOW_MISMATCH`); a bad row fails the read, nothing is
 * skipped. A table larger than `maxRows` (by the manifest's `records` counts, before any download)
 * is `RESULT_BOUND_EXCEEDED`. Tables are run-scoped and immutable, so a table read once is kept in
 * memory for the reader's life.
 */
final class GraphTableReader(
    val manifest: LoadManifest,
    graphRoot: String,
    sources: GraphTableSources,
    val maxRows: Long = 50000L
) {

  def graphRunId: String = manifest.runId

  private val cache = TrieMap.empty[(GraphTable, String), Vector[TableRow[?]]]

  private def err(code: String, msg: String): StoreError = StoreError.validation(code, msg)

  private def fromLoad(e: LoadError): StoreError =
    StoreError(ErrorClass.Validation, e.code, e.detail)

  /** The manifest files of one table and window, in manifest order. */
  def files(table: GraphTable, windowLabel: String): Either[StoreError, Vector[LoadFile]] =
    for {
      dir <- GraphLayout
        .dir(graphRoot, table.family, table.tpe, windowLabel, manifest.runId)
        .left
        .map(m => err("INVALID_TABLE_FOLDER", m))
      base <- S3Uri.parse(dir + "x").left.map(e => err("INVALID_TABLE_FOLDER", e.message))
      prefix = base.key.dropRight(1)
    } yield manifest.files.filter(f =>
      S3Uri.parse(f.path).toOption.exists(l => l.bucket == base.bucket && l.key.startsWith(prefix))
    )

  /** The sum of the manifest's `records` over the table's files (no download). */
  def recordCount(table: GraphTable, windowLabel: String): Either[StoreError, Long] =
    files(table, windowLabel).map(_.map(_.records).sum)

  private def readAll[A: Validator](
      table: GraphTable,
      windowLabel: String,
      source: RecordSource[A],
      runOf: A => String,
      windowOf: A => String
  ): Either[StoreError, Vector[TableRow[A]]] =
    cache.get((table, windowLabel)) match {
      case Some(rows) => Right(rows.asInstanceOf[Vector[TableRow[A]]])
      case None =>
        for {
          fs <- files(table, windowLabel)
          total = fs.map(_.records).sum
          _ <-
            if (total > maxRows)
              Left(
                StoreError(
                  ErrorClass.Validation,
                  "RESULT_BOUND_EXCEEDED",
                  s"${table.tpe} window $windowLabel has $total rows > $maxRows"
                )
              )
            else Right(())
          rows <- fs.foldLeft[Either[StoreError, Vector[TableRow[A]]]](Right(Vector.empty)) {
            (acc, f) =>
              acc.flatMap { done =>
                source.read(f).left.map(fromLoad).flatMap { rs =>
                  if (rs.size.toLong != f.records)
                    Left(
                      err(
                        "ROW_COUNT_MISMATCH",
                        s"${f.path}: ${rs.size} rows, manifest ${f.records}"
                      )
                    )
                  else
                    rs.foldLeft[Either[StoreError, Vector[TableRow[A]]]](Right(done)) { (a2, r) =>
                      a2.flatMap { got =>
                        r match {
                          case Left(re) =>
                            Left(err(re.reason, s"${re.recordId}: ${re.detail}"))
                          case Right(a) =>
                            Validation.validate(a) match {
                              case Left(es) =>
                                Left(err("INVALID_RECORD", es.map(_.toString).mkString("; ")))
                              case Right(_) if runOf(a) != manifest.runId =>
                                Left(
                                  err(
                                    "GRAPH_RUN_MISMATCH",
                                    s"a row of ${f.path} is of run ${runOf(a)}"
                                  )
                                )
                              case Right(_) if windowOf(a) != windowLabel =>
                                Left(
                                  err("WINDOW_MISMATCH", s"a row of ${f.path} is of ${windowOf(a)}")
                                )
                              case Right(_) =>
                                Right(got :+ TableRow(a, TableFileRef(f.path, f.sha256)))
                            }
                        }
                      }
                    }
                }
              }
          }
        } yield {
          cache.update((table, windowLabel), rows)
          rows
        }
    }

  def metrics(windowLabel: String): Either[StoreError, Vector[TableRow[ResearcherMetricsV2]]] =
    readAll(
      GraphTable.ResearcherMetrics,
      windowLabel,
      sources.metrics,
      _.provenance.runId,
      _.windowLabel
    )

  def components(windowLabel: String): Either[StoreError, Vector[TableRow[ComponentMembership]]] =
    readAll(
      GraphTable.Components,
      windowLabel,
      sources.components,
      _.provenance.runId,
      _.windowLabel
    )

  def communities(windowLabel: String): Either[StoreError, Vector[TableRow[CommunityMembership]]] =
    readAll(
      GraphTable.Communities,
      windowLabel,
      sources.communities,
      _.provenance.runId,
      _.windowLabel
    )

  def crossCommunityEdges(
      windowLabel: String
  ): Either[StoreError, Vector[TableRow[CrossCommunityEdge]]] =
    readAll(
      GraphTable.CrossCommunityEdges,
      windowLabel,
      sources.crossCommunityEdges,
      _.provenance.runId,
      _.windowLabel
    )

  def bridges(windowLabel: String): Either[StoreError, Vector[TableRow[BridgeMetric]]] =
    readAll(GraphTable.Bridges, windowLabel, sources.bridges, _.provenance.runId, _.windowLabel)

  def kcore(windowLabel: String): Either[StoreError, Vector[TableRow[Coreness]]] =
    readAll(GraphTable.Kcore, windowLabel, sources.kcore, _.provenance.runId, _.windowLabel)

  def pathEvidence(windowLabel: String): Either[StoreError, Vector[TableRow[PathEvidence]]] =
    readAll(
      GraphTable.PathEvidenceTable,
      windowLabel,
      sources.pathEvidence,
      _.provenance.runId,
      _.windowLabel
    )
}
