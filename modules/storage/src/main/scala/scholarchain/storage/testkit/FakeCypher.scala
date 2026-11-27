package scholarchain.storage.testkit

import java.util.Locale

import scholarchain.core.ids.IdEncoding
import scholarchain.core.model.FilterKind
import scholarchain.storage.graph.{
  CandidateCap,
  CypherQueries,
  ExplorationCypher,
  HopBound,
  NeighbourDirection,
  NeighbourLimit,
  NodeLabel,
  ResultLimit,
  RuntimeCypher
}
import scholarchain.storage.ports.StoreError

/**
 * Evaluates the constant query shapes of `CypherQueries` (STORAGE.md sections 3.2, 3.6) on a
 * [[FakeGraph]] snapshot, so loaders and the runtime are tested against the same texts the adapter
 * sends. Semantics follow openCypher as the design assumes (`[U]` features, section 14, checked by
 * `NeptuneIT`): undirected `COAUTHORED_WITH` patterns match either direction; variable-length paths
 * never repeat a relationship; `id()` is the loaded `~id`; numeric columns (`:Int`/`:Long`) come
 * back as numbers; `ORDER BY` on lists compares element by element in byte-wise UTF-8 order. The
 * Phase 10 exploration hops are one-relationship patterns (S10-1R, review MIN-5).
 */
object FakeCypher {

  private type Row = Map[String, ujson.Value]
  private type Result = Either[StoreError, Vector[Row]]

  private val Numeric = Set(
    "jointPublicationCount",
    "firstCollaborationYear",
    "lastCollaborationYear",
    "mentionCount",
    "year",
    "teamSize",
    "sourceWorkCount",
    "ambiguousWorkCount",
    "excludedUndatedWorkCount"
  )

  private def prop(props: Map[String, String], k: String): ujson.Value =
    props.get(k) match {
      case None => ujson.Null
      case Some(v) if Numeric.contains(k) =>
        v.toLongOption.fold[ujson.Value](ujson.Str(v))(n => ujson.Num(n.toDouble))
      case Some(v) => ujson.Str(v)
    }

  private def p(params: ujson.Obj, k: String): String =
    params.value.get(k).flatMap(_.strOpt).getOrElse("")

  private def cmpList(a: Vector[String], b: Vector[String]): Int =
    a.zip(b)
      .map((x, y) => IdEncoding.compareUtf8(x, y))
      .find(_ != 0)
      .getOrElse(a.size compare b.size)

  /** Registers every constant of `CypherQueries` on `graph`. */
  def register(graph: FakeGraph): Unit = {
    CypherQueries.CountByLabel.foreach { (label, text) =>
      graph.registerQuery(text) { (g, params) =>
        val run = p(params, "runId")
        val n =
          if (label.head.isUpper && label.exists(_.isLower))
            g.vertices.values
              .count(v => v.label == label && v.properties.get("runId").contains(run))
          else
            g.edges.values.count(e => e.label == label && e.properties.get("runId").contains(run))
        Right(Vector(Map("c" -> ujson.Num(n.toDouble))))
      }
    }
    ResultLimit.values.foreach(l =>
      graph.registerQuery(CypherQueries.Q1(l))((g, ps) => q1(g, ps, l.value))
    )
    graph.registerQuery(CypherQueries.Q2)(q2)
    HopBound.values.foreach(h =>
      graph.registerQuery(CypherQueries.Q3(h))((g, ps) => q3(g, ps, h.value))
    )
    graph.registerQuery(CypherQueries.Q4)(q4)
    graph.registerQuery(CypherQueries.Q5)(q5)
    registerRuntime(graph)
    registerExploration(graph)
  }

  /**
   * Registers the Phase 10 exploration templates of `ExplorationCypher` (STORAGE.md section 18.6).
   * One-hop semantics as the design assumes (`[U]`, section 18.9): `id(m) IN $frontier`, `NOT id(n)
   * IN $seen` and `type(e) IN $edgeTypes` with list parameters; every element in the run; the
   * pattern's direction (an undirected pattern matches either direction); `RETURN DISTINCT`, then
   * `ORDER BY` node ID byte-wise after `$after`, then the literal `LIMIT`.
   */
  def registerExploration(graph: FakeGraph): Unit = {
    NodeLabel.values.foreach(l =>
      graph.registerQuery(ExplorationCypher.NodeByLabel(l))((g, ps) => nodeByLabel(g, ps, l))
    )
    for {
      d <- NeighbourDirection.values
      l <- NeighbourLimit.values
    } graph.registerQuery(ExplorationCypher.Neighbours((d, l)))((g, ps) =>
      oneHop(g, ps, d, l.value + 1)
    )
    NeighbourDirection.values.foreach(d =>
      graph.registerQuery(ExplorationCypher.Frontier(d))((g, ps) =>
        oneHop(g, ps, d, ExplorationCypher.FrontierCap + 1)
      )
    )
  }

  private def nodeByLabel(g: GraphSnapshot, ps: ujson.Obj, l: NodeLabel): Result =
    Right(
      g.vertices
        .get(p(ps, "nodeId"))
        .filter(v => v.label == l.name && inRun(v.properties, p(ps, "runId")))
        .toVector
        .map(v =>
          Map[String, ujson.Value]("nodeId" -> ujson.Str(v.id)) ++
            l.properties.map(k => k -> prop(v.properties, k))
        )
    )

  private def oneHop(
      g: GraphSnapshot,
      ps: ujson.Obj,
      d: NeighbourDirection,
      limit: Int
  ): Result = {
    val run = p(ps, "runId")
    val after = p(ps, "after")
    val types = strList(ps, "edgeTypes")
    val frontier = strList(ps, "frontier")
    val seen = strList(ps, "seen")
    def live(id: String): Boolean = g.vertices.get(id).exists(v => inRun(v.properties, run))
    val reached = g.edges.values.toVector
      .filter(e => types.contains(e.label) && inRun(e.properties, run))
      .flatMap { e =>
        val out = Option.when(frontier.contains(e.from) && live(e.from))(e.to).toVector
        val in = Option.when(frontier.contains(e.to) && live(e.to))(e.from).toVector
        d match {
          case NeighbourDirection.Out => out
          case NeighbourDirection.In => in
          case NeighbourDirection.Both => out ++ in
        }
      }
      .filter(n => live(n) && !seen.contains(n) && IdEncoding.compareUtf8(n, after) > 0)
    Right(sortedIds(reached).take(limit).map(id => Map("nodeId" -> ujson.Str(id))))
  }

  /** Registers the Phase 9 templates of `RuntimeCypher` (STORAGE.md section 17.3). */
  def registerRuntime(graph: FakeGraph): Unit = {
    CandidateCap.values.foreach { c =>
      graph.registerQuery(RuntimeCypher.EligibleByTopic(c))((g, ps) =>
        eligible(g, ps, FilterKind.Topic, c.limit)
      )
      graph.registerQuery(RuntimeCypher.EligibleByVenue(c))((g, ps) =>
        eligible(g, ps, FilterKind.Venue, c.limit)
      )
      graph.registerQuery(RuntimeCypher.EligibleByInstitution(c))((g, ps) =>
        eligible(g, ps, FilterKind.Institution, c.limit)
      )
    }
    graph.registerQuery(RuntimeCypher.TopicsByName)((g, ps) => byName(g, ps, "Topic"))
    graph.registerQuery(RuntimeCypher.VenuesByName)((g, ps) => byName(g, ps, "Venue"))
    graph.registerQuery(RuntimeCypher.InstitutionsByName)((g, ps) => byName(g, ps, "Institution"))
    graph.registerQuery(RuntimeCypher.ResearcherAffiliations)(affiliations)
    graph.registerQuery(RuntimeCypher.ResearcherWorks)(researcherWorks)
    graph.registerQuery(RuntimeCypher.WorksById)(worksById)
  }

  private def num(params: ujson.Obj, k: String): Long =
    params.value.get(k).flatMap(_.numOpt).fold(Long.MinValue)(_.toLong)

  private def strList(params: ujson.Obj, k: String): Set[String] =
    params.value.get(k).flatMap(_.arrOpt).fold(Set.empty[String])(_.flatMap(_.strOpt).toSet)

  private def inRun(props: Map[String, String], run: String): Boolean =
    props.get("runId").contains(run)

  private def sortedIds(ids: Iterable[String]): Vector[String] =
    ids.toVector.distinct.sortWith((a, b) => IdEncoding.compareUtf8(a, b) < 0)

  /** Works of `r` (AUTHORED, every element in the run) whose `year` lies in the window. */
  private def windowWorks(
      g: GraphSnapshot,
      r: String,
      run: String,
      start: Long,
      end: Long
  ): Vector[FakeVertex] =
    researcher(g, r).filter(v => inRun(v.properties, run)).toVector.flatMap { _ =>
      g.edges.values.toVector
        .filter(e => e.label == "AUTHORED" && e.from == r && inRun(e.properties, run))
        .flatMap(e => g.vertices.get(e.to))
        .filter(w =>
          w.label == "Work" && inRun(w.properties, run) &&
            w.properties.get("year").flatMap(_.toLongOption).exists(y => y >= start && y <= end)
        )
    }

  private def eligible(g: GraphSnapshot, ps: ujson.Obj, kind: FilterKind, limit: Int): Result = {
    val run = p(ps, "runId")
    val (start, end) = (num(ps, "windowStartYear"), num(ps, "windowEndYear"))
    val researchers = g.vertices.values.filter(_.label == "Researcher").map(_.id)
    // The edge and its target (Topic, Venue or Institution) vertex are both in the run (R-C9 m6).
    def edgeTo(from: String, label: String, ids: Set[String]): Boolean =
      g.edges.values.exists(e =>
        e.label == label && e.from == from && ids.contains(e.to) && inRun(e.properties, run) &&
          g.vertices.get(e.to).exists(v => inRun(v.properties, run))
      )
    val hits = researchers.filter { r =>
      val works = windowWorks(g, r, run, start, end)
      kind match {
        case FilterKind.Topic =>
          works.exists(w => edgeTo(w.id, "HAS_TOPIC", strList(ps, "topicIds")))
        case FilterKind.Venue =>
          works.exists(w => edgeTo(w.id, "PUBLISHED_IN", strList(ps, "venueIds")))
        case FilterKind.Institution =>
          works.nonEmpty && edgeTo(r, "AFFILIATED_WITH", strList(ps, "institutionIds"))
      }
    }
    Right(sortedIds(hits).take(limit).map(id => Map("researcherId" -> ujson.Str(id))))
  }

  private def byName(g: GraphSnapshot, ps: ujson.Obj, label: String): Result = {
    val run = p(ps, "runId")
    val name = p(ps, "name")
    val hits = g.vertices.values.toVector
      .filter(v =>
        v.label == label && inRun(v.properties, run) &&
          v.properties.get("name").exists(_.toLowerCase(Locale.ROOT) == name)
      )
      .sortWith((a, b) => IdEncoding.compareUtf8(a.id, b.id) < 0)
    Right(
      hits
        .take(RuntimeCypher.MaxNameMatches + 1)
        .map(v => Map("id" -> ujson.Str(v.id), "name" -> prop(v.properties, "name")))
    )
  }

  private def affiliations(g: GraphSnapshot, ps: ujson.Obj): Result = {
    val run = p(ps, "runId")
    val r = p(ps, "researcherId")
    val rows = researcher(g, r).filter(v => inRun(v.properties, run)).toVector.flatMap { _ =>
      g.edges.values.toVector
        .filter(e => e.label == "AFFILIATED_WITH" && e.from == r && inRun(e.properties, run))
        .flatMap(e =>
          g.vertices
            .get(e.to)
            .filter(i => i.label == "Institution" && inRun(i.properties, run))
            .map(i => (i, e))
        )
    }
    val sorted = rows.sortWith { case ((i1, e1), (i2, e2)) =>
      val c = IdEncoding.compareUtf8(i1.id, i2.id)
      if (c != 0) c < 0 else IdEncoding.compareUtf8(e1.id, e2.id) < 0
    }
    Right(
      sorted
        .take(RuntimeCypher.MaxAffiliations + 1)
        .map((i, e) =>
          Map(
            "institutionId" -> ujson.Str(i.id),
            "name" -> prop(i.properties, "name"),
            "edgeId" -> ujson.Str(e.id)
          )
        )
    )
  }

  private def workRow(w: FakeVertex): Map[String, ujson.Value] =
    Map(
      "workId" -> ujson.Str(w.id),
      "title" -> prop(w.properties, "title"),
      "year" -> prop(w.properties, "year"),
      "authorCount" -> prop(w.properties, "teamSize")
    )

  private def researcherWorks(g: GraphSnapshot, ps: ujson.Obj): Result = {
    val works = windowWorks(
      g,
      p(ps, "researcherId"),
      p(ps, "runId"),
      num(ps, "windowStartYear"),
      num(ps, "windowEndYear")
    )
    val sorted = works.distinctBy(_.id).sortWith((a, b) => IdEncoding.compareUtf8(a.id, b.id) < 0)
    Right(sorted.take(RuntimeCypher.MaxResearcherWorks + 1).map(workRow))
  }

  private def worksById(g: GraphSnapshot, ps: ujson.Obj): Result = {
    val run = p(ps, "runId")
    val wanted = strList(ps, "workIds")
    val works = g.vertices.values.toVector
      .filter(w => w.label == "Work" && wanted.contains(w.id) && inRun(w.properties, run))
      .sortWith((a, b) => IdEncoding.compareUtf8(a.id, b.id) < 0)
    Right(works.take(RuntimeCypher.MaxWorkIds).map(workRow))
  }

  private def coauthor(g: GraphSnapshot, window: String, run: String): Vector[FakeEdge] =
    g.edges.values.toVector.filter(e =>
      e.label == "COAUTHORED_WITH" && e.properties.get("windowLabel").contains(window) &&
        e.properties.get("runId").contains(run)
    )

  private def researcher(g: GraphSnapshot, id: String): Option[FakeVertex] =
    g.vertices.get(id).filter(_.label == "Researcher")

  private def q1(g: GraphSnapshot, ps: ujson.Obj, limit: Int): Result = {
    val r = p(ps, "researcherId")
    val rows = coauthor(g, p(ps, "windowLabel"), p(ps, "runId")).flatMap { e =>
      val other = if (e.from == r) Some(e.to) else if (e.to == r) Some(e.from) else None
      for {
        _ <- researcher(g, r)
        n <- other.flatMap(researcher(g, _))
      } yield Map(
        "coauthorId" -> ujson.Str(n.id),
        "displayName" -> prop(n.properties, "displayName"),
        "edgeId" -> ujson.Str(e.id),
        "coauthorEdgeId" -> prop(e.properties, "coauthorEdgeId"),
        "jointPublicationCount" -> prop(e.properties, "jointPublicationCount"),
        "firstYear" -> prop(e.properties, "firstCollaborationYear"),
        "lastYear" -> prop(e.properties, "lastCollaborationYear")
      )
    }
    val sorted = rows.sortWith { (a, b) =>
      val ja = a("jointPublicationCount").numOpt.getOrElse(0.0)
      val jb = b("jointPublicationCount").numOpt.getOrElse(0.0)
      if (ja != jb) ja > jb
      else IdEncoding.compareUtf8(a("coauthorId").str, b("coauthorId").str) < 0
    }
    Right(sorted.take(limit))
  }

  private def q2(g: GraphSnapshot, ps: ujson.Obj): Result = {
    val (a, b) = (p(ps, "researcherA"), p(ps, "researcherB"))
    val rows = coauthor(g, p(ps, "windowLabel"), p(ps, "runId"))
      .filter(e => (e.from == a && e.to == b) || (e.from == b && e.to == a))
      .filter(_ => researcher(g, a).isDefined && researcher(g, b).isDefined)
      .sortBy(_.id)
      .map(e =>
        Map(
          "edgeId" -> ujson.Str(e.id),
          "coauthorEdgeId" -> prop(e.properties, "coauthorEdgeId"),
          "jointPublicationCount" -> prop(e.properties, "jointPublicationCount"),
          "firstYear" -> prop(e.properties, "firstCollaborationYear"),
          "lastYear" -> prop(e.properties, "lastCollaborationYear"),
          "supportingWorkIds" -> prop(e.properties, "supportingWorkIds"),
          "supportingWorksRef" -> prop(e.properties, "supportingWorksRef")
        )
      )
    Right(rows.take(2))
  }

  private def q3(g: GraphSnapshot, ps: ujson.Obj, maxHops: Int): Result = {
    val (src, dst) = (p(ps, "sourceId"), p(ps, "targetId"))
    val edges = coauthor(g, p(ps, "windowLabel"), p(ps, "runId"))
    var best: Option[(Vector[String], Vector[String])] = None
    def better(n: Vector[String], e: Vector[String]): Boolean = best match {
      case None => true
      case Some((bn, be)) =>
        if (e.size != be.size) e.size < be.size
        else {
          val c = cmpList(n, bn)
          if (c != 0) c < 0 else cmpList(e, be) < 0
        }
    }
    def walk(at: String, nodes: Vector[String], used: Vector[String]): Unit =
      if (used.nonEmpty && at == dst) { if (better(nodes, used)) best = Some((nodes, used)) }
      else if (used.size < maxHops)
        edges.foreach { e =>
          if (!used.contains(e.id)) {
            val next = if (e.from == at) Some(e.to) else if (e.to == at) Some(e.from) else None
            next.filter(researcher(g, _).isDefined).foreach(n => walk(n, nodes :+ n, used :+ e.id))
          }
        }
    if (researcher(g, src).isDefined) walk(src, Vector(src), Vector.empty)
    Right(best.toVector.map { (n, e) =>
      Map(
        "researcherIds" -> ujson.Arr.from(n.map(ujson.Str(_))),
        "edgeIds" -> ujson.Arr.from(e.map(ujson.Str(_))),
        "hops" -> ujson.Num(e.size.toDouble)
      )
    })
  }

  private def q4(g: GraphSnapshot, ps: ujson.Obj): Result =
    Right(
      researcher(g, p(ps, "researcherId"))
        .filter(_.properties.get("runId").contains(p(ps, "runId")))
        .toVector
        .map(v =>
          Map(
            "researcherId" -> ujson.Str(v.id),
            "displayName" -> prop(v.properties, "displayName"),
            "identityStatus" -> prop(v.properties, "identityStatus"),
            "mentionCount" -> prop(v.properties, "mentionCount"),
            "orcid" -> prop(v.properties, "orcid")
          )
        )
    )

  private def q5(g: GraphSnapshot, ps: ujson.Obj): Result = {
    val (a, b) = (p(ps, "researcherA"), p(ps, "researcherB"))
    val wanted =
      ps.value.get("workIds").flatMap(_.arrOpt).fold(Set.empty[String])(_.flatMap(_.strOpt).toSet)
    def authored(r: String, w: String) =
      researcher(g, r).isDefined &&
        g.edges.values.exists(e => e.label == "AUTHORED" && e.from == r && e.to == w)
    val rows = g.vertices.values.toVector
      .filter(w =>
        w.label == "Work" && wanted.contains(w.id) &&
          w.properties.get("runId").contains(p(ps, "runId")) && authored(a, w.id) && authored(
            b,
            w.id
          )
      )
      .sortWith((x, y) => IdEncoding.compareUtf8(x.id, y.id) < 0)
      .map(w =>
        Map(
          "workId" -> ujson.Str(w.id),
          "title" -> prop(w.properties, "title"),
          "year" -> prop(w.properties, "year")
        )
      )
    Right(rows.take(20))
  }
}
