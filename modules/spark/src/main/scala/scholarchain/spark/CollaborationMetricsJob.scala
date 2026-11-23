package scholarchain.spark

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.functions.{
  coalesce,
  col,
  collect_list,
  count,
  flatten,
  lit,
  sort_array,
  sum
}
import org.apache.spark.sql.types.{ArrayType, DataType, DataTypes, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.IdEncoding
import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.{GraphValidators, Validation, ValidationError}

/**
 * The input tables of job 3.
 *
 * @param authorships
 *   entity-resolution authorships ([[Readers.Authorships]] rows)
 * @param works
 *   [[CoauthorshipJob.WorkSchema]] rows (year by `ResolvedWorkYear`, `teamSize` = the largest
 *   `MentionAuthorship.authorCount` of the work's source records, §5.14)
 * @param edges
 *   job 2's written coauthor edges ([[CoauthorshipJob.EdgeStatsSchema]])
 * @param workAmbiguity
 *   job 2's D6-3 count per (researcher, work): `researcherId`, `workId`, `ambiguousLinks`
 * @param status
 *   job 1's identity status per researcher: `researcherId`, `identityStatus`
 */
final case class MetricsInputs(
    authorships: DataFrame,
    works: DataFrame,
    edges: DataFrame,
    workAmbiguity: DataFrame,
    status: DataFrame
)

/**
 * The result of job 3: per window, the partial metrics table and the full max-team work lists of
 * truncated researchers; the violations (validated with job 2's by [[CollaborationStage]]).
 */
final case class MetricsOutput(
    partial: Vector[(String, DataFrame)],
    maxTeamWorks: Vector[(String, DataFrame)],
    violations: RDD[IntegrityViolation],
    counters: Map[String, Long]
)

/**
 * Job 3: collaboration breadth and team size (README :1280-1289; CONTRACTS.md §5.14, D6-2 and D6-3;
 * work order S2). Per researcher r and window w: P_r, C_r, T_r, A_r, M_r with `maxTeamWorkIds`,
 * W_r, `excludedUndatedWorkCount`, `ambiguousCoauthorLinks` and the identity status. `componentId`,
 * community, bridge and coreness are later jobs' (S3, S4), so job 3 writes a partial table
 * (spark-owned, [[PartialSchema]]) and the final `ResearcherMetricsV2` is assembled after jobs 4 to
 * 8 (SPARK.md, "Job 3"). Every partial row is checked with the core v2 validator, using the
 * researcher's own ID as a syntactically valid placeholder `componentId` (the placeholder is not
 * written).
 */
object CollaborationMetricsJob {

  private val S = DataTypes.StringType
  private val I = DataTypes.IntegerType
  private val L = DataTypes.LongType
  private val D = DataTypes.DoubleType
  private val B = DataTypes.BooleanType
  private def sf(n: String, t: DataType, nullable: Boolean = false) = StructField(n, t, nullable)
  private def arr(t: DataType): ArrayType = ArrayType(t, false)

  /** The partial metrics table (spark-owned; the v2 fields job 3 can fill). */
  val PartialSchema: StructType = StructType(
    Array(
      sf("researcherId", S),
      sf("windowLabel", S),
      sf("windowStartYear", I),
      sf("windowEndYear", I),
      sf("publicationCount", L),
      sf("distinctCoauthorCount", L),
      sf("totalCoauthorOccurrences", L),
      sf("averageCoauthorsPerPaper", D),
      sf("maximumCoauthorsOnOnePaper", L),
      sf("weightedDegree", D),
      sf("excludedUndatedWorkCount", L),
      sf("maxTeamWorkIds", arr(S)),
      sf("maxTeamWorkIdsComplete", B),
      sf("maxTeamWorksRef", S, nullable = true),
      sf("ambiguousCoauthorLinks", L),
      sf("identityStatus", S),
      sf("policyVersion", S),
      sf("provenance", OutputRows.ProvenanceType)
    )
  )

  /** The full list of works attaining M_r, for researchers whose list is truncated. */
  val MaxTeamWorksSchema: StructType =
    StructType(Array(sf("researcherId", S), sf("windowLabel", S), sf("workId", S)))

  private val DatedSchema: StructType = StructType(
    Array(
      sf("researcherId", S),
      sf("windowLabel", S),
      sf("workId", S),
      sf("teamSize", I),
      sf("authorshipIds", arr(S)),
      sf("ups", arr(Readers.OriginType))
    )
  )

  private def seq[A](r: Row, name: String): Vector[A] =
    Option(r.getAs[scala.collection.Seq[A]](name)).map(_.toVector).getOrElse(Vector.empty)

  /** One researcher's works in one window: (work, team size, ambiguous links, authorships, ups). */
  final case class WorkTerm(
      workId: String,
      teamSize: Int,
      ambiguousLinks: Long,
      authorshipIds: Vector[String],
      ups: Vector[SnapshotRef]
  )

  /** What job 3 builds for one (researcher, window). */
  final case class Result(
      metrics: ResearcherMetricsV2,
      errors: Vector[ValidationError],
      maxTeamWorks: Vector[String]
  )

  /**
   * The D6-2 measures of one researcher in one window, as a v2 record with the placeholder
   * `componentId` = `researcherId` and no community, bridge or coreness (filled by later jobs).
   */
  def build(
      ctx: RunContext,
      window: TimeWindow,
      researcherId: String,
      works: Vector[WorkTerm],
      distinctCoauthors: Long,
      weightedDegree: Long,
      undated: Long,
      identityStatus: IdentityStatus,
      maxTeamWorksRef: String
  ): Result = {
    val terms = works.map(w => w.teamSize.toLong - 1L)
    val p = works.size.toLong
    val t = terms.sum
    val m = terms.maxOption.getOrElse(0L)
    val maxWorks =
      IdEncoding.sortedDistinct(works.filter(_.teamSize.toLong - 1L == m).map(_.workId))
    val complete = maxWorks.size <= ResearcherMetricsV2.MaxListedWorks
    val metrics = ResearcherMetricsV2(
      researcherId = researcherId,
      schemaVersion = ResearcherMetricsV2.SchemaVersion,
      publicationCount = p,
      distinctCoauthorCount = distinctCoauthors,
      totalCoauthorOccurrences = t,
      averageCoauthorsPerPaper = if (p == 0) 0.0 else t.toDouble / p.toDouble,
      maximumCoauthorsOnOnePaper = m,
      weightedDegree = weightedDegree.toDouble,
      componentId = researcherId,
      communityId = None,
      bridgeScore = None,
      coreness = None,
      windowStartYear = window.startYear,
      windowEndYear = window.endYear,
      policyVersion = ctx.policyVersion,
      excludedUndatedWorkCount = undated,
      provenance = ctx
        .provenance(
          researcherId +: works.flatMap(_.authorshipIds),
          works.flatMap(_.ups) ++ Vector(ctx.erSnapshot, ctx.hadoopSnapshot)
        )
        .copy(schemaVersion = ResearcherMetricsV2.SchemaVersion),
      windowLabel = window.label,
      maxTeamWorkIds = maxWorks.take(ResearcherMetricsV2.MaxListedWorks),
      maxTeamWorkIdsComplete = complete,
      maxTeamWorksRef = Option.when(!complete)(maxTeamWorksRef),
      ambiguousCoauthorLinks = works.map(_.ambiguousLinks).sum,
      bridgeMeasure = None,
      identityStatus = identityStatus
    )
    Result(metrics, Validation.errors(metrics), if (complete) Vector.empty else maxWorks)
  }

  def partialRow(m: ResearcherMetricsV2): Row =
    Row(
      m.researcherId,
      m.windowLabel,
      m.windowStartYear,
      m.windowEndYear,
      m.publicationCount,
      m.distinctCoauthorCount,
      m.totalCoauthorOccurrences,
      m.averageCoauthorsPerPaper,
      m.maximumCoauthorsOnOnePaper,
      m.weightedDegree,
      m.excludedUndatedWorkCount,
      m.maxTeamWorkIds,
      m.maxTeamWorkIdsComplete,
      m.maxTeamWorksRef.orNull,
      m.ambiguousCoauthorLinks,
      m.identityStatus.wire,
      m.policyVersion,
      OutputRows.provenanceRow(m.provenance)
    )

  /** A researcher of an authorship that has no identity status (open code set; review R-S2 F1). */
  val ResearcherStatusMissing: String = "RESEARCHER_STATUS_MISSING"

  /** A resolved work of an authorship with no work-info row (open code set; review R-S2 F2). */
  val WorkInfoMissing: String = "WORK_INFO_MISSING"

  /**
   * `RESEARCHER_STATUS_MISSING` for one (researcher, window): the researcher has no identity status
   * in job 1's output, so no metrics row is built for it (expected 0).
   */
  def statusMissing(
      ctx: RunContext,
      label: String,
      researcherId: String,
      works: Vector[WorkTerm]
  ): IntegrityViolation =
    IntegrityViolation(
      code = ResearcherStatusMissing,
      schemaVersion = SchemaVersions.Current,
      windowLabel = label,
      entityIds = Vector(researcherId),
      detail = s"researcher $researcherId has authorships in $label but no identity status " +
        "(job 1); no metrics row is written for it",
      policyVersion = ctx.policyVersion,
      provenance = ctx.provenance(
        researcherId +: works.flatMap(_.authorshipIds),
        works.flatMap(_.ups) ++ Vector(ctx.erSnapshot, ctx.hadoopSnapshot)
      )
    )

  /** `WEIGHTED_DEGREE_EXCEEDS_POSITIONAL` (D6-2 counted diagnostic) for one valid record. */
  def positionalViolation(ctx: RunContext, m: ResearcherMetricsV2): Option[IntegrityViolation] =
    Option.when(!GraphValidators.positionalBoundHolds(m))(
      IntegrityViolation(
        code = IntegrityViolation.WeightedDegreeExceedsPositional,
        schemaVersion = SchemaVersions.Current,
        windowLabel = m.windowLabel,
        entityIds = Vector(m.researcherId),
        detail =
          s"researcher ${m.researcherId} in ${m.windowLabel}: W_r ${m.weightedDegree.toLong} - " +
            s"ambiguousCoauthorLinks ${m.ambiguousCoauthorLinks} exceeds T_r ${m.totalCoauthorOccurrences}",
        policyVersion = ctx.policyVersion,
        provenance = m.provenance.copy(schemaVersion = SchemaVersions.Current)
      )
    )

  /**
   * Runs job 3 over `windows`; `maxTeamRefs` maps a window label to its max-team-works table URI.
   */
  def run(
      spark: SparkSession,
      ctx: RunContext,
      in: MetricsInputs,
      windows: Vector[TimeWindow],
      maxTeamRefs: Map[String, String]
  ): MetricsOutput = {
    val c = scala.collection.mutable.LinkedHashMap.empty[String, Long]

    // One row per (researcher, resolved work): a researcher can hold several mentions of one work
    // (one per source record). Shuffles: a group by (researcherId, workId), a join on workId.
    val rk = in.authorships
      .groupBy("researcherId", "workId")
      .agg(
        sort_array(collect_list(col("authorshipId"))).as("authorshipIds"),
        collect_list(col("upstreamSnapshots")).as("ups")
      )
      .join(
        in.works.select(
          col("resolvedWorkId").as("workId"),
          col("year"),
          col("teamSize"),
          lit(true).as("hasInfo")
        ),
        Seq("workId"),
        "left"
      )
      .persist(StorageLevel.MEMORY_AND_DISK)
    // Review R-S2 F2: a work with no work-info row is not undated; it is counted on its own.
    val undated = rk
      .filter(col("hasInfo").isNotNull && col("year").isNull)
      .groupBy("researcherId")
      .agg(count(lit(1)).as("undated"))
    val noInfo = rk
      .filter(col("hasInfo").isNull)
      .groupBy("workId")
      .agg(
        sort_array(collect_list(col("researcherId"))).as("rs"),
        flatten(collect_list(col("authorshipIds"))).as("aus"),
        flatten(flatten(collect_list(col("ups")))).as("ups")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)
    val workInfoMissing: RDD[IntegrityViolation] = noInfo.rdd.map { r =>
      val k = r.getAs[String]("workId")
      val rs = seq[String](r, "rs")
      IntegrityViolation(
        code = WorkInfoMissing,
        schemaVersion = SchemaVersions.Current,
        windowLabel = TimeWindow.AllLabel,
        entityIds = IdEncoding.sortedDistinct(k +: rs),
        detail = s"resolved work $k of ${rs.size} researcher(s) has no work-info row (job 1); " +
          "its authorships count in no window and not as undated",
        policyVersion = ctx.policyVersion,
        provenance = ctx.provenance(
          seq[String](r, "aus") ++ rs,
          seq[Row](r, "ups").map(OutputRows.snapshotRef) ++
            Vector(ctx.erSnapshot, ctx.hadoopSnapshot)
        )
      )
    }
    // Bounded: a scalar.
    c("metrics.workInfoMissing") = noInfo.count()

    val wins = windows
    val dated = spark.createDataFrame(
      rk.filter(col("year").isNotNull).rdd.flatMap { r =>
        val y = r.getAs[Int]("year")
        wins
          .filter(_.contains(y))
          .map(w =>
            Row(
              r.getAs[String]("researcherId"),
              w.label,
              r.getAs[String]("workId"),
              r.getAs[Int]("teamSize"),
              seq[String](r, "authorshipIds"),
              seq[scala.collection.Seq[Row]](r, "ups").flatten
            )
          )
      },
      DatedSchema
    )
    // Shuffles: a join on (researcherId, workId), a group by (researcherId, windowLabel).
    val perWindow = dated
      .join(in.workAmbiguity, Seq("researcherId", "workId"), "left")
      .groupBy("researcherId", "windowLabel")
      .agg(
        collect_list(
          org.apache.spark.sql.functions.struct(
            col("workId"),
            col("teamSize"),
            coalesce(col("ambiguousLinks"), lit(0L)).as("ambiguousLinks"),
            col("authorshipIds"),
            col("ups")
          )
        ).as("ws")
      )
    // C_r and W_r from the window's edges, both directions. Shuffle: a group by.
    val stats = in.edges
      .select(
        col("windowLabel"),
        col("researcherA").as("researcherId"),
        col("jointPublicationCount")
      )
      .union(
        in.edges.select(
          col("windowLabel"),
          col("researcherB").as("researcherId"),
          col("jointPublicationCount")
        )
      )
      .groupBy("researcherId", "windowLabel")
      .agg(count(lit(1)).as("coauthors"), sum(col("jointPublicationCount")).as("weighted"))
    val joined = perWindow
      .join(stats, Seq("researcherId", "windowLabel"), "left")
      .join(undated, Seq("researcherId"), "left")
      .join(in.status, Seq("researcherId"), "left")

    val byLabel = windows.map(w => w.label -> w).toMap
    val refs = maxTeamRefs
    // Review R-S2 F1: a researcher with no identity status is a counted violation, not an error.
    val built: RDD[Either[IntegrityViolation, Result]] = joined.rdd
      .map { r =>
        val id = r.getAs[String]("researcherId")
        val label = r.getAs[String]("windowLabel")
        val ws = seq[Row](r, "ws").map(x =>
          WorkTerm(
            x.getString(0),
            x.getInt(1),
            x.getLong(2),
            seq[String](x, "authorshipIds"),
            seq[Row](x, "ups").map(OutputRows.snapshotRef)
          )
        )
        Option(r.getAs[String]("identityStatus")).flatMap(IdentityStatus.fromWire) match {
          case None =>
            Left(statusMissing(ctx, label, id, ws))
          case Some(status) =>
            Right(
              build(
                ctx,
                byLabel(label),
                id,
                ws,
                Option(r.get(r.fieldIndex("coauthors"))).fold(0L)(_.asInstanceOf[Long]),
                Option(r.get(r.fieldIndex("weighted"))).fold(0L)(_.asInstanceOf[Long]),
                Option(r.get(r.fieldIndex("undated"))).fold(0L)(_.asInstanceOf[Long]),
                status,
                refs(label)
              )
            )
        }
      }
      .persist(StorageLevel.MEMORY_AND_DISK)
    val results: RDD[Result] = built.flatMap(_.toOption)
    val missingStatus: RDD[IntegrityViolation] = built.flatMap(_.left.toOption)

    val valid = results.filter(_.errors.isEmpty)
    val invalid: RDD[IntegrityViolation] = results.filter(_.errors.nonEmpty).flatMap { x =>
      OutputRows
        .invalidRecord(
          ctx,
          s"researcher metrics of ${x.metrics.windowLabel}",
          Seq(x.metrics.researcherId),
          x.errors,
          x.metrics.provenance.sourceRecordIds,
          x.metrics.provenance.upstreamSnapshots
        )
        .map(v => v.copy(provenance = v.provenance.copy(schemaVersion = SchemaVersions.Current)))
        .toList
    }
    val positional: RDD[IntegrityViolation] =
      valid.flatMap(x => positionalViolation(ctx, x.metrics).toList)

    val partial = Vector.newBuilder[(String, DataFrame)]
    val maxTeam = Vector.newBuilder[(String, DataFrame)]
    windows.foreach { w =>
      val label = w.label
      val mine = valid.filter(_.metrics.windowLabel == label)
      val rows = spark.createDataFrame(mine.map(x => partialRow(x.metrics)), PartialSchema)
      val full = spark.createDataFrame(
        mine.flatMap(x => x.maxTeamWorks.map(k => Row(x.metrics.researcherId, label, k))),
        MaxTeamWorksSchema
      )
      partial += label -> rows
      maxTeam += label -> full
      val inWindow = results.filter(_.metrics.windowLabel == label)
      // Bounded: scalars.
      c(s"metrics.$label.researchers") = mine.count()
      c(s"metrics.$label.invalid") = inWindow.filter(_.errors.nonEmpty).count()
      c(s"metrics.$label.ambiguousCoauthorLinks") =
        mine.map(_.metrics.ambiguousCoauthorLinks).fold(0L)(_ + _)
      c(s"metrics.$label.researchersWithAmbiguousLinks") =
        mine.filter(_.metrics.ambiguousCoauthorLinks > 0).count()
      c(s"metrics.$label.maxTeamTruncated") = mine.filter(!_.metrics.maxTeamWorkIdsComplete).count()
      c(s"metrics.$label.positionalBoundBreaches") =
        mine.filter(x => !GraphValidators.positionalBoundHolds(x.metrics)).count()
      c(s"metrics.$label.statusMissing") = missingStatus.filter(_.windowLabel == label).count()
    }
    MetricsOutput(
      partial.result(),
      maxTeam.result(),
      invalid ++ positional ++ missingStatus ++ workInfoMissing,
      c.toMap
    )
  }
}
