package scholarchain.spark

import scala.jdk.CollectionConverters.*

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.expressions.Window
import org.apache.spark.sql.functions.{
  array,
  col,
  collect_list,
  concat,
  count,
  least,
  lit,
  min,
  row_number,
  sha2,
  sort_array,
  struct,
  sum,
  when
}
import org.apache.spark.sql.types.{ArrayType, DataType, DataTypes, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.{IdEncoding, IdentityAnchor, Pairs, StableIds}
import scholarchain.core.layout.GraphLayout
import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.{Validation, ValidationError}

/** One benchmark pair: a path from `source` to `target`. */
final case class BenchmarkPair(source: String, target: String)

/** One benchmark query: a pair answered in one window. */
final case class BenchmarkQuery(window: TimeWindow, pair: BenchmarkPair)

/** Parameters of job 5 (from the configuration; SPARK.md, "Job 5"). */
final case class PathParams(
    maxHops: Int,
    estimateMaxHops: Int,
    minComponentSize: Long,
    sampledSources: Int,
    seed: Long
)

/** The result of job 5. */
final case class PathsOutput(
    tables: Vector[OutputTable],
    violations: RDD[IntegrityViolation],
    counters: Map[String, Long],
    evidence: Vector[PathEvidence]
)

/**
 * Job 5: connectivity and path support (README :1296-1300; CONTRACTS.md §5.15 `PathEvidence`,
 * `PathLengthEstimate`, §3.5 `pe1:`; DP-6 job 5 strategy; work order S3). A component check first
 * (different components, self-pairs and unknown researchers need no search), then a bounded
 * multi-source breadth-first search over DataFrames, a parent-pointer path rebuild, and a sampled
 * path-length estimate per large component. The driver sees frontier counts and the bounded
 * benchmark results only. SPARK.md, "Job 5".
 */
object PathsJob {

  /** Tie-break rule of every path (the parent of a vertex is its smallest researcher ID). */
  val TieBreak: String = "smallest-parent-researcher-id"

  /** `shortestPathCount` cap. */
  val CountCap: Long = 1000000L

  /** Hops between checkpoints of the visited table. */
  val CheckpointHops: Int = 3

  /** A searched pair whose distances s to t and t to s differ (open code set; expected 0). */
  val PathDistanceAsymmetric: String = "PATH_DISTANCE_ASYMMETRIC"

  /** A FOUND path hop with no `COAUTHORED_WITH` edge in the window (open code set; expected 0). */
  val PathHopWithoutEdge: String = "PATH_HOP_WITHOUT_EDGE"

  /** Most lines of a benchmark-pairs file. */
  val MaxBenchmarkPairs: Int = 10000

  /**
   * Most bytes of a benchmark-pairs file, checked before the file is read on the driver (review
   * R-P11-1A F3): 8 MiB. A pair line is two researcher IDs (each well under 200 bytes), so 10,000
   * pair lines plus comments and blank lines fit with a wide margin, while a multi-GB file is
   * refused before any byte reaches driver memory.
   */
  val MaxBenchmarkBytes: Long = 8L * 1024 * 1024

  /**
   * The researcher ID used for the default "unknown researcher" query: a syntactically valid `sr1:`
   * ID anchored on a mention of a source record that does not exist.
   */
  val UnknownResearcher: String =
    (for {
      m <- StableIds.authorMention(SourceType.Dblp, "scholarchain/benchmark/unknown-researcher", 1)
      r <- StableIds.scholarChainResearcher(IdentityAnchor.Mention(m))
    } yield r).fold(m => throw new IllegalStateException(m), identity)

  private val S = DataTypes.StringType
  private val I = DataTypes.IntegerType
  private val L = DataTypes.LongType
  private val D = DataTypes.DoubleType
  private val B = DataTypes.BooleanType
  private def sf(n: String, t: DataType, nullable: Boolean = false) = StructField(n, t, nullable)
  private def arr(t: DataType): ArrayType = ArrayType(t, false)

  val PathEvidenceSchema: StructType = StructType(
    Array(
      sf("pathId", S),
      sf("schemaVersion", I),
      sf("windowLabel", S),
      sf("sourceResearcherId", S),
      sf("targetResearcherId", S),
      sf("status", S),
      sf("hops", I, nullable = true),
      sf("researcherIds", arr(S)),
      sf("edgeIds", arr(S)),
      sf("shortestPathCount", L, nullable = true),
      sf("maxHops", I),
      sf("tieBreak", S),
      sf("policyVersion", S),
      sf("provenance", OutputRows.ProvenanceType)
    )
  )

  val HopCountType: StructType = StructType(Array(sf("hops", I), sf("pairs", L)))

  val EstimateSchema: StructType = StructType(
    Array(
      sf("windowLabel", S),
      sf("schemaVersion", I),
      sf("componentId", S),
      sf("componentSize", L),
      sf("sampledSources", L),
      sf("seed", L),
      sf("maxHops", I),
      sf("averagePathLength", D, nullable = true),
      sf("effectiveDiameter90", D, nullable = true),
      sf("hopHistogram", arr(HopCountType)),
      sf("truncated", B),
      sf("policyVersion", S),
      sf("provenance", OutputRows.ProvenanceType)
    )
  )

  def pathRow(e: PathEvidence): Row =
    Row(
      e.pathId,
      e.schemaVersion,
      e.windowLabel,
      e.sourceResearcherId,
      e.targetResearcherId,
      e.status.wire,
      e.hops.map(Int.box).orNull,
      e.researcherIds,
      e.edgeIds,
      e.shortestPathCount.map(Long.box).orNull,
      e.maxHops,
      e.tieBreak,
      e.policyVersion,
      OutputRows.provenanceRow(e.provenance)
    )

  def estimateRow(e: PathLengthEstimate): Row =
    Row(
      e.windowLabel,
      e.schemaVersion,
      e.componentId,
      e.componentSize,
      e.sampledSources,
      e.seed,
      e.maxHops,
      e.averagePathLength.map(Double.box).orNull,
      e.effectiveDiameter90.map(Double.box).orNull,
      e.hopHistogram.map(h => Row(h.hops, h.pairs)),
      e.truncated,
      e.policyVersion,
      OutputRows.provenanceRow(e.provenance)
    )

  private def partitions(spark: SparkSession): Int =
    spark.conf.get("spark.sql.shuffle.partitions").toInt

  // ---------------------------------------------------------------------------------------------
  // Multi-source breadth-first search.
  // ---------------------------------------------------------------------------------------------

  /**
   * The search result: `visited` (`windowLabel`, `source`, `v`, `hops`, `parent`, `cnt`), the
   * sources whose frontier was still non-empty at the hop cap (`windowLabel`, `source`), the hops
   * run and the frontier size after each hop.
   */
  final case class Search(
      visited: DataFrame,
      truncated: DataFrame,
      hopsRun: Int,
      frontierSizes: Vector[Long],
      held: Vector[DataFrame] = Vector.empty
  ) {

    /**
     * Unpersists the frames the search still holds (the adjacency list, the last hop's visited,
     * next and frontier tables, and the truncated sources). Call once the results are consumed
     * (review R-S3 F1).
     */
    def release(): Unit = held.foreach(_.unpersist(blocking = false))
  }

  /**
   * Bounded multi-source breadth-first search. `links` (`windowLabel`, `v`, `n`), both directions;
   * `sources` (`windowLabel`, `source`); `targets` (`windowLabel`, `source`, `target`) when the
   * search of a source may stop once its targets are reached. Each hop: the frontier joined to the
   * adjacency list, minus the vertices already visited from that source, grouped by (source,
   * vertex): parent = the smallest researcher ID, count = the sum over the parents, capped at
   * [[CountCap]]. A source stops when all its targets are reached, at `maxHops`, or when its
   * frontier is empty. The driver sees only frontier counts.
   *
   * Cache (review R-S3 F1): once a hop's new visited and frontier tables are materialized, the
   * previous hop's visited, next and frontier tables are unpersisted, so at most the adjacency list
   * and one hop's tables are cached at any time; the caller releases those with [[Search.release]].
   */
  def search(
      spark: SparkSession,
      links: DataFrame,
      sources: DataFrame,
      targets: Option[DataFrame],
      maxHops: Int
  ): Search = {
    val p = partitions(spark)
    val adj = links
      .select(col("windowLabel"), col("v").as("from"), col("n"))
      .repartition(p, col("windowLabel"), col("from"))
      .persist(StorageLevel.MEMORY_AND_DISK)
    var visited = sources
      .select(
        col("windowLabel"),
        col("source"),
        col("source").as("v"),
        lit(0).as("hops"),
        lit(null).cast(S).as("parent"),
        lit(1L).as("cnt")
      )
      .distinct()
      .repartition(p, col("windowLabel"), col("v"))
      .persist(StorageLevel.MEMORY_AND_DISK)
    var frontier: DataFrame = visited
    var next: DataFrame = visited
    // Bounded: a scalar.
    var size = frontier.count()
    val sizes = Vector.newBuilder[Long]
    var h = 0
    while (size > 0 && h < maxHops) {
      h += 1
      // Shuffles: the join on (windowLabel, from), the anti join on (windowLabel, source, v), the
      // group by (windowLabel, source, v).
      val hop = h
      val step = frontier
        .select(col("windowLabel"), col("source"), col("v").as("from"), col("cnt"))
        .join(adj, Seq("windowLabel", "from"))
        .select(col("windowLabel"), col("source"), col("n").as("v"), col("from"), col("cnt"))
        .join(
          visited.select("windowLabel", "source", "v"),
          Seq("windowLabel", "source", "v"),
          "left_anti"
        )
        .groupBy("windowLabel", "source", "v")
        .agg(min(col("from")).as("parent"), least(sum(col("cnt")), lit(CountCap)).as("cnt"))
        .select(
          col("windowLabel"),
          col("source"),
          col("v"),
          lit(hop).as("hops"),
          col("parent"),
          col("cnt")
        )
        .repartition(p, col("windowLabel"), col("v"))
      val nextHop = ComponentsJob.cut(spark, step, checkpoint = false)
      val union = visited.union(nextHop).repartition(p, col("windowLabel"), col("v"))
      val checkpointed = hop % CheckpointHops == 0
      val nextVisited = ComponentsJob.cut(spark, union, checkpointed)
      // Bounded: a scalar. Materializes the new visited table (and this hop's frontier rows)
      // before the previous hop's tables are released; an eager checkpoint already did.
      if (!checkpointed) nextVisited.count()
      // A source whose targets are all reached stops expanding.
      val nextFrontier = targets.fold(nextHop) { t =>
        val open = t
          .join(
            nextVisited.select(col("windowLabel"), col("source"), col("v").as("target")),
            Seq("windowLabel", "source", "target"),
            "left_anti"
          )
          .select("windowLabel", "source")
          .distinct()
        ComponentsJob.cut(
          spark,
          nextHop.join(open, Seq("windowLabel", "source"), "left_semi"),
          checkpoint = false
        )
      }
      // Bounded: a scalar.
      size = nextFrontier.count()
      sizes += size
      // Review R-S3 F1: the previous hop's tables are no longer read.
      Seq(visited, next, frontier).foreach(_.unpersist(blocking = false))
      visited = nextVisited
      next = nextHop
      frontier = nextFrontier
    }
    val truncated =
      if (size > 0) {
        val t = ComponentsJob.cut(
          spark,
          frontier.select("windowLabel", "source").distinct(),
          checkpoint = false
        )
        // Bounded: a scalar (at most one row per source); materializes the small table so that it
        // survives the release of the frontier.
        t.count()
        t
      } else
        spark.createDataFrame(
          java.util.List.of[Row](),
          StructType(Array(sf("windowLabel", S), sf("source", S)))
        )
    Search(visited, truncated, h, sizes.result(), Vector(adj, visited, next, frontier, truncated))
  }

  // ---------------------------------------------------------------------------------------------
  // Benchmark pairs.
  // ---------------------------------------------------------------------------------------------

  /**
   * Parses a benchmark-pairs file: one pair per line, `<source researcher ID> <target researcher
   * ID>` separated by white space; blank lines and lines starting with `#` are ignored. Left with
   * every problem (an invalid ID, a malformed line, too many lines, more than `maxSources` distinct
   * sources).
   */
  def parsePairs(text: String, maxSources: Int): Either[Vector[String], Vector[BenchmarkPair]] = {
    val lines = text.linesIterator.zipWithIndex
      .map((l, i) => (l.strip(), i + 1))
      .filter((l, _) => l.nonEmpty && !l.startsWith("#"))
      .toVector
    val errs = Vector.newBuilder[String]
    if (lines.size > MaxBenchmarkPairs)
      errs += s"benchmark pairs: ${lines.size} pairs exceed the limit of $MaxBenchmarkPairs"
    val pairs = lines.flatMap { (l, n) =>
      l.split("\\s+").toVector match {
        case Vector(s, t) =>
          val bad =
            Seq(s, t).filter(x => StableIds.validateAny(StableIds.ResearcherKinds, x).isLeft)
          if (bad.isEmpty) Vector(BenchmarkPair(s, t))
          else {
            errs += s"benchmark pairs line $n: not a researcher ID: ${bad.mkString(", ")}"
            Vector.empty
          }
        case _ =>
          errs += s"benchmark pairs line $n: expected two researcher IDs"
          Vector.empty
      }
    }
    val sources = pairs.map(_.source).distinct.size
    if (sources > maxSources)
      errs += s"benchmark pairs: $sources distinct sources exceed paths.max-sources ($maxSources)"
    val es = errs.result()
    if (es.isEmpty) Right(pairs.distinct) else Left(es)
  }

  /** Every pair of a benchmark-pairs file, answered in every window of the run. */
  def everyWindow(
      windows: Vector[TimeWindow],
      pairs: Vector[BenchmarkPair]
  ): Vector[BenchmarkQuery] =
    for {
      w <- windows
      p <- pairs
    } yield BenchmarkQuery(w, p)

  /** Default-benchmark researchers per window: top researchers and other components. */
  private val TopPerWindow = 5
  private val OtherComponentsPerWindow = 3

  /**
   * The deterministic default benchmark (DP-6, chosen per window by orchestrator ruling O10). For
   * each window, in run order: the top 5 researchers by that window's W_r (ties by smallest ID)
   * inside that window's largest component, all pairs (i < j, in rank order); 3 pairs from the
   * window's top researcher to the window's 3 largest other components (by size, then smallest ID),
   * named by their component ID; 1 self-pair (the top researcher); 1 unknown researcher
   * ([[UnknownResearcher]] to the top researcher). Each window's queries are answered in that
   * window only. A window with no researcher gets no query. A window whose sources would take the
   * run above `maxSources` distinct sources is skipped whole (returned in the second element).
   *
   * @param metrics
   *   every window's partial metrics (`windowLabel`, `researcherId`, `weightedDegree`)
   * @param membership
   *   every window's component membership (`windowLabel`, `researcherId`, `componentId`,
   *   `componentSize`, `isLargest`)
   */
  def defaultQueries(
      metrics: DataFrame,
      membership: DataFrame,
      windows: Vector[TimeWindow],
      maxSources: Int
  ): (Vector[BenchmarkQuery], Vector[String]) = {
    val topRank = Window
      .partitionBy("windowLabel")
      .orderBy(col("weightedDegree").desc, col("researcherId").asc)
    // Bounded: at most 5 rows per window (at most 5 windows).
    val top = metrics
      .select("windowLabel", "researcherId", "weightedDegree")
      .join(
        membership.filter(col("isLargest")).select("windowLabel", "researcherId"),
        Seq("windowLabel", "researcherId")
      )
      .withColumn("rank", row_number().over(topRank))
      .filter(col("rank") <= TopPerWindow)
      .select("windowLabel", "rank", "researcherId")
      .collect()
      .map(r => (r.getString(0), r.getInt(1), r.getString(2)))
      .toVector
      .sortBy((w, k, _) => (w, k))
      .groupMap(_._1)(_._3)
    val otherRank = Window
      .partitionBy("windowLabel")
      .orderBy(col("componentSize").desc, col("componentId").asc)
    // Bounded: at most 3 rows per window.
    val others = membership
      .filter(!col("isLargest"))
      .select("windowLabel", "componentId", "componentSize")
      .distinct()
      .withColumn("rank", row_number().over(otherRank))
      .filter(col("rank") <= OtherComponentsPerWindow)
      .select("windowLabel", "rank", "componentId")
      .collect()
      .map(r => (r.getString(0), r.getInt(1), r.getString(2)))
      .toVector
      .sortBy((w, k, _) => (w, k))
      .groupMap(_._1)(_._3)
    val sources = scala.collection.mutable.LinkedHashSet.empty[String]
    val skipped = Vector.newBuilder[String]
    val queries = windows.flatMap { w =>
      val ts = top.getOrElse(w.label, Vector.empty)
      val qs = ts.headOption.fold(Vector.empty[BenchmarkPair]) { t =>
        val all = for {
          i <- ts.indices.toVector
          j <- (i + 1) until ts.size
        } yield BenchmarkPair(ts(i), ts(j))
        all ++ others.getOrElse(w.label, Vector.empty).map(o => BenchmarkPair(t, o)) ++
          Vector(BenchmarkPair(t, t), BenchmarkPair(UnknownResearcher, t))
      }
      val added = qs.map(_.source).toSet -- sources
      if (sources.size + added.size > maxSources) {
        skipped += w.label
        Vector.empty
      } else {
        sources ++= qs.map(_.source)
        qs.map(BenchmarkQuery(w, _))
      }
    }
    (queries, skipped.result())
  }

  // ---------------------------------------------------------------------------------------------
  // Path evidence.
  // ---------------------------------------------------------------------------------------------

  /** The outcome of one (window, pair) query before the record is built. */
  final case class Outcome(
      window: TimeWindow,
      pair: BenchmarkPair,
      status: PathStatus,
      researcherIds: Vector[String],
      edgeIds: Vector[String],
      count: Option[Long],
      componentIds: Vector[String]
  )

  /** Builds the core record of one outcome (`pe1:` by core `StableIds.pathEvidence`). */
  def evidence(ctx: RunContext, maxHops: Int, o: Outcome): PathEvidence = {
    val hops = o.status match {
      case PathStatus.Found => Some(o.researcherIds.size - 1)
      case PathStatus.SameResearcher => Some(0)
      case _ => None
    }
    val cited =
      (Seq(o.pair.source, o.pair.target) ++ o.researcherIds ++ o.edgeIds ++ o.componentIds)
        .filter(i => StableIds.kindOf(i).isDefined)
    PathEvidence(
      pathId = StableIds
        .pathEvidence(
          o.window.startYear,
          o.window.endYear,
          ctx.policyVersion,
          maxHops,
          o.pair.source,
          o.pair.target,
          o.status,
          o.researcherIds
        )
        .getOrElse(""),
      schemaVersion = SchemaVersions.Current,
      windowLabel = o.window.label,
      sourceResearcherId = o.pair.source,
      targetResearcherId = o.pair.target,
      status = o.status,
      hops = hops,
      researcherIds = o.researcherIds,
      edgeIds = o.edgeIds,
      shortestPathCount = o.count,
      maxHops = maxHops,
      tieBreak = TieBreak,
      policyVersion = ctx.policyVersion,
      provenance = ctx.provenance(cited, Vector(ctx.erSnapshot, ctx.hadoopSnapshot))
    )
  }

  /**
   * Distance symmetry on the sample of searched pairs whose reverse was also searched: the (window,
   * source, target) triples whose hop count differs from the reverse one's.
   */
  def asymmetries(
      distances: Map[(String, String, String), Option[Int]]
  ): Vector[(String, String, String)] =
    distances.toVector
      .collect {
        case ((w, s, t), d) if IdEncoding.compareUtf8(s, t) < 0 && distances.contains((w, t, s)) =>
          (w, s, t, d, distances((w, t, s)))
      }
      .filter((_, _, _, a, b) => a != b)
      .map((w, s, t, _, _) => (w, s, t))
      .sortBy((w, s, t) => (w, s, t))

  /** Hops of a FOUND path with no edge ID: the (a, b) researcher pairs without an edge. */
  def hopsWithoutEdge(
      researcherIds: Vector[String],
      edgeOf: Map[(String, String), String]
  ): Vector[(String, String)] =
    researcherIds
      .zip(researcherIds.drop(1))
      .map((a, b) => Pairs.canonical(a, b).getOrElse((a, b)))
      .filterNot(edgeOf.contains)

  private def violation(
      ctx: RunContext,
      code: String,
      label: String,
      ids: Seq[String],
      detail: String
  ): IntegrityViolation =
    IntegrityViolation(
      code = code,
      schemaVersion = SchemaVersions.Current,
      windowLabel = label,
      entityIds = IdEncoding.sortedDistinct(ids),
      detail = detail,
      policyVersion = ctx.policyVersion,
      provenance = ctx.provenance(ids, Vector(ctx.erSnapshot, ctx.hadoopSnapshot))
    )

  /**
   * `PATH_DISTANCE_ASYMMETRIC` violations of the symmetry sample (one per asymmetric (window,
   * source, target) with source < target byte-wise), and the number of pairs checked.
   */
  def asymmetryViolations(
      ctx: RunContext,
      distances: Map[(String, String, String), Option[Int]]
  ): (Vector[IntegrityViolation], Long) = {
    val vs = asymmetries(distances).map { (w, s, t) =>
      violation(
        ctx,
        PathDistanceAsymmetric,
        w,
        Seq(s, t),
        s"distance $s to $t in $w (${distances((w, s, t)).fold("none")(_.toString)}) differs " +
          s"from $t to $s (${distances((w, t, s)).fold("none")(_.toString)})"
      )
    }
    val checked = distances.keys
      .count((w, s, t) => IdEncoding.compareUtf8(s, t) < 0 && distances.contains((w, t, s)))
      .toLong
    (vs, checked)
  }

  /**
   * Answers the benchmark queries, each in its window. `links` (`windowLabel`, `v`, `n`, `edgeId`)
   * both directions; `edges` (`windowLabel`, `researcherA`, `researcherB`, `edgeId`); `membership`
   * (`windowLabel`, `researcherId`, `componentId`); `windows` the run's windows (for the per-window
   * status counters).
   */
  def benchmark(
      spark: SparkSession,
      ctx: RunContext,
      links: DataFrame,
      edges: DataFrame,
      membership: DataFrame,
      windows: Vector[TimeWindow],
      queries: Vector[BenchmarkQuery],
      maxHops: Int
  ): (Vector[PathEvidence], Vector[IntegrityViolation], Map[String, Long]) = {
    val c = scala.collection.mutable.LinkedHashMap.empty[String, Long]
    val ids = queries.flatMap(q => Seq(q.pair.source, q.pair.target)).distinct
    // Bounded: one row per (window, benchmark researcher), at most 2 x pairs x windows.
    val compOf: Map[(String, String), String] =
      if (ids.isEmpty) Map.empty
      else
        membership
          .filter(col("researcherId").isin(ids*))
          .select("windowLabel", "researcherId", "componentId")
          .collect()
          .map(r => (r.getString(0), r.getString(1)) -> r.getString(2))
          .toMap
    val classified = queries.map { q =>
      val w = q.window
      val p = q.pair
      val cs = compOf.get((w.label, p.source))
      val ct = compOf.get((w.label, p.target))
      val status =
        if (cs.isEmpty || ct.isEmpty) Some(PathStatus.UnknownResearcher)
        else if (p.source == p.target) Some(PathStatus.SameResearcher)
        else if (cs != ct) Some(PathStatus.NoPathDifferentComponent)
        else None
      (w, p, status, (cs.toVector ++ ct.toVector).distinct)
    }
    val searched = classified.collect { case (w, p, None, _) => (w.label, p.source, p.target) }
    val sourceSet = searched.map((w, s, _) => (w, s)).toSet
    val searchedSet = searched.toSet
    // The symmetry sample: a reverse query is added when its source is already searched.
    val reverse = searched.collect {
      case (w, s, t) if sourceSet.contains((w, t)) && !searchedSet.contains((w, t, s)) => (w, t, s)
    }
    val all = (searched ++ reverse).distinct
    val tschema = StructType(Array(sf("windowLabel", S), sf("source", S), sf("target", S)))
    val found: Map[(String, String, String), (Int, Long, Vector[String])] =
      if (all.isEmpty) Map.empty
      else {
        val targets = spark.createDataFrame(all.map((w, s, t) => Row(w, s, t)).asJava, tschema)
        val res = search(
          spark,
          links,
          targets.select("windowLabel", "source").distinct(),
          Some(targets),
          maxHops
        )
        c("paths.hopsRun") = res.hopsRun.toLong
        // Path rebuild: at most maxHops joins over at most |queries| rows.
        var paths = targets
          .join(
            res.visited.select(
              col("windowLabel"),
              col("source"),
              col("v").as("target"),
              col("hops"),
              col("cnt")
            ),
            Seq("windowLabel", "source", "target")
          )
          .select(
            col("windowLabel"),
            col("source"),
            col("target"),
            col("hops"),
            col("cnt"),
            col("target").as("cur"),
            array(col("target")).as("ids")
          )
        val parents = res.visited.select(
          col("windowLabel"),
          col("source"),
          col("v").as("cur"),
          col("parent").as("par")
        )
        (1 to maxHops).foreach { _ =>
          paths = paths
            .join(parents, Seq("windowLabel", "source", "cur"), "left")
            .select(
              col("windowLabel"),
              col("source"),
              col("target"),
              col("hops"),
              col("cnt"),
              when(col("par").isNotNull, col("par")).otherwise(col("cur")).as("cur"),
              when(col("par").isNotNull, concat(array(col("par")), col("ids")))
                .otherwise(col("ids"))
                .as("ids")
            )
        }
        // Bounded: one row per answered query (at most |queries|).
        val rebuilt = paths
          .collect()
          .map(r =>
            (r.getString(0), r.getString(1), r.getString(2)) -> (
              r.getInt(3),
              r.getLong(4),
              r.getAs[scala.collection.Seq[String]](6).toVector
            )
          )
          .toMap
        res.release()
        rebuilt
      }
    // Edge IDs of the hops of every found path (only ge1: COAUTHORED_WITH edges of the window).
    val hopKeys = found.toVector.flatMap { case ((w, _, _), (_, _, rs)) =>
      rs.zip(rs.drop(1))
        .map((a, b) => Pairs.canonical(a, b).fold(_ => (w, a, b), x => (w, x._1, x._2)))
    }.distinct
    val edgeOf: Map[(String, String, String), String] =
      if (hopKeys.isEmpty) Map.empty
      else {
        val ks = spark.createDataFrame(
          hopKeys.map((w, a, b) => Row(w, a, b)).asJava,
          StructType(Array(sf("windowLabel", S), sf("researcherA", S), sf("researcherB", S)))
        )
        // Bounded: at most one row per hop key (|queries| x maxHops).
        edges
          .join(ks, Seq("windowLabel", "researcherA", "researcherB"), "left_semi")
          .select("windowLabel", "researcherA", "researcherB", "edgeId")
          .collect()
          .map(r => (r.getString(0), r.getString(1), r.getString(2)) -> r.getString(3))
          .toMap
      }
    // Review R-S3 F3: the hop edges grouped by window once.
    val edgesByWindow: Map[String, Map[(String, String), String]] =
      edgeOf.toVector.groupMap(_._1._1)((k, e) => (k._2, k._3) -> e).view.mapValues(_.toMap).toMap
    val violations = Vector.newBuilder[IntegrityViolation]
    val outcomes = classified.map { (w, p, status, comps) =>
      status match {
        case Some(PathStatus.SameResearcher) =>
          Outcome(w, p, PathStatus.SameResearcher, Vector(p.source), Vector.empty, Some(1L), comps)
        case Some(s) => Outcome(w, p, s, Vector.empty, Vector.empty, None, comps)
        case None =>
          found.get((w.label, p.source, p.target)) match {
            case None =>
              Outcome(w, p, PathStatus.NotFoundWithinH, Vector.empty, Vector.empty, None, comps)
            case Some((_, cnt, rs)) =>
              val local = edgesByWindow.getOrElse(w.label, Map.empty)
              val missing = hopsWithoutEdge(rs, local)
              missing.foreach((a, b) =>
                violations += violation(
                  ctx,
                  PathHopWithoutEdge,
                  w.label,
                  Seq(a, b),
                  s"path ${p.source} to ${p.target} in ${w.label}: hop $a - $b has no " +
                    "COAUTHORED_WITH edge in the window"
                )
              )
              val es = rs
                .zip(rs.drop(1))
                .flatMap((a, b) => Pairs.canonical(a, b).toOption.flatMap(local.get))
              Outcome(w, p, PathStatus.Found, rs, es, Some(cnt), comps)
          }
      }
    }
    val distances = all.map(k => k -> found.get(k).map(_._1)).toMap
    val (asymmetric, checked) = asymmetryViolations(ctx, distances)
    violations ++= asymmetric
    c("paths.symmetryChecked") = checked
    val records = outcomes.map(evidence(ctx, maxHops, _))
    windows.foreach { w =>
      PathStatus.values.foreach(s =>
        c(s"paths.${w.label}.${s.wire}") =
          records.count(e => e.windowLabel == w.label && e.status == s).toLong
      )
    }
    (records, violations.result(), c.toMap)
  }

  // ---------------------------------------------------------------------------------------------
  // Path-length estimate.
  // ---------------------------------------------------------------------------------------------

  /**
   * The estimate of one component from its hop histogram (`hops` -> `pairs`, hops >= 1): average =
   * Σ h·n_h / Σ n_h; effective diameter = the smallest h whose cumulative share is >= 0.9 (compared
   * exactly as 10·cumulative >= 9·total). Both are None for an empty histogram.
   */
  def estimate(
      ctx: RunContext,
      label: String,
      componentId: String,
      componentSize: Long,
      sampled: Vector[String],
      params: PathParams,
      histogram: Vector[HopCount],
      truncated: Boolean
  ): PathLengthEstimate = {
    val hist = histogram.sortBy(_.hops)
    val total = hist.map(_.pairs).sum
    val avg = Option.when(total > 0)(hist.map(h => h.hops.toDouble * h.pairs).sum / total.toDouble)
    val diameter = Option.when(total > 0) {
      val cum = hist.scanLeft(0L)(_ + _.pairs).drop(1)
      hist.zip(cum).find((_, c) => 10L * c >= 9L * total).map(_._1.hops.toDouble).get
    }
    PathLengthEstimate(
      windowLabel = label,
      schemaVersion = SchemaVersions.Current,
      componentId = componentId,
      componentSize = componentSize,
      sampledSources = sampled.size.toLong,
      seed = params.seed,
      maxHops = params.estimateMaxHops,
      averagePathLength = avg,
      effectiveDiameter90 = diameter,
      hopHistogram = hist,
      truncated = truncated,
      policyVersion = ctx.policyVersion,
      provenance =
        ctx.provenance(componentId +: sampled, Vector(ctx.erSnapshot, ctx.hadoopSnapshot))
    )
  }

  /**
   * Sampled path-length estimates: for each component of each window with at least
   * `minComponentSize` members, the `sampledSources` members with the smallest sha256(seed +
   * researcherId) (ties by ID), searched with `estimateMaxHops`.
   */
  def estimates(
      spark: SparkSession,
      ctx: RunContext,
      links: DataFrame,
      membership: DataFrame,
      params: PathParams
  ): (RDD[PathLengthEstimate], Map[String, Long], () => Unit) = {
    val c = scala.collection.mutable.LinkedHashMap.empty[String, Long]
    val big = membership.filter(col("componentSize") >= params.minComponentSize)
    val rank = Window
      .partitionBy("windowLabel", "componentId")
      .orderBy(
        sha2(concat(lit(params.seed.toString), col("researcherId")), 256).asc,
        col("researcherId").asc
      )
    val sampled = big
      .withColumn("rank", row_number().over(rank))
      .filter(col("rank") <= params.sampledSources)
      .select(col("windowLabel"), col("researcherId").as("source"), col("componentId"))
      .persist(StorageLevel.MEMORY_AND_DISK)
    val res =
      search(spark, links, sampled.select("windowLabel", "source"), None, params.estimateMaxHops)
    c("pathLength.hopsRun") = res.hopsRun.toLong
    // Shuffles: the join of visited to the sampled sources, the group by (window, component,
    // hops), the group by (window, component), joins on (windowLabel, componentId).
    val hist = res.visited
      .filter(col("hops") >= 1)
      .join(sampled, Seq("windowLabel", "source"))
      .groupBy("windowLabel", "componentId", "hops")
      .agg(count(lit(1)).as("pairs"))
      .groupBy("windowLabel", "componentId")
      .agg(sort_array(collect_list(struct(col("hops"), col("pairs")))).as("hist"))
    val srcs = sampled
      .groupBy("windowLabel", "componentId")
      .agg(sort_array(collect_list(col("source"))).as("sources"))
    val trunc = res.truncated
      .join(sampled, Seq("windowLabel", "source"))
      .select("windowLabel", "componentId")
      .distinct()
      .withColumn("truncated", lit(true))
    val comps = big
      .select("windowLabel", "componentId", "componentSize")
      .distinct()
      .join(srcs, Seq("windowLabel", "componentId"), "left")
      .join(hist, Seq("windowLabel", "componentId"), "left")
      .join(trunc, Seq("windowLabel", "componentId"), "left")
    val pp = params
    val built = comps.rdd.map { r =>
      def strs(n: String) =
        Option(r.getAs[scala.collection.Seq[String]](n)).map(_.toVector).getOrElse(Vector.empty)
      val h = Option(r.getAs[scala.collection.Seq[Row]]("hist"))
        .map(_.toVector)
        .getOrElse(Vector.empty)
        .map(x => HopCount(x.getInt(0), x.getLong(1)))
      estimate(
        ctx,
        r.getAs[String]("windowLabel"),
        r.getAs[String]("componentId"),
        r.getAs[Long]("componentSize"),
        strs("sources"),
        pp,
        h,
        Option(r.get(r.fieldIndex("truncated"))).isDefined
      )
    }
    // The caller releases the search frames and the sample once `built` is materialized (F1).
    (
      built,
      c.toMap,
      () => {
        res.release()
        sampled.unpersist(blocking = false)
      }
    )
  }

  /** Runs job 5: the benchmark path evidence and the sampled estimates of every window. */
  def run(
      spark: SparkSession,
      ctx: RunContext,
      edges: DataFrame,
      membership: DataFrame,
      windows: Vector[TimeWindow],
      queries: Vector[BenchmarkQuery],
      params: PathParams
  ): PathsOutput = {
    val links = ComponentsJob
      .adjacency(edges)
      .persist(StorageLevel.MEMORY_AND_DISK)
    val (records, extra, c1) =
      benchmark(spark, ctx, links, edges, membership, windows, queries, params.maxHops)
    val pathChecked = OutputRows.check(
      spark,
      spark.sparkContext.parallelize(records, 1),
      PathEvidenceSchema,
      (e: PathEvidence) => Validation.errors(e),
      pathRow,
      (e: PathEvidence, es: Vector[ValidationError]) =>
        OutputRows.invalidRecord(
          ctx,
          s"path evidence of window ${e.windowLabel}",
          Seq(e.pathId, e.sourceResearcherId, e.targetResearcherId),
          es,
          e.provenance.sourceRecordIds,
          e.provenance.upstreamSnapshots
        )
    )
    val (built, c2, releaseEstimates) = estimates(spark, ctx, links, membership, params)
    val estChecked = OutputRows.check(
      spark,
      built,
      EstimateSchema,
      (e: PathLengthEstimate) => Validation.errors(e),
      estimateRow,
      (e: PathLengthEstimate, es: Vector[ValidationError]) =>
        OutputRows.invalidRecord(
          ctx,
          s"path-length estimate of window ${e.windowLabel}",
          Seq(e.componentId),
          es,
          e.provenance.sourceRecordIds,
          e.provenance.upstreamSnapshots
        )
    )
    // `OutputRows.check` materialized the checked estimates, so the search frames are released.
    releaseEstimates()
    links.unpersist(blocking = false)
    val estRows = estChecked.rows.persist(StorageLevel.MEMORY_AND_DISK)
    val c = scala.collection.mutable.LinkedHashMap.empty[String, Long]
    c ++= c1
    c ++= c2
    c("paths.invalidRecords") = pathChecked.invalid
    c("pathLength.invalidRecords") = estChecked.invalid
    c("paths.benchmarkQueries") = queries.size.toLong
    c("paths.benchmarkPairs") = queries.map(_.pair).distinct.size.toLong
    windows.foreach { w =>
      // Bounded: scalars.
      c(s"pathLength.${w.label}.components") =
        estRows.filter(col("windowLabel") === w.label).count()
      c(s"pathLength.${w.label}.truncated") =
        estRows.filter(col("windowLabel") === w.label && col("truncated")).count()
    }
    val tables = windows.flatMap { w =>
      Vector(
        OutputTable(
          GraphLayout.Families.PathEvidence,
          GraphLayout.Families.PathEvidence,
          pathChecked.rows.filter(col("windowLabel") === w.label),
          "pathId",
          w.label
        ),
        OutputTable(
          GraphLayout.Families.Metrics,
          GraphLayout.Types.PathLength,
          estRows.filter(col("windowLabel") === w.label),
          "componentId",
          w.label
        )
      )
    }
    PathsOutput(
      tables,
      spark.sparkContext.parallelize(extra, 1) ++ pathChecked.violations ++ estChecked.violations,
      c.toMap,
      records
    )
  }
}
