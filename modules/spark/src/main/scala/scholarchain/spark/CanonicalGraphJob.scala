package scholarchain.spark

import scala.collection.Map as CMap

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.functions.{
  coalesce,
  col,
  collect_list,
  collect_set,
  count,
  explode,
  lit,
  max,
  min,
  size,
  sort_array,
  struct
}
import org.apache.spark.sql.types.{ArrayType, DataTypes, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.layout.GraphLayout
import scholarchain.core.model.*

/** The input tables of job 1 (projected reader rows, see [[Readers]]). */
final case class CanonicalInputs(
    works: DataFrame,
    mentions: DataFrame,
    mentionAuthorships: DataFrame,
    teams: DataFrame,
    topics: DataFrame,
    workTopics: DataFrame,
    venues: DataFrame,
    institutions: DataFrame,
    researchers: DataFrame,
    authorships: DataFrame,
    resolvedWorks: DataFrame,
    decisions: DataFrame
)

/**
 * One output table: its graph layout family, type and window label (`all` for a table that is not
 * windowed), rows, and sort key (`key`, then `extraSort`, within each write partition).
 */
final case class OutputTable(
    family: String,
    tpe: String,
    rows: DataFrame,
    key: String,
    window: String = TimeWindow.AllLabel,
    extraSort: Seq[String] = Nil
) {
  def name: String =
    if (window == TimeWindow.AllLabel) s"$family-$tpe" else s"$family-$tpe-$window"
}

/** The result of job 1. Counters are scalars computed on the driver from persisted frames. */
final case class CanonicalOutput(
    tables: Vector[OutputTable],
    unresolvedMentions: DataFrame,
    counters: Map[String, Long],
    minYear: Option[Int],
    maxYear: Option[Int],
    workInfo: DataFrame,
    researcherStatus: DataFrame
)

/**
 * Job 1: canonical researcher and authorship builder (README :1266-1270; D4-1, D4-7; work order S1
 * item 5). Reads Phase 5 identities as they are (never clusters again) and builds the node tables
 * (researcher, work, topic, venue, institution, author-mention) and the edge tables (`AUTHORED`,
 * `RESOLVES_TO`, `HAS_TOPIC`, `PUBLISHED_IN`, `AFFILIATED_WITH`), every record a core `GraphNode`
 * or `GraphEdge` validated inside executors. Integrity: every edge endpoint is anti-joined against
 * the node tables (`EDGE_ENDPOINT_MISSING`, edge not written); a mention without an authorship is
 * `MENTION_WITHOUT_WORK`. Partitioning and joins: SPARK.md, "Job 1".
 */
object CanonicalGraphJob {

  val UndecidedOutcomes: Seq[String] = Seq(MatchOutcome.Unresolved.wire, MatchOutcome.Conflict.wire)

  /** Code for an author mention that no canonical researcher holds (open code set, §5.15). */
  val MentionWithoutResearcher: String = "MENTION_WITHOUT_RESEARCHER"

  /** Code for a resolved work whose member year was outside 1000..9999 and ignored (§5.12.1). */
  val ResolvedWorkYearInvalidIgnored: String = "RESOLVED_WORK_YEAR_INVALID_IGNORED"

  /**
   * Code for a source work whose `MentionTeam.authorCount` differs from its
   * `MentionAuthorship.authorCount` values (or whose authorships disagree among themselves); open
   * code set (§5.15), review R-S1 F9.
   */
  val TeamSizeSourceDisagreement: String = "TEAM_SIZE_SOURCE_DISAGREEMENT"

  private val S = DataTypes.StringType
  private val I = DataTypes.IntegerType
  private def sf(n: String, t: org.apache.spark.sql.types.DataType, nullable: Boolean = false) =
    StructField(n, t, nullable)

  val ResearcherInfoSchema: StructType = StructType(
    Array(
      sf("researcherId", S),
      sf("displayName", S),
      sf("orcid", S, nullable = true),
      sf("mentionCount", I),
      sf("upstreamSnapshots", ArrayType(Readers.OriginType, false)),
      sf("openDecisionIds", ArrayType(S, false)),
      sf("identityStatus", S)
    )
  )

  val WorkInfoSchema: StructType = StructType(
    Array(
      sf("resolvedWorkId", S),
      sf("year", I, nullable = true),
      sf("disagreement", DataTypes.BooleanType),
      sf("invalidYearIgnored", DataTypes.BooleanType),
      sf("title", S, nullable = true),
      sf("venueId", S, nullable = true),
      sf("venueSourceWorkId", S, nullable = true),
      sf("teamSize", I),
      sf("sourceWorkCount", I),
      sf("memberIds", ArrayType(S, false)),
      sf("memberYears", ArrayType(S, false)),
      sf("origins", ArrayType(Readers.OriginType, false))
    )
  )

  /** The unresolved-mentions report rows (SPARK.md, "Unresolved mentions"). */
  val UnresolvedSchema: StructType = StructType(
    Array(
      sf("mentionId", S),
      sf("researcherId", S),
      sf("identityStatus", S),
      sf("openDecisionIds", ArrayType(S, false)),
      sf("openOutcomes", ArrayType(S, false)),
      sf("runId", S),
      sf("policyVersion", S)
    )
  )

  private def seq[A](r: Row, name: String): Vector[A] =
    Option(r.getAs[scala.collection.Seq[A]](name)).map(_.toVector).getOrElse(Vector.empty)

  private def opt[A](r: Row, name: String): Option[A] = Option(r.getAs[A](name))

  private def origins(r: Row, name: String): Vector[SnapshotRef] =
    seq[Row](r, name).map(OutputRows.snapshotRef)

  private def node(
      ctx: RunContext,
      id: String,
      tpe: GraphNodeType,
      label: String,
      props: Seq[(String, Option[String])],
      sources: Seq[String],
      upstream: Seq[SnapshotRef]
  ): GraphNode =
    GraphNode(
      nodeId = id,
      schemaVersion = SchemaVersions.Current,
      nodeType = tpe,
      label = label,
      properties = props.collect { case (k, Some(v)) => k -> v }.toMap,
      provenance = ctx.provenance(sources, upstream)
    )

  private def edge(
      ctx: RunContext,
      tpe: GraphEdgeType,
      from: String,
      to: String,
      evidence: Seq[String],
      props: Seq[(String, Option[String])],
      sources: Seq[String],
      upstream: Seq[SnapshotRef]
  ): GraphEdge = {
    val ev = IdEncoding.sortedDistinct(evidence)
    GraphEdge(
      // An ID that cannot be computed stays empty; the validator then rejects the edge.
      edgeId = StableIds.graphEdge(tpe, from, to, ctx.policyVersion, ev).getOrElse(""),
      schemaVersion = SchemaVersions.Current,
      fromId = from,
      edgeType = tpe,
      toId = to,
      policyVersion = ctx.policyVersion,
      sourceEvidenceIds = ev,
      properties = props.collect { case (k, Some(v)) => k -> v }.toMap,
      provenance = ctx.provenance(sources, upstream)
    )
  }

  private def violation(
      ctx: RunContext,
      code: String,
      entityIds: Seq[String],
      detail: String,
      sources: Seq[String],
      upstream: Seq[SnapshotRef]
  ): IntegrityViolation =
    IntegrityViolation(
      code = code,
      schemaVersion = SchemaVersions.Current,
      windowLabel = TimeWindow.AllLabel,
      entityIds = IdEncoding.sortedDistinct(entityIds),
      detail = detail,
      policyVersion = ctx.policyVersion,
      provenance = ctx.provenance(sources, upstream)
    )

  private def nodes(spark: SparkSession, ctx: RunContext, built: RDD[GraphNode]) =
    OutputRows.check(
      spark,
      built,
      OutputRows.GraphNodeSchema,
      OutputRows.nodeErrors,
      OutputRows.nodeRow,
      (n, es) =>
        OutputRows.invalidRecord(
          ctx,
          s"${n.nodeType.wire} node",
          Seq(n.nodeId),
          es,
          n.provenance.sourceRecordIds,
          n.provenance.upstreamSnapshots
        )
    )

  private def edges(spark: SparkSession, ctx: RunContext, built: RDD[GraphEdge]) =
    OutputRows.check(
      spark,
      built,
      OutputRows.GraphEdgeSchema,
      OutputRows.edgeErrors,
      OutputRows.edgeRow,
      (e, es) =>
        OutputRows.invalidRecord(
          ctx,
          s"${e.edgeType.wire} edge",
          Seq(e.edgeId, e.fromId, e.toId),
          es,
          e.provenance.sourceRecordIds,
          e.provenance.upstreamSnapshots
        )
    )

  /** Researcher info: the D4-7 identity status from core `IdentityStatus.classify`. */
  def researcherInfo(spark: SparkSession, in: CanonicalInputs): (DataFrame, DataFrame) = {
    val open = in.decisions.filter(col("decision").isin(UndecidedOutcomes*))
    val sides = open
      .select(col("sourceId").as("mentionId"), col("decisionId"), col("decision"))
      .union(open.select(col("targetId").as("mentionId"), col("decisionId"), col("decision")))
      .filter(col("mentionId").startsWith("am1:"))
    // Shuffle: join single-mention researchers to the open decisions on mentionId.
    val singleOpen = in.researchers
      .filter(size(col("mentionIds")) === 1)
      .select(col("researcherId"), col("mentionIds").getItem(0).as("mentionId"))
      .join(sides, Seq("mentionId"))
      .groupBy("researcherId", "mentionId")
      .agg(
        sort_array(collect_set(col("decisionId"))).as("openDecisionIds"),
        sort_array(collect_set(col("decision"))).as("openOutcomes")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)
    val joined = in.researchers.join(
      singleOpen.select("researcherId", "openDecisionIds", "openOutcomes"),
      Seq("researcherId"),
      "left"
    )
    val rows = joined.rdd.map { r =>
      val mentionIds = seq[String](r, "mentionIds")
      val outcomes = seq[String](r, "openOutcomes").flatMap(MatchOutcome.fromWire)
      val status = IdentityStatus
        .classify(mentionIds.size, outcomes)
        .fold(
          m => throw new IllegalStateException(s"${r.getAs[String]("researcherId")}: $m"),
          identity
        )
      Row(
        r.getAs[String]("researcherId"),
        r.getAs[String]("displayName"),
        r.getAs[String]("orcid"),
        mentionIds.size,
        seq[Row](r, "upstreamSnapshots"),
        seq[String](r, "openDecisionIds"),
        status.wire
      )
    }
    val info =
      spark.createDataFrame(rows, ResearcherInfoSchema).persist(StorageLevel.MEMORY_AND_DISK)
    (info, singleOpen)
  }

  /**
   * Per source work: the largest and smallest `MentionAuthorship.authorCount` (one row per source
   * work; a group by `sourceWorkId`).
   */
  private def authorshipCounts(in: CanonicalInputs): DataFrame =
    in.mentionAuthorships
      .groupBy("sourceWorkId")
      .agg(max(col("authorCount")).as("maMax"), min(col("authorCount")).as("maMin"))

  /**
   * `TEAM_SIZE_SOURCE_DISAGREEMENT` (review R-S1 F9): one violation per source work whose
   * `MentionTeam.authorCount` is not the single `MentionAuthorship.authorCount` of its authorships.
   * Expected 0 (Hadoop writes both from the same author list). Shuffle: a join on `sourceWorkId`.
   */
  def teamSizeDisagreements(ctx: RunContext, in: CanonicalInputs): RDD[IntegrityViolation] =
    in.teams
      .select(col("sourceWorkId"), col("authorCount").as("teamCount"))
      .join(authorshipCounts(in), Seq("sourceWorkId"))
      .filter(col("teamCount") =!= col("maMax") || col("maMin") =!= col("maMax"))
      .rdd
      .map { r =>
        val sw = r.getAs[String]("sourceWorkId")
        val team = r.getAs[Int]("teamCount")
        val lo = r.getAs[Int]("maMin")
        val hi = r.getAs[Int]("maMax")
        violation(
          ctx,
          TeamSizeSourceDisagreement,
          Seq(sw),
          s"source work $sw: MentionTeam.authorCount $team, MentionAuthorship.authorCount " +
            s"$lo..$hi; teamSize uses the maximum MentionAuthorship.authorCount, $hi",
          Seq(sw),
          Seq(ctx.hadoopSnapshot)
        )
      }

  /** Work info per resolved work: year (core `ResolvedWorkYear`), title, venue, team size. */
  def workInfo(spark: SparkSession, ctx: RunContext, in: CanonicalInputs): DataFrame = {
    // Shuffles: three left joins on sourceWorkId, then a group by resolvedWorkId (cluster-sized
    // lists). Member authorCount: the largest MentionAuthorship.authorCount of the source work
    // (§5.14), falling back to MentionTeam.authorCount (equal when the sources agree, F9).
    val members = in.resolvedWorks
      .join(
        in.teams.select(col("sourceWorkId"), col("year").as("teamYear"), col("authorCount")),
        Seq("sourceWorkId"),
        "left"
      )
      .join(authorshipCounts(in).select("sourceWorkId", "maMax"), Seq("sourceWorkId"), "left")
      .join(
        in.works.select(
          col("sourceWorkId"),
          col("title"),
          col("year").as("workYear"),
          col("venueId"),
          col("origin")
        ),
        Seq("sourceWorkId"),
        "left"
      )
      .select(
        col("resolvedWorkId"),
        struct(
          col("sourceWorkId"),
          col("recordWorkId"),
          col("clusterSourceWorkIds"),
          coalesce(col("teamYear"), col("workYear")).as("year"),
          col("title"),
          col("venueId"),
          coalesce(col("maMax"), col("authorCount")).as("authorCount"),
          col("origin")
        ).as("m")
      )
      .groupBy("resolvedWorkId")
      .agg(collect_list(col("m")).as("members"))
    val rows = members.rdd.map(r => workInfoRow(ctx, r.getString(0), seq[Row](r, "members")))
    spark.createDataFrame(rows, WorkInfoSchema).persist(StorageLevel.MEMORY_AND_DISK)
  }

  private def workInfoRow(ctx: RunContext, resolvedWorkId: String, raw: Vector[Row]): Row = {
    val ms = raw.sortWith((a, b) =>
      IdEncoding.compareUtf8(a.getAs[String]("sourceWorkId"), b.getAs[String]("sourceWorkId")) < 0
    )
    val first = ms.head
    val cluster = seq[String](first, "clusterSourceWorkIds")
    val yearMap = ms.map { m =>
      m.getAs[String]("sourceWorkId") ->
        MemberWorkYear(m.getAs[String]("recordWorkId"), opt[Int](m, "year"))
    }.toMap
    val rw = ResolvedWork(
      sourceWorkId = first.getAs[String]("sourceWorkId"),
      schemaVersion = SchemaVersions.Current,
      recordWorkId = first.getAs[String]("recordWorkId"),
      resolvedWorkId = resolvedWorkId,
      clusterSourceWorkIds = cluster,
      matchDecisionIds = Vector.empty,
      policyVersion = ResolvedWork.PolicyVersion,
      runId = ctx.runId
    )
    val ry = ResolvedWorkYear.of(rw, yearMap)
    val withRecord = ms.filter(m => m.getAs[String]("title") != null)
    val selected = withRecord
      .find(_.getAs[String]("recordWorkId") == resolvedWorkId)
      .orElse(withRecord.headOption)
    val teamSize = ms.flatMap(m => opt[Int](m, "authorCount")).maxOption.getOrElse(0)
    val memberYears = ms.map(m =>
      s"${m.getAs[String]("sourceWorkId")}=${opt[Int](m, "year").fold("undated")(_.toString)}"
    )
    val ups = ms.flatMap(m => opt[Row](m, "origin")).map(OutputRows.snapshotRef) ++
      Vector(ctx.erSnapshot, ctx.hadoopSnapshot)
    Row(
      resolvedWorkId,
      ry.year.map(Int.box).orNull,
      ry.disagreement,
      ry.invalidYearIgnored,
      selected.map(_.getAs[String]("title")).orNull,
      selected.flatMap(m => opt[String](m, "venueId")).orNull,
      selected
        .filter(m => m.getAs[String]("venueId") != null)
        .map(_.getAs[String]("sourceWorkId"))
        .orNull,
      teamSize,
      cluster.size,
      IdEncoding.sortedDistinct(cluster ++ ms.map(_.getAs[String]("sourceWorkId"))),
      memberYears,
      ups.distinct.sortBy(s => (s.sourceType.wire, s.snapshot)).map(OutputRows.snapshotRow)
    )
  }

  /**
   * The year diagnostics of work info rows (`WorkInfoSchema`): one
   * `RESOLVED_WORK_YEAR_DISAGREEMENT` per row with `disagreement`, one
   * `RESOLVED_WORK_YEAR_INVALID_IGNORED` per row with `invalidYearIgnored`.
   */
  def workYearViolations(ctx: RunContext, wInfo: DataFrame): RDD[IntegrityViolation] =
    wInfo
      .filter(col("disagreement") || col("invalidYearIgnored"))
      .rdd
      .flatMap { r =>
        val id = r.getAs[String]("resolvedWorkId")
        val ids = id +: seq[String](r, "memberIds")
        val years = seq[String](r, "memberYears").mkString(", ")
        val ups = origins(r, "origins")
        Vector(
          Option.when(r.getAs[Boolean]("disagreement"))(
            violation(
              ctx,
              IntegrityViolation.ResolvedWorkYearDisagreement,
              ids,
              s"members of resolved work $id carry different dated years ($years); " +
                s"year ${opt[Int](r, "year").fold("undated")(_.toString)} by ResolvedWorkYear",
              ids,
              ups
            )
          ),
          Option.when(r.getAs[Boolean]("invalidYearIgnored"))(
            violation(
              ctx,
              ResolvedWorkYearInvalidIgnored,
              ids,
              s"a member year of resolved work $id lies outside 1000..9999 and was ignored ($years)",
              ids,
              ups
            )
          )
        ).flatten
      }

  /** One attribute row per ID (deterministic: the smallest attribute struct), with all origins. */
  private def pick(df: DataFrame, key: String, attrs: Seq[String]): DataFrame =
    df.groupBy(key)
      .agg(
        min(struct(attrs.map(col)*)).as("v"),
        sort_array(collect_set(col("origin"))).as("origins"),
        count(lit(1)).as("copies")
      )

  /** Runs job 1. */
  def run(spark: SparkSession, ctx: RunContext, in: CanonicalInputs): CanonicalOutput = {
    val (rInfo, singleOpen) = researcherInfo(spark, in)
    val status = rInfo.select("researcherId", "identityStatus")
    val membership = in.researchers
      .select(col("researcherId"), explode(col("mentionIds")).as("mentionId"))
      .persist(StorageLevel.MEMORY_AND_DISK)

    // ---- Researcher nodes.
    val researcherNodes = nodes(
      spark,
      ctx,
      rInfo.rdd.map { r =>
        val id = r.getAs[String]("researcherId")
        node(
          ctx,
          id,
          GraphNodeType.Researcher,
          r.getAs[String]("displayName"),
          Seq(
            "displayName" -> Some(r.getAs[String]("displayName")),
            "identityStatus" -> Some(r.getAs[String]("identityStatus")),
            "mentionCount" -> Some(r.getAs[Int]("mentionCount").toString),
            "orcid" -> opt[String](r, "orcid")
          ),
          id +: seq[String](r, "openDecisionIds"),
          origins(r, "upstreamSnapshots") :+ ctx.erSnapshot
        )
      }
    )

    // ---- Work nodes and year diagnostics.
    val wInfo = workInfo(spark, ctx, in)
    val workNodes = nodes(
      spark,
      ctx,
      wInfo.rdd.map { r =>
        val id = r.getAs[String]("resolvedWorkId")
        val title = opt[String](r, "title")
        node(
          ctx,
          id,
          GraphNodeType.Work,
          title.getOrElse(id),
          Seq(
            "title" -> title,
            "year" -> opt[Int](r, "year").map(_.toString),
            "teamSize" -> Some(r.getAs[Int]("teamSize").toString),
            "sourceWorkCount" -> Some(r.getAs[Int]("sourceWorkCount").toString)
          ),
          seq[String](r, "memberIds"),
          origins(r, "origins")
        )
      }
    )
    val yearViolations: RDD[IntegrityViolation] = workYearViolations(ctx, wInfo)

    // ---- Topic, venue and institution nodes.
    val topicNodes = nodes(
      spark,
      ctx,
      pick(in.topics, "topicId", Seq("name")).rdd.map { r =>
        val id = r.getAs[String]("topicId")
        val name = r.getAs[Row]("v").getString(0)
        node(
          ctx,
          id,
          GraphNodeType.Topic,
          name,
          Seq("name" -> Some(name)),
          Seq(id),
          origins(r, "origins")
        )
      }
    )
    val venueNodes = nodes(
      spark,
      ctx,
      pick(in.venues, "venueId", Seq("name", "venueType")).rdd.map { r =>
        val id = r.getAs[String]("venueId")
        val v = r.getAs[Row]("v")
        node(
          ctx,
          id,
          GraphNodeType.Venue,
          v.getString(0),
          Seq("name" -> Some(v.getString(0)), "venueType" -> Some(v.getString(1))),
          Seq(id),
          origins(r, "origins")
        )
      }
    )
    val institutionNodes = nodes(
      spark,
      ctx,
      pick(in.institutions, "institutionId", Seq("name", "countryCode")).rdd.map { r =>
        val id = r.getAs[String]("institutionId")
        val v = r.getAs[Row]("v")
        node(
          ctx,
          id,
          GraphNodeType.Institution,
          v.getString(0),
          Seq("name" -> Some(v.getString(0)), "countryCode" -> Option(v.getString(1))),
          Seq(id),
          origins(r, "origins")
        )
      }
    )

    // ---- Author-mention nodes (every Hadoop mention; D4-7 keeps unresolved mentions).
    val mentionPick =
      pick(in.mentions, "mentionId", Seq("rawName", "position", "workId", "institutionIds"))
        .persist(StorageLevel.MEMORY_AND_DISK)
    val mentionRows = mentionPick
      .join(in.mentionAuthorships.select("mentionId", "sourceWorkId"), Seq("mentionId"), "left")
      .join(membership, Seq("mentionId"), "left")
      .join(status, Seq("researcherId"), "left")
    val mentionNodes = nodes(
      spark,
      ctx,
      mentionRows.rdd.map { r =>
        val id = r.getAs[String]("mentionId")
        val v = r.getAs[Row]("v")
        val ups = origins(r, "origins")
        node(
          ctx,
          id,
          GraphNodeType.AuthorMention,
          v.getString(0),
          Seq(
            "rawName" -> Some(v.getString(0)),
            "position" -> Some(v.getInt(1).toString),
            "sourceType" -> ups.headOption.map(_.sourceType.wire),
            "sourceWorkId" -> opt[String](r, "sourceWorkId"),
            "identityStatus" -> opt[String](r, "identityStatus")
          ),
          Seq(id),
          ups
        )
      }
    )
    val mentionWithoutResearcher: RDD[IntegrityViolation] =
      mentionPick.join(membership, Seq("mentionId"), "left_anti").rdd.map { r =>
        val id = r.getAs[String]("mentionId")
        violation(
          ctx,
          MentionWithoutResearcher,
          Seq(id),
          s"author mention $id is held by no canonical researcher of the entity-resolution run",
          Seq(id),
          origins(r, "origins") :+ ctx.erSnapshot
        )
      }

    // ---- Edges from authorships: AUTHORED and RESOLVES_TO.
    val authoredEdges = edges(
      spark,
      ctx,
      in.authorships.rdd.map { r =>
        val au = r.getAs[String]("authorshipId")
        edge(
          ctx,
          GraphEdgeType.Authored,
          r.getAs[String]("researcherId"),
          r.getAs[String]("workId"),
          Seq(au),
          Seq(
            "authorshipId" -> Some(au),
            "mentionId" -> Some(r.getAs[String]("mentionId")),
            "position" -> Some(r.getAs[Int]("position").toString),
            "confidence" -> Some(r.getAs[Double]("confidence").toString)
          ),
          Seq(au),
          origins(r, "upstreamSnapshots") :+ ctx.erSnapshot
        )
      }
    )
    val resolvesToEdges = edges(
      spark,
      ctx,
      in.authorships.join(status, Seq("researcherId"), "left").rdd.map { r =>
        val au = r.getAs[String]("authorshipId")
        val md = opt[String](r, "matchDecisionId")
        edge(
          ctx,
          GraphEdgeType.ResolvesTo,
          r.getAs[String]("mentionId"),
          r.getAs[String]("researcherId"),
          Seq(md.getOrElse(au)),
          Seq(
            "confidence" -> Some(r.getAs[Double]("confidence").toString),
            "identityStatus" -> opt[String](r, "identityStatus")
          ),
          md.toSeq :+ au,
          origins(r, "upstreamSnapshots") :+ ctx.erSnapshot
        )
      }
    )
    val mentionWithoutWork: RDD[IntegrityViolation] =
      membership.join(in.authorships.select("mentionId"), Seq("mentionId"), "left_anti").rdd.map {
        r =>
          val m = r.getAs[String]("mentionId")
          val rid = r.getAs[String]("researcherId")
          violation(
            ctx,
            IntegrityViolation.MentionWithoutWork,
            Seq(m, rid),
            s"author mention $m of researcher $rid has no authorship (no resolved work)",
            Seq(m, rid),
            Seq(ctx.erSnapshot)
          )
      }

    // ---- HAS_TOPIC: work-topic links mapped to resolved works.
    val topicLinks = in.workTopics
      .filter(col("topicId").isNotNull)
      .join(in.resolvedWorks.select("sourceWorkId", "resolvedWorkId"), Seq("sourceWorkId"))
      .groupBy("resolvedWorkId", "topicId")
      .agg(
        sort_array(collect_set(col("sourceWorkId"))).as("evidence"),
        max(col("sourceScore")).as("score"),
        sort_array(collect_set(col("origin"))).as("origins")
      )
    val hasTopicEdges = edges(
      spark,
      ctx,
      topicLinks.rdd.map { r =>
        val ev = seq[String](r, "evidence")
        edge(
          ctx,
          GraphEdgeType.HasTopic,
          r.getAs[String]("resolvedWorkId"),
          r.getAs[String]("topicId"),
          ev,
          Seq("score" -> opt[Double](r, "score").map(_.toString)),
          ev,
          origins(r, "origins") :+ ctx.erSnapshot
        )
      }
    )

    // ---- PUBLISHED_IN: the venue of the member selected for the title.
    val publishedInEdges = edges(
      spark,
      ctx,
      wInfo.filter(col("venueId").isNotNull).rdd.map { r =>
        val sw = r.getAs[String]("venueSourceWorkId")
        edge(
          ctx,
          GraphEdgeType.PublishedIn,
          r.getAs[String]("resolvedWorkId"),
          r.getAs[String]("venueId"),
          Seq(sw),
          Seq.empty,
          Seq(sw),
          origins(r, "origins")
        )
      }
    )

    // ---- AFFILIATED_WITH: researcher to institution, evidence = the mentions that carry it.
    val affiliations = mentionPick
      .select(
        col("mentionId"),
        explode(col("v.institutionIds")).as("institutionId"),
        col("origins")
      )
      .join(membership, Seq("mentionId"))
      .select(
        col("researcherId"),
        col("institutionId"),
        col("mentionId"),
        explode(col("origins")).as("origin")
      )
      .groupBy("researcherId", "institutionId")
      .agg(
        sort_array(collect_set(col("mentionId"))).as("evidence"),
        sort_array(collect_set(col("origin"))).as("origins")
      )
    val affiliatedEdges = edges(
      spark,
      ctx,
      affiliations.rdd.map { r =>
        val ev = seq[String](r, "evidence")
        edge(
          ctx,
          GraphEdgeType.AffiliatedWith,
          r.getAs[String]("researcherId"),
          r.getAs[String]("institutionId"),
          ev,
          Seq.empty,
          ev,
          origins(r, "origins") :+ ctx.erSnapshot
        )
      }
    )

    // ---- Integrity: every edge endpoint against the node tables.
    val nodeTables = Vector(
      GraphLayout.Types.Researcher -> researcherNodes,
      GraphLayout.Types.Work -> workNodes,
      GraphLayout.Types.Topic -> topicNodes,
      GraphLayout.Types.Venue -> venueNodes,
      GraphLayout.Types.Institution -> institutionNodes,
      GraphLayout.Types.AuthorMention -> mentionNodes
    )
    val nodeIds = nodeTables
      .map(_._2.rows.select(col("nodeId").as("id")))
      .reduce(_.union(_))
      .distinct()
      .persist(StorageLevel.MEMORY_AND_DISK)
    val edgeTables = Vector(
      GraphLayout.Types.Authored -> authoredEdges,
      GraphLayout.Types.ResolvesTo -> resolvesToEdges,
      GraphLayout.Types.HasTopic -> hasTopicEdges,
      GraphLayout.Types.PublishedIn -> publishedInEdges,
      GraphLayout.Types.AffiliatedWith -> affiliatedEdges
    )
    val checkedEdges =
      edgeTables.map((t, c) => t -> Integrity.endpoints(ctx, c.rows, nodeIds))

    val outputInvalid: RDD[IntegrityViolation] =
      (nodeTables.map(_._2.violations) ++ edgeTables.map(_._2.violations)).reduce(_ ++ _)
    val allViolations: RDD[IntegrityViolation] =
      spark.sparkContext.union(
        Seq(
          yearViolations,
          mentionWithoutResearcher,
          mentionWithoutWork,
          teamSizeDisagreements(ctx, in),
          outputInvalid
        ) ++
          checkedEdges.map(_._2.violations)
      )
    val (violationRows, violationRejects) = OutputRows.violationsFrame(spark, allViolations)
    val violationsDf = violationRows.persist(StorageLevel.MEMORY_AND_DISK)

    val unresolved = singleOpen
      .join(rInfo.select("researcherId", "identityStatus"), Seq("researcherId"))
      .filter(col("identityStatus") === IdentityStatus.SingletonUndecided.wire)
      .select(
        col("mentionId"),
        col("researcherId"),
        col("identityStatus"),
        col("openDecisionIds"),
        col("openOutcomes"),
        lit(ctx.runId).as("runId"),
        lit(ctx.policyVersion).as("policyVersion")
      )

    val tables =
      nodeTables.map((t, c) => OutputTable(GraphLayout.Families.Nodes, t, c.rows, "nodeId")) ++
        checkedEdges.map((t, c) => OutputTable(GraphLayout.Families.Edges, t, c.kept, "edgeId")) :+
        OutputTable(
          GraphLayout.Families.IntegrityViolations,
          IntegrityTableType,
          violationsDf,
          "code"
        )

    // ---- Counters (each a scalar from a persisted frame or a small aggregate).
    val c = scala.collection.mutable.LinkedHashMap.empty[String, Long]
    nodeTables.foreach { (t, ch) =>
      // Bounded: a scalar.
      c(s"nodes.$t") = ch.rows.count()
      c(s"nodes.$t.invalid") = ch.invalid
    }
    checkedEdges.foreach { (t, ch) =>
      // Bounded: a scalar.
      c(s"edges.$t") = ch.kept.count()
      c(s"edges.$t.endpointMissing") = ch.missing
    }
    edgeTables.foreach((t, ch) => c(s"edges.$t.invalid") = ch.invalid)
    val statusCounts: CMap[String, Long] = countBy(rInfo, "identityStatus")
    IdentityStatus.values.foreach(s =>
      c(s"researchers.${s.wire}") = statusCounts.getOrElse(s.wire, 0L)
    )
    val codeCounts: CMap[String, Long] = countBy(violationsDf, "code")
    (IntegrityViolation.InitialCodes ++ Seq(
      MentionWithoutResearcher,
      ResolvedWorkYearInvalidIgnored,
      TeamSizeSourceDisagreement,
      OutputRows.OutputRecordInvalid
    )).foreach(code => c(s"violations.$code") = codeCounts.getOrElse(code, 0L))
    // Bounded: a scalar.
    c("violations.rejectedByValidator") = violationRejects.count()
    // Bounded: a scalar.
    c("works.undated") = wInfo.filter(col("year").isNull).count()
    // Bounded: a scalar.
    c("authorMentions.duplicateIds") = mentionPick.filter(col("copies") > 1).count()
    // Bounded: a scalar.
    c("unresolvedMentions") = unresolved.count()
    // Bounded: one row of two scalars.
    val bounds = wInfo.agg(min(col("year")), max(col("year"))).head()
    val minYear = Option(bounds.get(0)).map(_.asInstanceOf[Int])
    val maxYear = Option(bounds.get(1)).map(_.asInstanceOf[Int])

    CanonicalOutput(tables, unresolved, c.toMap, minYear, maxYear, wInfo, status)
  }

  /** The integrity-violations type of job 1. */
  val IntegrityTableType: String = "canonical-build"

  /**
   * Counts per value of a low-cardinality column (identity statuses, violation codes): at most one
   * row per distinct value, bounded by the enum or code set.
   */
  private def countBy(df: DataFrame, column: String): CMap[String, Long] =
    // Bounded: one row per distinct value of an enum-like column.
    df.groupBy(column).count().collect().map(r => r.getString(0) -> r.getLong(1)).toMap
}
