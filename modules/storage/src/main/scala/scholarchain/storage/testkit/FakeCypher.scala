package scholarchain.storage.testkit

import scholarchain.core.ids.IdEncoding
import scholarchain.storage.graph.{CypherQueries, HopBound, ResultLimit}
import scholarchain.storage.ports.StoreError

/**
 * Evaluates the constant query shapes of `CypherQueries` (STORAGE.md sections 3.2, 3.6) on a
 * [[FakeGraph]] snapshot, so loaders and the runtime are tested against the same texts the adapter
 * sends. Semantics follow openCypher as the design assumes (`[U]` features, section 14, checked by
 * `NeptuneIT`): undirected `COAUTHORED_WITH` patterns match either direction; variable-length paths
 * never repeat a relationship; `id()` is the loaded `~id`; numeric columns (`:Int`/`:Long`) come
 * back as numbers; `ORDER BY` on lists compares element by element in byte-wise UTF-8 order.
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
