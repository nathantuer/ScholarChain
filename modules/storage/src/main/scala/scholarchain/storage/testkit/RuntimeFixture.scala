package scholarchain.storage.testkit

import java.nio.charset.StandardCharsets

import scala.collection.mutable

import scholarchain.core.ids.{IdEncoding, IdentityAnchor, Namespace, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.layout.GraphLayout
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validator}
import scholarchain.core.validation.GraphValidators.given
import scholarchain.storage.load.{RecordSource, RowError}
import scholarchain.storage.repo.{
  ApiIdempotency,
  ExecutionTraces,
  JobSettings,
  Jobs,
  KeyValueOps,
  QueryAudits,
  ResearcherMetricCache
}
import scholarchain.storage.retry.{Retrier, RetryPolicy}
import scholarchain.storage.runtime.*

/**
 * A small, deterministic, coherent in-memory Phase 6 graph for the offline runtime (STORAGE.md
 * section 17.9; work order S9-1 item 7). Declare researchers, works (with author lists, topics and
 * a venue), topics, venues, institutions, affiliations and windows;
 * [[RuntimeFixture.Builder.build]] derives, per window, the coauthor edges, every
 * `ResearcherMetricsV2` value (P, C, T, A, M, W, `maxTeamWorkIds`), components, communities (the
 * components unless set with `communities`), cross-community edges, the three bridge measures,
 * coreness and the `PathEvidence` of the pairs asked for, and loads them into the storage fakes:
 *
 *   - [[FakeGraph]] with `FakeCypher` registered: Researcher, Work (`year`, `teamSize` = total
 *     author count), Topic, Venue, Institution vertices; `AUTHORED`, `COAUTHORED_WITH` (one per
 *     pair and window, `ge1:` IDs), `HAS_TOPIC`, `PUBLISHED_IN`, `AFFILIATED_WITH` edges;
 *   - a `FakeKeyValueTable` `ResearcherMetricCache` with every metric record;
 *   - an `S3` `LoadManifest` and in-memory [[GraphTableSources]] for [[GraphTableReader]];
 *   - a `FakeKeyValueTable` for the `QuerySession` table ([[QueryAudits]]).
 *
 * Every derived record passes its core validator (the builder fails otherwise). Nothing here is
 * real data: names and identifiers are placeholders.
 */
object RuntimeFixture {

  val DefaultGraphRunId: String = "run1:9a0b1c2d-0000-4000-8000-00000000f901"
  val DefaultPolicy: String = "graph-policy-1"
  val GraphRoot: String = "s3://example-fixture-bucket/output/graph"
  val MetricTableName: String = "scholarchain-example-researcher-metric-cache"
  val SessionTableName: String = "scholarchain-example-query-session"
  val TieBreak: String = "fewest-hops-then-researcher-ids-v1"
  val BridgeDefinitionRef: String = "SPARK.md-8f-bridge-measures"
  val PathMaxHops: Int = 3

  private def get[A](e: Either[String, A]): A =
    e.fold(m => throw new IllegalArgumentException(m), identity)

  /** A placeholder researcher ID (`sr1:` of DBLP PID `99/<n>`). */
  def researcherId(n: Int): String =
    get(StableIds.scholarChainResearcher(IdentityAnchor.DblpPerson(f"99/$n%04d")))

  /** A placeholder work ID (`w1:` of DOI `10.5555/fixture-<n>`). */
  def workId(n: Int): String = get(StableIds.work(Namespace.Doi, s"10.5555/fixture-$n"))

  def topicId(n: Int): String = get(StableIds.topic(s"T${10000 + n}"))
  def venueId(n: Int): String = get(StableIds.venue(Namespace.OpenAlex, s"S${10000 + n}"))
  def institutionId(n: Int): String = get(StableIds.institution(s"I${10000 + n}"))

  final case class FxWork(
      id: String,
      title: String,
      year: Int,
      authors: Vector[String],
      topics: Vector[String],
      venue: Option[String]
  )

  final class Builder(
      val graphRunId: String = DefaultGraphRunId,
      val policy: String = DefaultPolicy
  ) {
    private val researchers = mutable.LinkedHashMap.empty[String, String]
    private val works = mutable.LinkedHashMap.empty[String, FxWork]
    private val topics = mutable.LinkedHashMap.empty[String, String]
    private val venues = mutable.LinkedHashMap.empty[String, String]
    private val institutions = mutable.LinkedHashMap.empty[String, String]
    private val affiliations = mutable.LinkedHashSet.empty[(String, String)]
    private val windows = mutable.LinkedHashSet.empty[String]
    private val communityGroups = mutable.Map.empty[String, Vector[Set[String]]]
    private val pathPairs = mutable.LinkedHashSet.empty[(String, String, String)]

    def researcher(id: String, displayName: String): Builder = {
      researchers(id) = displayName; this
    }

    def work(
        id: String,
        title: String,
        year: Int,
        authors: Vector[String],
        topics: Vector[String] = Vector.empty,
        venue: Option[String] = None
    ): Builder = { works(id) = FxWork(id, title, year, authors, topics, venue); this }

    def topic(id: String, name: String): Builder = { topics(id) = name; this }
    def venue(id: String, name: String): Builder = { venues(id) = name; this }
    def institution(id: String, name: String): Builder = { institutions(id) = name; this }

    def affiliation(researcherId: String, institutionId: String): Builder = {
      affiliations += (researcherId -> institutionId); this
    }

    def window(label: String): Builder = { windows += label; this }

    /** Communities of a window as member groups (default: the connected components). */
    def communities(windowLabel: String, groups: Vector[Set[String]]): Builder = {
      communityGroups(windowLabel) = groups; this
    }

    /** Asks for the `PathEvidence` of (source, target) in a window. */
    def path(windowLabel: String, sourceId: String, targetId: String): Builder = {
      pathPairs += ((windowLabel, sourceId, targetId)); this
    }

    def build(): RuntimeFixture = new Assembly(this).fixture

    private[RuntimeFixture] def snapshot =
      (
        researchers.toMap,
        works.values.toVector,
        topics.toMap,
        venues.toMap,
        institutions.toMap,
        affiliations.toVector,
        windows.toVector,
        communityGroups.toMap,
        pathPairs.toVector
      )
  }

  def builder(graphRunId: String = DefaultGraphRunId, policy: String = DefaultPolicy): Builder =
    new Builder(graphRunId, policy)

  private def cmp(a: String, b: String): Boolean = IdEncoding.compareUtf8(a, b) < 0
  private def sorted(xs: Iterable[String]): Vector[String] = xs.toVector.distinct.sortWith(cmp)
  private def minId(xs: Iterable[String]): String = sorted(xs).head

  private def checked[A: Validator](a: A): A =
    Validation.validate(a) match {
      case Left(es) => throw new IllegalArgumentException(es.map(_.toString).mkString("; "))
      case Right(v) => v
    }

  private final class Assembly(b: Builder) {
    private val (researchers, works, topics, venues, institutions, affils, windows, groups, paths) =
      b.snapshot
    private val run = b.graphRunId
    private val policy = b.policy
    private val runLabel = get(RunIds.snapshotLabel(run))
    private val upstream = Vector(SnapshotRef(SourceType.Dblp, "2026-10-01"))

    private def prov(ids: Vector[String], version: Int = 1): Provenance =
      Provenance(
        SourceType.ScholarChain,
        runLabel,
        sorted(ids),
        run,
        version,
        upstream,
        Some(policy)
      )

    works.foreach { w =>
      require(w.authors.nonEmpty, s"work ${w.id} has no author")
      require(w.authors.distinct.size == w.authors.size, s"work ${w.id} repeats an author")
      w.authors.foreach(a => require(researchers.contains(a), s"unknown author $a"))
    }

    val graph: FakeGraph = new FakeGraph(new FakeObjectStore)
    FakeCypher.register(graph)

    private def vertex(id: String, label: String, props: Map[String, String]): Unit =
      graph.seedVertex(
        FakeVertex(id, label, props + ("runId" -> run) + ("policyVersion" -> policy))
      )

    private def edge(
        t: GraphEdgeType,
        from: String,
        to: String,
        ev: Vector[String],
        props: Map[String, String]
    ): String = {
      val id = get(StableIds.graphEdge(t, from, to, policy, ev))
      graph.seedEdge(
        FakeEdge(id, t.wire, from, to, props + ("runId" -> run) + ("policyVersion" -> policy))
      )
      id
    }

    researchers.foreach((id, name) =>
      vertex(id, "Researcher", Map("displayName" -> name, "identityStatus" -> "CLUSTERED"))
    )
    topics.foreach((id, name) => vertex(id, "Topic", Map("name" -> name)))
    venues.foreach((id, name) => vertex(id, "Venue", Map("name" -> name, "venueType" -> "JOURNAL")))
    institutions.foreach((id, name) => vertex(id, "Institution", Map("name" -> name)))
    works.foreach { w =>
      vertex(
        w.id,
        "Work",
        Map("title" -> w.title, "year" -> w.year.toString, "teamSize" -> w.authors.size.toString)
      )
      w.authors.foreach(a => edge(GraphEdgeType.Authored, a, w.id, Vector(w.id), Map.empty))
      w.topics.foreach(t =>
        edge(GraphEdgeType.HasTopic, w.id, t, Vector(w.id), Map("score" -> "1.0"))
      )
      w.venue.foreach(v => edge(GraphEdgeType.PublishedIn, w.id, v, Vector(w.id), Map.empty))
    }
    affils.foreach((r, i) => edge(GraphEdgeType.AffiliatedWith, r, i, Vector(r), Map.empty))

    // Per-window derivations.
    private val metricRows = Vector.newBuilder[ResearcherMetricsV2]
    private val componentRows = Vector.newBuilder[ComponentMembership]
    private val communityRows = Vector.newBuilder[CommunityMembership]
    private val crossRows = Vector.newBuilder[CrossCommunityEdge]
    private val bridgeRows = Vector.newBuilder[BridgeMetric]
    private val kcoreRows = Vector.newBuilder[Coreness]
    private val pathRows = Vector.newBuilder[PathEvidence]
    private val geIds = mutable.Map.empty[(String, String, String), String]

    windows.foreach { label =>
      val tw = get(TimeWindow.parse(label))
      val ws = works.filter(w => tw.contains(w.year))
      val members = sorted(ws.flatMap(_.authors))
      val joint = mutable.Map.empty[(String, String), Vector[FxWork]].withDefaultValue(Vector.empty)
      ws.foreach { w =>
        for (x <- w.authors; y <- w.authors if cmp(x, y)) joint((x, y)) = joint((x, y)) :+ w
      }
      val adj: Map[String, Set[String]] =
        members
          .map(r =>
            r -> joint.keys.collect { case (x, y) if x == r => y; case (x, y) if y == r => x }.toSet
          )
          .toMap
      joint.toVector
        .sortWith((a, c) => cmp(a._1._1 + " " + a._1._2, c._1._1 + " " + c._1._2))
        .foreach { case ((x, y), jw) =>
          val years = jw.map(_.year)
          val ce = get(StableIds.coauthorEdge(x, y, tw.startYear, tw.endYear, policy))
          val ids = sorted(jw.map(_.id))
          val ge = edge(
            GraphEdgeType.CoauthoredWith,
            x,
            y,
            Vector(ce),
            Map(
              "windowLabel" -> label,
              "jointPublicationCount" -> jw.size.toString,
              "firstCollaborationYear" -> years.min.toString,
              "lastCollaborationYear" -> years.max.toString,
              "supportingWorkIds" -> ids.mkString(" "),
              "ambiguousWorkCount" -> "0",
              "excludedUndatedWorkCount" -> "0",
              "coauthorEdgeId" -> ce
            )
          )
          geIds((label, x, y)) = ge
        }
      // Components (connected parts of the window graph).
      val compOf = mutable.Map.empty[String, String]
      members.foreach { r =>
        if (!compOf.contains(r)) {
          val seen = mutable.LinkedHashSet(r)
          val queue = mutable.Queue(r)
          while (queue.nonEmpty)
            adj(queue.dequeue()).foreach(n => if (seen.add(n)) queue.enqueue(n))
          val c = minId(seen)
          seen.foreach(compOf(_) = c)
        }
      }
      val compSize = compOf.values.groupBy(identity).view.mapValues(_.size.toLong).toMap
      // Communities.
      val commOf: Map[String, String] = groups.get(label) match {
        case None => compOf.toMap
        case Some(gs) =>
          val m = gs.flatMap(g => g.toVector.map(_ -> minId(g))).toMap
          members.foreach(r => require(m.contains(r), s"$label: $r is in no community group"))
          m
      }
      val commSize = commOf.values.groupBy(identity).view.mapValues(_.size.toLong).toMap
      // Coreness (peeling).
      val core = mutable.Map.empty[String, Int]
      val degree = mutable.Map.from(members.map(r => r -> adj(r).size))
      val left = mutable.Set.from(members)
      var k = 0
      while (left.nonEmpty) {
        val r = left.toVector
          .sortWith((a, c) => degree(a) < degree(c) || (degree(a) == degree(c) && cmp(a, c)))
          .head
        k = math.max(k, degree(r))
        core(r) = k
        left -= r
        adj(r).filter(left.contains).foreach(n => degree(n) -= 1)
      }
      members.foreach { r =>
        val mine = ws.filter(_.authors.contains(r))
        val t = mine.map(_.authors.size - 1L).sum
        val m = mine.map(_.authors.size - 1L).max
        val p = mine.size.toLong
        val w = adj(r).toVector.map(n => joint(if (cmp(r, n)) (r, n) else (n, r)).size.toLong).sum
        val maxIds = sorted(mine.filter(_.authors.size - 1L == m).map(_.id))
        val measures = BridgeMeasures.compute(commOf(r), adj(r).toVector.map(commOf))
        val ev = sorted(
          adj(r).toVector.map(n => geIds((label, if (cmp(r, n)) r else n, if (cmp(r, n)) n else r)))
        )
        val evidence = if (ev.isEmpty) Vector(r) else ev
        metricRows += checked(
          ResearcherMetricsV2(
            researcherId = r,
            schemaVersion = 2,
            publicationCount = p,
            distinctCoauthorCount = adj(r).size.toLong,
            totalCoauthorOccurrences = t,
            averageCoauthorsPerPaper = t.toDouble / p.toDouble,
            maximumCoauthorsOnOnePaper = m,
            weightedDegree = w.toDouble,
            componentId = compOf(r),
            communityId = Some(commOf(r)),
            bridgeScore = Some(measures(BridgeMeasure.ParticipationCoefficient)),
            coreness = Some(core(r)),
            windowStartYear = tw.startYear,
            windowEndYear = tw.endYear,
            policyVersion = policy,
            excludedUndatedWorkCount = 0L,
            provenance = prov(evidence, 2),
            windowLabel = label,
            maxTeamWorkIds = maxIds.take(ResearcherMetricsV2.MaxListedWorks),
            maxTeamWorkIdsComplete = maxIds.size <= ResearcherMetricsV2.MaxListedWorks,
            maxTeamWorksRef = Option.when(maxIds.size > ResearcherMetricsV2.MaxListedWorks)(
              s"$GraphRoot/graph/run=$runLabel/intermediate/max-team-works/window=$label/"
            ),
            ambiguousCoauthorLinks = 0L,
            bridgeMeasure = Some(BridgeMeasure.ParticipationCoefficient),
            identityStatus = IdentityStatus.Clustered
          )
        )
        componentRows += checked(
          ComponentMembership(
            r,
            1,
            label,
            compOf(r),
            compSize(compOf(r)),
            compSize(compOf(r)) == compSize.values.max,
            policy,
            prov(evidence)
          )
        )
        communityRows += checked(
          CommunityMembership(
            r,
            1,
            label,
            commOf(r),
            commSize(commOf(r)),
            "fixture-assigned-v1",
            0,
            true,
            policy,
            prov(evidence)
          )
        )
        BridgeMeasure.values.foreach(bm =>
          bridgeRows += checked(
            BridgeMetric(
              r,
              1,
              label,
              bm,
              measures(bm),
              Map.empty,
              BridgeDefinitionRef,
              policy,
              prov(evidence)
            )
          )
        )
        kcoreRows += checked(
          Coreness(r, 1, label, core(r), "kcore-peeling-v1", policy, prov(evidence))
        )
      }
      val cross = mutable.Map.empty[(String, String), Long].withDefaultValue(0L)
      joint.foreach { case ((x, y), jw) =>
        val (cx, cy) = (commOf(x), commOf(y))
        if (cx != cy) cross(if (cmp(cx, cy)) (cx, cy) else (cy, cx)) += jw.size.toLong
      }
      cross.toVector
        .sortWith((a, c) => cmp(a._1._1 + " " + a._1._2, c._1._1 + " " + c._1._2))
        .foreach { case ((a, c), n) =>
          crossRows += checked(CrossCommunityEdge(1, label, a, c, n, policy, prov(Vector(a, c))))
        }
      paths.filter(_._1 == label).foreach { (_, s, t) =>
        pathRows += checked(pathEvidence(tw, label, s, t, members.toSet, adj, compOf.toMap))
      }
    }

    private def pathEvidence(
        tw: TimeWindow,
        label: String,
        s: String,
        t: String,
        members: Set[String],
        adj: Map[String, Set[String]],
        compOf: Map[String, String]
    ): PathEvidence = {
      val found: Vector[Vector[String]] =
        if (s == t || !members(s) || !members(t)) Vector.empty
        else {
          val out = Vector.newBuilder[Vector[String]]
          def walk(p: Vector[String]): Unit =
            if (p.last == t) out += p
            else if (p.size <= PathMaxHops)
              adj(p.last).foreach(n => if (!p.contains(n)) walk(p :+ n))
          walk(Vector(s))
          out.result()
        }
      val shortest = found
        .map(_.size)
        .minOption
        .fold(Vector.empty[Vector[String]])(n => found.filter(_.size == n))
      def lt(a: Vector[String], c: Vector[String]) =
        a.zip(c).map((x, y) => IdEncoding.compareUtf8(x, y)).find(_ != 0).exists(_ < 0)
      val best = shortest.sortWith(lt).headOption
      val status =
        if (!members(s) || !members(t)) PathStatus.UnknownResearcher
        else if (s == t) PathStatus.SameResearcher
        else if (compOf(s) != compOf(t)) PathStatus.NoPathDifferentComponent
        else if (best.isEmpty) PathStatus.NotFoundWithinH
        else PathStatus.Found
      val rs = status match {
        case PathStatus.Found => best.get
        case PathStatus.SameResearcher => Vector(s)
        case _ => Vector.empty
      }
      val es = rs
        .sliding(2)
        .collect { case Vector(x, y) =>
          geIds((label, if (cmp(x, y)) x else y, if (cmp(x, y)) y else x))
        }
        .toVector
      val id = get(
        StableIds.pathEvidence(tw.startYear, tw.endYear, policy, PathMaxHops, s, t, status, rs)
      )
      PathEvidence(
        id,
        1,
        label,
        s,
        t,
        status,
        Option.when(rs.nonEmpty)(rs.size - 1),
        rs,
        es,
        status match {
          case PathStatus.Found => Some(shortest.size.toLong)
          case PathStatus.SameResearcher => Some(1L)
          case _ => None
        },
        PathMaxHops,
        TieBreak,
        policy,
        prov(if (es.isEmpty) Vector(s, t).distinct else es)
      )
    }

    // S3 tables: one file per (table, window) in the S3 load manifest.
    private val files = Vector.newBuilder[LoadFile]
    private def table[A: upickle.default.ReadWriter](
        t: GraphTable,
        rows: Vector[A],
        windowOf: A => String
    ): RecordSource[A] = {
      val byPath = windows.map { label =>
        val dir = get(GraphLayout.dir(GraphRoot, t.family, t.tpe, label, run))
        val path = dir + "part-00000.parquet"
        val mine = rows.filter(windowOf(_) == label)
        val bytes = mine.map(Json.canonicalLine(_)).mkString("\n").getBytes(StandardCharsets.UTF_8)
        files += LoadFile(path, IdEncoding.sha256Hex(bytes), bytes.length.toLong, mine.size.toLong)
        path -> mine.map(Right(_): Either[RowError, A])
      }
      RecordSource.fromMap(byPath.toMap)
    }

    val metrics: Vector[ResearcherMetricsV2] = metricRows.result()

    val sources: GraphTableSources = GraphTableSources(
      metrics = table(GraphTable.ResearcherMetrics, metrics, _.windowLabel),
      components = table(GraphTable.Components, componentRows.result(), _.windowLabel),
      communities = table(GraphTable.Communities, communityRows.result(), _.windowLabel),
      crossCommunityEdges =
        table(GraphTable.CrossCommunityEdges, crossRows.result(), _.windowLabel),
      bridges = table(GraphTable.Bridges, bridgeRows.result(), _.windowLabel),
      kcore = table(GraphTable.Kcore, kcoreRows.result(), _.windowLabel),
      pathEvidence = table(GraphTable.PathEvidenceTable, pathRows.result(), _.windowLabel)
    )

    val manifest: LoadManifest = LoadManifest(
      target = LoadTarget.S3,
      schemaVersion = 1,
      format = "parquet",
      runId = run,
      files = files.result(),
      schemaVersions = Map("ResearcherMetricsV2" -> 2),
      policyVersion = policy,
      provenance = prov(Vector(get(StableIds.datasetSnapshot(SourceType.Dblp, "2026-10-01"))))
    )

    val metricTable: FakeKeyValueTable = new FakeKeyValueTable(MetricTableName)
    val sessionTable: FakeKeyValueTable = new FakeKeyValueTable(SessionTableName)
    private val retrier = Retrier.noWait(RetryPolicy.Default)
    private val cache = new ResearcherMetricCache(KeyValueOps(metricTable, retrier), 300000L)
    metrics.foreach(m =>
      cache.put(m).fold(e => throw new IllegalArgumentException(e.message), identity)
    )

    def fixture: RuntimeFixture =
      RuntimeFixture(
        run,
        policy,
        windows,
        graph,
        metricTable,
        sessionTable,
        manifest,
        sources,
        metrics,
        retrier
      )
  }
}

/** A built offline runtime fixture (see [[RuntimeFixture$ RuntimeFixture]]). */
final case class RuntimeFixture(
    graphRunId: String,
    policyVersion: String,
    windows: Vector[String],
    graph: FakeGraph,
    metricTable: FakeKeyValueTable,
    sessionTable: FakeKeyValueTable,
    manifest: LoadManifest,
    sources: GraphTableSources,
    metrics: Vector[ResearcherMetricsV2],
    retrier: Retrier
) {

  def tables(maxRows: Long = 50000L): GraphTableReader =
    new GraphTableReader(manifest, RuntimeFixture.GraphRoot, sources, maxRows)

  def metricCache: ResearcherMetricCache =
    new ResearcherMetricCache(KeyValueOps(metricTable, retrier), 300000L)

  def rankings(
      candidateCap: Int = ExactRankings.DefaultCandidateCap,
      withGraph: Boolean = true
  ): ExactRankings =
    new ExactRankings(
      tables(),
      Option.when(withGraph)(graph),
      metricCache,
      RuntimeFixture.MetricTableName,
      candidateCap
    )

  def analytics(withGraph: Boolean = true): GraphAnalyticsReads =
    new GraphAnalyticsReads(tables(), Option.when(withGraph)(graph))

  def audits: QueryAudits = new QueryAudits(KeyValueOps(sessionTable, retrier), 300000L)

  /** Phase 10 (STORAGE.md section 18): jobs, idempotency and traces in the `QuerySession` fake. */
  def jobs(settings: JobSettings = JobSettings.Default): Jobs =
    new Jobs(KeyValueOps(sessionTable, retrier), 300000L, settings)

  def idempotency: ApiIdempotency = new ApiIdempotency(KeyValueOps(sessionTable, retrier), 300000L)

  def traces: ExecutionTraces = new ExecutionTraces(KeyValueOps(sessionTable, retrier), 300000L)

  /** Node lookup and cursored neighbours on the fixture graph (section 18.6). */
  def exploration: GraphExploration = new GraphExploration(graph)

  /** The metric record of a researcher in a window. */
  def metric(researcherId: String, windowLabel: String): Option[ResearcherMetricsV2] =
    metrics.find(m => m.researcherId == researcherId && m.windowLabel == windowLabel)
}
