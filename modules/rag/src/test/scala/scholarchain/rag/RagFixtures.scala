package scholarchain.rag

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.model.*
import scholarchain.rag.corpus.{GraphTables, Sourced}
import scholarchain.storage.embedding.SourceRef

/**
 * A hand-built graph run (RAG.md section 8): 6 researchers in 2 windows (plus the headline), one
 * community of 5 in `w2016-2020`, 2 topics, 2 institutions (one without edges), 1 venue, 4 works
 * (one undated), and Phase 6 summaries for researcher A (headline), work W2 and topic T1. Every ID
 * is a valid stable ID; hashed IDs are SHA-256 of a readable seed. Placeholders only.
 */
object RagFixtures {

  def hex(seed: String): String = IdEncoding.sha256Hex(seed.getBytes("UTF-8"))
  def sr(n: String): String = s"sr1:${hex(s"researcher $n")}"
  def ge(n: String): String = s"ge1:${hex(s"edge $n")}"
  def au(n: String): String = s"au1:${hex(s"authorship $n")}"
  def am(n: String): String = s"am1:${hex(s"mention $n")}"
  def ce(n: String): String = s"ce1:${hex(s"coauthor edge $n")}"

  val GraphRun = "run1:00000000-0000-4000-8000-0000000000e9"
  val CorpusRun = "run1:00000000-0000-4000-8000-0000000000c9"
  val Bucket = "example-graph-bucket"
  val Root = s"s3a://$Bucket/output/graph"
  val Policy = "spark-graph-v1"

  val W1 = TimeWindow("w1985-2015", 1985, 2015)
  val W2 = TimeWindow("w2016-2020", 2016, 2020)
  val H = TimeWindow("w1985-2026", 1985, 2026)

  val A: String = sr("A")
  val B: String = sr("B")
  val C: String = sr("C")
  val D: String = sr("D")
  val E: String = sr("E")
  val F: String = sr("F")
  val Names: Map[String, String] = Map(
    A -> "Alice Archer",
    B -> "Bob Baker",
    C -> "Carol Chen",
    D -> "Dan Diaz",
    E -> "Eve Evans",
    F -> "Frank Fox"
  )

  val Wk1: String = s"wf1:${hex("work 1")}"
  val Wk2: String = s"wf1:${hex("work 2")}"
  val Wk3: String = s"wf1:${hex("work 3")}"
  val Wk4: String = s"wf1:${hex("work 4 undated")}"
  val T1: String = s"tpf1:${hex("topic network science")}"
  val T2: String = s"tpf1:${hex("topic data integration")}"
  val I1: String = s"inf1:${hex("institution northfield")}"
  val I2: String = s"inf1:${hex("institution empty")}"
  val V1: String = s"vnf1:${hex("venue graphs")}"

  def ref(table: String): SourceRef =
    SourceRef(s"$Root/graph/$table/part-00000.parquet", hex(s"file $table"))

  val prov: Provenance = Provenance(
    SourceType.ScholarChain,
    "run-00000000-0000-4000-8000-0000000000e9",
    Vector("ds1:dblp:rolling-2026-11-16", "ds1:openalex:api-2026-11-16"),
    GraphRun,
    1,
    Vector(SnapshotRef(SourceType.Dblp, "rolling-2026-11-16")),
    Some(Policy)
  )

  private def s[A](a: A, table: String) = Sourced(a, ref(table))

  def node(id: String, t: GraphNodeType, label: String, props: Map[String, String]): GraphNode =
    GraphNode(id, 1, t, label, props, prov)

  def edge(
      id: String,
      from: String,
      t: GraphEdgeType,
      to: String,
      ev: Vector[String],
      props: Map[String, String] = Map()
  ): GraphEdge = GraphEdge(id, 1, from, t, to, Policy, ev, props, prov)

  val nodes: Vector[Sourced[GraphNode]] =
    (Names.toVector.map((id, n) =>
      s(node(id, GraphNodeType.Researcher, n, Map("displayName" -> n)), "nodes/type=researcher")
    ) ++ Vector(
      node(
        Wk1,
        GraphNodeType.Work,
        "Graph mining at scale",
        Map(
          "title" -> "Graph mining at scale",
          "year" -> "2010",
          "teamSize" -> "2",
          "sourceWorkCount" -> "1"
        )
      ),
      node(
        Wk2,
        GraphNodeType.Work,
        "Temporal coauthorship networks",
        Map(
          "title" -> "Temporal coauthorship networks",
          "year" -> "2018",
          "teamSize" -> "5",
          "sourceWorkCount" -> "2"
        )
      ),
      node(
        Wk3,
        GraphNodeType.Work,
        "Entity resolution for scholars",
        Map(
          "title" -> "Entity resolution for scholars",
          "year" -> "2019",
          "teamSize" -> "2",
          "sourceWorkCount" -> "1"
        )
      ),
      node(
        Wk4,
        GraphNodeType.Work,
        "Undated note",
        Map("title" -> "Undated note", "teamSize" -> "1", "sourceWorkCount" -> "1")
      )
    ).map(s(_, "nodes/type=work")) ++ Vector(
      s(
        node(T1, GraphNodeType.Topic, "Network Science", Map("name" -> "Network Science")),
        "nodes/type=topic"
      ),
      s(
        node(T2, GraphNodeType.Topic, "Data Integration", Map("name" -> "Data Integration")),
        "nodes/type=topic"
      ),
      s(
        node(
          I1,
          GraphNodeType.Institution,
          "Northfield University",
          Map("name" -> "Northfield University", "countryCode" -> "US")
        ),
        "nodes/type=institution"
      ),
      s(
        node(I2, GraphNodeType.Institution, "Empty Institute", Map("name" -> "Empty Institute")),
        "nodes/type=institution"
      ),
      s(
        node(
          V1,
          GraphNodeType.Venue,
          "Journal of Graphs",
          Map("name" -> "Journal of Graphs", "venueType" -> "journal")
        ),
        "nodes/type=venue"
      )
    ))

  /** (work, researchers in author order). */
  val authorships: Vector[(String, Vector[String])] = Vector(
    Wk1 -> Vector(A, B),
    Wk2 -> Vector(A, B, C, D, E),
    Wk3 -> Vector(F, A)
  )

  val authored: Vector[Sourced[GraphEdge]] = authorships.flatMap { (w, rs) =>
    rs.zipWithIndex.map { (r, i) =>
      val k = s"$w|$r"
      s(
        edge(
          ge(s"authored $k"),
          r,
          GraphEdgeType.Authored,
          w,
          Vector(au(k)),
          Map(
            "authorshipId" -> au(k),
            "mentionId" -> am(k),
            "position" -> (i + 1).toString,
            "confidence" -> "1.0"
          )
        ),
        "edges/type=authored"
      )
    }
  }

  def coauthored(
      w: TimeWindow,
      a: String,
      b: String,
      joint: Long,
      first: Int,
      last: Int
  ): Sourced[GraphEdge] = {
    val (x, y) = if (IdEncoding.compareUtf8(a, b) < 0) (a, b) else (b, a)
    s(
      edge(
        ge(s"cw ${w.label} $x $y"),
        x,
        GraphEdgeType.CoauthoredWith,
        y,
        Vector(ce(s"${w.label} $x $y")),
        Map(
          "jointPublicationCount" -> joint.toString,
          "firstCollaborationYear" -> first.toString,
          "lastCollaborationYear" -> last.toString,
          "windowLabel" -> w.label
        )
      ),
      s"edges/type=coauthored-with/window=${w.label}"
    )
  }

  val coauthoredEdges: Vector[Sourced[GraphEdge]] =
    Vector(coauthored(W1, A, B, 1, 2010, 2010)) ++
      Vector(B, C, D, E).map(x => coauthored(W2, A, x, 1, 2018, 2018)) ++
      Vector((B, C), (B, D), (B, E), (C, D), (C, E), (D, E)).map((x, y) =>
        coauthored(W2, x, y, 1, 2018, 2018)
      ) ++ Vector(coauthored(W2, A, F, 1, 2019, 2019))

  val otherEdges: Vector[Sourced[GraphEdge]] = Vector(
    s(
      edge(
        ge("ht 1"),
        Wk1,
        GraphEdgeType.HasTopic,
        T1,
        Vector(s"sw1:${hex("sw1")}"),
        Map("score" -> "0.9")
      ),
      "edges/type=has-topic"
    ),
    s(
      edge(
        ge("ht 2"),
        Wk2,
        GraphEdgeType.HasTopic,
        T1,
        Vector(s"sw1:${hex("sw2")}"),
        Map("score" -> "0.8")
      ),
      "edges/type=has-topic"
    ),
    s(
      edge(ge("ht 3"), Wk3, GraphEdgeType.HasTopic, T2, Vector(s"sw1:${hex("sw3")}")),
      "edges/type=has-topic"
    ),
    s(
      edge(ge("pi 2"), Wk2, GraphEdgeType.PublishedIn, V1, Vector(s"sw1:${hex("sw2")}")),
      "edges/type=published-in"
    ),
    s(
      edge(ge("aff A"), A, GraphEdgeType.AffiliatedWith, I1, Vector(am(s"$Wk2|$A"))),
      "edges/type=affiliated-with"
    ),
    s(
      edge(ge("aff B"), B, GraphEdgeType.AffiliatedWith, I1, Vector(am(s"$Wk1|$B"))),
      "edges/type=affiliated-with"
    )
  )

  def metric(
      w: TimeWindow,
      r: String,
      pubs: Long,
      coauthors: Long,
      maxTeam: Long,
      wd: Double,
      works: Vector[String],
      community: Option[String]
  ): Sourced[ResearcherMetricsV2] =
    s(
      ResearcherMetricsV2(
        r,
        2,
        pubs,
        coauthors,
        coauthors,
        coauthors.toDouble / pubs.max(1),
        maxTeam,
        wd,
        A,
        community,
        None,
        Some(1),
        w.startYear,
        w.endYear,
        Policy,
        0L,
        prov,
        w.label,
        works,
        true,
        None,
        0L,
        None,
        IdentityStatus.Clustered
      ),
      s"metrics/type=researcher-collaboration/window=${w.label}"
    )

  val Comm2: String = Vector(A, B, C, D, E).min(using
    Ordering.fromLessThan((x, y) => IdEncoding.compareUtf8(x, y) < 0)
  )

  val metrics: Vector[Sourced[ResearcherMetricsV2]] = Vector(
    metric(W1, A, 1, 1, 1, 1.0, Vector(Wk1), Some(A)),
    metric(W1, B, 1, 1, 1, 1.0, Vector(Wk1), Some(A)),
    metric(W2, A, 2, 5, 4, 5.0, Vector(Wk2), Some(Comm2)),
    metric(W2, B, 1, 4, 4, 4.0, Vector(Wk2), Some(Comm2)),
    metric(W2, C, 1, 4, 4, 4.0, Vector(Wk2), Some(Comm2)),
    metric(W2, D, 1, 4, 4, 4.0, Vector(Wk2), Some(Comm2)),
    metric(W2, E, 1, 4, 4, 4.0, Vector(Wk2), Some(Comm2)),
    metric(W2, F, 1, 1, 1, 1.0, Vector(Wk3), Some(F)),
    metric(H, A, 3, 5, 4, 6.0, Vector(Wk2), Some(Comm2))
  )

  def membership(w: TimeWindow, r: String, c: String, size: Long): Sourced[CommunityMembership] =
    s(
      CommunityMembership(
        r,
        1,
        w.label,
        c,
        size,
        "lpa-weighted-sync-selfvote-v1",
        3,
        true,
        Policy,
        prov
      ),
      s"metrics/type=communities/window=${w.label}"
    )

  val communities: Vector[Sourced[CommunityMembership]] =
    Vector(A, B).map(r =>
      membership(
        W1,
        r,
        Vector(A, B).min(using Ordering.fromLessThan((x, y) => IdEncoding.compareUtf8(x, y) < 0)),
        2
      )
    ) ++
      Vector(A, B, C, D, E).map(r => membership(W2, r, Comm2, 5)) ++
      Vector(membership(W2, F, F, 1)) ++
      Vector(A, B, C, D, E, F).map(r => membership(H, r, Comm2, 6))

  /** A Phase 6 summary with a correct `ss1:` (template `p6-summary-v1`). */
  def p6(
      t: SummarySubjectType,
      subject: String,
      text: String,
      ev: Vector[String]
  ): Sourced[SemanticSummary] = {
    val e = IdEncoding.sortedDistinct(ev)
    val id = StableIds
      .semanticSummary(
        t,
        subject,
        H.startYear,
        H.endYear,
        "p6-summary-v1",
        IdEncoding.textHash(text),
        e
      )
      .toOption
      .get
    s(
      SemanticSummary(
        id,
        1,
        H.label,
        t,
        subject,
        text,
        None,
        e,
        Map("k" -> "v"),
        "p6-summary-v1",
        Policy,
        prov.copy(sourceRecordIds = e)
      ),
      s"semantic-summaries/type=${t.wire.toLowerCase}"
    )
  }

  val p6Summaries: Vector[Sourced[SemanticSummary]] = Vector(
    p6(
      SummarySubjectType.Researcher,
      A,
      s"Researcher Alice Archer ($A) in window w1985-2026: 3 publications.",
      Vector(A)
    ),
    p6(
      SummarySubjectType.Work,
      Wk2,
      s"Work \"Temporal coauthorship networks\" ($Wk2, 2018) in window w1985-2026: team size 5.",
      Vector(Wk2)
    ),
    p6(
      SummarySubjectType.Topic,
      T1,
      s"Topic Network Science ($T1) in window w1985-2026 is attached to 2 dated resolved works.",
      Vector(T1, Wk1, Wk2)
    )
  )

  def tables(
      metricRows: Vector[Sourced[ResearcherMetricsV2]] = metrics,
      shuffle: Boolean = false
  ): GraphTables = {
    def o[A](v: Vector[A]) = if (shuffle) v.reverse else v
    GraphTables(
      graphRunId = GraphRun,
      provenance = prov,
      policyVersion = Policy,
      windows = Vector(W1, W2, H),
      headline = H,
      nodes = o(nodes),
      edges = o(authored ++ coauthoredEdges ++ otherEdges),
      metrics = o(metricRows),
      components = Vector(),
      communities = o(communities),
      bridges = Vector(),
      coreness = Vector(),
      crossEdges = Vector(),
      paths = Vector(),
      summaries = o(p6Summaries),
      corpusInputs = Vector(ref("load-manifests/type=s3"))
    )
  }
}
