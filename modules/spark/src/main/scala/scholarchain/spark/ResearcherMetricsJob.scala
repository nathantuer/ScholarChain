package scholarchain.spark

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.types.{ArrayType, DataType, DataTypes, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.storage.StorageLevel

import scholarchain.core.layout.GraphLayout
import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.{Validation, ValidationError}

/** The final `ResearcherMetricsV2` tables, their violations and counters. */
final case class FinalMetricsOutput(
    tables: Vector[OutputTable],
    violations: RDD[IntegrityViolation],
    counters: Map[String, Long]
)

/**
 * The final `ResearcherMetricsV2` table (CONTRACTS.md §5.14; work order S4): job 3's partial rows
 * per (researcher, window) completed with job 4's `componentId`, job 6's `communityId`, job 7's
 * participation coefficient as `bridgeScore` (`bridgeMeasure` = `PARTICIPATION_COEFFICIENT`; the
 * other two measures stay in `BridgeMetric`) and job 8's `coreness`. Every row is validated with
 * the core v2 validator inside executors before it is written. SPARK.md, "Final researcher
 * metrics".
 */
object ResearcherMetricsJob {

  /** The measure `bridgeScore` holds. */
  val BridgeScoreMeasure: BridgeMeasure = BridgeMeasure.ParticipationCoefficient

  private val S = DataTypes.StringType
  private val I = DataTypes.IntegerType
  private val L = DataTypes.LongType
  private val D = DataTypes.DoubleType
  private val B = DataTypes.BooleanType
  private def sf(n: String, t: DataType, nullable: Boolean = false) = StructField(n, t, nullable)

  /** The Parquet mapping (§6.7) of `ResearcherMetricsV2`, in record field order. */
  val V2Schema: StructType = StructType(
    Array(
      sf("researcherId", S),
      sf("schemaVersion", I),
      sf("publicationCount", L),
      sf("distinctCoauthorCount", L),
      sf("totalCoauthorOccurrences", L),
      sf("averageCoauthorsPerPaper", D),
      sf("maximumCoauthorsOnOnePaper", L),
      sf("weightedDegree", D),
      sf("componentId", S),
      sf("communityId", S, nullable = true),
      sf("bridgeScore", D, nullable = true),
      sf("coreness", I, nullable = true),
      sf("windowStartYear", I),
      sf("windowEndYear", I),
      sf("policyVersion", S),
      sf("excludedUndatedWorkCount", L),
      sf("provenance", OutputRows.ProvenanceType),
      sf("windowLabel", S),
      sf("maxTeamWorkIds", ArrayType(S, false)),
      sf("maxTeamWorkIdsComplete", B),
      sf("maxTeamWorksRef", S, nullable = true),
      sf("ambiguousCoauthorLinks", L),
      sf("bridgeMeasure", S, nullable = true),
      sf("identityStatus", S)
    )
  )

  def v2Row(m: ResearcherMetricsV2): Row =
    Row(
      m.researcherId,
      m.schemaVersion,
      m.publicationCount,
      m.distinctCoauthorCount,
      m.totalCoauthorOccurrences,
      m.averageCoauthorsPerPaper,
      m.maximumCoauthorsOnOnePaper,
      m.weightedDegree,
      m.componentId,
      m.communityId.orNull,
      m.bridgeScore.map(Double.box).orNull,
      m.coreness.map(Int.box).orNull,
      m.windowStartYear,
      m.windowEndYear,
      m.policyVersion,
      m.excludedUndatedWorkCount,
      OutputRows.provenanceRow(m.provenance),
      m.windowLabel,
      m.maxTeamWorkIds,
      m.maxTeamWorkIdsComplete,
      m.maxTeamWorksRef.orNull,
      m.ambiguousCoauthorLinks,
      m.bridgeMeasure.map(_.wire).orNull,
      m.identityStatus.wire
    )

  private def opt[A](r: Row, name: String): Option[A] =
    Option(r.get(r.fieldIndex(name))).map(_.asInstanceOf[A])

  /**
   * One final record from a joined row: the partial fields
   * ([[CollaborationMetricsJob.PartialSchema]]) plus nullable `componentId`, `communityId`,
   * `participation` and `coreness`. A missing component ID becomes the empty string, which the core
   * validator rejects (expected never: every researcher of job 3 is a vertex of job 4).
   */
  def build(r: Row): ResearcherMetricsV2 = {
    val bridge = opt[Double](r, "participation")
    ResearcherMetricsV2(
      researcherId = r.getAs[String]("researcherId"),
      schemaVersion = ResearcherMetricsV2.SchemaVersion,
      publicationCount = r.getAs[Long]("publicationCount"),
      distinctCoauthorCount = r.getAs[Long]("distinctCoauthorCount"),
      totalCoauthorOccurrences = r.getAs[Long]("totalCoauthorOccurrences"),
      averageCoauthorsPerPaper = r.getAs[Double]("averageCoauthorsPerPaper"),
      maximumCoauthorsOnOnePaper = r.getAs[Long]("maximumCoauthorsOnOnePaper"),
      weightedDegree = r.getAs[Double]("weightedDegree"),
      componentId = opt[String](r, "componentId").getOrElse(""),
      communityId = opt[String](r, "communityId"),
      bridgeScore = bridge,
      coreness = opt[Int](r, "coreness"),
      windowStartYear = r.getAs[Int]("windowStartYear"),
      windowEndYear = r.getAs[Int]("windowEndYear"),
      policyVersion = r.getAs[String]("policyVersion"),
      excludedUndatedWorkCount = r.getAs[Long]("excludedUndatedWorkCount"),
      provenance = OutputRows.provenanceOf(r.getAs[Row]("provenance")),
      windowLabel = r.getAs[String]("windowLabel"),
      maxTeamWorkIds = r.getAs[scala.collection.Seq[String]]("maxTeamWorkIds").toVector,
      maxTeamWorkIdsComplete = r.getAs[Boolean]("maxTeamWorkIdsComplete"),
      maxTeamWorksRef = opt[String](r, "maxTeamWorksRef"),
      ambiguousCoauthorLinks = r.getAs[Long]("ambiguousCoauthorLinks"),
      bridgeMeasure = bridge.map(_ => BridgeScoreMeasure),
      identityStatus = IdentityStatus
        .fromWire(r.getAs[String]("identityStatus"))
        .getOrElse(throw new IllegalArgumentException("unknown identity status"))
    )
  }

  /**
   * Assembles, validates and tables the final metrics. `partial`: job 3's rows of every window;
   * `components` (`windowLabel`, `researcherId`, `componentId`); `communities` (`windowLabel`,
   * `researcherId`, `communityId`); `bridges` (`windowLabel`, `researcherId`, `participation`);
   * `coreness` (`windowLabel`, `researcherId`, `coreness`).
   */
  def run(
      spark: SparkSession,
      ctx: RunContext,
      partial: DataFrame,
      components: DataFrame,
      communities: DataFrame,
      bridges: DataFrame,
      coreness: DataFrame,
      windows: Vector[TimeWindow]
  ): FinalMetricsOutput = {
    val c = scala.collection.mutable.LinkedHashMap.empty[String, Long]
    val key = Seq("windowLabel", "researcherId")
    // Shuffles: four left joins on (windowLabel, researcherId) (one row per key on every side).
    val joined = partial
      .join(components.select("windowLabel", "researcherId", "componentId"), key, "left")
      .join(communities.select("windowLabel", "researcherId", "communityId"), key, "left")
      .join(bridges.select("windowLabel", "researcherId", "participation"), key, "left")
      .join(coreness.select("windowLabel", "researcherId", "coreness"), key, "left")
    val checked = OutputRows.check(
      spark,
      joined.rdd.map(build),
      V2Schema,
      (m: ResearcherMetricsV2) => Validation.errors(m),
      v2Row,
      (m: ResearcherMetricsV2, es: Vector[ValidationError]) =>
        OutputRows
          .invalidRecord(
            ctx,
            s"researcher metrics v2 of window ${m.windowLabel}",
            Seq(m.researcherId),
            es,
            m.provenance.sourceRecordIds,
            m.provenance.upstreamSnapshots
          )
          .map(v => v.copy(provenance = v.provenance.copy(schemaVersion = SchemaVersions.Current)))
    )
    val rows = checked.rows.persist(StorageLevel.MEMORY_AND_DISK)
    c("metrics.final.invalidRecords") = checked.invalid
    // Bounded: one row per window (at most 5).
    val perWindow = rows
      .groupBy("windowLabel")
      .count()
      .collect()
      .map(r => r.getString(0) -> r.getLong(1))
      .toMap
    windows.foreach(w =>
      c(s"metrics.final.${w.label}.researchers") = perWindow.getOrElse(w.label, 0L)
    )
    val tables = windows.map(w =>
      OutputTable(
        GraphLayout.Families.Metrics,
        GraphLayout.Types.ResearcherCollaboration,
        rows.filter(col("windowLabel") === w.label),
        "researcherId",
        w.label
      )
    )
    FinalMetricsOutput(tables, checked.violations, c.toMap)
  }
}
