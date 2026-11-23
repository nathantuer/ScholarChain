package scholarchain.spark

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.types.{ArrayType, DataType, DataTypes, MapType, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.Validators.given
import scholarchain.core.validation.{ValidationError, Validator}

/**
 * The graph run's identity, captured by executor closures (serializable, small).
 *
 * @param runId
 *   the graph run (`run1:`)
 * @param policyVersion
 *   the graph policy version (an input of every `ge1:` ID)
 * @param erSnapshot
 *   the entity-resolution run as an upstream snapshot (`SCHOLARCHAIN`, `run-<uuid>`)
 * @param hadoopSnapshot
 *   the Hadoop run as an upstream snapshot
 */
final case class RunContext(
    runId: String,
    policyVersion: String,
    erSnapshot: SnapshotRef,
    hadoopSnapshot: SnapshotRef
) {

  /** The snapshot label of the graph run (`run-<uuid>`), the provenance snapshot of its records. */
  val snapshot: String =
    RunIds.snapshotLabel(runId).fold(m => throw new IllegalArgumentException(m), identity)

  /**
   * A graph-stage provenance (`SCHOLARCHAIN`, schema version 1): `sourceRecordIds` sorted and
   * distinct, `upstreamSnapshots` sorted by source wire value and snapshot, distinct.
   */
  def provenance(sourceRecordIds: Iterable[String], upstream: Iterable[SnapshotRef]): Provenance =
    Provenance(
      sourceType = SourceType.ScholarChain,
      snapshot = snapshot,
      sourceRecordIds = IdEncoding.sortedDistinct(sourceRecordIds),
      runId = runId,
      schemaVersion = SchemaVersions.Current,
      upstreamSnapshots = upstream.toVector.distinct.sortBy(s => (s.sourceType.wire, s.snapshot)),
      policyVersion = Some(policyVersion)
    )
}

object RunContext {

  /** The graph policy version of this code (SPARK.md, "Policy versions"). */
  val PolicyVersion: String = "spark-graph-v1"

  def of(graphRunId: String, erRunId: String, hadoopRunId: String): Either[String, RunContext] =
    for {
      _ <- RunIds.snapshotLabel(graphRunId)
      er <- RunIds.snapshotLabel(erRunId)
      hadoop <- RunIds.snapshotLabel(hadoopRunId)
    } yield RunContext(
      graphRunId,
      PolicyVersion,
      SnapshotRef(SourceType.ScholarChain, er),
      SnapshotRef(SourceType.ScholarChain, hadoop)
    )
}

/**
 * The Parquet mapping (CONTRACTS.md section 6.7) of the core records the graph stage writes, and
 * the executor-side validation step every output record passes before it is written.
 */
object OutputRows {

  private def f(name: String, t: DataType, nullable: Boolean = false): StructField =
    StructField(name, t, nullable)
  private val S = DataTypes.StringType
  private val I = DataTypes.IntegerType
  private def arr(t: DataType): ArrayType = ArrayType(t, false)
  private val StrMap = MapType(S, S, false)

  val SnapshotRefType: StructType = Readers.OriginType

  val ProvenanceType: StructType = StructType(
    Array(
      f("sourceType", S),
      f("snapshot", S),
      f("sourceRecordIds", arr(S)),
      f("runId", S),
      f("schemaVersion", I),
      f("upstreamSnapshots", arr(SnapshotRefType)),
      f("policyVersion", S, nullable = true)
    )
  )

  val GraphNodeSchema: StructType = StructType(
    Array(
      f("nodeId", S),
      f("schemaVersion", I),
      f("nodeType", S),
      f("label", S),
      f("properties", StrMap),
      f("provenance", ProvenanceType)
    )
  )

  val GraphEdgeSchema: StructType = StructType(
    Array(
      f("edgeId", S),
      f("schemaVersion", I),
      f("fromId", S),
      f("edgeType", S),
      f("toId", S),
      f("policyVersion", S),
      f("sourceEvidenceIds", arr(S)),
      f("properties", StrMap),
      f("provenance", ProvenanceType)
    )
  )

  val IntegrityViolationSchema: StructType = StructType(
    Array(
      f("code", S),
      f("schemaVersion", I),
      f("windowLabel", S),
      f("entityIds", arr(S)),
      f("detail", S),
      f("policyVersion", S),
      f("provenance", ProvenanceType)
    )
  )

  def snapshotRow(s: SnapshotRef): Row = Row(s.sourceType.wire, s.snapshot)

  /** Reads a `SnapshotRef` struct (the reader origin type). */
  def snapshotRef(r: Row): SnapshotRef =
    SnapshotRef(
      SourceType
        .fromWire(r.getString(0))
        .getOrElse(throw new IllegalArgumentException(s"unknown source type '${r.getString(0)}'")),
      r.getString(1)
    )

  def provenanceRow(p: Provenance): Row =
    Row(
      p.sourceType.wire,
      p.snapshot,
      p.sourceRecordIds,
      p.runId,
      p.schemaVersion,
      p.upstreamSnapshots.map(snapshotRow),
      p.policyVersion.orNull
    )

  /** Reads a [[ProvenanceType]] struct back into a core `Provenance`. */
  def provenanceOf(r: Row): Provenance =
    Provenance(
      sourceType = SourceType
        .fromWire(r.getString(0))
        .getOrElse(throw new IllegalArgumentException(s"unknown source type '${r.getString(0)}'")),
      snapshot = r.getString(1),
      sourceRecordIds = r.getAs[scala.collection.Seq[String]](2).toVector,
      runId = r.getString(3),
      schemaVersion = r.getInt(4),
      upstreamSnapshots = r.getAs[scala.collection.Seq[Row]](5).toVector.map(snapshotRef),
      policyVersion = Option(r.getString(6))
    )

  def nodeRow(n: GraphNode): Row =
    Row(
      n.nodeId,
      n.schemaVersion,
      n.nodeType.wire,
      n.label,
      n.properties,
      provenanceRow(n.provenance)
    )

  def edgeRow(e: GraphEdge): Row =
    Row(
      e.edgeId,
      e.schemaVersion,
      e.fromId,
      e.edgeType.wire,
      e.toId,
      e.policyVersion,
      e.sourceEvidenceIds,
      e.properties,
      provenanceRow(e.provenance)
    )

  def violationRow(v: IntegrityViolation): Row =
    Row(
      v.code,
      v.schemaVersion,
      v.windowLabel,
      v.entityIds,
      v.detail,
      v.policyVersion,
      provenanceRow(v.provenance)
    )

  private def errorsOf[A](a: A)(using v: Validator[A]): Vector[ValidationError] = v.errors(a, "$")

  def nodeErrors(n: GraphNode): Vector[ValidationError] = errorsOf(n)

  def edgeErrors(e: GraphEdge): Vector[ValidationError] =
    errorsOf(e) ++ scholarchain.core.validation.GraphValidators.coauthoredWithPhase6Errors(e)

  def violationErrors(v: IntegrityViolation): Vector[ValidationError] = errorsOf(v)

  /** Code of the violation recorded for an output record that fails the core validator. */
  val OutputRecordInvalid: String = "OUTPUT_RECORD_INVALID"

  /**
   * An `IntegrityViolation` for an output record that failed validation: its `entityIds` are the
   * syntactically valid stable IDs among `ids` (None when there is none; the record is then only
   * counted).
   */
  def invalidRecord(
      ctx: RunContext,
      what: String,
      ids: Seq[String],
      errors: Vector[ValidationError],
      sourceRecordIds: Seq[String],
      upstream: Seq[SnapshotRef]
  ): Option[IntegrityViolation] = {
    val valid = IdEncoding.sortedDistinct(ids.filter(i => StableIds.kindOf(i).isDefined))
    val sources = sourceRecordIds.filter(i => StableIds.kindOf(i).isDefined)
    Option.when(valid.nonEmpty && sources.nonEmpty && upstream.nonEmpty)(
      IntegrityViolation(
        code = OutputRecordInvalid,
        schemaVersion = SchemaVersions.Current,
        windowLabel = TimeWindow.AllLabel,
        entityIds = valid,
        detail = s"$what failed core validation: ${errors.take(5).mkString("; ")}",
        policyVersion = ctx.policyVersion,
        provenance = ctx.provenance(sources, upstream)
      )
    )
  }

  /**
   * Valid output rows and the violations recorded for invalid ones. `release` unpersists the
   * persisted validation results (used by jobs 9 and 10, review R-S5 finding 6).
   */
  final case class Checked(
      rows: DataFrame,
      violations: RDD[IntegrityViolation],
      invalid: Long,
      release: () => Unit = () => ()
  )

  /**
   * Validates every built record inside executors. Valid records become rows of `schema`; invalid
   * ones are never written and become [[OutputRecordInvalid]] violations (or are only counted). The
   * built RDD is persisted, so the count does not rebuild it. `count` returns a scalar.
   */
  def check[A](
      spark: SparkSession,
      built: RDD[A],
      schema: StructType,
      errors: A => Vector[ValidationError],
      toRow: A => Row,
      onInvalid: (A, Vector[ValidationError]) => Option[IntegrityViolation]
  ): Checked = {
    val results: RDD[Either[Option[IntegrityViolation], Row]] = built
      .map { a =>
        val es = errors(a)
        if (es.isEmpty) Right(toRow(a)) else Left(onInvalid(a, es))
      }
      .persist(StorageLevel.MEMORY_AND_DISK)
    val bad = results.flatMap(_.left.toOption)
    // Bounded: a scalar.
    val invalid = bad.count()
    Checked(
      spark.createDataFrame(results.flatMap(_.toOption), schema),
      bad.flatMap(_.toList),
      invalid,
      () => { results.unpersist(blocking = false); () }
    )
  }

  /**
   * Violations as rows, each validated by the core validator; invalid ones are dropped and counted.
   */
  def violationsFrame(spark: SparkSession, vs: RDD[IntegrityViolation]): (DataFrame, RDD[Long]) = {
    val results = vs.map(v => if (violationErrors(v).isEmpty) Right(violationRow(v)) else Left(1L))
    (
      spark.createDataFrame(results.flatMap(_.toOption), IntegrityViolationSchema),
      results.flatMap(_.left.toOption)
    )
  }
}
