package scholarchain.storage.fixtures

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.storage.load.{RecordSource, RowError}
import scholarchain.storage.testkit.FakeObjectStore
import scholarchain.storage.uri.S3Location

/**
 * Hand-checkable Phase 6 shapes for `EntityLinkLoaderSuite` (work order S7-5): researchers A
 * (`CLUSTERED`, ORCID) and B (`SINGLETON_UNDECIDED`, one open decision) share the display name
 * "Josiah Carberry"; mentions m1 and m2 resolve to A, m3 to B; m1's `RESOLVES_TO` carries an `md1:`
 * decision, m2's and m3's carry their `au1:` authorship (singleton rule). The graph store holds an
 * `S3` load manifest listing the three source tables plus a work-node file (not read), and a marker
 * that lists them.
 */
object EntityLinkFixtures {

  import StorageFixtures.*

  val ErPolicy = "er-policy-1"

  val m1: String = get(StableIds.authorMention(SourceType.Dblp, "journals/x/Carberry20", 1))
  val m2: String = get(StableIds.authorMention(SourceType.Dblp, "journals/x/Carberry21", 1))
  val m3: String = get(StableIds.authorMention(SourceType.Dblp, "journals/x/Carberry22", 2))
  val m4: String = get(StableIds.authorMention(SourceType.Dblp, "journals/x/Other23", 1))

  val md1: String = get(StableIds.matchDecision(m1, m2, ErPolicy, GraphRunId))
  val mdOpen: String = get(StableIds.matchDecision(m3, m1, ErPolicy, GraphRunId))
  val au1: String = get(StableIds.authorship(workId, m1, researcherA))
  val au2: String = get(StableIds.authorship(workId, m2, researcherA))
  val au3: String = get(StableIds.authorship(workId, m3, researcherB))

  val Name = "Josiah Carberry"

  def researcher(
      id: String,
      status: String,
      displayName: String = Name,
      orcid: Option[String] = None,
      extraIds: Vector[String] = Vector.empty
  ): GraphNode =
    GraphNode(
      id,
      1,
      GraphNodeType.Researcher,
      displayName,
      Map(
        "displayName" -> displayName,
        "identityStatus" -> status,
        "mentionCount" -> "1"
      ) ++ orcid.map("orcid" -> _),
      graphProvenance(IdEncoding.sortedDistinct(id +: extraIds))
    )

  def mention(id: String, raw: String, status: String): GraphNode =
    GraphNode(
      id,
      1,
      GraphNodeType.AuthorMention,
      if (raw.strip().isEmpty) "unnamed" else raw,
      Map(
        "rawName" -> raw,
        "position" -> "1",
        "sourceType" -> "DBLP",
        "identityStatus" -> status
      ),
      graphProvenance(Vector(id))
    )

  def resolves(
      mentionId: String,
      researcherId: String,
      status: String,
      decision: Option[String],
      authorship: String
  ): GraphEdge = {
    val ev = Vector(decision.getOrElse(authorship))
    GraphEdge(
      get(StableIds.graphEdge(GraphEdgeType.ResolvesTo, mentionId, researcherId, GraphPolicy, ev)),
      1,
      mentionId,
      GraphEdgeType.ResolvesTo,
      researcherId,
      GraphPolicy,
      ev,
      Map("confidence" -> "1.0", "identityStatus" -> status),
      graphProvenance(IdEncoding.sortedDistinct(decision.toVector :+ authorship))
    )
  }

  val rA: GraphNode = researcher(researcherA, "CLUSTERED", orcid = Some(Orcid))
  val rB: GraphNode = researcher(researcherB, "SINGLETON_UNDECIDED", extraIds = Vector(mdOpen))
  val n1: GraphNode = mention(m1, "Josiah Carberry", "CLUSTERED")
  val n2: GraphNode = mention(m2, "J. Carberry", "CLUSTERED")
  val n3: GraphNode = mention(m3, "Josiah  CARBERRY", "SINGLETON_UNDECIDED")
  val e1: GraphEdge = resolves(m1, researcherA, "CLUSTERED", Some(md1), au1)
  val e2: GraphEdge = resolves(m2, researcherA, "CLUSTERED", None, au2)
  val e3: GraphEdge = resolves(m3, researcherB, "SINGLETON_UNDECIDED", None, au3)

  /** Every stable ID an item may cite: edges, their decisions and authorships, researcher nodes. */
  val inputIds: Set[String] =
    Set(e1.edgeId, e2.edgeId, e3.edgeId, md1, mdOpen, au1, au2, au3, researcherA, researcherB)

  private def dir(family: String, tpe: String) =
    s"output/graph/graph/$family/type=$tpe/window=all/run=$GraphRunLabel"

  val ResearcherKey = s"${dir("nodes", "researcher")}/part-00000.parquet"
  val MentionKey = s"${dir("nodes", "author-mention")}/part-00000.parquet"
  val EdgeKey = s"${dir("edges", "resolves-to")}/part-00000.parquet"
  val WorkKey = s"${dir("nodes", "work")}/part-00000.parquet"
  val S3ManifestKey =
    s"output/graph/graph/load-manifests/type=s3/window=all/run=$GraphRunLabel/load-manifest.json"
  val S3ManifestUri = s"s3a://$Bucket/$S3ManifestKey"

  def uri(key: String): String = s"s3a://$Bucket/$key"

  /** Stand-in file bytes (the record source decodes nothing; the verifier hashes these). */
  val contents: Map[String, String] = Map(
    ResearcherKey -> "parquet researcher nodes",
    MentionKey -> "parquet author-mention nodes",
    EdgeKey -> "parquet resolves-to edges",
    WorkKey -> "parquet work nodes"
  )

  /**
   * A graph store with the `S3` manifest over `files` (key to manifest record count), its marker
   * and the files; `omit` keys are listed but not stored, `tamper` keys are stored with other
   * bytes.
   */
  def s3Store(
      files: Map[String, Long],
      omit: Set[String] = Set.empty,
      tamper: Map[String, String] = Map.empty
  ): FakeObjectStore = {
    val loadFiles = files.toVector
      .map((k, n) => LoadFile(uri(k), sha(contents(k)), utf8(contents(k)).length.toLong, n))
      .sortWith((a, b) => IdEncoding.compareUtf8(a.path, b.path) < 0)
    val m = loadManifest(loadFiles).copy(target = LoadTarget.S3, format = "parquet")
    val line = Json.canonicalLine(m)
    val s = new FakeObjectStore
    def put(k: String, text: String) = s.seed(S3Location(Bucket, k), utf8(text), Map.empty)
    put(S3ManifestKey, line)
    files.keys.filterNot(omit.contains).foreach(k => put(k, tamper.getOrElse(k, contents(k))))
    val entries =
      (RunCompleteFile(rel(S3ManifestKey), utf8(line).length.toLong, sha(line), None) +:
        files.keys.toVector.map(k =>
          RunCompleteFile(rel(k), utf8(contents(k)).length.toLong, sha(contents(k)), None)
        )).sortWith((a, b) => IdEncoding.compareUtf8(a.path, b.path) < 0)
    put(MarkerKey, marker(entries))
    s
  }

  def nodeSource(
      researchers: Vector[Either[RowError, GraphNode]],
      mentions: Vector[Either[RowError, GraphNode]]
  ): RecordSource[GraphNode] =
    RecordSource.fromMap(Map(uri(ResearcherKey) -> researchers, uri(MentionKey) -> mentions))

  def edgeSource(edges: Vector[Either[RowError, GraphEdge]]): RecordSource[GraphEdge] =
    RecordSource.fromMap(Map(uri(EdgeKey) -> edges))
}
