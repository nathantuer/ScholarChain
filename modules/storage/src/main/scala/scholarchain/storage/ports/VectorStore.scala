package scholarchain.storage.ports

import scholarchain.storage.vectors.{IndexSpec, VectorFilter, VectorMatch, VectorRecord}

/**
 * S3 Vectors port (STORAGE.md section 5). `createIndex` is called only by tests and only against
 * the fake (indexes come from Terraform, section 5.2); `describeIndex` is called before every load.
 */
trait VectorStore {

  /** Creates an index with immutable `spec`. An existing name is `INDEX_ALREADY_EXISTS`. */
  def createIndex(spec: IndexSpec): Either[StoreError, Unit]

  /** The live index's settings, or `Left` with code `INDEX_NOT_FOUND`. */
  def describeIndex(name: String): Either[StoreError, IndexSpec]

  /** `PutVectors`: 1-500 vectors `[V9]`. A failed call is treated as nothing written (5.5). */
  def putVectors(index: String, vectors: Vector[VectorRecord]): Either[StoreError, Unit]

  /** `GetVectors`: the stored vectors among `keys` (absent keys omitted), in key order. */
  def getVectors(index: String, keys: Vector[String]): Either[StoreError, Vector[VectorRecord]]

  /**
   * `GetVectors` for keys and metadata only (`returnData = false`, review R-P8 NIT-6): the records'
   * `data` may be empty. Adapters that cannot omit data fall back to [[getVectors]].
   */
  def getVectorMetadata(
      index: String,
      keys: Vector[String]
  ): Either[StoreError, Vector[VectorRecord]] =
    getVectors(index, keys)

  /**
   * `QueryVectors` with `topK` in 1..100 (section 5.6), the query dimension equal to the index's,
   * and a filter on filterable keys only. Results by ascending distance, ties by key.
   */
  def query(
      index: String,
      vector: Vector[Float],
      topK: Int,
      filter: Option[VectorFilter],
      returnMetadata: Boolean
  ): Either[StoreError, Vector[VectorMatch]]
}
