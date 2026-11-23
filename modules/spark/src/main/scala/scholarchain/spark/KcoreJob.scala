package scholarchain.spark

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.expressions.Window
import org.apache.spark.sql.functions.{coalesce, col, least, lit, max, row_number, when}
import org.apache.spark.sql.types.{DataType, DataTypes, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.storage.StorageLevel

import scholarchain.core.layout.GraphLayout
import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.{Validation, ValidationError}

/**
 * The result of job 8.
 *
 * @param coreness
 *   (`windowLabel`, `researcherId`, `coreness`) of every researcher node of every window
 * @param iterations
 *   h-index iterations run (the last one changed no value)
 * @param cached
 *   the graph-sized frames this job persisted (adjacency list, vertices, values, checked rows);
 *   [[release]] unpersists them once every output that reads them is written
 */
final case class KcoreOutput(
    tables: Vector[OutputTable],
    coreness: DataFrame,
    violations: RDD[IntegrityViolation],
    counters: Map[String, Long],
    iterations: Int,
    cached: Vector[DataFrame]
) {

  /** Unpersists [[cached]] (review R-S4 F4); call after the outputs are written. */
  def release(): Unit = cached.foreach(_.unpersist(blocking = false))
}

/**
 * Job 8: k-core (README :1311-1313; CONTRACTS.md §5.15 `Coreness`; work order S4). Distributed
 * coreness by iterated neighbour h-index (Montresor, De Pellegrini and Miorandi, "Distributed
 * k-Core Decomposition", 2013): every vertex starts from its unweighted degree; each iteration its
 * value becomes min(current, h-index of its neighbours' current values), where the h-index of a
 * multiset is the largest h such that at least h values are >= h. Values only decrease and the
 * fixed point is the coreness. Every window is computed in one loop. SPARK.md, "Job 8".
 */
object KcoreJob {

  /** The coreness algorithm (CONTRACTS.md §5.15 `Coreness.algorithm`). */
  val Algorithm: String = "kcore-hindex-v1"

  /** Failure message prefix when the iteration cap is reached without convergence. */
  val NotConverged: String = "k-core did not converge"

  private val S = DataTypes.StringType
  private val I = DataTypes.IntegerType
  private def sf(n: String, t: DataType, nullable: Boolean = false) = StructField(n, t, nullable)

  val CorenessSchema: StructType = StructType(
    Array(
      sf("researcherId", S),
      sf("schemaVersion", I),
      sf("windowLabel", S),
      sf("coreness", I),
      sf("algorithm", S),
      sf("policyVersion", S),
      sf("provenance", OutputRows.ProvenanceType)
    )
  )

  def corenessRow(c: Coreness): Row =
    Row(
      c.researcherId,
      c.schemaVersion,
      c.windowLabel,
      c.coreness,
      c.algorithm,
      c.policyVersion,
      OutputRows.provenanceRow(c.provenance)
    )

  private def partitions(spark: SparkSession): Int =
    spark.conf.get("spark.sql.shuffle.partitions").toInt

  /**
   * Iterated neighbour h-index. `vertices` (`windowLabel`, `v`), `adj` (`windowLabel`, `v`, `n`) in
   * both directions (one row per neighbour). Right with (`windowLabel`, `v`, `core`) and the
   * iteration count; Left when `maxIterations` iterations ran and a value still changed.
   */
  def decompose(
      spark: SparkSession,
      vertices: DataFrame,
      adj: DataFrame,
      checkpointInterval: Int,
      maxIterations: Int
  ): Either[String, (DataFrame, Int)] = {
    val p = partitions(spark)
    val links = adj
      .select("windowLabel", "v", "n")
      .repartition(p, col("windowLabel"), col("n"))
      .persist(StorageLevel.MEMORY_AND_DISK)
    // Shuffles: the degree group by (windowLabel, v) and the left join to every vertex.
    val degrees = links.groupBy("windowLabel", "v").count()
    var cores = vertices
      .select("windowLabel", "v")
      .join(degrees, Seq("windowLabel", "v"), "left")
      .select(col("windowLabel"), col("v"), coalesce(col("count"), lit(0L)).cast(I).as("core"))
      .repartition(p, col("windowLabel"), col("v"))
      .persist(StorageLevel.MEMORY_AND_DISK)
    val rank = Window.partitionBy("windowLabel", "v").orderBy(col("nc").desc)
    var i = 0
    var changed = 1L
    while (changed > 0 && i < maxIterations) {
      i += 1
      // Shuffles: the join on (windowLabel, n); the rank window over (windowLabel, v); the group by
      // (windowLabel, v); the left join on (windowLabel, v); the change-count join.
      val h = links
        .join(
          cores.select(col("windowLabel"), col("v").as("n"), col("core").as("nc")),
          Seq("windowLabel", "n")
        )
        .select("windowLabel", "v", "nc")
        .withColumn("rk", row_number().over(rank))
        .groupBy("windowLabel", "v")
        .agg(max(when(col("nc") >= col("rk"), col("rk")).otherwise(lit(0))).as("h"))
      val stepped = cores
        .join(h, Seq("windowLabel", "v"), "left")
        .select(
          col("windowLabel"),
          col("v"),
          least(col("core"), coalesce(col("h"), col("core"))).as("core")
        )
        .repartition(p, col("windowLabel"), col("v"))
      val next = ComponentsJob.cut(spark, stepped, i % checkpointInterval == 0)
      // Bounded: a scalar (values only decrease, so a change is a smaller value).
      changed = next
        .join(cores.withColumnRenamed("core", "old"), Seq("windowLabel", "v"))
        .filter(col("core") < col("old"))
        .count()
      cores.unpersist(blocking = false)
      cores = next
    }
    links.unpersist(blocking = false)
    if (changed > 0)
      Left(
        s"$NotConverged within $maxIterations iterations (kcore.max-iterations); " +
          s"$changed value(s) still changed in the last iteration"
      )
    else Right((cores, i))
  }

  /**
   * Runs job 8. `vertices`: (`windowLabel`, `researcherId`) of job 3's researchers; `edges`: job
   * 2's `COAUTHORED_WITH` projection. Edge endpoints are added to the vertices.
   */
  def run(
      spark: SparkSession,
      ctx: RunContext,
      vertices: DataFrame,
      edges: DataFrame,
      windows: Vector[TimeWindow],
      checkpointInterval: Int,
      maxIterations: Int
  ): Either[String, KcoreOutput] = {
    val adj = ComponentsJob.adjacency(edges).persist(StorageLevel.MEMORY_AND_DISK)
    val verts = vertices
      .select(col("windowLabel"), col("researcherId").as("v"))
      .union(adj.select("windowLabel", "v"))
      .distinct()
      .persist(StorageLevel.MEMORY_AND_DISK)
    val res = decompose(spark, verts, adj, checkpointInterval, maxIterations)
    if (res.isLeft) Vector(adj, verts).foreach(_.unpersist(blocking = false))
    res.map { (cores, iterations) =>
      val c = scala.collection.mutable.LinkedHashMap.empty[String, Long]
      c("kcore.iterations") = iterations.toLong
      val fixed = Vector(ctx.erSnapshot, ctx.hadoopSnapshot)
      // Shuffle: the incident edges grouped by (windowLabel, v) and the left join.
      val built: RDD[Coreness] = cores
        .join(ComponentsJob.incident(adj), Seq("windowLabel", "v"), "left")
        .rdd
        .map { r =>
          val v = r.getAs[String]("v")
          val edgeIds = Option(r.getAs[scala.collection.Seq[String]]("edgeIds"))
            .map(_.toVector)
            .getOrElse(Vector.empty)
          Coreness(
            researcherId = v,
            schemaVersion = SchemaVersions.Current,
            windowLabel = r.getAs[String]("windowLabel"),
            coreness = r.getAs[Int]("core"),
            algorithm = Algorithm,
            policyVersion = ctx.policyVersion,
            provenance = ctx.provenance(v +: edgeIds, fixed)
          )
        }
      val checked = OutputRows.check(
        spark,
        built,
        CorenessSchema,
        (x: Coreness) => Validation.errors(x),
        corenessRow,
        (x: Coreness, es: Vector[ValidationError]) =>
          OutputRows.invalidRecord(
            ctx,
            s"coreness of window ${x.windowLabel}",
            Seq(x.researcherId),
            es,
            x.provenance.sourceRecordIds,
            x.provenance.upstreamSnapshots
          )
      )
      val rows = checked.rows.persist(StorageLevel.MEMORY_AND_DISK)
      c("kcore.invalidRecords") = checked.invalid
      // Bounded: one row per window (at most 5).
      val maxCore = cores
        .groupBy("windowLabel")
        .agg(max(col("core")).as("maxCore"))
        .collect()
        .map(r => r.getString(0) -> r.getInt(1).toLong)
        .toMap
      windows.foreach(w => c(s"kcore.${w.label}.maxCoreness") = maxCore.getOrElse(w.label, 0L))
      val tables = windows.map(w =>
        OutputTable(
          GraphLayout.Families.Metrics,
          GraphLayout.Types.Kcore,
          rows.filter(col("windowLabel") === w.label),
          "researcherId",
          w.label
        )
      )
      KcoreOutput(
        tables,
        cores.select(col("windowLabel"), col("v").as("researcherId"), col("core").as("coreness")),
        checked.violations,
        c.toMap,
        iterations,
        Vector(adj, verts, cores, rows)
      )
    }
  }
}
