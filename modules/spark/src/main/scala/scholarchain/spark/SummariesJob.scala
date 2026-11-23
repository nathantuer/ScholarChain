package scholarchain.spark

import org.apache.hadoop.conf.Configuration
import org.apache.spark.rdd.RDD
import org.apache.spark.sql.expressions.Window
import org.apache.spark.sql.functions.*
import org.apache.spark.sql.types.{ArrayType, DataType, DataTypes, MapType, StructField, StructType}
import org.apache.spark.sql.{Column, DataFrame, Row, SparkSession}
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.layout.GraphLayout
import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.{Validation, ValidationError}

/**
 * The input tables of job 10, each a written output frame of jobs 1 to 8 (Parquet mapping §6.7).
 * Windowed frames hold every window; the job filters.
 */
final case class SummaryInputs(
    headline: TimeWindow,
    windows: Vector[TimeWindow],
    metrics: DataFrame,
    components: DataFrame,
    communities: DataFrame,
    bridges: DataFrame,
    crossEdges: DataFrame,
    coauthored: DataFrame,
    researcherNodes: DataFrame,
    workNodes: DataFrame,
    topicNodes: DataFrame,
    authored: DataFrame,
    hasTopic: DataFrame,
    paths: DataFrame
)

/**
 * Job 10's tables, the checked rows (for the long-text copies), violations and counters. `release`
 * unpersists the frames the job cached (review R-S5 finding 6); call it after the tables and the
 * text copies are written.
 */
final case class SummariesOutput(
    tables: Vector[OutputTable],
    rows: DataFrame,
    violations: RDD[IntegrityViolation],
    counters: Map[String, Long],
    release: () => Unit = () => ()
)

/**
 * Job 10: semantic-context preparation (README :1320-1322; CONTRACTS.md §3.5 `ss1:`, §5.15
 * `SemanticSummary`; work order S5). Deterministic templates (`p6-summary-v1`, no LLM) over the
 * computed tables. Every number in a text is either a value of a written table or one of three
 * documented **aggregates** over a written table (review R-S5 finding 1; SPARK.md §8j):
 *   - a community's `crossCommunities` (the number of rows of
 *     `metrics/type=cross-community-edges/window=<headline>/` with `communityA` or `communityB`
 *     equal to the community) and `crossJointPublications` (the sum of their
 *     `jointPublicationCount`);
 *   - a topic's `workCount` (the number of `HAS_TOPIC` rows of `edges/type=has-topic/window=all/`
 *     from the topic whose work node in `nodes/type=work/window=all/` has a year).
 *
 * Each aggregate carries its rule in `metricsUsed` (`<name>.source`); the rows it counts are in
 * `evidenceIds` when there are at most [[AggregateEvidenceLimit]] of them (the partner community
 * IDs, or the counted work IDs and their `HAS_TOPIC` edge IDs), otherwise the rule's table key is
 * the evidence. Every summary lists the stable IDs it used (`evidenceIds`). SPARK.md, "Job 10".
 */
object SummariesJob {

  /**
   * The thresholds of job 10. Production uses [[Params.Default]]; tests may lower them through
   * `GraphRun.execute(summaryParams = ...)` so a small fixture reaches the community and long-text
   * paths (review R-S5 finding 2). The run manifest records the values used.
   */
  final case class Params(minCommunitySize: Long, textRefThreshold: Int)

  object Params {
    val Default: Params = Params(MinCommunitySize, TextRefThreshold)
  }

  /** Most rows of an aggregate listed in `evidenceIds` (above it, the rule's table key only). */
  val AggregateEvidenceLimit: Int = 20

  val TemplateVersion: String = "p6-summary-v1"

  /** Most coauthors listed in a researcher summary (by joint publications, then smallest ID). */
  val TopCoauthors: Int = 5

  /** Most representative works listed in a researcher summary (the first works attaining M_r). */
  val RepresentativeWorks: Int = 3

  /** Most topics listed in a researcher or work summary. */
  val MaxTopics: Int = 5

  /** Smallest community that gets a summary. */
  val MinCommunitySize: Long = 5L

  /** Members listed in a community summary (highest weighted degree, then smallest ID). */
  val TopMembers: Int = 5

  /** Researchers of the headline window whose max-team works get work summaries (by W_r). */
  val TopResearchers: Int = 5

  /** Most authors and works listed in a work or topic summary. */
  val MaxAuthors: Int = 20
  val TopicWorks: Int = 3

  /** Texts longer than this many code points also get a text-file copy (`textRef`). */
  val TextRefThreshold: Int = 2000

  /** The graph type of the text-file copies (`semantic-summaries/type=summary-text/`). */
  val TextType: String = "summary-text"

  /** The graph type of the summaries of one subject type. */
  def typeOf(t: SummarySubjectType): String = t.wire.toLowerCase(java.util.Locale.ROOT)

  // ---- Facts gathered for one summary (plain values; the templates are pure functions).

  final case class Coauthor(
      id: String,
      name: String,
      joint: Long,
      first: Option[Int],
      last: Option[Int],
      edgeId: String,
      coauthorEdgeId: Option[String]
  )

  final case class WorkRef(
      id: String,
      title: Option[String],
      year: Option[Int],
      authorshipIds: Vector[String]
  )

  final case class TopicRef(id: String, name: String)

  final case class ResearcherFacts(
      id: String,
      name: String,
      window: TimeWindow,
      publications: Long,
      coauthors: Long,
      occurrences: Long,
      average: Double,
      maxTeam: Long,
      weightedDegree: Double,
      identityStatus: String,
      ambiguousLinks: Long,
      componentId: String,
      componentSize: Option[Long],
      communityId: Option[String],
      communitySize: Option[Long],
      participation: Option[Double],
      communitiesConnected: Option[Double],
      crossDegree: Option[Double],
      coreness: Option[Int],
      topCoauthors: Vector[Coauthor],
      works: Vector[WorkRef],
      topics: Vector[TopicRef]
  )

  final case class Member(id: String, name: String, weightedDegree: Option[Double])

  /**
   * `crossCommunities` and `crossJoint` are aggregates (see the object's scaladoc); `partners` are
   * the other communities of the counted rows (sorted), at most [[AggregateEvidenceLimit]].
   */
  final case class CommunityFacts(
      id: String,
      window: TimeWindow,
      size: Long,
      members: Vector[Member],
      crossCommunities: Long,
      crossJoint: Long,
      partners: Vector[String] = Vector.empty
  )

  final case class Step(
      fromId: String,
      fromName: String,
      toId: String,
      toName: String,
      edgeId: String,
      joint: Option[Long],
      first: Option[Int],
      last: Option[Int],
      coauthorEdgeId: Option[String]
  )

  final case class PathFacts(
      pathId: String,
      window: TimeWindow,
      sourceId: String,
      sourceName: String,
      targetId: String,
      targetName: String,
      hops: Int,
      shortestPathCount: Option[Long],
      steps: Vector[Step]
  )

  final case class Author(id: String, name: String, authorshipIds: Vector[String])

  final case class WorkFacts(
      id: String,
      window: TimeWindow,
      title: Option[String],
      year: Option[Int],
      teamSize: Option[Int],
      sourceWorkCount: Option[Int],
      authors: Vector[Author],
      topics: Vector[TopicRef]
  )

  final case class TopicWork(id: String, title: Option[String], edgeId: String)

  /**
   * `workCount` is an aggregate (see the object's scaladoc); `works` are the first counted works by
   * ID (at most [[AggregateEvidenceLimit]]); the text names the first [[TopicWorks]] of them.
   */
  final case class TopicFacts(
      id: String,
      name: String,
      window: TimeWindow,
      workCount: Long,
      works: Vector[TopicWork]
  )

  // ---- Rendering.

  /** A number as written in a text: whole values without a fraction, others with 4 decimals. */
  def num(d: Double): String =
    if (d.isWhole && math.abs(d) < 1e15) d.toLong.toString
    else
      BigDecimal(d)
        .setScale(4, BigDecimal.RoundingMode.HALF_UP)
        .bigDecimal
        .stripTrailingZeros
        .toPlainString

  private def years(first: Option[Int], last: Option[Int]): String =
    (first, last) match {
      case (Some(f), Some(l)) => s", $f to $l"
      case _ => ""
    }

  private def titled(id: String, title: Option[String], year: Option[Int]): String =
    s"\"${title.getOrElse(id)}\" ($id${year.fold("")(y => s", $y")})"

  /**
   * A count with its noun: singular when the rendered number is exactly `1` (review R-FINAL finding
   * 11: "1 publication", "1 joint publication").
   */
  def counted(n: Long, one: String, many: String): String =
    if (n == 1L) s"1 $one" else s"$n $many"

  /** As [[counted]] for a number rendered with [[num]]. */
  def countedNum(d: Double, one: String, many: String): String = {
    val s = num(d)
    if (s == "1") s"1 $one" else s"$s $many"
  }

  def researcherText(f: ResearcherFacts): String = {
    val b = new StringBuilder
    b ++= s"Researcher ${f.name} (${f.id}) in window ${f.window.label}: "
    b ++= s"${counted(f.publications, "publication", "publications")}, "
    b ++= s"${counted(f.coauthors, "distinct coauthor", "distinct coauthors")}, "
    b ++= s"${counted(f.occurrences, "coauthor occurrence", "coauthor occurrences")}, "
    // Review R-S5R NIT 5: number agreement ("on average 1 coauthor per paper").
    b ++= s"on average ${countedNum(f.average, "coauthor", "coauthors")} per paper, "
    b ++= s"at most ${counted(f.maxTeam, "coauthor", "coauthors")} on one paper, "
    b ++= s"weighted degree ${num(f.weightedDegree)}. "
    b ++= s"Identity status ${f.identityStatus}; "
    b ++= s"${counted(f.ambiguousLinks, "ambiguous coauthor link", "ambiguous coauthor links")}. "
    b ++= s"Component ${f.componentId}"
    f.componentSize.foreach(s => b ++= s" with ${counted(s, "researcher", "researchers")}")
    b ++= ". "
    f.communityId.foreach { c =>
      b ++= s"Community $c"
      f.communitySize.foreach(s => b ++= s" with ${counted(s, "researcher", "researchers")}")
      b ++= ". "
    }
    val bridge = Vector(
      f.participation.map(v => s"participation coefficient ${num(v)}"),
      f.communitiesConnected.map(v =>
        s"${countedNum(v, "community connected", "communities connected")}"
      ),
      f.crossDegree.map(v => s"cross-community degree ${num(v)}")
    ).flatten
    if (bridge.nonEmpty) b ++= s"Bridge measures: ${bridge.mkString(", ")}. "
    f.coreness.foreach(k => b ++= s"Coreness $k. ")
    if (f.topCoauthors.nonEmpty)
      b ++= "Top coauthors by joint publications: " + f.topCoauthors
        .map(c =>
          s"${c.name} (${c.id}), ${counted(c.joint, "joint publication", "joint publications")}" +
            years(c.first, c.last)
        )
        .mkString("; ") + ". "
    if (f.works.nonEmpty)
      b ++= "Representative works (attaining the maximum team size): " +
        f.works.map(w => titled(w.id, w.title, w.year)).mkString("; ") + ". "
    if (f.topics.nonEmpty)
      b ++= "Topics: " + f.topics.map(t => s"${t.name} (${t.id})").mkString("; ") + ". "
    b.result().trim
  }

  def researcherEvidence(f: ResearcherFacts): Vector[String] =
    Vector(f.id, f.componentId) ++ f.communityId.toVector ++
      f.topCoauthors.flatMap(c => Vector(c.id, c.edgeId) ++ c.coauthorEdgeId) ++
      f.works.flatMap(w => w.id +: w.authorshipIds) ++ f.topics.map(_.id)

  def researcherMetrics(f: ResearcherFacts): Map[String, String] =
    Map(
      "publicationCount" -> f.publications.toString,
      "distinctCoauthorCount" -> f.coauthors.toString,
      "totalCoauthorOccurrences" -> f.occurrences.toString,
      "averageCoauthorsPerPaper" -> f.average.toString,
      "maximumCoauthorsOnOnePaper" -> f.maxTeam.toString,
      "weightedDegree" -> f.weightedDegree.toString,
      "ambiguousCoauthorLinks" -> f.ambiguousLinks.toString,
      "identityStatus" -> f.identityStatus,
      "componentId" -> f.componentId
    ) ++ f.componentSize.map("componentSize" -> _.toString) ++
      f.communityId.map("communityId" -> _) ++
      f.communitySize.map("communitySize" -> _.toString) ++
      f.participation.map("participationCoefficient" -> _.toString) ++
      f.communitiesConnected.map("communitiesConnected" -> _.toString) ++
      f.crossDegree.map("crossCommunityDegree" -> _.toString) ++
      f.coreness.map("coreness" -> _.toString)

  def communityText(f: CommunityFacts): String = {
    val members = f.members
      .map(m =>
        s"${m.name} (${m.id})${m.weightedDegree.fold("")(w => s", weighted degree ${num(w)}")}"
      )
      .mkString("; ")
    s"Community ${f.id} in window ${f.window.label} has " +
      s"${counted(f.size, "researcher", "researchers")}. " +
      s"Members with the highest weighted degree: $members. " +
      s"It shares cross-community edges with " +
      s"${counted(f.crossCommunities, "other community", "other communities")}, carrying " +
      s"${counted(f.crossJoint, "joint publication", "joint publications")} in all. " +
      "Community IDs are not comparable across windows."
  }

  def pathText(f: PathFacts): String = {
    val head =
      s"Path ${f.pathId} in window ${f.window.label}: from ${f.sourceName} (${f.sourceId}) to " +
        s"${f.targetName} (${f.targetId}) in ${counted(f.hops.toLong, "hop", "hops")}" +
        f.shortestPathCount.fold("")(n => s" (${counted(n, "shortest path", "shortest paths")})") +
        "."
    val steps = f.steps.zipWithIndex.map { (s, i) =>
      s" Hop ${i + 1}: ${s.fromName} (${s.fromId}) and ${s.toName} (${s.toId})" +
        s.joint.fold("")(j => s", ${counted(j, "joint publication", "joint publications")}") +
        years(s.first, s.last) + "."
    }
    head + steps.mkString
  }

  def workText(f: WorkFacts): String = {
    val b = new StringBuilder
    b ++= s"Work ${titled(f.id, f.title, f.year)} in window ${f.window.label}"
    f.teamSize.foreach(t => b ++= s": team size $t")
    f.sourceWorkCount.foreach(n =>
      b ++= s", ${counted(n.toLong, "source record", "source records")}"
    )
    b ++= ". "
    if (f.authors.nonEmpty)
      b ++= "Authors: " + f.authors.map(a => s"${a.name} (${a.id})").mkString("; ") + ". "
    if (f.topics.nonEmpty)
      b ++= "Topics: " + f.topics.map(t => s"${t.name} (${t.id})").mkString("; ") + ". "
    b.result().trim
  }

  def topicText(f: TopicFacts): String =
    s"Topic ${f.name} (${f.id}) in window ${f.window.label} is attached to " +
      s"${counted(f.workCount, "dated resolved work", "dated resolved works")}. Works: " + f.works
        .take(TopicWorks)
        .map(w => titled(w.id, w.title, None))
        .mkString("; ") + "."

  /** The rule of a community's two aggregates, recorded in `metricsUsed` (R-S5 finding 1). */
  def crossSource(f: CommunityFacts): String =
    s"metrics/type=cross-community-edges/window=${f.window.label}: the rows with communityA or " +
      s"communityB = ${f.id}; crossCommunities = their number, crossJointPublications = the sum " +
      "of their jointPublicationCount"

  /** The rule of a topic's `workCount`, recorded in `metricsUsed` (R-S5 finding 1). */
  def workCountSource(f: TopicFacts): String =
    s"edges/type=has-topic/window=all: the rows with toId = ${f.id} whose fromId is a node of " +
      "nodes/type=work/window=all with a year; workCount = their number"

  /**
   * A community summary's evidence: the community, the listed members, and the partner communities
   * when there are at most [[AggregateEvidenceLimit]] of them.
   */
  def communityEvidence(f: CommunityFacts): Vector[String] =
    (f.id +: f.members.map(_.id)) ++
      (if (f.crossCommunities <= AggregateEvidenceLimit) f.partners else Vector.empty)

  def communityMetrics(f: CommunityFacts): Map[String, String] =
    Map(
      "communitySize" -> f.size.toString,
      "crossCommunities" -> f.crossCommunities.toString,
      "crossJointPublications" -> f.crossJoint.toString,
      "crossCommunities.source" -> crossSource(f),
      "crossCommunities.evidence" ->
        (if (f.crossCommunities <= AggregateEvidenceLimit) "partner community IDs listed"
         else s"more than $AggregateEvidenceLimit rows; the source rule's table key")
    ) ++ f.members.flatMap(x => x.weightedDegree.map(w => s"weightedDegree.${x.id}" -> w.toString))

  /**
   * A topic summary's evidence: the topic, and the counted works with their `HAS_TOPIC` edges when
   * there are at most [[AggregateEvidenceLimit]] of them, otherwise the works the text names.
   */
  def topicEvidence(f: TopicFacts): Vector[String] = {
    val ws = if (f.workCount <= AggregateEvidenceLimit) f.works else f.works.take(TopicWorks)
    (f.id +: ws.map(_.id)) ++ ws.map(_.edgeId)
  }

  def topicMetrics(f: TopicFacts): Map[String, String] =
    Map(
      "workCount" -> f.workCount.toString,
      "workCount.source" -> workCountSource(f),
      "workCount.evidence" ->
        (if (f.workCount <= AggregateEvidenceLimit) "every counted work ID listed"
         else s"more than $AggregateEvidenceLimit rows; the source rule's table key")
    )

  /**
   * One summary record: the `ss1:` ID over the full text and the sorted distinct evidence IDs;
   * `textRef` set (to `textDir` + the ID's hex + `.txt`) when the text is longer than
   * `textRefThreshold` code points ([[TextRefThreshold]] unless a test lowers it). Left when the ID
   * cannot be built.
   */
  def summary(
      ctx: RunContext,
      tpe: SummarySubjectType,
      subjectId: String,
      window: TimeWindow,
      text: String,
      evidence: Vector[String],
      metricsUsed: Map[String, String],
      textDir: String,
      textRefThreshold: Int = TextRefThreshold
  ): Either[String, SemanticSummary] = {
    val ev = IdEncoding.sortedDistinct(evidence)
    StableIds
      .semanticSummary(
        tpe,
        subjectId,
        window.startYear,
        window.endYear,
        TemplateVersion,
        IdEncoding.textHash(text),
        ev
      )
      .map { id =>
        val long = text.codePointCount(0, text.length) > textRefThreshold
        SemanticSummary(
          summaryId = id,
          schemaVersion = SchemaVersions.Current,
          windowLabel = window.label,
          subjectType = tpe,
          subjectId = subjectId,
          text = text,
          textRef = Option.when(long)(s"$textDir${id.stripPrefix("ss1:")}.txt"),
          evidenceIds = ev,
          metricsUsed = metricsUsed,
          templateVersion = TemplateVersion,
          policyVersion = ctx.policyVersion,
          provenance = ctx.provenance(ev, Vector(ctx.erSnapshot, ctx.hadoopSnapshot))
        )
      }
  }

  // ---- Parquet mapping.

  private val S = DataTypes.StringType
  private val I = DataTypes.IntegerType
  private def sf(n: String, t: DataType, nullable: Boolean = false) = StructField(n, t, nullable)

  /** The Parquet mapping (§6.7) of `SemanticSummary`, in record field order. */
  val SummarySchema: StructType = StructType(
    Array(
      sf("summaryId", S),
      sf("schemaVersion", I),
      sf("windowLabel", S),
      sf("subjectType", S),
      sf("subjectId", S),
      sf("text", S),
      sf("textRef", S, nullable = true),
      sf("evidenceIds", ArrayType(S, false)),
      sf("metricsUsed", MapType(S, S, false)),
      sf("templateVersion", S),
      sf("policyVersion", S),
      sf("provenance", OutputRows.ProvenanceType)
    )
  )

  def summaryRow(s: SemanticSummary): Row =
    Row(
      s.summaryId,
      s.schemaVersion,
      s.windowLabel,
      s.subjectType.wire,
      s.subjectId,
      s.text,
      s.textRef.orNull,
      s.evidenceIds,
      s.metricsUsed,
      s.templateVersion,
      s.policyVersion,
      OutputRows.provenanceRow(s.provenance)
    )

  // ---- Row helpers.

  private def opt[A](r: Row, name: String): Option[A] = {
    val i = r.fieldIndex(name)
    if (r.isNullAt(i)) None else Some(r.getAs[A](i))
  }

  private def rowsOf(r: Row, name: String): Vector[Row] =
    opt[scala.collection.Seq[Row]](r, name)
      .map(_.toVector.filter(_ != null))
      .getOrElse(Vector.empty)

  private def strs(r: Row, name: String): Vector[String] =
    opt[scala.collection.Seq[String]](r, name).map(_.toVector).getOrElse(Vector.empty)

  private def prop(name: String): Column = col("properties").getItem(name)

  /** `COAUTHORED_WITH` rows as (windowLabel, a, b, joint, first, last, edgeId, ce). */
  private def edgeInfo(coauthored: DataFrame): DataFrame =
    coauthored.select(
      prop("windowLabel").as("windowLabel"),
      col("fromId").as("a"),
      col("toId").as("b"),
      prop("jointPublicationCount").cast(DataTypes.LongType).as("joint"),
      prop("firstCollaborationYear").cast(DataTypes.IntegerType).as("first"),
      prop("lastCollaborationYear").cast(DataTypes.IntegerType).as("last"),
      col("edgeId"),
      element_at(col("sourceEvidenceIds"), 1).as("ce")
    )

  private def coauthorOf(x: Row): Coauthor =
    Coauthor(
      id = x.getAs[String]("x"),
      name = Option(x.getAs[String]("xname")).getOrElse(x.getAs[String]("x")),
      joint = x.getAs[Long]("joint"),
      first = opt[Int](x, "first"),
      last = opt[Int](x, "last"),
      edgeId = x.getAs[String]("edgeId"),
      coauthorEdgeId = opt[String](x, "ce")
    )

  /** Builds every summary record (not yet validated). */
  def build(
      ctx: RunContext,
      in: SummaryInputs,
      textDirs: Map[String, String],
      params: Params = Params.Default
  ): RDD[Either[String, SemanticSummary]] = {
    val hw = in.headline
    val threshold = params.textRefThreshold
    val minCommunity = params.minCommunitySize
    val wl = col("windowLabel") === hw.label
    val windowsByLabel = in.windows.map(w => w.label -> w).toMap
    val names = in.researcherNodes.select(col("nodeId").as("rid"), col("label").as("name"))
    val m = in.metrics.filter(wl)
    val works = in.workNodes.select(
      col("nodeId").as("workId"),
      prop("title").as("title"),
      prop("year").cast(DataTypes.IntegerType).as("year"),
      prop("teamSize").cast(DataTypes.IntegerType).as("teamSize"),
      prop("sourceWorkCount").cast(DataTypes.IntegerType).as("sourceWorkCount")
    )
    val authored = in.authored.select(
      col("fromId").as("rid"),
      col("toId").as("workId"),
      prop("authorshipId").as("au")
    )
    val hasTopic =
      in.hasTopic.select(col("fromId").as("workId"), col("toId").as("topicId"), col("edgeId"))
    val topicNames = in.topicNodes.select(col("nodeId").as("topicId"), col("label").as("tname"))
    val edges = edgeInfo(in.coauthored)

    // ---- Researchers of the headline window. Shuffles: the rank window over r, the joins on r.
    val dirs = edges
      .filter(wl)
      .select(
        col("a").as("r"),
        col("b").as("x"),
        col("joint"),
        col("first"),
        col("last"),
        col("edgeId"),
        col("ce")
      )
      .union(
        edges
          .filter(wl)
          .select(
            col("b").as("r"),
            col("a").as("x"),
            col("joint"),
            col("first"),
            col("last"),
            col("edgeId"),
            col("ce")
          )
      )
    val top = dirs
      .withColumn(
        "rank",
        row_number().over(Window.partitionBy("r").orderBy(desc("joint"), asc("x")))
      )
      .filter(col("rank") <= TopCoauthors)
      .join(names.select(col("rid").as("x"), col("name").as("xname")), Seq("x"), "left")
      .groupBy("r")
      .agg(
        sort_array(
          collect_list(
            struct(
              col("rank"),
              col("x"),
              col("xname"),
              col("joint"),
              col("first"),
              col("last"),
              col("edgeId"),
              col("ce")
            )
          )
        ).as("coauthors")
      )
    val repWorks = m.select(
      col("researcherId").as("r"),
      explode(slice(col("maxTeamWorkIds"), 1, RepresentativeWorks)).as("workId")
    )
    val worksAgg = repWorks
      .join(works.select("workId", "title", "year"), Seq("workId"), "left")
      .join(authored.withColumnRenamed("rid", "r"), Seq("r", "workId"), "left")
      .groupBy("r", "workId", "title", "year")
      .agg(sort_array(collect_set(col("au"))).as("aus"))
      .groupBy("r")
      .agg(
        sort_array(collect_list(struct(col("workId"), col("title"), col("year"), col("aus"))))
          .as("works")
      )
    val topicsAgg = repWorks
      .join(hasTopic, Seq("workId"))
      .join(topicNames, Seq("topicId"), "left")
      .select(col("r"), col("topicId"), col("tname"))
      .distinct()
      .groupBy("r")
      .agg(
        slice(sort_array(collect_list(struct(col("topicId"), col("tname")))), 1, MaxTopics)
          .as("topics")
      )
    val bridgesAgg = in.bridges
      .filter(wl)
      .groupBy("researcherId")
      .agg(
        max(when(col("measure") === BridgeMeasure.ParticipationCoefficient.wire, col("value")))
          .as("pc"),
        max(when(col("measure") === BridgeMeasure.CommunitiesConnected.wire, col("value")))
          .as("cc"),
        max(when(col("measure") === BridgeMeasure.CrossCommunityDegree.wire, col("value"))).as("cd")
      )
    val researcherIn = m
      .join(names.withColumnRenamed("rid", "researcherId"), Seq("researcherId"), "left")
      .join(
        in.components.filter(wl).select("researcherId", "componentSize"),
        Seq("researcherId"),
        "left"
      )
      .join(
        in.communities.filter(wl).select("researcherId", "communitySize"),
        Seq("researcherId"),
        "left"
      )
      .join(bridgesAgg, Seq("researcherId"), "left")
      .join(top.withColumnRenamed("r", "researcherId"), Seq("researcherId"), "left")
      .join(worksAgg.withColumnRenamed("r", "researcherId"), Seq("researcherId"), "left")
      .join(topicsAgg.withColumnRenamed("r", "researcherId"), Seq("researcherId"), "left")
    val hwDir = textDirs(hw.label)
    val researchers = researcherIn.rdd.map { r =>
      val id = r.getAs[String]("researcherId")
      val f = ResearcherFacts(
        id = id,
        name = opt[String](r, "name").getOrElse(id),
        window = hw,
        publications = r.getAs[Long]("publicationCount"),
        coauthors = r.getAs[Long]("distinctCoauthorCount"),
        occurrences = r.getAs[Long]("totalCoauthorOccurrences"),
        average = r.getAs[Double]("averageCoauthorsPerPaper"),
        maxTeam = r.getAs[Long]("maximumCoauthorsOnOnePaper"),
        weightedDegree = r.getAs[Double]("weightedDegree"),
        identityStatus = r.getAs[String]("identityStatus"),
        ambiguousLinks = r.getAs[Long]("ambiguousCoauthorLinks"),
        componentId = r.getAs[String]("componentId"),
        componentSize = opt[Long](r, "componentSize"),
        communityId = opt[String](r, "communityId"),
        communitySize = opt[Long](r, "communitySize"),
        participation = opt[Double](r, "pc"),
        communitiesConnected = opt[Double](r, "cc"),
        crossDegree = opt[Double](r, "cd"),
        coreness = opt[Int](r, "coreness"),
        topCoauthors = rowsOf(r, "coauthors").map(coauthorOf),
        works = rowsOf(r, "works").map(w =>
          WorkRef(
            w.getAs[String]("workId"),
            opt[String](w, "title"),
            opt[Int](w, "year"),
            strs(w, "aus")
          )
        ),
        topics = rowsOf(r, "topics").map(t =>
          TopicRef(
            t.getAs[String]("topicId"),
            opt[String](t, "tname").getOrElse(t.getAs[String]("topicId"))
          )
        )
      )
      summary(
        ctx,
        SummarySubjectType.Researcher,
        id,
        hw,
        researcherText(f),
        researcherEvidence(f),
        researcherMetrics(f),
        hwDir,
        threshold
      )
    }

    // ---- Communities of the headline window with at least minCommunitySize members.
    val members = in.communities
      .filter(wl && col("communitySize") >= minCommunity)
      .select("researcherId", "communityId", "communitySize")
      .join(m.select("researcherId", "weightedDegree"), Seq("researcherId"), "left")
      .join(names.withColumnRenamed("rid", "researcherId"), Seq("researcherId"), "left")
      .withColumn(
        "rank",
        row_number().over(
          Window
            .partitionBy("communityId")
            .orderBy(desc_nulls_last("weightedDegree"), asc("researcherId"))
        )
      )
      .filter(col("rank") <= TopMembers)
      .groupBy("communityId", "communitySize")
      .agg(
        sort_array(
          collect_list(struct(col("rank"), col("researcherId"), col("name"), col("weightedDegree")))
        ).as("members")
      )
    // The aggregates (review R-S5 finding 1): one row per cross-community edge and side; the
    // partners are ranked by ID and at most AggregateEvidenceLimit are kept (bounded per row).
    val cross = in.crossEdges.filter(wl)
    val sides = cross
      .select(
        col("communityA").as("communityId"),
        col("communityB").as("partner"),
        col("jointPublicationCount")
      )
      .union(
        cross.select(
          col("communityB").as("communityId"),
          col("communityA").as("partner"),
          col("jointPublicationCount")
        )
      )
    val crossAgg = sides
      .groupBy("communityId")
      .agg(count(lit(1)).as("crossCommunities"), sum(col("jointPublicationCount")).as("crossJoint"))
    val partners = sides
      .withColumn(
        "prank",
        row_number().over(Window.partitionBy("communityId").orderBy(asc("partner")))
      )
      .filter(col("prank") <= AggregateEvidenceLimit)
      .groupBy("communityId")
      .agg(sort_array(collect_list(col("partner"))).as("partners"))
    val communities = members
      .join(crossAgg, Seq("communityId"), "left")
      .join(partners, Seq("communityId"), "left")
      .rdd
      .map { r =>
        val id = r.getAs[String]("communityId")
        val f = CommunityFacts(
          id = id,
          window = hw,
          size = r.getAs[Long]("communitySize"),
          members = rowsOf(r, "members").map(x =>
            Member(
              x.getAs[String]("researcherId"),
              opt[String](x, "name").getOrElse(x.getAs[String]("researcherId")),
              opt[Double](x, "weightedDegree")
            )
          ),
          crossCommunities = opt[Long](r, "crossCommunities").getOrElse(0L),
          crossJoint = opt[Long](r, "crossJoint").getOrElse(0L),
          partners = strs(r, "partners")
        )
        summary(
          ctx,
          SummarySubjectType.Community,
          id,
          hw,
          communityText(f),
          communityEvidence(f),
          communityMetrics(f),
          hwDir,
          threshold
        )
      }

    // ---- FOUND benchmark paths of every window. Shuffles: the hop join on (windowLabel,
    // edgeId), the group bys by pathId, the name join.
    val found = in.paths.filter(col("status") === PathStatus.Found.wire)
    val hops = found
      .select(
        col("pathId"),
        col("windowLabel"),
        posexplode(col("edgeIds")).as(Seq("pos", "edgeId"))
      )
      .join(
        edges.select("windowLabel", "edgeId", "joint", "first", "last", "ce"),
        Seq("windowLabel", "edgeId"),
        "left"
      )
      .groupBy("pathId")
      .agg(
        sort_array(
          collect_list(
            struct(col("pos"), col("edgeId"), col("joint"), col("first"), col("last"), col("ce"))
          )
        ).as("hopRows")
      )
    val pathNames = found
      .select(col("pathId"), explode(col("researcherIds")).as("rid"))
      .distinct()
      .join(names, Seq("rid"), "left")
      .groupBy("pathId")
      .agg(collect_list(struct(col("rid"), col("name"))).as("names"))
    val paths =
      found.join(hops, Seq("pathId"), "left").join(pathNames, Seq("pathId"), "left").rdd.map { r =>
        val w = windowsByLabel(r.getAs[String]("windowLabel"))
        val nm = rowsOf(r, "names")
          .map(x =>
            x.getAs[String]("rid") -> opt[String](x, "name").getOrElse(x.getAs[String]("rid"))
          )
          .toMap
        val ids = strs(r, "researcherIds")
        val hr = rowsOf(r, "hopRows")
        val steps = hr.zipWithIndex.map { (h, i) =>
          Step(
            ids(i),
            nm.getOrElse(ids(i), ids(i)),
            ids(i + 1),
            nm.getOrElse(ids(i + 1), ids(i + 1)),
            h.getAs[String]("edgeId"),
            opt[Long](h, "joint"),
            opt[Int](h, "first"),
            opt[Int](h, "last"),
            opt[String](h, "ce")
          )
        }
        val src = r.getAs[String]("sourceResearcherId")
        val tgt = r.getAs[String]("targetResearcherId")
        val f = PathFacts(
          pathId = r.getAs[String]("pathId"),
          window = w,
          sourceId = src,
          sourceName = nm.getOrElse(src, src),
          targetId = tgt,
          targetName = nm.getOrElse(tgt, tgt),
          hops = r.getAs[Int]("hops"),
          shortestPathCount = opt[Long](r, "shortestPathCount"),
          steps = steps
        )
        summary(
          ctx,
          SummarySubjectType.Path,
          f.pathId,
          w,
          pathText(f),
          (f.pathId +: ids) ++ steps.flatMap(s => s.edgeId +: s.coauthorEdgeId.toVector),
          Map("hops" -> f.hops.toString) ++ f.shortestPathCount
            .map("shortestPathCount" -> _.toString) ++
            steps.zipWithIndex.flatMap((s, i) =>
              s.joint.map(j => s"hop${i + 1}.jointPublicationCount" -> j.toString)
            ),
          textDirs(w.label),
          threshold
        )
      }

    // ---- Selected works: the works attaining M_r (as listed) of the top researchers by W_r.
    // `limit` after `orderBy` is a bounded top-k (TakeOrderedAndProject), not a driver collect.
    val selected = m
      .orderBy(desc("weightedDegree"), asc("researcherId"))
      .limit(TopResearchers)
      .select(explode(col("maxTeamWorkIds")).as("workId"))
      .distinct()
    val workAuthors = selected
      .join(authored, Seq("workId"))
      .groupBy("workId", "rid")
      .agg(sort_array(collect_set(col("au"))).as("aus"))
      .join(names, Seq("rid"), "left")
      .groupBy("workId")
      .agg(
        slice(sort_array(collect_list(struct(col("rid"), col("name"), col("aus")))), 1, MaxAuthors)
          .as("authors")
      )
    val workTopics = selected
      .join(hasTopic, Seq("workId"))
      .join(topicNames, Seq("topicId"), "left")
      .groupBy("workId")
      .agg(
        slice(sort_array(collect_list(struct(col("topicId"), col("tname")))), 1, MaxTopics)
          .as("topics")
      )
    val workRows = selected
      .join(works, Seq("workId"), "left")
      .join(workAuthors, Seq("workId"), "left")
      .join(workTopics, Seq("workId"), "left")
      .rdd
      .map { r =>
        val id = r.getAs[String]("workId")
        val f = WorkFacts(
          id = id,
          window = hw,
          title = opt[String](r, "title"),
          year = opt[Int](r, "year"),
          teamSize = opt[Int](r, "teamSize"),
          sourceWorkCount = opt[Int](r, "sourceWorkCount"),
          authors = rowsOf(r, "authors").map(a =>
            Author(
              a.getAs[String]("rid"),
              opt[String](a, "name").getOrElse(a.getAs[String]("rid")),
              strs(a, "aus")
            )
          ),
          topics = rowsOf(r, "topics").map(t =>
            TopicRef(
              t.getAs[String]("topicId"),
              opt[String](t, "tname").getOrElse(t.getAs[String]("topicId"))
            )
          )
        )
        summary(
          ctx,
          SummarySubjectType.Work,
          id,
          hw,
          workText(f),
          (id +: f.authors.flatMap(a => a.id +: a.authorshipIds)) ++ f.topics.map(_.id),
          Map.empty[String, String] ++ f.year.map("year" -> _.toString) ++ f.teamSize
            .map("teamSize" -> _.toString) ++
            f.sourceWorkCount.map("sourceWorkCount" -> _.toString),
          hwDir,
          threshold
        )
      }

    // ---- Topics present on dated works. The work count is an aggregate (review R-S5 finding 1);
    // the counted works are ranked by ID and at most AggregateEvidenceLimit are kept (bounded).
    val dated = hasTopic
      .join(works.filter(col("year").isNotNull).select("workId", "title"), Seq("workId"))
    val topicCounts = dated.groupBy("topicId").agg(count(lit(1)).as("workCount"))
    val topicFirst = dated
      .withColumn(
        "wrank",
        row_number().over(Window.partitionBy("topicId").orderBy(asc("workId"), asc("edgeId")))
      )
      .filter(col("wrank") <= AggregateEvidenceLimit)
      .groupBy("topicId")
      .agg(sort_array(collect_list(struct(col("workId"), col("title"), col("edgeId")))).as("works"))
    val topicWorks = topicCounts.join(topicFirst, Seq("topicId"))
    val topics = topicNames.join(topicWorks, Seq("topicId")).rdd.map { r =>
      val id = r.getAs[String]("topicId")
      val f = TopicFacts(
        id = id,
        name = opt[String](r, "tname").getOrElse(id),
        window = hw,
        workCount = r.getAs[Long]("workCount"),
        works = rowsOf(r, "works").map(w =>
          TopicWork(w.getAs[String]("workId"), opt[String](w, "title"), w.getAs[String]("edgeId"))
        )
      )
      summary(
        ctx,
        SummarySubjectType.Topic,
        id,
        hw,
        topicText(f),
        topicEvidence(f),
        topicMetrics(f),
        hwDir,
        threshold
      )
    }
    researchers ++ communities ++ paths ++ workRows ++ topics
  }

  /**
   * Runs job 10: builds, validates (core validator, inside executors) and tabulates. The output's
   * `release` unpersists every frame the job cached (`built`, the validation results, `rows`).
   */
  def run(
      spark: SparkSession,
      ctx: RunContext,
      in: SummaryInputs,
      textDirs: Map[String, String],
      params: Params = Params.Default
  ): SummariesOutput = {
    val built = build(ctx, in, textDirs, params).persist(StorageLevel.MEMORY_AND_DISK)
    // Bounded: a scalar (a summary whose ss1: ID could not be built; expected 0).
    val unbuilt = built.filter(_.isLeft).count()
    val checked = OutputRows.check(
      spark,
      built.flatMap(_.toOption),
      SummarySchema,
      (s: SemanticSummary) => Validation.errors(s),
      summaryRow,
      (s: SemanticSummary, es: Vector[ValidationError]) =>
        OutputRows.invalidRecord(
          ctx,
          s"semantic summary ${s.subjectType.wire} of window ${s.windowLabel}",
          Seq(s.subjectId),
          es,
          s.provenance.sourceRecordIds,
          s.provenance.upstreamSnapshots
        )
    )
    val rows = checked.rows.persist(StorageLevel.MEMORY_AND_DISK)
    // Bounded: one row per (subject type, window) (5 types, at most 5 windows).
    val counts = rows
      .groupBy("subjectType", "windowLabel")
      .agg(count(lit(1)).as("n"), sum(when(col("textRef").isNotNull, 1L).otherwise(0L)).as("long"))
      .collect()
      .map(r => (r.getString(0), r.getString(1)) -> (r.getLong(2), r.getLong(3)))
      .toMap
    val c = scala.collection.mutable.LinkedHashMap.empty[String, Long]
    c("summaries.unbuilt") = unbuilt
    c("summaries.invalidRecords") = checked.invalid
    SummarySubjectType.values.foreach(t =>
      c(s"summaries.${t.wire}") = counts.collect { case ((x, _), (n, _)) if x == t.wire => n }.sum
    )
    c("summaries.withTextRef") = counts.values.map(_._2).sum
    val pairs: Vector[(SummarySubjectType, String)] =
      Vector(
        SummarySubjectType.Researcher,
        SummarySubjectType.Community,
        SummarySubjectType.Work,
        SummarySubjectType.Topic
      ).map(_ -> in.headline.label) ++ in.windows.map(w => SummarySubjectType.Path -> w.label)
    val tables = pairs.map((t, w) =>
      OutputTable(
        GraphLayout.Families.SemanticSummaries,
        typeOf(t),
        rows.filter(col("subjectType") === t.wire && col("windowLabel") === w),
        "summaryId",
        w
      )
    )
    SummariesOutput(
      tables,
      rows,
      checked.violations,
      c.toMap,
      () => {
        rows.unpersist(blocking = false)
        checked.release()
        built.unpersist(blocking = false)
        ()
      }
    )
  }

  /**
   * Prefixes of the Hadoop settings a text-copy task needs: the file-system implementations, the
   * default file system, and the S3A endpoint, region and path-style settings (review R-FINAL
   * finding 8). Credentials are never sent: see [[executorConf]].
   */
  val ExecutorConfPrefixes: Vector[String] = Vector(
    "fs.defaultFS",
    "fs.AbstractFileSystem.",
    "fs.s3a.endpoint",
    "fs.s3a.path.style.access",
    "fs.s3a.connection.ssl.enabled",
    "fs.s3a.impl",
    "fs.s3.impl",
    "fs.file.impl",
    "fs.hdfs.impl"
  )

  /** Words that mark a setting as a credential; such a setting is never sent to executors. */
  val CredentialMarkers: Vector[String] =
    Vector("secret", "access.key", "session.token", "password", "credential", "token", "key")

  /**
   * The Hadoop settings sent to the text-copy tasks: only the entries whose name starts with one of
   * [[ExecutorConfPrefixes]] (or is `fs.<scheme>.impl`), and never one whose name contains a
   * credential marker. Executors otherwise use their own default configuration and credential chain
   * (instance profile on EMR).
   */
  def executorConf(conf: Configuration): Map[String, String] = {
    val it = conf.iterator()
    val b = Map.newBuilder[String, String]
    while (it.hasNext) {
      val e = it.next()
      val k = e.getKey
      val lower = k.toLowerCase(java.util.Locale.ROOT)
      val wanted = ExecutorConfPrefixes.exists(k.startsWith) ||
        (k.startsWith("fs.") && k.endsWith(".impl") && k.count(_ == '.') == 2)
      if (wanted && !CredentialMarkers.exists(lower.contains)) b += k -> e.getValue
    }
    b.result()
  }

  /**
   * Writes the text-file copy of every summary with a `textRef`, inside executors, to the staged
   * location of the published URI (`publishedBase` replaced by `stagedBase`). `confEntries` are the
   * filtered session settings of [[executorConf]] (copied to each task; never credentials). Returns
   * the number written (a scalar).
   */
  def writeTexts(
      rows: DataFrame,
      publishedBase: String,
      stagedBase: String,
      confEntries: Map[String, String]
  ): Long = {
    val long = rows.filter(col("textRef").isNotNull).select("textRef", "text")
    long.rdd.foreachPartition { it =>
      val conf = new Configuration()
      confEntries.foreach((k, v) => conf.set(k, v))
      it.foreach { r =>
        val uri = stagedBase + r.getString(0).stripPrefix(publishedBase)
        Files.writeText(uri, r.getString(1), conf)
      }
    }
    // Bounded: a scalar.
    long.count()
  }
}
