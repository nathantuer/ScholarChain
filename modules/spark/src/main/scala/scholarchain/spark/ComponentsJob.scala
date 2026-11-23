package scholarchain.spark

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.functions.{
  col,
  collect_set,
  count,
  lit,
  max,
  min,
  slice,
  sort_array,
  sum,
  when
}
import org.apache.spark.sql.types.{DataType, DataTypes, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.storage.StorageLevel

import scholarchain.core.layout.GraphLayout
import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.{Validation, ValidationError}

/**
 * The result of job 4.
 *
 * @param tables
 *   per window: `ComponentMembership` (`metrics/type=components`) and `ComponentSummary`
 *   (`metrics/type=component-summary`)
 * @param membership
 *   (`windowLabel`, `researcherId`, `componentId`, `componentSize`, `isLargest`) of every
 *   researcher node of every window, the input of job 5 (persisted)
 * @param violations
 *   `OUTPUT_RECORD_INVALID` violations of records that failed the core validator
 * @param iterations
 *   label-propagation iterations run (the last one changed no label)
 * @param cached
 *   the graph-sized frames this job persisted (adjacency list, vertices, labels, sizes, membership
 *   rows); [[release]] unpersists them once every output that reads them is written
 */
final case class ComponentsOutput(
    tables: Vector[OutputTable],
    membership: DataFrame,
    violations: RDD[IntegrityViolation],
    counters: Map[String, Long],
    iterations: Int,
    cached: Vector[DataFrame]
) {

  /** Unpersists [[cached]] (review R-S4 F4); call after the outputs are written. */
  def release(): Unit = cached.foreach(_.unpersist(blocking = false))
}

/**
 * Job 4: connected components per window (README :1291-1294; CONTRACTS.md §5.15; work order S3).
 * Distributed iterative smallest-label propagation over the window's `COAUTHORED_WITH` edges, in
 * both directions: every researcher node starts with its own ID; each iteration joins the labels to
 * the adjacency list and keeps the minimum label per vertex (byte-wise UTF-8: Spark compares
 * strings as unsigned bytes); it stops when no label changes. Every window is computed in the same
 * loop (the window label is part of every key). Partitioning, checkpoints and the iteration cap:
 * SPARK.md, "Job 4".
 */
object ComponentsJob {

  /** Failure message prefix when the iteration cap is reached without convergence. */
  val NotConverged: String = "connected components did not converge"

  private val S = DataTypes.StringType
  private val L = DataTypes.LongType
  private val D = DataTypes.DoubleType
  private val I = DataTypes.IntegerType
  private val B = DataTypes.BooleanType
  private def sf(n: String, t: DataType, nullable: Boolean = false) = StructField(n, t, nullable)

  val MembershipSchema: StructType = StructType(
    Array(
      sf("researcherId", S),
      sf("schemaVersion", I),
      sf("windowLabel", S),
      sf("componentId", S),
      sf("componentSize", L),
      sf("isLargest", B),
      sf("policyVersion", S),
      sf("provenance", OutputRows.ProvenanceType)
    )
  )

  val SummarySchema: StructType = StructType(
    Array(
      sf("windowLabel", S),
      sf("schemaVersion", I),
      sf("researchers", L),
      sf("components", L),
      sf("largestComponentSize", L),
      sf("largestComponentFraction", D),
      sf("singletons", L),
      sf("policyVersion", S),
      sf("provenance", OutputRows.ProvenanceType)
    )
  )

  def membershipRow(m: ComponentMembership): Row =
    Row(
      m.researcherId,
      m.schemaVersion,
      m.windowLabel,
      m.componentId,
      m.componentSize,
      m.isLargest,
      m.policyVersion,
      OutputRows.provenanceRow(m.provenance)
    )

  def summaryRow(s: ComponentSummary): Row =
    Row(
      s.windowLabel,
      s.schemaVersion,
      s.researchers,
      s.components,
      s.largestComponentSize,
      s.largestComponentFraction,
      s.singletons,
      s.policyVersion,
      OutputRows.provenanceRow(s.provenance)
    )

  /** Both directions of every edge: (`windowLabel`, `v`, `n`, `edgeId`). */
  def adjacency(edges: DataFrame): DataFrame =
    edges
      .select(
        col("windowLabel"),
        col("researcherA").as("v"),
        col("researcherB").as("n"),
        col("edgeId")
      )
      .union(
        edges.select(
          col("windowLabel"),
          col("researcherB").as("v"),
          col("researcherA").as("n"),
          col("edgeId")
        )
      )

  private def partitions(spark: SparkSession): Int =
    spark.conf.get("spark.sql.shuffle.partitions").toInt

  /**
   * Most incident `ge1:` edge IDs cited in the provenance of one per-researcher analytics row
   * (review R-S3 F6): the first ones in byte-wise order. The full list is the researcher's
   * `COAUTHORED_WITH` edges of the window; the `degree` column of [[incident]] counts them.
   */
  val ProvenanceEdgeCap: Int = 20

  /**
   * Per (`windowLabel`, `v`): `edgeIds`, the first [[ProvenanceEdgeCap]] incident edge IDs
   * (byte-wise), and `degree`, the number of incident edges (one edge per neighbour and window).
   * `adj` is [[adjacency]]. Shuffle: a group by (`windowLabel`, `v`).
   */
  def incident(adj: DataFrame): DataFrame =
    adj
      .groupBy("windowLabel", "v")
      .agg(
        slice(sort_array(collect_set(col("edgeId"))), 1, ProvenanceEdgeCap).as("edgeIds"),
        count(lit(1)).as("degree")
      )

  /**
   * One iteration's frame with a fresh logical plan (rebuilt from its RDD) and persisted, or
   * checkpointed to the run's checkpoint directory. An iterative frame refers to the previous one
   * several times, so without this cut the Catalyst plan grows exponentially with the iterations;
   * the RDD lineage stays linear and the reliable checkpoint truncates it every k iterations.
   */
  def cut(spark: SparkSession, df: DataFrame, checkpoint: Boolean): DataFrame =
    if (checkpoint) df.checkpoint(eager = true)
    else spark.createDataFrame(df.rdd, df.schema).persist(StorageLevel.MEMORY_AND_DISK)

  /**
   * Smallest-label propagation. `vertices` (`windowLabel`, `v`) and `adj` (`windowLabel`, `v`,
   * `n`). Right with (`windowLabel`, `v`, `label`) and the iteration count, Left when
   * `maxIterations` iterations ran and a label still changed.
   */
  def propagate(
      spark: SparkSession,
      vertices: DataFrame,
      adj: DataFrame,
      checkpointInterval: Int,
      maxIterations: Int
  ): Either[String, (DataFrame, Int)] = {
    val p = partitions(spark)
    val links = adj
      .select("windowLabel", "v", "n")
      .repartition(p, col("windowLabel"), col("v"))
      .persist(StorageLevel.MEMORY_AND_DISK)
    var labels = vertices
      .select(col("windowLabel"), col("v"), col("v").as("label"))
      .repartition(p, col("windowLabel"), col("v"))
      .persist(StorageLevel.MEMORY_AND_DISK)
    var i = 0
    var changed = 1L
    while (changed > 0 && i < maxIterations) {
      i += 1
      // Shuffles: the join on (windowLabel, v), the group by (windowLabel, v).
      val msgs = links
        .join(labels, Seq("windowLabel", "v"))
        .select(col("windowLabel"), col("n").as("v"), col("label"))
      val grouped = labels
        .union(msgs)
        .groupBy("windowLabel", "v")
        .agg(min(col("label")).as("label"))
        .repartition(p, col("windowLabel"), col("v"))
      val next = cut(spark, grouped, i % checkpointInterval == 0)
      // Bounded: a scalar (labels only decrease, so a change is a smaller label).
      changed = next
        .join(labels.withColumnRenamed("label", "old"), Seq("windowLabel", "v"))
        .filter(col("label") < col("old"))
        .count()
      labels.unpersist(blocking = false)
      labels = next
    }
    // Review R-S3 F1: the final labels are materialized (the last change count read them).
    links.unpersist(blocking = false)
    // Review R-S4-2 F1: on failure the last label table is released too (nobody else holds it).
    if (changed > 0) labels.unpersist(blocking = false)
    if (changed > 0)
      Left(
        s"$NotConverged within $maxIterations iterations (components.max-iterations); " +
          s"$changed label(s) still changed in the last iteration"
      )
    else Right((labels, i))
  }

  /**
   * Runs job 4. `vertices`: (`windowLabel`, `researcherId`) of every researcher with a dated work
   * in the window (job 3's researchers); `edges`: job 2's `COAUTHORED_WITH` projection
   * ([[CoauthorshipJob.EdgeStatsSchema]]). Edge endpoints are added to the vertices (they always
   * have a work in the window).
   */
  def run(
      spark: SparkSession,
      ctx: RunContext,
      vertices: DataFrame,
      edges: DataFrame,
      windows: Vector[TimeWindow],
      checkpointInterval: Int,
      maxIterations: Int
  ): Either[String, ComponentsOutput] = {
    val p = partitions(spark)
    val adj = adjacency(edges).persist(StorageLevel.MEMORY_AND_DISK)
    val verts = vertices
      .select(col("windowLabel"), col("researcherId").as("v"))
      .union(adj.select("windowLabel", "v"))
      .distinct()
      .persist(StorageLevel.MEMORY_AND_DISK)
    val res = propagate(spark, verts, adj, checkpointInterval, maxIterations)
    if (res.isLeft) Vector(adj, verts).foreach(_.unpersist(blocking = false))
    res.map { (labels, iterations) =>
      val c = scala.collection.mutable.LinkedHashMap.empty[String, Long]
      c("components.iterations") = iterations.toLong
      // Shuffles: the group by (windowLabel, label); the largest per window (two group bys and a
      // join); the incident edges grouped by (windowLabel, v); joins on (windowLabel, label) and
      // (windowLabel, v).
      val sizes = labels
        .groupBy("windowLabel", "label")
        .agg(count(lit(1)).as("size"))
        .persist(StorageLevel.MEMORY_AND_DISK)
      val maxSize = sizes.groupBy("windowLabel").agg(max(col("size")).as("maxSize"))
      val largest = sizes
        .join(maxSize, Seq("windowLabel"))
        .filter(col("size") === col("maxSize"))
        .groupBy("windowLabel")
        .agg(min(col("label")).as("largestLabel"), max(col("size")).as("largestSize"))
        .persist(StorageLevel.MEMORY_AND_DISK)
      val incidentEdges = incident(adj)
      val members = labels
        .join(sizes, Seq("windowLabel", "label"))
        .join(largest, Seq("windowLabel"))
        .join(incidentEdges, Seq("windowLabel", "v"), "left")
        .repartition(p, col("windowLabel"), col("v"))
      val fixed = Vector(ctx.erSnapshot, ctx.hadoopSnapshot)
      val built: RDD[ComponentMembership] = members.rdd.map { r =>
        val v = r.getAs[String]("v")
        val label = r.getAs[String]("label")
        val edgeIds = Option(r.getAs[scala.collection.Seq[String]]("edgeIds"))
          .map(_.toVector)
          .getOrElse(Vector.empty)
        ComponentMembership(
          researcherId = v,
          schemaVersion = SchemaVersions.Current,
          windowLabel = r.getAs[String]("windowLabel"),
          componentId = label,
          componentSize = r.getAs[Long]("size"),
          isLargest = label == r.getAs[String]("largestLabel"),
          policyVersion = ctx.policyVersion,
          provenance = ctx.provenance(v +: edgeIds, fixed)
        )
      }
      val checked = OutputRows.check(
        spark,
        built,
        MembershipSchema,
        (m: ComponentMembership) => Validation.errors(m),
        membershipRow,
        (m: ComponentMembership, es: Vector[ValidationError]) =>
          OutputRows.invalidRecord(
            ctx,
            s"component membership of window ${m.windowLabel}",
            Seq(m.researcherId, m.componentId),
            es,
            m.provenance.sourceRecordIds,
            m.provenance.upstreamSnapshots
          )
      )
      val membershipRows = checked.rows.persist(StorageLevel.MEMORY_AND_DISK)
      c("components.invalidRecords") = checked.invalid

      // Per-window figures: at most one row per window (<= 5), so the collect is bounded. They
      // describe the labelled graph, so a membership row that failed validation (counted in
      // components.invalidRecords, not written) still counts here (review R-S3 F7; SPARK.md §8c).
      val stats = sizes
        .groupBy("windowLabel")
        .agg(
          sum(col("size")).as("researchers"),
          count(lit(1)).as("components"),
          sum(when(col("size") === 1L, 1L).otherwise(0L)).as("singletons")
        )
        .join(largest, Seq("windowLabel"))
        .collect()
        .map(r => r.getAs[String]("windowLabel") -> r)
        .toMap
      val summaries = windows.map { w =>
        val s = stats.get(w.label)
        val n = s.fold(0L)(_.getAs[Long]("researchers"))
        val big = s.fold(0L)(_.getAs[Long]("largestSize"))
        ComponentSummary(
          windowLabel = w.label,
          schemaVersion = SchemaVersions.Current,
          researchers = n,
          components = s.fold(0L)(_.getAs[Long]("components")),
          largestComponentSize = big,
          largestComponentFraction = if (n == 0) 0.0 else big.toDouble / n.toDouble,
          singletons = s.fold(0L)(_.getAs[Long]("singletons")),
          policyVersion = ctx.policyVersion,
          provenance =
            ctx.provenance(ctx.runId +: s.map(_.getAs[String]("largestLabel")).toVector, fixed)
        )
      }
      summaries.foreach { s =>
        c(s"components.${s.windowLabel}.researchers") = s.researchers
        c(s"components.${s.windowLabel}.components") = s.components
        c(s"components.${s.windowLabel}.largest") = s.largestComponentSize
        c(s"components.${s.windowLabel}.singletons") = s.singletons
      }
      val summaryChecked = OutputRows.check(
        spark,
        spark.sparkContext.parallelize(summaries, 1),
        SummarySchema,
        (s: ComponentSummary) => Validation.errors(s),
        summaryRow,
        (s: ComponentSummary, es: Vector[ValidationError]) =>
          OutputRows.invalidRecord(
            ctx,
            s"component summary of window ${s.windowLabel}",
            s.provenance.sourceRecordIds,
            es,
            s.provenance.sourceRecordIds,
            s.provenance.upstreamSnapshots
          )
      )
      c("components.invalidRecords") = c("components.invalidRecords") + summaryChecked.invalid

      val tables = windows.flatMap { w =>
        Vector(
          OutputTable(
            GraphLayout.Families.Metrics,
            GraphLayout.Types.Components,
            membershipRows.filter(col("windowLabel") === w.label),
            "researcherId",
            w.label
          ),
          OutputTable(
            GraphLayout.Families.Metrics,
            GraphLayout.Types.ComponentSummary,
            summaryChecked.rows.filter(col("windowLabel") === w.label),
            "windowLabel",
            w.label
          )
        )
      }
      ComponentsOutput(
        tables,
        membershipRows.select(
          "windowLabel",
          "researcherId",
          "componentId",
          "componentSize",
          "isLargest"
        ),
        checked.violations ++ summaryChecked.violations,
        c.toMap,
        iterations,
        Vector(adj, verts, labels, sizes, largest, membershipRows)
      )
    }
  }
}
