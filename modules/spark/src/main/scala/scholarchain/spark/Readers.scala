package scholarchain.spark

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.types.{ArrayType, DataType, DataTypes, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.layout.{CuratedLayout, ResolutionLayout}
import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.Validators.given
import scholarchain.core.validation.{ValidationError, Validator}

/**
 * How one input record type is read: parse one JSON line with the core codec and validate it with
 * the core validator (both inside executors), then project the valid record to a Row of an explicit
 * schema. The projection keeps the columns the graph jobs use; the full record stays in the curated
 * or entity-resolution folder, which the provenance of every output cites.
 */
final case class RecordReader(
    recordType: String,
    schema: StructType,
    parse: String => Either[String, Row]
)

/** The valid rows of one record type, and the count and a bounded sample of invalid lines. */
final case class ReadResult(
    recordType: String,
    rows: DataFrame,
    lines: Long,
    invalid: Long,
    invalidSample: Vector[String]
)

object Readers {

  /** Most invalid-line messages kept for the report (bounded driver-side sample). */
  val InvalidSampleLimit: Int = 5

  private def f(name: String, t: DataType, nullable: Boolean = false): StructField =
    StructField(name, t, nullable)
  private val S = DataTypes.StringType
  private val I = DataTypes.IntegerType
  private val D = DataTypes.DoubleType
  private def arr(t: DataType): ArrayType = ArrayType(t, false)

  /** A source snapshot (`SnapshotRef`): the upstream snapshot of a record. */
  val OriginType: StructType = StructType(Array(f("sourceType", S), f("snapshot", S)))

  def origin(sourceType: SourceType, snapshot: String): Row = Row(sourceType.wire, snapshot)

  private def originOf(p: Provenance): Row = origin(p.sourceType, p.snapshot)

  private def upstream(p: Provenance): Seq[Row] =
    p.upstreamSnapshots.map(s => origin(s.sourceType, s.snapshot))

  private def decode[A](
      line: String,
      parse: String => Either[String, A],
      validate: A => Vector[ValidationError]
  ): Either[String, A] =
    parse(line).flatMap { a =>
      val es = validate(a)
      if (es.isEmpty) Right(a) else Left(es.mkString("; "))
    }

  private def errorsOf[A](a: A)(using v: Validator[A]): Vector[ValidationError] = v.errors(a, "$")

  import CuratedLayout.RecordTypes as RT
  import ResolutionLayout.Dirs

  val Works: RecordReader = RecordReader(
    RT.Works,
    StructType(
      Array(
        f("sourceWorkId", S),
        f("workId", S),
        f("source", S),
        f("sourceRecordId", S),
        f("title", S),
        f("year", I, nullable = true),
        f("venueId", S, nullable = true),
        f("origin", OriginType)
      )
    ),
    line =>
      decode(line, Json.parse[WorkRecord], (w: WorkRecord) => errorsOf(w)).flatMap(w =>
        StableIds
          .sourceWork(w.source, w.sourceRecordId)
          .map(sw =>
            Row(
              sw,
              w.workId,
              w.source.wire,
              w.sourceRecordId,
              w.title,
              w.year.map(Int.box).orNull,
              w.venueId.orNull,
              originOf(w.provenance)
            )
          )
      )
  )

  val AuthorMentions: RecordReader = RecordReader(
    RT.AuthorMentions,
    StructType(
      Array(
        f("mentionId", S),
        f("workId", S),
        f("position", I),
        f("rawName", S),
        f("institutionIds", arr(S)),
        f("origin", OriginType)
      )
    ),
    line =>
      decode(line, Json.parse[AuthorMention], (m: AuthorMention) => errorsOf(m)).map(m =>
        Row(m.mentionId, m.workId, m.position, m.rawName, m.institutionIds, originOf(m.provenance))
      )
  )

  val MentionAuthorships: RecordReader = RecordReader(
    RT.MentionAuthorships,
    StructType(
      Array(
        f("mentionId", S),
        f("sourceWorkId", S),
        f("source", S),
        f("workId", S),
        f("position", I),
        f("authorCount", I),
        f("year", I, nullable = true)
      )
    ),
    line =>
      decode(line, Json.parse[MentionAuthorship], (a: MentionAuthorship) => errorsOf(a)).map(a =>
        Row(
          a.mentionId,
          a.sourceWorkId,
          a.source.wire,
          a.workId,
          a.position,
          a.authorCount,
          a.year.map(Int.box).orNull
        )
      )
  )

  val MentionPairCandidates: RecordReader = RecordReader(
    RT.MentionPairCandidates,
    StructType(
      Array(
        f("pairId", S),
        f("mentionA", S),
        f("mentionB", S),
        f("positionA", I),
        f("positionB", I),
        f("teamSize", I),
        f("sourceWorkId", S),
        f("workId", S),
        f("year", I, nullable = true)
      )
    ),
    line =>
      decode(line, Json.parse[MentionPairCandidate], (c: MentionPairCandidate) => errorsOf(c))
        .map(c =>
          Row(
            c.pairId,
            c.mentionA,
            c.mentionB,
            c.positionA,
            c.positionB,
            c.teamSize,
            c.sourceWorkId,
            c.workId,
            c.year.map(Int.box).orNull
          )
        )
  )

  val MentionTeams: RecordReader = RecordReader(
    RT.MentionTeams,
    StructType(
      Array(
        f("sourceWorkId", S),
        f("source", S),
        f("workId", S),
        f("year", I, nullable = true),
        f("mentionIds", arr(S)),
        f("authorCount", I)
      )
    ),
    line =>
      decode(line, Json.parse[MentionTeam], (t: MentionTeam) => errorsOf(t)).map(t =>
        Row(
          t.sourceWorkId,
          t.source.wire,
          t.workId,
          t.year.map(Int.box).orNull,
          t.mentionIds,
          t.authorCount
        )
      )
  )

  val Topics: RecordReader = RecordReader(
    RT.Topics,
    StructType(Array(f("topicId", S), f("name", S), f("origin", OriginType))),
    line =>
      decode(line, Json.parse[Topic], (t: Topic) => errorsOf(t))
        .map(t => Row(t.topicId, t.name, originOf(t.provenance)))
  )

  val WorkTopics: RecordReader = RecordReader(
    RT.WorkTopics,
    StructType(
      Array(
        f("sourceWorkId", S),
        f("topicId", S, nullable = true),
        f("label", S),
        f("sourceScore", D, nullable = true),
        f("origin", OriginType)
      )
    ),
    line =>
      decode(line, Json.parse[SourceWorkTopic], (t: SourceWorkTopic) => errorsOf(t)).map(t =>
        Row(
          t.sourceWorkId,
          t.topicId.orNull,
          t.label,
          t.sourceScore.map(Double.box).orNull,
          originOf(t.provenance)
        )
      )
  )

  val Venues: RecordReader = RecordReader(
    RT.Venues,
    StructType(
      Array(f("venueId", S), f("name", S), f("venueType", S), f("origin", OriginType))
    ),
    line =>
      decode(line, Json.parse[Venue], (v: Venue) => errorsOf(v))
        .map(v => Row(v.venueId, v.name, v.venueType.wire, originOf(v.provenance)))
  )

  val Institutions: RecordReader = RecordReader(
    RT.Institutions,
    StructType(
      Array(
        f("institutionId", S),
        f("name", S),
        f("countryCode", S, nullable = true),
        f("origin", OriginType)
      )
    ),
    line =>
      decode(line, Json.parse[Institution], (i: Institution) => errorsOf(i)).map(i =>
        Row(i.institutionId, i.name, i.countryCode.orNull, originOf(i.provenance))
      )
  )

  val SourceWorkAttributesReader: RecordReader = RecordReader(
    RT.SourceWorkAttributes,
    StructType(
      Array(
        f("sourceWorkId", S),
        f("workId", S),
        f("venueText", S, nullable = true),
        f("origin", OriginType)
      )
    ),
    line =>
      decode(line, Json.parse[SourceWorkAttributes], (a: SourceWorkAttributes) => errorsOf(a))
        .map(a => Row(a.sourceWorkId, a.workId, a.venueText.orNull, originOf(a.provenance)))
  )

  val CanonicalResearchers: RecordReader = RecordReader(
    Dirs.CanonicalResearchers,
    StructType(
      Array(
        f("researcherId", S),
        f("displayName", S),
        f("orcid", S, nullable = true),
        f("mentionIds", arr(S)),
        f("upstreamSnapshots", arr(OriginType))
      )
    ),
    line =>
      decode(line, Json.parse[CanonicalResearcher], (r: CanonicalResearcher) => errorsOf(r)).map(
        r =>
          Row(r.researcherId, r.displayName, r.orcid.orNull, r.mentionIds, upstream(r.provenance))
      )
  )

  val Authorships: RecordReader = RecordReader(
    Dirs.Authorships,
    StructType(
      Array(
        f("authorshipId", S),
        f("workId", S),
        f("mentionId", S),
        f("researcherId", S),
        f("position", I),
        f("matchDecisionId", S, nullable = true),
        f("confidence", D),
        f("upstreamSnapshots", arr(OriginType))
      )
    ),
    line =>
      decode(line, Json.parse[AuthorshipRecord], (a: AuthorshipRecord) => errorsOf(a)).map(a =>
        Row(
          a.authorshipId,
          a.workId,
          a.mentionId,
          a.researcherId,
          a.position,
          a.matchDecisionId.orNull,
          a.confidence,
          upstream(a.provenance)
        )
      )
  )

  val ResolvedWorks: RecordReader = RecordReader(
    Dirs.ResolvedWorks,
    StructType(
      Array(
        f("sourceWorkId", S),
        f("recordWorkId", S),
        f("resolvedWorkId", S),
        f("clusterSourceWorkIds", arr(S)),
        f("matchDecisionIds", arr(S))
      )
    ),
    line =>
      decode(line, Json.parse[ResolvedWork], (w: ResolvedWork) => errorsOf(w)).map(w =>
        Row(
          w.sourceWorkId,
          w.recordWorkId,
          w.resolvedWorkId,
          w.clusterSourceWorkIds,
          w.matchDecisionIds
        )
      )
  )

  val ResolvedDecisions: RecordReader = RecordReader(
    Dirs.ResolvedDecisions,
    StructType(
      Array(f("decisionId", S), f("sourceId", S), f("targetId", S), f("decision", S))
    ),
    line =>
      decode(line, Json.parse[MatchDecision], (d: MatchDecision) => errorsOf(d))
        .map(d => Row(d.decisionId, d.sourceId, d.targetId, d.decision.wire))
  )

  /** Every Hadoop record reader (work order S1 item 3). */
  val Hadoop: Vector[RecordReader] = Vector(
    Works,
    AuthorMentions,
    MentionAuthorships,
    MentionPairCandidates,
    MentionTeams,
    Topics,
    WorkTopics,
    Venues,
    Institutions,
    SourceWorkAttributesReader
  )

  /** Every entity-resolution record reader (work order S1 item 3). */
  val Resolution: Vector[RecordReader] =
    Vector(CanonicalResearchers, Authorships, ResolvedWorks, ResolvedDecisions)

  /**
   * Reads the data files with the text source (gzip by extension), parses and validates each line
   * inside executors, and returns the valid rows. The parsed RDD is persisted, so counting the
   * invalid lines does not parse twice. `count` and `take` here return a scalar and at most
   * [[InvalidSampleLimit]] messages.
   */
  def read(spark: SparkSession, reader: RecordReader, dataFileUris: Seq[String]): ReadResult =
    if (dataFileUris.isEmpty)
      ReadResult(
        reader.recordType,
        spark.createDataFrame(java.util.List.of[Row](), reader.schema),
        0L,
        0L,
        Vector.empty
      )
    else {
      val parse = reader.parse
      val parsed: RDD[Either[String, Row]] = spark.read
        .text(dataFileUris*)
        .rdd
        .mapPartitions(rows => rows.map(r => parse(r.getString(0))))
        .persist(StorageLevel.MEMORY_AND_DISK)
      val rows = spark.createDataFrame(parsed.flatMap(_.toOption), reader.schema)
      // Bounded: a scalar.
      val lines = parsed.count()
      val bad = parsed.flatMap(_.left.toOption)
      // Bounded: a scalar.
      val invalid = bad.count()
      // Bounded: at most InvalidSampleLimit messages.
      val sample = if (invalid == 0) Vector.empty else bad.take(InvalidSampleLimit).toVector
      ReadResult(reader.recordType, rows, lines, invalid, sample)
    }
}
