package scholarchain.spark

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.functions.{
  coalesce,
  col,
  collect_list,
  collect_set,
  countDistinct,
  explode,
  lit,
  size,
  sort_array,
  struct,
  sum
}
import org.apache.spark.sql.types.{ArrayType, DataType, DataTypes, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.{IdEncoding, Pairs, StableIds}
import scholarchain.core.layout.GraphLayout
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, ValidationError}
import scholarchain.core.validation.Validators.given

/**
 * The input tables of job 2 (projected reader rows, see [[Readers]]; `works` has
 * [[CoauthorshipJob.WorkSchema]], a projection of job 1's work info).
 */
final case class CoauthorshipInputs(
    pairs: DataFrame,
    authorships: DataFrame,
    mentionAuthorships: DataFrame,
    works: DataFrame
)

/**
 * The result of job 2.
 *
 * @param tables
 *   per window: `CoauthorEdge` records, `COAUTHORED_WITH` graph edges, `CoauthorPairCandidate`
 *   records (the supporting-works table)
 * @param edges
 *   the written `COAUTHORED_WITH` graph edges of every window, projected to (`windowLabel`,
 *   `researcherA` = `fromId`, `researcherB` = `toId`, `jointPublicationCount`, `edgeId` (`ge1:`)),
 *   the input of jobs 3 to 5
 * @param workAmbiguity
 *   (`researcherId`, `workId`, `ambiguousLinks`): the D6-3 count of researcher r on work k, for
 *   every (r, k) above 0
 * @param violations
 *   every integrity violation of job 2 (validated later, with job 3's, by [[CollaborationStage]])
 */
final case class CoauthorshipOutput(
    tables: Vector[OutputTable],
    edges: DataFrame,
    workAmbiguity: DataFrame,
    violations: RDD[IntegrityViolation],
    counters: Map[String, Long]
)

/**
 * Job 2: temporal weighted coauthorship graph (README :1272-1278; CONTRACTS.md §4.3-§4.5, §5.14
 * D6-3, §5.16; work order S2). Hadoop mention pairs are mapped to researchers and resolved works
 * through the entity-resolution authorships, self-pairs are dropped and counted, and the pairs are
 * consolidated per window with core `PairConsolidation` (candidate, merge, toEdge). The year of a
 * resolved work is job 1's `ResolvedWorkYear` (never the source year of the pair). Every window is
 * computed in one pass: each contribution is expanded to the windows that contain its year (undated
 * contributions to every window) and grouped by (window, pair). Partitioning and joins: SPARK.md,
 * "Job 2".
 */
object CoauthorshipJob {

  /** A mention pair whose mention has no authorship (open code set, §5.15). Expected 0. */
  val PairMentionUnmapped: String = "PAIR_MENTION_UNMAPPED"

  /** A mention pair whose two mentions resolve to different works (open code set). Expected 0. */
  val PairWorkMismatch: String = "PAIR_WORK_MISMATCH"

  /** Graph layout types of job 2 (the set is open, §6.6). */
  val CoauthorEdgeType: String = "coauthor-edge"
  val CandidatesType: String = "coauthor-candidates"

  /** Most supporting work IDs listed on an edge (the work order; `CoauthorEdge`). */
  val MaxListedWorks: Int = 20

  private val S = DataTypes.StringType
  private val I = DataTypes.IntegerType
  private val L = DataTypes.LongType
  private val B = DataTypes.BooleanType
  private def sf(n: String, t: DataType, nullable: Boolean = false) = StructField(n, t, nullable)
  private def arr(t: DataType): ArrayType = ArrayType(t, false)

  /** The work columns jobs 2 and 3 read from job 1's work info. */
  val WorkSchema: StructType = StructType(
    Array(
      sf("resolvedWorkId", S),
      sf("year", I, nullable = true),
      sf("teamSize", I),
      sf("memberIds", arr(S)),
      sf("origins", arr(Readers.OriginType))
    )
  )

  /** Projects job 1's work info (`CanonicalGraphJob.WorkInfoSchema`) to [[WorkSchema]]. */
  def worksOf(workInfo: DataFrame): DataFrame =
    workInfo.select("resolvedWorkId", "year", "teamSize", "memberIds", "origins")

  val CoauthorEdgeSchema: StructType = StructType(
    Array(
      sf("edgeId", S),
      sf("schemaVersion", I),
      sf("researcherA", S),
      sf("researcherB", S),
      sf("windowStartYear", I),
      sf("windowEndYear", I),
      sf("policyVersion", S),
      sf("jointPublicationCount", L),
      sf("firstCollaborationYear", I),
      sf("lastCollaborationYear", I),
      sf("representativeWorkIds", arr(S)),
      sf("workIdsComplete", B),
      sf("supportingWorksRef", S, nullable = true),
      sf("excludedUndatedWorkCount", L),
      sf("provenance", OutputRows.ProvenanceType)
    )
  )

  val CandidateSchema: StructType = StructType(
    Array(
      sf("researcherA", S),
      sf("researcherB", S),
      sf("schemaVersion", I),
      sf("workIds", arr(S)),
      sf("undatedWorkIds", arr(S)),
      sf("firstYear", I, nullable = true),
      sf("lastYear", I, nullable = true),
      sf("provenance", OutputRows.ProvenanceType)
    )
  )

  /** One researcher pair on one resolved work, from one mention pair (canonical order). */
  private val ContributionSchema: StructType = StructType(
    Array(
      sf("a", S),
      sf("b", S),
      sf("workId", S),
      sf("year", I, nullable = true),
      sf("sources", arr(S)),
      sf("ups", arr(Readers.OriginType))
    )
  )

  private val ExpandedSchema: StructType = StructType(
    Array(
      sf("windowLabel", S),
      sf("a", S),
      sf("b", S),
      sf("workId", S),
      sf("year", I, nullable = true),
      sf("ambiguous", B),
      sf("sources", arr(S)),
      sf("ups", arr(Readers.OriginType))
    )
  )

  private val FlagSchema: StructType =
    StructType(Array(sf("a", S), sf("b", S), sf("workId", S)))

  val EdgeStatsSchema: StructType = StructType(
    Array(
      sf("windowLabel", S),
      sf("researcherA", S),
      sf("researcherB", S),
      sf("jointPublicationCount", L),
      sf("edgeId", S)
    )
  )

  def coauthorEdgeRow(e: CoauthorEdge): Row =
    Row(
      e.edgeId,
      e.schemaVersion,
      e.researcherA,
      e.researcherB,
      e.windowStartYear,
      e.windowEndYear,
      e.policyVersion,
      e.jointPublicationCount,
      e.firstCollaborationYear,
      e.lastCollaborationYear,
      e.representativeWorkIds,
      e.workIdsComplete,
      e.supportingWorksRef.orNull,
      e.excludedUndatedWorkCount,
      OutputRows.provenanceRow(e.provenance)
    )

  def candidateRow(c: CoauthorPairCandidate): Row =
    Row(
      c.researcherA,
      c.researcherB,
      c.schemaVersion,
      c.workIds,
      c.undatedWorkIds,
      c.firstYear.map(Int.box).orNull,
      c.lastYear.map(Int.box).orNull,
      OutputRows.provenanceRow(c.provenance)
    )

  private def seq[A](r: Row, name: String): Vector[A] =
    Option(r.getAs[scala.collection.Seq[A]](name)).map(_.toVector).getOrElse(Vector.empty)

  private def opt[A](r: Row, name: String): Option[A] = Option(r.getAs[A](name))

  private def origins(r: Row, name: String): Vector[SnapshotRef] =
    seq[Row](r, name).map(OutputRows.snapshotRef)

  /** The `COAUTHORED_WITH` graph edge of a coauthor edge (§5.2, §5.16, D6-3). */
  def graphEdge(ctx: RunContext, ce: CoauthorEdge, label: String, ambiguous: Long): GraphEdge = {
    val ev = Vector(ce.edgeId)
    val props = Seq(
      "jointPublicationCount" -> Some(ce.jointPublicationCount.toString),
      "firstCollaborationYear" -> Some(ce.firstCollaborationYear.toString),
      "lastCollaborationYear" -> Some(ce.lastCollaborationYear.toString),
      "supportingWorkIds" -> Some(ce.representativeWorkIds.mkString(" ")),
      "supportingWorksRef" -> ce.supportingWorksRef,
      "windowLabel" -> Some(label),
      "ambiguousWorkCount" -> Some(ambiguous.toString),
      "excludedUndatedWorkCount" -> Some(ce.excludedUndatedWorkCount.toString)
    )
    GraphEdge(
      // An ID that cannot be computed stays empty; the validator then rejects the edge.
      edgeId = StableIds
        .graphEdge(
          GraphEdgeType.CoauthoredWith,
          ce.researcherA,
          ce.researcherB,
          ctx.policyVersion,
          ev
        )
        .getOrElse(""),
      schemaVersion = SchemaVersions.Current,
      fromId = ce.researcherA,
      edgeType = GraphEdgeType.CoauthoredWith,
      toId = ce.researcherB,
      policyVersion = ctx.policyVersion,
      sourceEvidenceIds = ev,
      properties = props.collect { case (k, Some(v)) => k -> v }.toMap,
      provenance = ce.provenance.copy(
        sourceRecordIds = IdEncoding.sortedDistinct(ce.edgeId +: ce.provenance.sourceRecordIds)
      )
    )
  }

  /** The records built for one (window, pair) group. */
  final case class Built(
      label: String,
      a: String,
      b: String,
      candidate: Either[String, CoauthorPairCandidate],
      edge: Option[Either[String, (CoauthorEdge, GraphEdge)]]
  )

  /**
   * Builds the records of one (window, pair) group from its contributions (work, year, ambiguous,
   * sources, upstream): core `PairConsolidation.candidate` per contribution, `merge` over all of
   * them (in byte-wise work order; the merge is order-independent), and `toEdge` when a dated work
   * exists. `ambiguousWorkCount` = the distinct dated works of the group flagged ambiguous.
   */
  def buildGroup(
      ctx: RunContext,
      window: TimeWindow,
      a: String,
      b: String,
      contributions: Vector[(String, Option[Int], Boolean, Vector[String], Vector[SnapshotRef])],
      supportingRef: String
  ): Built = {
    val sorted = contributions.sortWith((x, y) => IdEncoding.compareUtf8(x._1, y._1) < 0)
    val fixed = Vector(ctx.erSnapshot, ctx.hadoopSnapshot)
    val candidate = sorted
      .map((w, y, _, src, ups) =>
        PairConsolidation.candidate(a, b, w, y, ctx.provenance(src, ups ++ fixed))
      )
      .reduce((x, y) =>
        for {
          p <- x
          q <- y
          m <- PairConsolidation.merge(p, q)
        } yield m
      )
    val edge = candidate.toOption.filter(_.workIds.nonEmpty).map { c =>
      val ref = Option.when(c.workIds.size > MaxListedWorks)(supportingRef)
      PairConsolidation
        .toEdge(
          c,
          window.startYear,
          window.endYear,
          ctx.policyVersion,
          MaxListedWorks,
          ref,
          c.provenance
        )
        .map { ce =>
          val ambiguous = sorted.collect { case (w, Some(_), true, _, _) => w }.distinct.size.toLong
          (ce, graphEdge(ctx, ce, window.label, ambiguous))
        }
    }
    Built(window.label, a, b, candidate, edge)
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

  /**
   * `DUPLICATE_SLOT_SPLIT_IDENTITY` (D6-3): one violation per (resolved work, author position) held
   * by two or more researchers. `entityIds` = the researchers and their mentions on the slot;
   * `detail` names the source records (`sw1:`) and their `authorCount`. Shuffles: a join on
   * `mentionId`, a group by (`workId`, `position`).
   */
  def duplicateSlots(ctx: RunContext, in: CoauthorshipInputs): RDD[IntegrityViolation] =
    in.authorships
      .select(
        "workId",
        "position",
        "researcherId",
        "mentionId",
        "authorshipId",
        "upstreamSnapshots"
      )
      .join(
        in.mentionAuthorships.select("mentionId", "sourceWorkId", "authorCount"),
        Seq("mentionId"),
        "left"
      )
      .groupBy("workId", "position")
      .agg(
        sort_array(collect_set(col("researcherId"))).as("rs"),
        sort_array(collect_set(col("mentionId"))).as("ms"),
        sort_array(collect_set(col("authorshipId"))).as("aus"),
        sort_array(collect_set(struct(col("sourceWorkId"), col("authorCount")))).as("recs"),
        collect_list(col("upstreamSnapshots")).as("ups")
      )
      .filter(size(col("rs")) >= 2)
      .rdd
      .map { r =>
        val k = r.getAs[String]("workId")
        val p = r.getAs[Int]("position")
        val rs = seq[String](r, "rs")
        val ms = seq[String](r, "ms")
        val recs = seq[Row](r, "recs")
          .map(x =>
            s"${Option(x.getString(0)).getOrElse("unknown source work")} authorCount " +
              s"${Option(x.get(1)).fold("unknown")(_.toString)}"
          )
          .mkString(", ")
        val ups = seq[scala.collection.Seq[Row]](r, "ups").flatten.map(OutputRows.snapshotRef)
        violation(
          ctx,
          IntegrityViolation.DuplicateSlotSplitIdentity,
          rs ++ ms,
          s"slot (work $k, position $p) is held by ${rs.size} researchers (${rs.mkString(", ")}) " +
            s"through mentions ${ms.mkString(", ")}; source records: $recs",
          rs ++ ms ++ seq[String](r, "aus"),
          ups ++ Vector(ctx.erSnapshot, ctx.hadoopSnapshot)
        )
      }

  /** `UNDATED_WORK_EXCLUDED` (§4.4, §5.13): one violation per undated resolved work. */
  def undatedWorks(ctx: RunContext, works: DataFrame): RDD[IntegrityViolation] =
    works.filter(col("year").isNull).rdd.map { r =>
      val id = r.getAs[String]("resolvedWorkId")
      val members = seq[String](r, "memberIds")
      violation(
        ctx,
        IntegrityViolation.UndatedWorkExcluded,
        id +: members,
        s"resolved work $id has no year by ResolvedWorkYear; it is excluded from every window " +
          "and counted in excludedUndatedWorkCount",
        id +: members,
        origins(r, "origins") ++ Vector(ctx.erSnapshot, ctx.hadoopSnapshot)
      )
    }

  /** Runs job 2 over `windows` (every comparison, headline and query window, keyed by label). */
  def run(
      spark: SparkSession,
      ctx: RunContext,
      in: CoauthorshipInputs,
      windows: Vector[TimeWindow],
      supportingRefs: Map[String, String]
  ): CoauthorshipOutput = {
    val c = scala.collection.mutable.LinkedHashMap.empty[String, Long]
    val fixed = Vector(ctx.erSnapshot, ctx.hadoopSnapshot)

    // ---- Map each mention to its researcher and resolved work (shuffle: two joins on mentionId).
    val au = in.authorships.select(
      "mentionId",
      "researcherId",
      "workId",
      "authorshipId",
      "upstreamSnapshots"
    )
    def side(s: String) = au.select(
      col("mentionId").as(s"mention$s"),
      col("researcherId").as(s"r$s"),
      col("workId").as(s"work$s"),
      col("authorshipId").as(s"au$s"),
      col("upstreamSnapshots").as(s"ups$s")
    )
    val mapped = in.pairs
      .join(side("A"), Seq("mentionA"), "left")
      .join(side("B"), Seq("mentionB"), "left")
      .persist(StorageLevel.MEMORY_AND_DISK)
    val unmappedDf = mapped.filter(col("rA").isNull || col("rB").isNull)
    val mismatchDf =
      mapped.filter(col("rA").isNotNull && col("rB").isNotNull && col("workA") =!= col("workB"))
    val withInfo = mapped
      .filter(col("rA").isNotNull && col("rB").isNotNull && col("workA") === col("workB"))
      .join(
        in.works.select(
          col("resolvedWorkId").as("workA"),
          col("year").as("resolvedYear"),
          lit(true).as("hasInfo")
        ),
        Seq("workA"),
        "left"
      )
    // Review R-S2 F2: a pair on a work with no work-info row is neither dated nor undated; it is
    // counted (`pairs.workInfoMissing`) and the work gets one WORK_INFO_MISSING violation (job 3).
    val noInfoDf = withInfo.filter(col("hasInfo").isNull)
    val sameWork = withInfo.filter(col("hasInfo").isNotNull)

    val unmapped: RDD[IntegrityViolation] = unmappedDf.rdd.map { r =>
      val pid = r.getAs[String]("pairId")
      val ms = Seq(r.getAs[String]("mentionA"), r.getAs[String]("mentionB"))
      val missing = Seq("A" -> "mentionA", "B" -> "mentionB")
        .filter((s, _) => r.getAs[String](s"r$s") == null)
        .map((_, m) => r.getAs[String](m))
      violation(
        ctx,
        PairMentionUnmapped,
        pid +: ms,
        s"mention pair $pid: mention(s) ${missing.mkString(", ")} have no authorship; " +
          "the pair gives no coauthor link",
        pid +: ms,
        fixed
      )
    }
    val mismatch: RDD[IntegrityViolation] = mismatchDf.rdd.map { r =>
      val pid = r.getAs[String]("pairId")
      val ws = Seq(r.getAs[String]("workA"), r.getAs[String]("workB"))
      violation(
        ctx,
        PairWorkMismatch,
        pid +: ws,
        s"mention pair $pid: its mentions resolve to different works (${ws.mkString(", ")}); " +
          "the pair gives no coauthor link",
        Seq(pid, r.getAs[String]("auA"), r.getAs[String]("auB")),
        fixed
      )
    }

    // Canonical order with core Pairs; a self-pair (equal after NFC) is dropped and counted.
    val canonical: RDD[Either[Unit, Row]] = sameWork.rdd
      .map { r =>
        Pairs.canonical(r.getAs[String]("rA"), r.getAs[String]("rB")) match {
          case Left(_) => Left(())
          case Right((a, b)) =>
            Right(
              Row(
                a,
                b,
                r.getAs[String]("workA"),
                r.getAs[Integer]("resolvedYear"),
                Seq(r.getAs[String]("pairId"), r.getAs[String]("auA"), r.getAs[String]("auB")),
                seq[Row](r, "upsA") ++ seq[Row](r, "upsB")
              )
            )
        }
      }
      .persist(StorageLevel.MEMORY_AND_DISK)
    val contributions =
      spark
        .createDataFrame(canonical.flatMap(_.toOption), ContributionSchema)
        .persist(StorageLevel.MEMORY_AND_DISK)

    // ---- D6-3 ambiguity. Links (r, x, k) in both directions, joined to the slots x holds on k.
    // Shuffles: distinct, a join on (workId, x), a group by (r, workId, position).
    val holders = in.authorships
      .select(col("workId"), col("researcherId").as("x"), col("position"))
      .distinct()
    val links = contributions
      .select(col("a").as("r"), col("b").as("x"), col("workId"))
      .union(contributions.select(col("b").as("r"), col("a").as("x"), col("workId")))
      .distinct()
    val groups = links
      .join(holders, Seq("workId", "x"))
      .groupBy("r", "workId", "position")
      .agg(countDistinct(col("x")).as("g"), sort_array(collect_set(col("x"))).as("xs"))
      .filter(col("g") > 1)
      .persist(StorageLevel.MEMORY_AND_DISK)
    val workAmbiguity = groups
      .groupBy(col("r").as("researcherId"), col("workId"))
      .agg(sum(col("g") - 1).as("ambiguousLinks"))
      .persist(StorageLevel.MEMORY_AND_DISK)
    val flagged = spark
      .createDataFrame(
        groups.select(col("r"), col("workId"), explode(col("xs")).as("x")).rdd.map { r =>
          val (a, b) = Pairs
            .canonical(r.getString(0), r.getString(2))
            .fold(m => throw new IllegalStateException(m), identity)
          Row(a, b, r.getString(1))
        },
        FlagSchema
      )
      .distinct()
      .withColumn("flag", lit(true))
    val withFlags = contributions
      .join(flagged, Seq("a", "b", "workId"), "left")
      .withColumn("ambiguous", coalesce(col("flag"), lit(false)))

    // ---- One pass over every window: expand each contribution to the windows containing its year
    // (an undated one to every window), then group by (window, pair). Shuffle: the group by.
    val wins = windows
    val expanded = spark.createDataFrame(
      withFlags.rdd.flatMap { r =>
        val y = opt[Integer](r, "year").map(_.intValue)
        val ws = y.fold(wins)(yy => wins.filter(_.contains(yy)))
        ws.map(w =>
          Row(
            w.label,
            r.getAs[String]("a"),
            r.getAs[String]("b"),
            r.getAs[String]("workId"),
            r.getAs[Integer]("year"),
            r.getAs[Boolean]("ambiguous"),
            seq[String](r, "sources"),
            seq[Row](r, "ups")
          )
        )
      },
      ExpandedSchema
    )
    val byLabel = windows.map(w => w.label -> w).toMap
    val refs = supportingRefs
    val built: RDD[Built] = expanded
      .groupBy("windowLabel", "a", "b")
      .agg(collect_list(struct("workId", "year", "ambiguous", "sources", "ups")).as("cs"))
      .rdd
      .map { r =>
        val label = r.getString(0)
        val cs = seq[Row](r, "cs").map(x =>
          (
            x.getString(0),
            Option(x.get(1)).map(_.asInstanceOf[Int]),
            x.getBoolean(2),
            seq[String](x, "sources"),
            seq[Row](x, "ups").map(OutputRows.snapshotRef)
          )
        )
        buildGroup(ctx, byLabel(label), r.getString(1), r.getString(2), cs, refs(label))
      }
      .persist(StorageLevel.MEMORY_AND_DISK)

    // A group whose records cannot be built (a failed merge or toEdge) is an OUTPUT_RECORD_INVALID
    // violation; nothing of it is written.
    def failed(b: Built, what: String, m: String) =
      OutputRows.invalidRecord(
        ctx,
        s"$what of window ${b.label}",
        Seq(b.a, b.b),
        Vector(ValidationError("$", m)),
        Seq(b.a, b.b),
        fixed
      )
    val buildFailures: RDD[IntegrityViolation] = built.flatMap { b =>
      b.candidate.left.toOption.flatMap(m => failed(b, "coauthor pair candidate", m)).toList ++
        b.edge.flatMap(_.left.toOption).flatMap(m => failed(b, "coauthor edge", m)).toList
    }

    val tables = Vector.newBuilder[OutputTable]
    val edgeFrames = Vector.newBuilder[DataFrame]
    val checkViolations = Vector.newBuilder[RDD[IntegrityViolation]]
    windows.foreach { w =>
      val label = w.label
      val mine = built.filter(_.label == label)
      val candidates = OutputRows.check(
        spark,
        mine.flatMap(_.candidate.toOption),
        CandidateSchema,
        (x: CoauthorPairCandidate) => Validation.errors(x),
        candidateRow,
        (x: CoauthorPairCandidate, es: Vector[ValidationError]) =>
          OutputRows.invalidRecord(
            ctx,
            s"coauthor pair candidate of window $label",
            Seq(x.researcherA, x.researcherB),
            es,
            x.provenance.sourceRecordIds,
            x.provenance.upstreamSnapshots
          )
      )
      val pairsBuilt = mine.flatMap(_.edge.flatMap(_.toOption))
      val coauthorEdges = OutputRows.check(
        spark,
        pairsBuilt.map(_._1),
        CoauthorEdgeSchema,
        (x: CoauthorEdge) => Validation.errors(x),
        coauthorEdgeRow,
        (x: CoauthorEdge, es: Vector[ValidationError]) =>
          OutputRows.invalidRecord(
            ctx,
            s"coauthor edge of window $label",
            Seq(x.edgeId, x.researcherA, x.researcherB),
            es,
            x.provenance.sourceRecordIds,
            x.provenance.upstreamSnapshots
          )
      )
      val graphEdges = OutputRows.check(
        spark,
        pairsBuilt.map(_._2),
        OutputRows.GraphEdgeSchema,
        OutputRows.edgeErrors,
        OutputRows.edgeRow,
        (e: GraphEdge, es: Vector[ValidationError]) =>
          OutputRows.invalidRecord(
            ctx,
            s"COAUTHORED_WITH edge of window $label",
            Seq(e.edgeId, e.fromId, e.toId),
            es,
            e.provenance.sourceRecordIds,
            e.provenance.upstreamSnapshots
          )
      )
      tables += OutputTable(
        GraphLayout.Families.Edges,
        CoauthorEdgeType,
        coauthorEdges.rows,
        "edgeId",
        label
      )
      tables += OutputTable(
        GraphLayout.Families.Edges,
        GraphLayout.Types.CoauthoredWith,
        graphEdges.rows,
        "edgeId",
        label
      )
      tables += OutputTable(
        GraphLayout.Families.Edges,
        CandidatesType,
        candidates.rows,
        "researcherA",
        label,
        Seq("researcherB")
      )
      // Jobs 3 to 5 read the validated COAUTHORED_WITH graph edges (review R-S2 F3, D6-2).
      edgeFrames += graphEdges.rows.select(
        lit(label).as("windowLabel"),
        col("fromId").as("researcherA"),
        col("toId").as("researcherB"),
        col("properties").getItem("jointPublicationCount").cast("long").as("jointPublicationCount"),
        col("edgeId")
      )
      checkViolations += candidates.violations
      checkViolations += coauthorEdges.violations
      checkViolations += graphEdges.violations

      // Bounded: scalars.
      c(s"coauthorship.$label.candidates") = candidates.rows.count()
      c(s"coauthorship.$label.undatedOnlyCandidates") =
        candidates.rows.filter(size(col("workIds")) === 0).count()
      c(s"coauthorship.$label.edges") = graphEdges.rows.count()
      c(s"coauthorship.$label.truncatedEdges") =
        coauthorEdges.rows.filter(!col("workIdsComplete")).count()
      c(s"coauthorship.$label.ambiguousEdges") =
        graphEdges.rows.filter(col("properties").getItem("ambiguousWorkCount") =!= "0").count()
      c(s"coauthorship.$label.invalidRecords") =
        candidates.invalid + coauthorEdges.invalid + graphEdges.invalid +
          mine.filter(b => b.candidate.isLeft || b.edge.exists(_.isLeft)).count()
    }

    val edges =
      edgeFrames
        .result()
        .reduceOption(_.union(_))
        .getOrElse(spark.createDataFrame(java.util.List.of[Row](), EdgeStatsSchema))

    val dupSlots = duplicateSlots(ctx, in).persist(StorageLevel.MEMORY_AND_DISK)
    // Bounded: scalars.
    c("pairs.mapped") = canonical.filter(_.isRight).count()
    c("pairs.selfPairs") = canonical.filter(_.isLeft).count()
    c("pairs.unmapped") = unmappedDf.count()
    c("pairs.workMismatch") = mismatchDf.count()
    c("pairs.workInfoMissing") = noInfoDf.count()
    c("slots.duplicated") = dupSlots.count()

    val violations: RDD[IntegrityViolation] = spark.sparkContext.union(
      Seq(dupSlots, undatedWorks(ctx, in.works), unmapped, mismatch, buildFailures) ++
        checkViolations.result()
    )
    CoauthorshipOutput(tables.result(), edges, workAmbiguity, violations, c.toMap)
  }
}
