package scholarchain.spark

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.functions.{col, count, lit, sum, when}
import org.apache.spark.sql.types.{DataType, DataTypes, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.storage.StorageLevel

import scholarchain.core.layout.GraphLayout
import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.{Validation, ValidationError}

/**
 * Job 9's tables, violations and counters. `release` unpersists the frames the job cached (review
 * R-S5 finding 6); call it after the tables are written.
 */
final case class TemporalOutput(
    tables: Vector[OutputTable],
    violations: RDD[IntegrityViolation],
    counters: Map[String, Long],
    release: () => Unit = () => ()
)

/**
 * Job 9: temporal analysis (README :1315-1318; CONTRACTS.md §5.13, §5.15 `TemporalChange`; work
 * order S5). Compares only consecutive comparison windows (`w<min>-2015` → `w2016-2020` →
 * `w2021-<max>`), which share one inclusion rule. For every researcher present in either window of
 * a pair (a full outer join of the two windows' final `ResearcherMetricsV2` rows on
 * `researcherId`), one core `TemporalChange` per measure core accepts
 * (`GraphValidators.TemporalMetrics`); a value absent in one window is null and so is the delta.
 * SPARK.md, "Job 9".
 *
 * Membership measures (decision DR6-1 option A; CONTRACTS.md §5.15 `TemporalMembershipChange`; work
 * order S6 Part A): [[membership]] writes one `TemporalMembershipChange` per researcher, window
 * pair and `TemporalMembershipMeasure`, with the same pairing and absent-researcher rule.
 */
object TemporalJob {

  /** The measures compared, with the `ResearcherMetricsV2` column each comes from. */
  val Measures: Vector[(CollaborationMetric, String)] = Vector(
    CollaborationMetric.PublicationCount -> "publicationCount",
    CollaborationMetric.DistinctCoauthorCount -> "distinctCoauthorCount",
    CollaborationMetric.TotalCoauthorOccurrences -> "totalCoauthorOccurrences",
    CollaborationMetric.AverageCoauthorsPerPaper -> "averageCoauthorsPerPaper",
    CollaborationMetric.MaximumCoauthorsOnOnePaper -> "maximumCoauthorsOnOnePaper",
    CollaborationMetric.WeightedDegree -> "weightedDegree",
    CollaborationMetric.BridgeScore -> "bridgeScore",
    CollaborationMetric.Coreness -> "coreness"
  )

  /** Count measures, for which the comparability note gives per-year rates. */
  val CountMeasures: Set[CollaborationMetric] = Set(
    CollaborationMetric.PublicationCount,
    CollaborationMetric.DistinctCoauthorCount,
    CollaborationMetric.TotalCoauthorOccurrences,
    CollaborationMetric.WeightedDegree
  )

  private val S = DataTypes.StringType
  private val D = DataTypes.DoubleType
  private val I = DataTypes.IntegerType
  private def sf(n: String, t: DataType, nullable: Boolean = false) = StructField(n, t, nullable)

  /** The Parquet mapping (§6.7) of `TemporalChange`, in record field order. */
  val TemporalSchema: StructType = StructType(
    Array(
      sf("researcherId", S),
      sf("schemaVersion", I),
      sf("fromWindow", S),
      sf("toWindow", S),
      sf("metric", S),
      sf("fromValue", D, nullable = true),
      sf("toValue", D, nullable = true),
      sf("delta", D, nullable = true),
      sf("comparabilityNote", S),
      sf("policyVersion", S),
      sf("provenance", OutputRows.ProvenanceType)
    )
  )

  def temporalRow(t: TemporalChange): Row =
    Row(
      t.researcherId,
      t.schemaVersion,
      t.fromWindow,
      t.toWindow,
      t.metric.wire,
      t.fromValue.map(Double.box).orNull,
      t.toValue.map(Double.box).orNull,
      t.delta.map(Double.box).orNull,
      t.comparabilityNote,
      t.policyVersion,
      OutputRows.provenanceRow(t.provenance)
    )

  /** Consecutive pairs of the comparison windows that the run computed, in time order. */
  def consecutive(comparison: Vector[TimeWindow]): Vector[(TimeWindow, TimeWindow)] =
    comparison.sortBy(_.startYear).sliding(2).collect { case Vector(a, b) => (a, b) }.toVector

  /** A rate rendered with 4 decimals (plain, half up). */
  def rate(v: Double, years: Int): String =
    BigDecimal(v / years.toDouble)
      .setScale(4, BigDecimal.RoundingMode.HALF_UP)
      .bigDecimal
      .toPlainString

  private def years(w: TimeWindow): Int = w.endYear - w.startYear + 1

  /**
   * The comparability note of one row (spark-owned wording, recorded in SPARK.md): the window
   * lengths with per-year rates for count measures; the sample coverage per window (dated resolved
   * works in each window, and per year of the window), stated as numbers, not as a judgement; that
   * community IDs are never compared across windows; and that membership changes are reported in
   * `TemporalMembershipChange` (decision DR6-1 option A; reviews R-S5 finding 3, R-FINAL-06 finding
   * 2; work order S6 Part A item 4).
   */
  def note(
      a: TimeWindow,
      b: TimeWindow,
      coverage: Map[String, Long],
      metric: CollaborationMetric,
      from: Option[Double],
      to: Option[Double]
  ): String = {
    def r(v: Option[Double], w: TimeWindow) =
      v.fold("absent")(x => s"${rate(x, years(w))} per year")
    val rates =
      if (CountMeasures.contains(metric))
        s" Per-year rates: ${r(from, a)} in ${a.label}, ${r(to, b)} in ${b.label}."
      else " This measure is not a count, so no per-year rate is given."
    lengthsOf(a, b) + rates + coverageOf(a, b, coverage) + CommunityTail
  }

  /** The last sentence of every job 9 note (both tables; work order S6 Part A item 4). */
  val CommunityTail: String =
    " Community IDs are never compared across windows; membership changes are reported in" +
      " TemporalMembershipChange, which compares only member sets, sizes and counts."

  private def lengthsOf(a: TimeWindow, b: TimeWindow): String =
    if (years(a) == years(b)) s"Windows ${a.label} and ${b.label} both span ${years(a)} years."
    else
      s"Windows ${a.label} (${years(a)} years) and ${b.label} (${years(b)} years) have unequal lengths."

  private def coverageOf(a: TimeWindow, b: TimeWindow, coverage: Map[String, Long]): String = {
    def cv(w: TimeWindow) = {
      val n = coverage.getOrElse(w.label, 0L)
      s"$n in ${w.label} (${rate(n.toDouble, years(w))} per year)"
    }
    s" Sample coverage per window (dated resolved works): ${cv(a)}, ${cv(b)}."
  }

  /**
   * The comparability note of one `TemporalMembershipChange` row (spark-owned wording, SPARK.md
   * §8i): the window lengths, that membership measures are not per-year rates, the sample coverage,
   * for the Jaccard measure what is compared, and [[CommunityTail]].
   */
  def membershipNote(
      a: TimeWindow,
      b: TimeWindow,
      coverage: Map[String, Long],
      measure: TemporalMembershipMeasure
  ): String = {
    val what =
      if (measure == TemporalMembershipMeasure.CommunityMembershipJaccard)
        " The overlap is |A ∩ B| / |A ∪ B| over the member researcher IDs of the researcher's" +
          " community in each window; fromValue and toValue are |A| and |B|."
      else ""
    lengthsOf(a, b) +
      " Membership measures are sizes and counts in each window's graph, so no per-year rate is" +
      " given." + what + coverageOf(a, b, coverage) + CommunityTail
  }

  /**
   * Dated resolved works per window (sample coverage), from job 1's work info (`year`). Bounded:
   * one row with one count per window (at most 5).
   */
  def coverage(workInfo: DataFrame, windows: Vector[TimeWindow]): Map[String, Long] =
    if (windows.isEmpty) Map.empty
    else {
      val aggs = windows.map(w =>
        sum(when(col("year").between(w.startYear, w.endYear), 1L).otherwise(0L)).as(w.label)
      )
      val row = workInfo.filter(col("year").isNotNull).agg(aggs.head, aggs.tail*).head()
      windows.zipWithIndex
        .map((w, i) => w.label -> (if (row.isNullAt(i)) 0L else row.getLong(i)))
        .toMap
    }

  def run(
      spark: SparkSession,
      ctx: RunContext,
      metrics: DataFrame,
      comparison: Vector[TimeWindow],
      coverageByWindow: Map[String, Long]
  ): TemporalOutput = {
    val pairs = consecutive(comparison)
    val c = scala.collection.mutable.LinkedHashMap.empty[String, Long]
    if (pairs.isEmpty)
      return TemporalOutput(
        Vector.empty,
        spark.sparkContext.emptyRDD[IntegrityViolation],
        Map("temporal.invalidRecords" -> 0L)
      )
    val fixed = Vector(ctx.erSnapshot, ctx.hadoopSnapshot)
    def side(w: TimeWindow, prefix: String): DataFrame =
      metrics
        .filter(col("windowLabel") === w.label)
        .select(
          (col("researcherId") +: Measures
            .map((_, name) => col(name).cast(DataTypes.DoubleType).as(s"$prefix$name")))*
        )
    // Shuffle: one full outer join on researcherId per window pair.
    val built: RDD[TemporalChange] = pairs
      .map { (a, b) =>
        val joined = side(a, "f_").join(side(b, "t_"), Seq("researcherId"), "full_outer")
        val cov = coverageByWindow
        joined.rdd.flatMap { r =>
          val id = r.getAs[String]("researcherId")
          Measures.map { (m, name) =>
            def v(p: String): Option[Double] = {
              val i = r.fieldIndex(s"$p$name")
              if (r.isNullAt(i)) None else Some(r.getDouble(i))
            }
            val (f, t) = (v("f_"), v("t_"))
            TemporalChange(
              researcherId = id,
              schemaVersion = SchemaVersions.Current,
              fromWindow = a.label,
              toWindow = b.label,
              metric = m,
              fromValue = f,
              toValue = t,
              delta = for { x <- f; y <- t } yield y - x,
              comparabilityNote = note(a, b, cov, m, f, t),
              policyVersion = ctx.policyVersion,
              provenance = ctx.provenance(Seq(id), fixed)
            )
          }
        }
      }
      .reduce(_ ++ _)
    val checked = OutputRows.check(
      spark,
      built,
      TemporalSchema,
      (t: TemporalChange) => Validation.errors(t),
      temporalRow,
      (t: TemporalChange, es: Vector[ValidationError]) =>
        OutputRows.invalidRecord(
          ctx,
          s"temporal change ${t.metric.wire} ${t.fromWindow} to ${t.toWindow}",
          Seq(t.researcherId),
          es,
          t.provenance.sourceRecordIds,
          t.provenance.upstreamSnapshots
        )
    )
    val rows = checked.rows.persist(StorageLevel.MEMORY_AND_DISK)
    c("temporal.invalidRecords") = checked.invalid
    // Bounded: one row per window pair (at most 2).
    val counts =
      rows.groupBy("toWindow").count().collect().map(r => r.getString(0) -> r.getLong(1)).toMap
    pairs.foreach((a, b) =>
      c(s"temporal.${a.label}.${b.label}.rows") = counts.getOrElse(b.label, 0L)
    )
    val tables = pairs.map((_, b) =>
      OutputTable(
        GraphLayout.Families.Metrics,
        GraphLayout.Types.Temporal,
        rows.filter(col("toWindow") === b.label),
        "researcherId",
        b.label,
        Seq("fromWindow", "metric")
      )
    )
    TemporalOutput(
      tables,
      checked.violations,
      c.toMap,
      () => {
        rows.unpersist(blocking = false)
        checked.release()
        ()
      }
    )
  }

  /** The Parquet mapping (§6.7) of `TemporalMembershipChange`, in record field order. */
  val MembershipSchema: StructType = StructType(
    Array(
      sf("researcherId", S),
      sf("schemaVersion", I),
      sf("fromWindow", S),
      sf("toWindow", S),
      sf("measure", S),
      sf("fromValue", D, nullable = true),
      sf("toValue", D, nullable = true),
      sf("delta", D, nullable = true),
      sf("overlap", D, nullable = true),
      sf("comparabilityNote", S),
      sf("policyVersion", S),
      sf("provenance", OutputRows.ProvenanceType)
    )
  )

  def membershipRow(t: TemporalMembershipChange): Row =
    Row(
      t.researcherId,
      t.schemaVersion,
      t.fromWindow,
      t.toWindow,
      t.measure.wire,
      t.fromValue.map(Double.box).orNull,
      t.toValue.map(Double.box).orNull,
      t.delta.map(Double.box).orNull,
      t.overlap.map(Double.box).orNull,
      t.comparabilityNote,
      t.policyVersion,
      OutputRows.provenanceRow(t.provenance)
    )

  /**
   * The written tables job 9's membership measures read (all windows, unioned): job 4's
   * `ComponentMembership` rows, job 6's `CommunityMembership` rows (after the connected split) and
   * job 7's `BridgeMetric` rows.
   */
  final case class MembershipInputs(
      components: DataFrame,
      communities: DataFrame,
      bridges: DataFrame
  )

  /** Counter prefix of the membership measures. */
  val MembershipPrefix: String = "temporalMembership."

  /**
   * Job 9's membership measures (CONTRACTS.md §5.15 `TemporalMembershipChange`; DR6-1 option A).
   * Same pairing as [[run]]: consecutive comparison windows; a researcher present in either window
   * of a pair (a full outer join on `researcherId`) gets one row per measure; an absent side is
   * null, and so are the delta and the overlap.
   *
   * The Jaccard overlap is computed distributed, never by collecting member sets: the two windows'
   * community memberships are joined on the researcher, grouped by (fromCommunity, toCommunity) to
   * count |A ∩ B| per community pair, and |A ∪ B| = |A| + |B| − |A ∩ B| from the community sizes,
   * which are also the row's `fromValue` and `toValue` (review R-C1C2R4). Community IDs are only
   * join keys inside one window; they are never compared across windows.
   *
   * Provenance `sourceRecordIds`: the researcher plus the component IDs (`COMPONENT_SIZE`) or the
   * community IDs (the other three measures) of the memberships used, in each window where the
   * researcher is present. Both kinds are researcher IDs naming the membership (CONTRACTS.md
   * §5.15).
   */
  def membership(
      spark: SparkSession,
      ctx: RunContext,
      in: MembershipInputs,
      comparison: Vector[TimeWindow],
      coverageByWindow: Map[String, Long]
  ): TemporalOutput = {
    val pairs = consecutive(comparison)
    val c = scala.collection.mutable.LinkedHashMap.empty[String, Long]
    if (pairs.isEmpty)
      return TemporalOutput(
        Vector.empty,
        spark.sparkContext.emptyRDD[IntegrityViolation],
        Map(s"${MembershipPrefix}invalidRecords" -> 0L)
      )
    val fixed = Vector(ctx.erSnapshot, ctx.hadoopSnapshot)
    import TemporalMembershipMeasure as M
    def comm(w: TimeWindow, p: String): DataFrame =
      in.communities
        .filter(col("windowLabel") === w.label)
        .select(
          col("researcherId"),
          col("communityId").as(p + "mid"),
          col("communitySize").cast(DataTypes.DoubleType).as(s"${p}msize")
        )
    def side(w: TimeWindow, p: String): DataFrame = {
      val comp = in.components
        .filter(col("windowLabel") === w.label)
        .select(
          col("researcherId"),
          col("componentId").as(s"${p}cid"),
          col("componentSize").cast(DataTypes.DoubleType).as(s"${p}csize")
        )
      val conn = in.bridges
        .filter(
          col("windowLabel") === w.label &&
            col("measure") === BridgeMeasure.CommunitiesConnected.wire
        )
        .select(col("researcherId"), col("value").as(s"${p}conn"))
      comp
        .join(comm(w, p), Seq("researcherId"), "full_outer")
        .join(conn, Seq("researcherId"), "full_outer")
    }
    // Shuffles per pair: the full outer joins of each window's three tables on researcherId, the
    // inner join of the two windows' community memberships on researcherId, the group by
    // (f_mid, t_mid), the full outer join of the two sides on researcherId, and the left join of
    // the intersection counts on (f_mid, t_mid).
    val built: RDD[TemporalMembershipChange] = pairs
      .map { (a, b) =>
        val inter = comm(a, "f_")
          .join(comm(b, "t_"), Seq("researcherId"))
          .groupBy("f_mid", "t_mid")
          .agg(count(lit(1)).as("inter"))
        val joined = side(a, "f_")
          .join(side(b, "t_"), Seq("researcherId"), "full_outer")
          .join(inter, Seq("f_mid", "t_mid"), "left")
        val cov = coverageByWindow
        joined.rdd.flatMap { r =>
          val id = r.getAs[String]("researcherId")
          def d(k: String): Option[Double] = {
            val i = r.fieldIndex(k)
            if (r.isNullAt(i)) None else Some(r.getDouble(i))
          }
          def s(k: String): Option[String] = Option(r.getAs[String](k))
          val inter = {
            val i = r.fieldIndex("inter")
            if (r.isNullAt(i)) None else Some(r.getLong(i).toDouble)
          }
          val comps = Seq(id) ++ s("f_cid") ++ s("t_cid")
          val comms = Seq(id) ++ s("f_mid") ++ s("t_mid")
          def row(m: M, f: Option[Double], t: Option[Double], o: Option[Double], ids: Seq[String]) =
            TemporalMembershipChange(
              researcherId = id,
              schemaVersion = SchemaVersions.Current,
              fromWindow = a.label,
              toWindow = b.label,
              measure = m,
              fromValue = f,
              toValue = t,
              delta = for { x <- f; y <- t } yield y - x,
              overlap = o,
              comparabilityNote = membershipNote(a, b, cov, m),
              policyVersion = ctx.policyVersion,
              provenance = ctx.provenance(ids, fixed)
            )
          val (fs, ts) = (d("f_msize"), d("t_msize"))
          // |A ∩ B| / (|A| + |B| − |A ∩ B|); set only when the researcher is in both windows.
          val overlap = for { x <- fs; y <- ts; i <- inter } yield i / (x + y - i)
          Vector(
            row(M.ComponentSize, d("f_csize"), d("t_csize"), None, comps),
            row(M.CommunitySize, fs, ts, None, comms),
            row(M.CommunityMembershipJaccard, fs, ts, overlap, comms),
            row(M.CommunitiesConnected, d("f_conn"), d("t_conn"), None, comms)
          )
        }
      }
      .reduce(_ ++ _)
    val checked = OutputRows.check(
      spark,
      built,
      MembershipSchema,
      (t: TemporalMembershipChange) => Validation.errors(t),
      membershipRow,
      (t: TemporalMembershipChange, es: Vector[ValidationError]) =>
        OutputRows.invalidRecord(
          ctx,
          s"temporal membership change ${t.measure.wire} ${t.fromWindow} to ${t.toWindow}",
          Seq(t.researcherId),
          es,
          t.provenance.sourceRecordIds,
          t.provenance.upstreamSnapshots
        )
    )
    val rows = checked.rows.persist(StorageLevel.MEMORY_AND_DISK)
    c(s"${MembershipPrefix}invalidRecords") = checked.invalid
    // Bounded: one row per window pair and measure (at most 2 x 4).
    val counts = rows
      .groupBy("toWindow", "measure")
      .count()
      .collect()
      .map(r => (r.getString(0), r.getString(1)) -> r.getLong(2))
      .toMap
    // Bounded: one row per window pair (at most 2). Absent researchers, read off the Jaccard rows.
    val absent = rows
      .filter(col("measure") === M.CommunityMembershipJaccard.wire)
      .groupBy("toWindow")
      .agg(
        sum(when(col("fromValue").isNull, 1L).otherwise(0L)).as("absentFrom"),
        sum(when(col("toValue").isNull, 1L).otherwise(0L)).as("absentTo")
      )
      .collect()
      .map(r => r.getString(0) -> (r.getLong(1), r.getLong(2)))
      .toMap
    pairs.foreach { (a, b) =>
      val p = s"$MembershipPrefix${a.label}.${b.label}."
      M.values.foreach(m => c(s"$p${m.wire}.rows") = counts.getOrElse((b.label, m.wire), 0L))
      c(s"${p}absentFromWindow") = absent.get(b.label).fold(0L)(_._1)
      c(s"${p}absentToWindow") = absent.get(b.label).fold(0L)(_._2)
    }
    val tables = pairs.map((_, b) =>
      OutputTable(
        GraphLayout.Families.Metrics,
        GraphLayout.Types.TemporalMembership,
        rows.filter(col("toWindow") === b.label),
        "researcherId",
        b.label,
        Seq("fromWindow", "measure")
      )
    )
    TemporalOutput(
      tables,
      checked.violations,
      c.toMap,
      () => {
        rows.unpersist(blocking = false)
        checked.release()
        ()
      }
    )
  }
}
