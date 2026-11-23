package scholarchain.spark

import org.apache.spark.sql.functions.col
import org.apache.spark.sql.{DataFrame, SparkSession}
import org.apache.spark.storage.StorageLevel

import scholarchain.core.layout.GraphLayout
import scholarchain.core.model.*

/** The result of jobs 2 and 3 together (see [[CollaborationStage]]). */
final case class CollaborationOutput(
    tables: Vector[OutputTable],
    partial: Vector[(String, DataFrame)],
    maxTeamWorks: Vector[(String, DataFrame)],
    counters: Map[String, Long],
    coauthoredWith: DataFrame
)

/**
 * Jobs 2 and 3 in one stage: the coauthorship graph (job 2), the partial collaboration metrics (job
 * 3), and one integrity-violation table of type `coauthorship` per window label (`all` for the
 * unwindowed codes), every violation validated by the core validator before it is written.
 */
object CollaborationStage {

  val IntegrityTableType: String = "coauthorship"

  /** Counter prefix of this stage's violation counts (job 1 uses `violations.`). */
  val ViolationPrefix: String = "coauthorship.violations."

  /** The codes this stage can record. */
  val Codes: Vector[String] = Vector(
    IntegrityViolation.DuplicateSlotSplitIdentity,
    IntegrityViolation.UndatedWorkExcluded,
    IntegrityViolation.WeightedDegreeExceedsPositional,
    CoauthorshipJob.PairMentionUnmapped,
    CoauthorshipJob.PairWorkMismatch,
    CollaborationMetricsJob.ResearcherStatusMissing,
    CollaborationMetricsJob.WorkInfoMissing,
    OutputRows.OutputRecordInvalid
  )

  /**
   * The windows of the run, keyed by label: the comparison windows, the headline window and (when
   * configured) the query window; a label that occurs twice is computed once.
   */
  def windowsOf(plan: WindowPlan, queryWindow: Boolean): Vector[TimeWindow] =
    (plan.comparison ++ Vector(plan.headline) ++
      (if (queryWindow) plan.query.toVector else Vector.empty)).distinctBy(_.label)

  def run(
      spark: SparkSession,
      ctx: RunContext,
      in: CoauthorshipInputs,
      status: DataFrame,
      windows: Vector[TimeWindow],
      supportingRefs: Map[String, String],
      maxTeamRefs: Map[String, String]
  ): CollaborationOutput = {
    val j2 = CoauthorshipJob.run(spark, ctx, in, windows, supportingRefs)
    val j3 = CollaborationMetricsJob.run(
      spark,
      ctx,
      MetricsInputs(in.authorships, in.works, j2.edges, j2.workAmbiguity, status),
      windows,
      maxTeamRefs
    )
    val (violationRows, rejects) = OutputRows.violationsFrame(spark, j2.violations ++ j3.violations)
    val violations = violationRows.persist(StorageLevel.MEMORY_AND_DISK)
    val labels = TimeWindow.AllLabel +: windows.map(_.label)
    val violationTables = labels.map(l =>
      OutputTable(
        GraphLayout.Families.IntegrityViolations,
        IntegrityTableType,
        violations.filter(col("windowLabel") === l),
        "code",
        l,
        Seq("detail")
      )
    )
    // Bounded: one row per violation code (an enum-like column).
    val codeCounts = violations
      .groupBy("code")
      .count()
      .collect()
      .map(r => r.getString(0) -> r.getLong(1))
      .toMap
    val c = scala.collection.mutable.LinkedHashMap.empty[String, Long]
    Codes.foreach(code => c(s"$ViolationPrefix$code") = codeCounts.getOrElse(code, 0L))
    // Bounded: a scalar.
    c(s"${ViolationPrefix}rejectedByValidator") = rejects.count()
    CollaborationOutput(
      j2.tables ++ violationTables,
      j3.partial,
      j3.maxTeamWorks,
      j2.counters ++ j3.counters ++ c,
      j2.edges
    )
  }
}
