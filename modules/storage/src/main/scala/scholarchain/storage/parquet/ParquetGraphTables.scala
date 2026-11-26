package scholarchain.storage.parquet

import java.nio.file.Path

import scholarchain.storage.load.LoadError
import scholarchain.storage.runtime.GraphTableSources
import scholarchain.core.model.LoadFile

/**
 * Production row readers of the Phase 9 runtime tables (STORAGE.md section 17.6): parquet-mr over
 * local copies that `fetch` downloads and hash-checks against the load manifest
 * (`ParquetRows.downloader`). Kept in this package so the runtime classes reference no Parquet or
 * Hadoop type; wired by the runtime entry point (rag), which declares the same `Optional` Parquet
 * dependencies (section 14 item 19).
 */
object ParquetGraphTables {

  def sources(fetch: LoadFile => Either[LoadError, Path]): GraphTableSources =
    GraphTableSources(
      metrics = ParquetRows.metrics(fetch),
      components = ParquetRows.source(fetch, "researcherId"),
      communities = ParquetRows.source(fetch, "researcherId"),
      crossCommunityEdges = ParquetRows.source(fetch, "communityA"),
      bridges = ParquetRows.source(fetch, "researcherId"),
      kcore = ParquetRows.source(fetch, "researcherId"),
      pathEvidence = ParquetRows.source(fetch, "pathId")
    )
}
