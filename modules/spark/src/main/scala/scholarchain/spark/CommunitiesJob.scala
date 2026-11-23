package scholarchain.spark

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.expressions.Window
import org.apache.spark.sql.functions.{
  coalesce,
  col,
  collect_list,
  count,
  countDistinct,
  greatest,
  least,
  lit,
  max,
  row_number,
  slice,
  sort_array,
  struct,
  sum,
  when
}
import org.apache.spark.sql.types.{DataType, DataTypes, MapType, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.storage.StorageLevel

import scholarchain.core.layout.GraphLayout
import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.{Validation, ValidationError}

/**
 * The result of jobs 6 and 7.
 *
 * @param tables
 *   per window: `CommunityMembership` (`metrics/type=communities`), `CrossCommunityEdge`
 *   (`metrics/type=cross-community-edges`) and `BridgeMetric` (`metrics/type=bridges`)
 * @param membership
 *   (`windowLabel`, `researcherId`, `communityId`) of every researcher node of every window
 * @param bridgeScores
 *   (`windowLabel`, `researcherId`, `participationCoefficient`) of every researcher node
 * @param iterations
 *   label-propagation iterations per window
 * @param converged
 *   per window: true when an iteration changed none of its labels
 * @param splitLabelGroups
 *   per window: the label groups that were not connected and were split into connected communities
 * @param cached
 *   the graph-sized frames this job persisted (adjacency list, vertices, labels, membership,
 *   incident edges, checked rows); [[release]] unpersists them once every output is written
 */
final case class CommunitiesOutput(
    tables: Vector[OutputTable],
    membership: DataFrame,
    bridgeScores: DataFrame,
    violations: RDD[IntegrityViolation],
    counters: Map[String, Long],
    iterations: Map[String, Int],
    converged: Map[String, Boolean],
    splitLabelGroups: Map[String, Long],
    cached: Vector[DataFrame]
) {

  /** Unpersists [[cached]] (review R-S4 F4); call after the outputs are written. */
  def release(): Unit = cached.foreach(_.unpersist(blocking = false))
}

/**
 * Jobs 6 (communities, README :1302-1304) and 7 (bridges, README :1306-1309); CONTRACTS.md §5.15;
 * work order S4. SPARK.md, "Job 6" and "Job 7".
 *
 * Job 6 (`lpa-weighted-sync-selfvote-v1`, orchestrator ruling O12): weighted synchronous label
 * propagation over each window's `COAUTHORED_WITH` edges (weight = `jointPublicationCount`). Every
 * vertex starts with its own ID; each iteration every vertex scores each label by the total weight
 * of its neighbours carrying it, plus its own current label weighted by its heaviest incident edge
 * (the self-vote), and takes the best label (ties: the smallest label, byte-wise; no "prefer the
 * current label" rule). A vertex without a neighbour keeps its label. Without the self-vote every
 * bipartite piece (a pair, a star, a path, K2,2) swaps labels forever (review R-S4 finding 1). A
 * window has converged when an iteration changes none of its labels; `iterations` is then its last
 * iteration that changed a label. At the iteration cap a window that still changes is recorded with
 * `converged` false and `iterations` = the cap, which is not a failure (no general convergence
 * proof). Then the connected split: each final-label group is split into its connected parts (only
 * edges whose two ends share a final label, job 4's component propagation), and each part is a
 * community named by its smallest member (byte-wise), so no community is disconnected, its ID is a
 * member researcher ID and a community of one is named by its member.
 *
 * Job 7: the three bridge measures of every researcher node, exactly as core
 * `BridgeMeasures.compute` defines them, over unweighted distinct neighbours and job 6's partition.
 */
object CommunitiesJob {

  /** The community algorithm (CONTRACTS.md §5.15 `CommunityMembership.algorithm`). */
  val Algorithm: String = "lpa-weighted-sync-selfvote-v1"

  /** Where the bridge measures are defined (`BridgeMetric.definitionRef`). */
  val DefinitionRef: String = "CONTRACTS.md#5.15-bridge-measures"

  private val S = DataTypes.StringType
  private val L = DataTypes.LongType
  private val I = DataTypes.IntegerType
  private val D = DataTypes.DoubleType
  private val B = DataTypes.BooleanType
  private def sf(n: String, t: DataType, nullable: Boolean = false) = StructField(n, t, nullable)

  val MembershipSchema: StructType = StructType(
    Array(
      sf("researcherId", S),
      sf("schemaVersion", I),
      sf("windowLabel", S),
      sf("communityId", S),
      sf("communitySize", L),
      sf("algorithm", S),
      sf("iterations", I),
      sf("converged", B),
      sf("policyVersion", S),
      sf("provenance", OutputRows.ProvenanceType)
    )
  )

  val CrossEdgeSchema: StructType = StructType(
    Array(
      sf("schemaVersion", I),
      sf("windowLabel", S),
      sf("communityA", S),
      sf("communityB", S),
      sf("jointPublicationCount", L),
      sf("policyVersion", S),
      sf("provenance", OutputRows.ProvenanceType)
    )
  )

  val BridgeSchema: StructType = StructType(
    Array(
      sf("researcherId", S),
      sf("schemaVersion", I),
      sf("windowLabel", S),
      sf("measure", S),
      sf("value", D),
      sf("parameters", MapType(S, S, false)),
      sf("definitionRef", S),
      sf("policyVersion", S),
      sf("provenance", OutputRows.ProvenanceType)
    )
  )

  def membershipRow(m: CommunityMembership): Row =
    Row(
      m.researcherId,
      m.schemaVersion,
      m.windowLabel,
      m.communityId,
      m.communitySize,
      m.algorithm,
      m.iterations,
      m.converged,
      m.policyVersion,
      OutputRows.provenanceRow(m.provenance)
    )

  def crossEdgeRow(e: CrossCommunityEdge): Row =
    Row(
      e.schemaVersion,
      e.windowLabel,
      e.communityA,
      e.communityB,
      e.jointPublicationCount,
      e.policyVersion,
      OutputRows.provenanceRow(e.provenance)
    )

  def bridgeRow(b: BridgeMetric): Row =
    Row(
      b.researcherId,
      b.schemaVersion,
      b.windowLabel,
      b.measure.wire,
      b.value,
      b.parameters,
      b.definitionRef,
      b.policyVersion,
      OutputRows.provenanceRow(b.provenance)
    )

  private def partitions(spark: SparkSession): Int =
    spark.conf.get("spark.sql.shuffle.partitions").toInt

  /**
   * Labels after propagation and, per window, the iteration count and convergence.
   *
   * @param iterations
   *   per window: when converged, the last iteration that changed one of its labels (0 when none
   *   changed); otherwise the iterations run (the maximum)
   * @param iterationsRun
   *   iterations run in all (the loop stops when every window has converged)
   */
  final case class Propagation(
      labels: DataFrame,
      iterations: Map[String, Int],
      converged: Map[String, Boolean],
      iterationsRun: Int
  )

  /**
   * Weighted synchronous label propagation with a self-vote (`lpa-weighted-sync-selfvote-v1`).
   * `vertices` (`windowLabel`, `v`); `wadj` (`windowLabel`, `v`, `n`, `w`) in both directions. Each
   * iteration a vertex scores every label by the weights of its neighbours carrying it, plus its
   * own current label weighted by its heaviest incident edge; the largest score wins, ties go to
   * the smallest label (no "prefer the current label" rule). A vertex without an edge keeps its
   * label. Returns (`windowLabel`, `v`, `label`) and, per window of `windows`, the iterations and
   * whether an iteration without a change was reached within `maxIterations`.
   */
  def propagate(
      spark: SparkSession,
      vertices: DataFrame,
      wadj: DataFrame,
      windows: Vector[String],
      checkpointInterval: Int,
      maxIterations: Int
  ): Propagation = {
    val p = partitions(spark)
    val links = wadj
      .select("windowLabel", "v", "n", "w")
      .repartition(p, col("windowLabel"), col("v"))
      .persist(StorageLevel.MEMORY_AND_DISK)
    // The self-vote weight: the vertex's heaviest incident edge. Shuffle: a group by (windowLabel,
    // v) of the links, already partitioned by that key.
    val selfWeight = links
      .groupBy("windowLabel", "v")
      .agg(max(col("w")).as("sw"))
      .persist(StorageLevel.MEMORY_AND_DISK)
    var labels = vertices
      .select(col("windowLabel"), col("v"), col("v").as("label"))
      .repartition(p, col("windowLabel"), col("v"))
      .persist(StorageLevel.MEMORY_AND_DISK)
    val done = scala.collection.mutable.LinkedHashMap.empty[String, Int]
    val lastChange = scala.collection.mutable.Map.empty[String, Int]
    val rank = Window
      .partitionBy("windowLabel", "v")
      .orderBy(col("score").desc, col("label").asc)
    var i = 0
    while (i < maxIterations && windows.exists(w => !done.contains(w))) {
      i += 1
      // Shuffles: the join on (windowLabel, v) (neighbour votes); the join to the self weights on
      // (windowLabel, v) (self votes); the group by (windowLabel, v, label); the rank window over
      // (windowLabel, v); the left join on (windowLabel, v); the change-count join.
      val neighbourVotes = links
        .join(labels, Seq("windowLabel", "v"))
        .select(col("windowLabel"), col("n").as("v"), col("label"), col("w"))
      val selfVotes = labels
        .join(selfWeight, Seq("windowLabel", "v"))
        .select(col("windowLabel"), col("v"), col("label"), col("sw").as("w"))
      val best = neighbourVotes
        .union(selfVotes)
        .groupBy("windowLabel", "v", "label")
        .agg(sum(col("w")).as("score"))
        .withColumn("rk", row_number().over(rank))
        .filter(col("rk") === 1)
        .select(col("windowLabel"), col("v"), col("label").as("best"))
      val stepped = labels
        .join(best, Seq("windowLabel", "v"), "left")
        .select(col("windowLabel"), col("v"), coalesce(col("best"), col("label")).as("label"))
        .repartition(p, col("windowLabel"), col("v"))
      val next = ComponentsJob.cut(spark, stepped, i % checkpointInterval == 0)
      // Bounded: one row per window with a changed label (at most 5 windows).
      val changed = next
        .join(labels.withColumnRenamed("label", "old"), Seq("windowLabel", "v"))
        .filter(col("label") =!= col("old"))
        .groupBy("windowLabel")
        .count()
        .collect()
        .map(_.getString(0))
        .toSet
      changed.foreach(w => lastChange(w) = i)
      windows.foreach(w =>
        if (!done.contains(w) && !changed.contains(w)) done(w) = lastChange.getOrElse(w, 0)
      )
      labels.unpersist(blocking = false)
      labels = next
    }
    links.unpersist(blocking = false)
    selfWeight.unpersist(blocking = false)
    Propagation(
      labels,
      windows.map(w => w -> done.getOrElse(w, i)).toMap,
      windows.map(w => w -> done.contains(w)).toMap,
      i
    )
  }

  /**
   * The connected split (orchestrator ruling O12, item 3). `labels` (`windowLabel`, `v`, `label`)
   * after propagation; `adj` (`windowLabel`, `v`, `n`) in both directions. Keeps the edges whose
   * two ends share a final label and runs job 4's smallest-label component propagation over them,
   * so each connected part of a label group becomes one community named by its smallest member.
   * Right with (`windowLabel`, `v`, `lpaLabel`, `communityId`), the iterations and the persisted
   * part labels (released by the caller); Left when the component propagation reaches
   * `maxIterations` without converging.
   */
  def split(
      spark: SparkSession,
      vertices: DataFrame,
      labels: DataFrame,
      adj: DataFrame,
      checkpointInterval: Int,
      maxIterations: Int
  ): Either[String, (DataFrame, Int, DataFrame)] = {
    // Shuffles: the two joins of the edges to the end labels on (windowLabel, v) and (windowLabel,
    // n).
    val sameLabel = adj
      .select("windowLabel", "v", "n")
      .join(
        labels.select(col("windowLabel"), col("v"), col("label").as("lv")),
        Seq("windowLabel", "v")
      )
      .join(
        labels.select(col("windowLabel"), col("v").as("n"), col("label").as("ln")),
        Seq("windowLabel", "n")
      )
      .filter(col("lv") === col("ln"))
      .select("windowLabel", "v", "n")
    ComponentsJob
      .propagate(spark, vertices, sameLabel, checkpointInterval, maxIterations)
      .left
      .map(m => s"community split: $m")
      .map { (parts, its) =>
        // Shuffle: the join on (windowLabel, v).
        val assigned = parts
          .select(col("windowLabel"), col("v"), col("label").as("communityId"))
          .join(
            labels.select(col("windowLabel"), col("v"), col("label").as("lpaLabel")),
            Seq("windowLabel", "v")
          )
        (assigned, its, parts)
      }
  }

  /**
   * Runs jobs 6 and 7. `vertices`: (`windowLabel`, `researcherId`) of job 3's researchers; `edges`:
   * job 2's `COAUTHORED_WITH` projection ([[CoauthorshipJob.EdgeStatsSchema]]).
   */
  def run(
      spark: SparkSession,
      ctx: RunContext,
      vertices: DataFrame,
      edges: DataFrame,
      windows: Vector[TimeWindow],
      checkpointInterval: Int,
      maxIterations: Int,
      splitMaxIterations: Int
  ): Either[String, CommunitiesOutput] = {
    val p = partitions(spark)
    val c = scala.collection.mutable.LinkedHashMap.empty[String, Long]
    val adj = ComponentsJob.adjacency(edges).persist(StorageLevel.MEMORY_AND_DISK)
    val wadj = edges
      .select(
        col("windowLabel"),
        col("researcherA").as("v"),
        col("researcherB").as("n"),
        col("jointPublicationCount").as("w")
      )
      .union(
        edges.select(
          col("windowLabel"),
          col("researcherB").as("v"),
          col("researcherA").as("n"),
          col("jointPublicationCount").as("w")
        )
      )
    val verts = vertices
      .select(col("windowLabel"), col("researcherId").as("v"))
      .union(adj.select("windowLabel", "v"))
      .distinct()
      .persist(StorageLevel.MEMORY_AND_DISK)
    val labels = windows.map(_.label)
    val prop = propagate(spark, verts, wadj, labels, checkpointInterval, maxIterations)
    val iterations = prop.iterations
    val converged = prop.converged
    c("communities.iterationsRun") = prop.iterationsRun.toLong
    labels.foreach { w =>
      c(s"communities.$w.iterations") = iterations(w).toLong
      c(s"communities.$w.converged") = if (converged(w)) 1L else 0L
    }

    // ---- Connected split (O12 item 3): each connected part of a label group is one community.
    val (assignedRaw, splitIterations, parts) =
      split(spark, verts, prop.labels, adj, checkpointInterval, splitMaxIterations) match {
        case Left(m) =>
          Vector(adj, verts, prop.labels).foreach(_.unpersist(blocking = false))
          return Left(m)
        case Right(x) => x
      }
    val assigned = assignedRaw.persist(StorageLevel.MEMORY_AND_DISK)
    c("communities.splitIterations") = splitIterations.toLong
    // Bounded: one row per window (at most 5): label groups, groups split, parts of split groups.
    // Shuffles: the group by (windowLabel, lpaLabel), the group by windowLabel.
    val splitStats = assigned
      .groupBy("windowLabel", "lpaLabel")
      .agg(countDistinct(col("communityId")).as("parts"))
      .groupBy("windowLabel")
      .agg(
        count(lit(1)).as("labelGroups"),
        sum(when(col("parts") > 1L, 1L).otherwise(0L)).as("split"),
        sum(when(col("parts") > 1L, col("parts")).otherwise(0L)).as("splitParts")
      )
      .collect()
      .map(r => r.getString(0) -> r)
      .toMap
    val splitGroups = labels.map(w => w -> splitStats.get(w).fold(0L)(_.getAs[Long]("split"))).toMap
    labels.foreach { w =>
      val s = splitStats.get(w)
      c(s"communities.$w.labelGroups") = s.fold(0L)(_.getAs[Long]("labelGroups"))
      c(s"communities.$w.splitLabelGroups") = splitGroups(w)
      c(s"communities.$w.splitParts") = s.fold(0L)(_.getAs[Long]("splitParts"))
    }

    // Shuffles: the group by (windowLabel, communityId) (size); the join back on (windowLabel,
    // communityId); the incident edges grouped by (windowLabel, v). The community ID is the
    // smallest member of the connected part (job 4's propagation keeps the minimum label).
    val sizes = assigned
      .groupBy("windowLabel", "communityId")
      .agg(count(lit(1)).as("size"))
    val members = assigned
      .join(sizes, Seq("windowLabel", "communityId"))
      .select("windowLabel", "v", "communityId", "size")
      .repartition(p, col("windowLabel"), col("v"))
      .persist(StorageLevel.MEMORY_AND_DISK)
    val incidentEdges = ComponentsJob.incident(adj).persist(StorageLevel.MEMORY_AND_DISK)
    val fixed = Vector(ctx.erSnapshot, ctx.hadoopSnapshot)
    def edgeIdsOf(r: Row): Vector[String] =
      Option(r.getAs[scala.collection.Seq[String]]("edgeIds"))
        .map(_.toVector)
        .getOrElse(Vector.empty)

    // ---- Job 6: membership.
    val its = iterations
    val conv = converged
    val builtMembers: RDD[CommunityMembership] = members
      .join(incidentEdges, Seq("windowLabel", "v"), "left")
      .rdd
      .map { r =>
        val v = r.getAs[String]("v")
        val w = r.getAs[String]("windowLabel")
        CommunityMembership(
          researcherId = v,
          schemaVersion = SchemaVersions.Current,
          windowLabel = w,
          communityId = r.getAs[String]("communityId"),
          communitySize = r.getAs[Long]("size"),
          algorithm = Algorithm,
          iterations = its.getOrElse(w, 0),
          converged = conv.getOrElse(w, false),
          policyVersion = ctx.policyVersion,
          provenance = ctx.provenance(v +: edgeIdsOf(r), fixed)
        )
      }
    val memberChecked = OutputRows.check(
      spark,
      builtMembers,
      MembershipSchema,
      (m: CommunityMembership) => Validation.errors(m),
      membershipRow,
      (m: CommunityMembership, es: Vector[ValidationError]) =>
        OutputRows.invalidRecord(
          ctx,
          s"community membership of window ${m.windowLabel}",
          Seq(m.researcherId, m.communityId),
          es,
          m.provenance.sourceRecordIds,
          m.provenance.upstreamSnapshots
        )
    )
    val memberRows = memberChecked.rows.persist(StorageLevel.MEMORY_AND_DISK)

    // ---- Job 6: cross-community edges. Shuffles: two joins on (windowLabel, researcher), the
    // group by (windowLabel, communityA, communityB).
    val comm = members.select(col("windowLabel"), col("v"), col("communityId"))
    val crossAgg = edges
      .join(
        comm.select(col("windowLabel"), col("v").as("researcherA"), col("communityId").as("ca")),
        Seq("windowLabel", "researcherA")
      )
      .join(
        comm.select(col("windowLabel"), col("v").as("researcherB"), col("communityId").as("cb")),
        Seq("windowLabel", "researcherB")
      )
      .filter(col("ca") =!= col("cb"))
      .select(
        col("windowLabel"),
        least(col("ca"), col("cb")).as("communityA"),
        greatest(col("ca"), col("cb")).as("communityB"),
        col("jointPublicationCount"),
        col("edgeId")
      )
      .groupBy("windowLabel", "communityA", "communityB")
      .agg(
        sum(col("jointPublicationCount")).as("jointPublicationCount"),
        slice(sort_array(collect_list(col("edgeId"))), 1, ComponentsJob.ProvenanceEdgeCap)
          .as("edgeIds")
      )
    val builtCross: RDD[CrossCommunityEdge] = crossAgg.rdd.map { r =>
      val a = r.getAs[String]("communityA")
      val b = r.getAs[String]("communityB")
      CrossCommunityEdge(
        schemaVersion = SchemaVersions.Current,
        windowLabel = r.getAs[String]("windowLabel"),
        communityA = a,
        communityB = b,
        jointPublicationCount = r.getAs[Long]("jointPublicationCount"),
        policyVersion = ctx.policyVersion,
        provenance = ctx.provenance(Seq(a, b) ++ edgeIdsOf(r), fixed)
      )
    }
    val crossChecked = OutputRows.check(
      spark,
      builtCross,
      CrossEdgeSchema,
      (e: CrossCommunityEdge) => Validation.errors(e),
      crossEdgeRow,
      (e: CrossCommunityEdge, es: Vector[ValidationError]) =>
        OutputRows.invalidRecord(
          ctx,
          s"cross-community edge of window ${e.windowLabel}",
          Seq(e.communityA, e.communityB),
          es,
          e.provenance.sourceRecordIds,
          e.provenance.upstreamSnapshots
        )
    )
    val crossRows = crossChecked.rows.persist(StorageLevel.MEMORY_AND_DISK)

    // ---- Job 7: bridges. Shuffles: the join of the adjacency to the neighbours' communities on
    // (windowLabel, n), the group by (windowLabel, v, neighbour community), the left join to every
    // vertex on (windowLabel, v), the group by (windowLabel, v), the join to the incident edges.
    val perCommunity = adj
      .join(
        comm.select(col("windowLabel"), col("v").as("n"), col("communityId").as("cn")),
        Seq("windowLabel", "n")
      )
      .groupBy("windowLabel", "v", "cn")
      .agg(count(lit(1)).as("k"))
    val bridgeIn = comm
      .join(perCommunity, Seq("windowLabel", "v"), "left")
      .groupBy("windowLabel", "v", "communityId")
      .agg(sort_array(collect_list(struct(col("cn"), col("k")))).as("counts"))
      .join(incidentEdges, Seq("windowLabel", "v"), "left")
    val builtBridges: RDD[BridgeMetric] = bridgeIn.rdd.flatMap { r =>
      val v = r.getAs[String]("v")
      val w = r.getAs[String]("windowLabel")
      val own = r.getAs[String]("communityId")
      // One entry per distinct neighbour (a left join without a match gives a null struct).
      val neighbours = Option(r.getAs[scala.collection.Seq[Row]]("counts"))
        .map(_.toVector)
        .getOrElse(Vector.empty)
        .filter(x => x != null && !x.isNullAt(0))
        .flatMap(x => Vector.fill(x.getLong(1).toInt)(x.getString(0)))
      val values = BridgeMeasures.compute(own, neighbours)
      val params = Map(
        "communityAlgorithm" -> Algorithm,
        "communityIterations" -> its.getOrElse(w, 0).toString,
        "communityConverged" -> conv.getOrElse(w, false).toString,
        "communityMaxIterations" -> maxIterations.toString,
        "neighbourCounts" -> "unweighted-distinct"
      )
      val prov = ctx.provenance(Seq(v, own) ++ edgeIdsOf(r), fixed)
      BridgeMeasure.values.toVector.map(m =>
        BridgeMetric(
          researcherId = v,
          schemaVersion = SchemaVersions.Current,
          windowLabel = w,
          measure = m,
          value = values(m),
          parameters = params,
          definitionRef = DefinitionRef,
          policyVersion = ctx.policyVersion,
          provenance = prov
        )
      )
    }
    val bridgeChecked = OutputRows.check(
      spark,
      builtBridges,
      BridgeSchema,
      (b: BridgeMetric) => Validation.errors(b),
      bridgeRow,
      (b: BridgeMetric, es: Vector[ValidationError]) =>
        OutputRows.invalidRecord(
          ctx,
          s"bridge metric ${b.measure.wire} of window ${b.windowLabel}",
          Seq(b.researcherId),
          es,
          b.provenance.sourceRecordIds,
          b.provenance.upstreamSnapshots
        )
    )
    val bridgeRows = bridgeChecked.rows.persist(StorageLevel.MEMORY_AND_DISK)
    c("communities.invalidRecords") = memberChecked.invalid
    c("crossCommunityEdges.invalidRecords") = crossChecked.invalid
    c("bridges.invalidRecords") = bridgeChecked.invalid

    // Bounded: one row per window (at most 5).
    val stats = members
      .groupBy("windowLabel")
      .agg(
        count(lit(1)).as("researchers"),
        countDistinct(col("communityId")).as("communities"),
        max(col("size")).as("largest")
      )
      .collect()
      .map(r => r.getString(0) -> r)
      .toMap
    // Bounded: one row per window (at most 5).
    val crossCounts = crossRows
      .groupBy("windowLabel")
      .count()
      .collect()
      .map(r => r.getString(0) -> r.getLong(1))
      .toMap
    labels.foreach { w =>
      val s = stats.get(w)
      c(s"communities.$w.researchers") = s.fold(0L)(_.getAs[Long]("researchers"))
      c(s"communities.$w.communities") = s.fold(0L)(_.getAs[Long]("communities"))
      c(s"communities.$w.largest") = s.fold(0L)(_.getAs[Long]("largest"))
      c(s"communities.$w.crossCommunityEdges") = crossCounts.getOrElse(w, 0L)
    }

    val tables = labels.flatMap { w =>
      Vector(
        OutputTable(
          GraphLayout.Families.Metrics,
          GraphLayout.Types.Communities,
          memberRows.filter(col("windowLabel") === w),
          "researcherId",
          w
        ),
        OutputTable(
          GraphLayout.Families.Metrics,
          GraphLayout.Types.CrossCommunityEdges,
          crossRows.filter(col("windowLabel") === w),
          "communityA",
          w,
          Seq("communityB")
        ),
        OutputTable(
          GraphLayout.Families.Metrics,
          GraphLayout.Types.Bridges,
          bridgeRows.filter(col("windowLabel") === w),
          "researcherId",
          w,
          Seq("measure")
        )
      )
    }
    Right(
      CommunitiesOutput(
        tables,
        members.select(col("windowLabel"), col("v").as("researcherId"), col("communityId")),
        bridgeRows
          .filter(col("measure") === BridgeMeasure.ParticipationCoefficient.wire)
          .select(col("windowLabel"), col("researcherId"), col("value").as("participation")),
        memberChecked.violations ++ crossChecked.violations ++ bridgeChecked.violations,
        c.toMap,
        iterations,
        converged,
        splitGroups,
        Vector(
          adj,
          verts,
          prop.labels,
          parts,
          assigned,
          members,
          incidentEdges,
          memberRows,
          crossRows,
          bridgeRows
        )
      )
    )
  }
}
