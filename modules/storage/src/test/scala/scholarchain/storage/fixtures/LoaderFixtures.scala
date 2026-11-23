package scholarchain.storage.fixtures

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.storage.load.{RecordSource, RowError}
import scholarchain.storage.testkit.FakeObjectStore
import scholarchain.storage.uri.S3Location
import scholarchain.storage.vectors.*

/**
 * Fixtures of the S7-4 loader suites: a graph store holding a `DYNAMODB` or `S3_VECTORS` load
 * manifest, its files and a marker that lists them (so `S3ManifestVerifier` passes), in-memory
 * record sources, valid `SemanticSummary` records and a fixture
 * [[scholarchain.storage.load.EmbeddingSource]] with small literal vectors. No embedding model is
 * called.
 */
object LoaderFixtures {

  import StorageFixtures.*

  final case class TargetFixture(
      store: FakeObjectStore,
      manifestUri: String,
      manifest: LoadManifest
  )

  def manifestKey(target: LoadTarget): String = {
    val folder = target match {
      case LoadTarget.DynamoDb => "dynamodb"
      case LoadTarget.S3Vectors => "s3-vectors"
      case LoadTarget.Neptune => "neptune"
      case LoadTarget.S3 => "s3"
    }
    s"output/graph/graph/load-manifests/type=$folder/window=all/run=$GraphRunLabel/load-manifest.json"
  }

  /** A store with the manifest of `target` over `files` (key under the bucket, bytes, records). */
  def targetStore(target: LoadTarget, files: Vector[(String, String, Long)]): TargetFixture = {
    val loadFiles = files
      .map((k, text, n) => LoadFile(s"s3a://$Bucket/$k", sha(text), utf8(text).length.toLong, n))
      .sortWith((a, b) => IdEncoding.compareUtf8(a.path, b.path) < 0)
    val m = loadManifest(loadFiles).copy(
      target = target,
      format = "parquet",
      schemaVersions =
        if (target == LoadTarget.DynamoDb) Map("ResearcherMetricsV2" -> 2)
        else Map("SemanticSummary" -> 1)
    )
    val line = Json.canonicalLine(m)
    val key = manifestKey(target)
    val s = new FakeObjectStore
    def put(k: String, text: String) = s.seed(S3Location(Bucket, k), utf8(text), Map.empty)
    put(key, line)
    files.foreach((k, text, _) => put(k, text))
    val entries =
      (RunCompleteFile(rel(key), utf8(line).length.toLong, sha(line), None) +: files.map {
        (k, text, _) => RunCompleteFile(rel(k), utf8(text).length.toLong, sha(text), None)
      }).sortWith((a, b) => IdEncoding.compareUtf8(a.path, b.path) < 0)
    put(MarkerKey, marker(entries))
    TargetFixture(s, s"s3a://$Bucket/$key", m)
  }

  def source[A](rows: Map[String, Vector[A]]): RecordSource[A] =
    RecordSource.fromMap(rows.map((k, v) => s"s3a://$Bucket/$k" -> v.map(Right(_))))

  def sourceWith[A](rows: Map[String, Vector[Either[RowError, A]]]): RecordSource[A] =
    RecordSource.fromMap(rows.map((k, v) => s"s3a://$Bucket/$k" -> v))

  // Summaries.
  val Dim = 4
  val schemas: Vector[IndexSchema] =
    IndexSchemas.all(Dim).fold(m => throw new AssertionError(m), identity)
  def schema(name: String): IndexSchema = schemas.find(_.name == name).get

  val topicId: String = get(StableIds.topic("T123"))
  val Template = "p6-summary-v1"

  def summary(
      subject: SummarySubjectType,
      subjectId: String,
      text: String,
      evidence: Vector[String],
      metrics: Map[String, String] = Map.empty,
      window: String = "w1985-2026",
      textRef: Option[String] = None
  ): SemanticSummary = {
    val w = get(TimeWindow.parse(window))
    val ev = IdEncoding.sortedDistinct(evidence)
    val id = get(
      StableIds.semanticSummary(
        subject,
        subjectId,
        w.startYear,
        w.endYear,
        Template,
        IdEncoding.textHash(text),
        ev
      )
    )
    SemanticSummary(
      id,
      1,
      window,
      subject,
      subjectId,
      text,
      textRef,
      ev,
      metrics,
      Template,
      GraphPolicy,
      graphProvenance(ev)
    )
  }

  val researcherSummary: SemanticSummary = summary(
    SummarySubjectType.Researcher,
    researcherA,
    "Josiah Carberry has 3 publications with 2 coauthors.",
    Vector(researcherA, topicId, coauthorEdgeId),
    Map("communityId" -> researcherA, "publicationCount" -> "3")
  )

  val researcherSummaryB: SemanticSummary = summary(
    SummarySubjectType.Researcher,
    researcherB,
    "Alex Sample has 1 publication with 1 coauthor.",
    Vector(researcherB, coauthorEdgeId)
  )

  val workSummary: SemanticSummary = summary(
    SummarySubjectType.Work,
    workId,
    "A work of 2020 with a team of 2.",
    Vector(workId, topicId, researcherA),
    Map("year" -> "2020", "teamSize" -> "2")
  )

  val topicSummary: SemanticSummary = summary(
    SummarySubjectType.Topic,
    topicId,
    "Topic T123 has 1 dated work.",
    Vector(topicId, workId)
  )

  /** Fixture embeddings: small literal vectors chosen by subject type, never a model call. */
  class FixtureEmbeddings(val model: String = "fixture-embedding-v0")
      extends scholarchain.storage.load.EmbeddingSource {
    var calls = 0
    def embed(s: SemanticSummary, index: IndexSchema): Either[String, Vector[Float]] = {
      calls += 1
      Right(s.subjectType match {
        case SummarySubjectType.Researcher if s.subjectId == researcherA => Vector(1f, 0f, 0f, 0f)
        case SummarySubjectType.Researcher => Vector(0f, 1f, 0f, 0f)
        case SummarySubjectType.Work => Vector(0f, 0f, 1f, 0f)
        case _ => Vector(0f, 0f, 0f, 1f)
      })
    }
  }
}
