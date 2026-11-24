package scholarchain.storage.vectors

import java.nio.charset.StandardCharsets

import scholarchain.core.ids.{IdEncoding, IdKind, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.{SemanticSummary, SummarySubjectType, TimeWindow}
import scholarchain.storage.ports.{StoreError, VectorStore}

/** Why one vector is rejected: a section 5.3 reason code and a detail without record text. */
final case class VectorRejection(reason: String, detail: String)

/** The `PUBLISHED_IN` venue of a work, with the edge it comes from (section 5.2). */
final case class VenueLink(venueId: String, edgeId: String)

/**
 * The endpoints of a `FOUND` benchmark path (from its `PathEvidence`), when the caller has them.
 */
final case class PathEndpoints(startResearcherId: String, endResearcherId: String)

/**
 * What the metadata needs besides the summary: the `s3://` URI of the summary document (section
 * 5.4, used for `textS3Uri` and `evidenceRef`), the embedding model (Phase 8), and the optional
 * venue, path endpoints and source type. An absent optional value omits its key. Since S8-1
 * (section 16.6): `ingestRunId` (the run that writes the vector; required by the validator, the
 * Phase 7 `VectorLoader` passes its load run) and `sourceDatasets` (empty: the summary's own
 * `provenance.sourceType` manifest key).
 */
final case class VectorContext(
    textS3Uri: String,
    embeddingModel: String,
    venue: Option[VenueLink] = None,
    path: Option[PathEndpoints] = None,
    source: Option[String] = None,
    ingestRunId: Option[String] = None,
    sourceDatasets: Vector[String] = Vector.empty
)

/**
 * Builds the metadata of one summary's vector (STORAGE.md sections 5.2-5.4). Long text never goes
 * into metadata: the summary text and its evidence stay in the summary document in ordinary S3, and
 * the metadata keeps `textS3Uri`, `textHash` (`sha256:<hex>` of the full text) and `evidenceRef`.
 * Derived keys:
 *
 *   - researcher: `researcherId` = subject; `communityId` from `metricsUsed` when present;
 *     `topicIds` = the `tp1:` evidence IDs, sorted, at most 5; `institutionIds` = the `in1:`
 *     evidence IDs, sorted, at most 3, omitted when none;
 *   - community: `communityId` = subject;
 *   - work: `workId` = subject; `year` from `metricsUsed`; `topicIds`; `venueId` and `venueEdgeId`
 *     from the context's `PUBLISHED_IN` link; `source` from the context;
 *   - path: `pathLength` from `metricsUsed("hops")`; endpoints from the context;
 *   - topic: `topicIds` = the subject.
 */
object VectorMetadataBuilder {

  val TextHashPrefix: String = "sha256:"

  /** `sha256:<hex>` of the UTF-8 bytes of `text` (core `IdEncoding.textHash` plus the prefix). */
  def textHash(text: String): String = TextHashPrefix + IdEncoding.textHash(text)

  private def malformed(d: String) = Left(VectorRejection("MALFORMED_METADATA", d))

  private def number(s: SemanticSummary, key: String): Either[VectorRejection, Option[Double]] =
    s.metricsUsed.get(key) match {
      case None => Right(None)
      case Some(v) =>
        v.toDoubleOption.filter(d => !d.isNaN && !d.isInfinite) match {
          case Some(d) => Right(Some(d))
          case None => malformed(s"metricsUsed.$key '$v' is not a number")
        }
    }

  private def evidenceOf(s: SemanticSummary, kind: IdKind, max: Int): Vector[String] =
    IdEncoding.sortedDistinct(s.evidenceIds.filter(_.startsWith(kind.prefix))).take(max)

  def build(
      schema: IndexSchema,
      s: SemanticSummary,
      ctx: VectorContext
  ): Either[VectorRejection, Map[String, MetadataValue]] = {
    import MetadataValue.*
    for {
      documentType <- schema
        .documentTypeOf(s.subjectType)
        .toRight(
          VectorRejection(
            "MALFORMED_METADATA",
            s"subject ${s.subjectType.wire} does not belong in ${schema.name}"
          )
        )
      w <- TimeWindow.parse(s.windowLabel).left.map(e => VectorRejection("MALFORMED_METADATA", e))
      hops <- number(s, "hops")
      year <- number(s, "year")
    } yield {
      val base: Map[String, MetadataValue] = Map(
        "documentType" -> Str(documentType),
        "subjectId" -> Str(s.subjectId),
        "windowLabel" -> Str(w.label),
        "windowStartYear" -> Num(w.startYear.toDouble),
        "windowEndYear" -> Num(w.endYear.toDouble),
        "runId" -> Str(s.provenance.runId),
        "textS3Uri" -> Str(ctx.textS3Uri),
        "textHash" -> Str(textHash(s.text)),
        "evidenceRef" -> Str(ctx.textS3Uri),
        "evidenceCount" -> Num(s.evidenceIds.size.toDouble),
        "embeddingModel" -> Str(ctx.embeddingModel),
        "templateVersion" -> Str(s.templateVersion),
        "sourceDatasets" -> StrList(
          if (ctx.sourceDatasets.nonEmpty) IdEncoding.sortedDistinct(ctx.sourceDatasets)
          else Vector(s.provenance.sourceType.manifestKey)
        )
      ) ++ ctx.ingestRunId.map(r => "ingestRunId" -> Str(r)).toMap
      def opt(k: String, v: Option[MetadataValue]) = v.map(k -> _).toMap
      def list(k: String, xs: Vector[String]) = if (xs.isEmpty) Map.empty else Map(k -> StrList(xs))
      val topics = evidenceOf(s, IdKind.Topic, IndexSchemas.MaxTopicIds)
      val extra: Map[String, MetadataValue] = s.subjectType match {
        case SummarySubjectType.Researcher =>
          Map("researcherId" -> Str(s.subjectId)) ++
            opt("communityId", s.metricsUsed.get("communityId").map(Str(_))) ++
            list("topicIds", topics) ++
            list(
              "institutionIds",
              evidenceOf(s, IdKind.Institution, IndexSchemas.MaxInstitutionIds)
            )
        case SummarySubjectType.Community => Map("communityId" -> Str(s.subjectId))
        case SummarySubjectType.Work =>
          Map("workId" -> Str(s.subjectId)) ++
            opt("year", year.map(Num(_))) ++
            list("topicIds", topics) ++
            opt("venueId", ctx.venue.map(v => Str(v.venueId))) ++
            opt("venueEdgeId", ctx.venue.map(v => Str(v.edgeId))) ++
            opt("source", ctx.source.map(Str(_)))
        case SummarySubjectType.Path =>
          opt("pathLength", hops.map(Num(_))) ++
            opt("startResearcherId", ctx.path.map(p => Str(p.startResearcherId))) ++
            opt("endResearcherId", ctx.path.map(p => Str(p.endResearcherId)))
        case SummarySubjectType.Topic => Map("topicIds" -> StrList(Vector(s.subjectId)))
        case SummarySubjectType.Institution =>
          Map("institutionIds" -> StrList(Vector(s.subjectId)))
      }
      base ++ extra
    }
  }
}

/**
 * The section 5.3 validator. Budgets are configuration (defaults: the CLASSIC limits `[V9]`:
 * filterable 2,048 bytes, total 40,960 bytes); the vector key limit is a configured maximum
 * (default 1,024) because the service's limit is not stated `[U]`. Size is measured as the UTF-8
 * bytes of the compact JSON object of the keys counted, keys sorted (the service's own measure is
 * not stated; the same measure as `FakeVectorStore`). Checks, in order, the first failure wins:
 * `INVALID_VECTOR_KEY`, `DIMENSION_MISMATCH`, `NON_FINITE_VALUE`, `MISSING_REQUIRED_METADATA`,
 * `TOO_MANY_METADATA_KEYS`, `METADATA_KEY_TOO_LONG`, `MALFORMED_METADATA`,
 * `METADATA_VALUE_TOO_LONG`, `FILTERABLE_METADATA_TOO_LARGE`, `METADATA_TOO_LARGE`,
 * `TEXT_HASH_MISMATCH`.
 */
final case class VectorValidator(
    filterableBudget: Int = 2048,
    totalBudget: Int = 40 * 1024,
    maxKeyLength: Int = 1024
) {

  import VectorValidator.*

  def validate(
      schema: IndexSchema,
      v: VectorRecord,
      expectedText: Option[String]
  ): Either[VectorRejection, Unit] = {
    def fail(code: String, d: String) = Left(VectorRejection(code, d))
    val md = v.metadata
    val isChunk = StableIds.validate(IdKind.TextUnit, v.key).isRight
    val keyOk = isChunk || StableIds.validate(IdKind.SemanticSummary, v.key).isRight
    val required =
      IndexSchemas.RequiredKeys ++ (if (isChunk) IndexSchemas.ChunkKeys else Vector.empty)
    if (!keyOk || v.key.length > maxKeyLength)
      fail(
        "INVALID_VECTOR_KEY",
        s"key '${v.key.take(80)}' is not a valid ss1: or ch1: ID within the limit"
      )
    else if (v.data.size != schema.spec.dimension)
      fail("DIMENSION_MISMATCH", s"${v.data.size} values != dimension ${schema.spec.dimension}")
    else if (v.data.exists(f => f.isNaN || f.isInfinite))
      fail("NON_FINITE_VALUE", s"vector ${v.key} has a non-finite value")
    else if (required.exists(k => !md.contains(k)))
      fail(
        "MISSING_REQUIRED_METADATA",
        s"missing ${required.filterNot(md.contains).mkString(", ")}"
      )
    else if (md.size > MaxMetadataKeys)
      fail("TOO_MANY_METADATA_KEYS", s"${md.size} keys > $MaxMetadataKeys")
    else if (md.keys.exists(_.length > IndexSpec.MaxKeyNameLength))
      fail("METADATA_KEY_TOO_LONG", s"a key name is longer than ${IndexSpec.MaxKeyNameLength}")
    else
      malformed(schema, md, isChunk) match {
        case Some(d) => fail("MALFORMED_METADATA", d)
        case None =>
          val longest = md.toVector.flatMap {
            case (k, MetadataValue.Str(s)) => Vector(k -> s.length)
            case (k, MetadataValue.StrList(xs)) => xs.map(k -> _.length)
            case _ => Vector.empty
          }
          longest.find(_._2 > MaxValueLength) match {
            case Some((k, n)) =>
              fail("METADATA_VALUE_TOO_LONG", s"$k has $n characters > $MaxValueLength")
            case None =>
              val fb = filterableBytes(schema, md)
              val tb = totalBytes(md)
              if (fb > filterableBudget)
                fail("FILTERABLE_METADATA_TOO_LARGE", s"$fb bytes > $filterableBudget")
              else if (tb > totalBudget) fail("METADATA_TOO_LARGE", s"$tb bytes > $totalBudget")
              else
                (expectedText, md.get("textHash")) match {
                  case (Some(t), Some(MetadataValue.Str(h)))
                      if h != VectorMetadataBuilder.textHash(t) =>
                    fail("TEXT_HASH_MISMATCH", "textHash differs from the document text's hash")
                  case _ => Right(())
                }
          }
      }
  }

  private def malformed(
      schema: IndexSchema,
      md: Map[String, MetadataValue],
      isChunk: Boolean
  ): Option[String] = {
    val unknown = md.keys.filterNot(schema.keys.contains).toVector.sorted
    val wrongType = md.toVector.sortBy(_._1).collect {
      case (k, v) if schema.keys.get(k).exists(t => !t.accepts(v)) => k
    }
    def str(k: String) = md.get(k).collect { case MetadataValue.Str(s) => s }
    def num(k: String) = md.get(k).collect { case MetadataValue.Num(n) => n }
    if (unknown.nonEmpty) Some(s"keys not declared for ${schema.name}: ${unknown.mkString(", ")}")
    else if (wrongType.nonEmpty) Some(s"wrong type or size: ${wrongType.mkString(", ")}")
    else if (!str("documentType").exists(schema.documentTypes.contains))
      Some(s"documentType is not one of ${schema.documentTypes.mkString(", ")}")
    else if (!str("textHash").exists(TextHashPattern.matches)) Some("textHash is not sha256:<hex>")
    else if (!str("runId").exists(RunIds.isValid)) Some("runId is not a run ID")
    else if (!str("ingestRunId").exists(RunIds.isValid)) Some("ingestRunId is not a run ID")
    else if (!isChunk && IndexSchemas.ChunkKeys.exists(md.contains))
      Some("parentSummaryId and ordinal belong to ch1: chunk vectors only")
    else if (
      isChunk &&
      !str("parentSummaryId").exists(StableIds.validate(IdKind.SemanticSummary, _).isRight)
    )
      Some("parentSummaryId is not an ss1: ID")
    else if (isChunk && !num("ordinal").exists(o => o >= 0 && o.isWhole))
      Some("ordinal is not a non-negative integer")
    else if (!sourceDatasetsOk(md.get("sourceDatasets")))
      Some("sourceDatasets must be 1..8 sorted distinct dataset manifest keys")
    else
      str("windowLabel").map(TimeWindow.parse) match {
        case Some(Right(w))
            if num("windowStartYear").contains(w.startYear.toDouble) &&
              num("windowEndYear").contains(w.endYear.toDouble) =>
          None
        case _ => Some("windowLabel, windowStartYear and windowEndYear disagree")
      }
  }
}

object VectorValidator {

  /** The dataset manifest keys a `sourceDatasets` element may take (core `SourceType`). */
  val DatasetKeys: Set[String] =
    scholarchain.core.model.SourceType.values.map(_.manifestKey).toSet

  /** 1..8 sorted (byte-wise) distinct dataset manifest keys. */
  def sourceDatasetsOk(v: Option[MetadataValue]): Boolean = v match {
    case Some(MetadataValue.StrList(xs)) =>
      xs.nonEmpty && xs.size <= IndexSchemas.MaxSourceDatasets &&
      xs.forall(DatasetKeys.contains) && xs == IdEncoding.sortedDistinct(xs)
    case _ => false
  }

  val MaxMetadataKeys: Int = 50
  val MaxValueLength: Int = 512
  private val TextHashPattern = "^sha256:[0-9a-f]{64}$".r

  private def jsonBytes(m: Map[String, MetadataValue]): Int =
    ujson
      .write(ujson.Obj.from(m.toVector.sortBy(_._1).map((k, v) => k -> v.toJson)), indent = -1)
      .getBytes(StandardCharsets.UTF_8)
      .length

  /** Bytes of the filterable part (every key not declared non-filterable). */
  def filterableBytes(schema: IndexSchema, md: Map[String, MetadataValue]): Int =
    jsonBytes(md.filter((k, _) => !schema.spec.nonFilterableKeys.contains(k)))

  def totalBytes(md: Map[String, MetadataValue]): Int = jsonBytes(md)
}

/**
 * Duplicate keys within one run (section 5.5): the loader keeps key → content hash for the whole
 * run. Same key and same content: the repeat is skipped (`duplicateSkipped`) and written once. Same
 * key, different content: every record with that key is rejected `DUPLICATE_KEY_CONFLICT`. The kept
 * records hold each key once, so no batch can hold a key twice.
 */
final case class DuplicateResult[A](kept: Vector[A], skipped: Vector[A], conflicting: Vector[A])

object VectorDuplicates {

  /** Content hash of a vector: SHA-256 of the compact JSON of key, data and sorted metadata. */
  def contentSha256(v: VectorRecord): String = {
    val json = ujson.Obj(
      "data" -> ujson.Arr.from(v.data.map(f => ujson.Num(f.toDouble))),
      "key" -> ujson.Str(v.key),
      "metadata" -> ujson.Obj.from(v.metadata.toVector.sortBy(_._1).map((k, x) => k -> x.toJson))
    )
    IdEncoding.sha256Hex(Json.canonicalLine[ujson.Value](json).getBytes(StandardCharsets.UTF_8))
  }

  /** Splits `items` by the key `groupKey` (for example index and vector key), in input order. */
  def detect[A](
      items: Vector[A]
  )(groupKey: A => String, record: A => VectorRecord): DuplicateResult[A] = {
    val byKey = items.groupBy(groupKey)
    val conflictKeys =
      byKey.collect {
        case (k, xs) if xs.map(x => contentSha256(record(x))).distinct.size > 1 => k
      }.toSet
    val seen = scala.collection.mutable.Set.empty[String]
    val kept = Vector.newBuilder[A]
    val skipped = Vector.newBuilder[A]
    val conflicting = Vector.newBuilder[A]
    items.foreach { x =>
      val k = groupKey(x)
      if (conflictKeys.contains(k)) conflicting += x
      else if (seen.add(k)) kept += x
      else skipped += x
    }
    DuplicateResult(kept.result(), skipped.result(), conflicting.result())
  }
}

/**
 * Batches for `PutVectors` (section 5.5): at most `maxCount` vectors (1-500 `[V9]`) and at most
 * `maxPayloadBytes` of estimated request payload (default 20 MiB `[V9]`), in byte-wise UTF-8 key
 * order. The estimate per vector is its key bytes, 4 bytes per float, its metadata JSON bytes and a
 * fixed 64-byte allowance for the request structure.
 */
object VectorBatcher {

  val MaxCount: Int = 500
  val MaxPayloadBytes: Long = 20L * 1024L * 1024L

  def payloadBytes(v: VectorRecord): Long =
    v.key.getBytes(StandardCharsets.UTF_8).length.toLong + 4L * v.data.size +
      VectorValidator.totalBytes(v.metadata).toLong + 64L

  def batches(
      records: Vector[VectorRecord],
      maxCount: Int,
      maxPayloadBytes: Long = MaxPayloadBytes
  ): Either[String, Vector[Vector[VectorRecord]]] =
    if (maxCount < 1 || maxCount > MaxCount) Left(s"batch size $maxCount is outside 1..$MaxCount")
    else if (maxPayloadBytes < 1L || maxPayloadBytes > MaxPayloadBytes)
      Left(s"payload bound $maxPayloadBytes is outside 1..$MaxPayloadBytes")
    else {
      val sorted = records.sortWith((a, b) => IdEncoding.compareUtf8(a.key, b.key) < 0)
      val out = Vector.newBuilder[Vector[VectorRecord]]
      var cur = Vector.empty[VectorRecord]
      var bytes = 0L
      sorted.foreach { v =>
        val b = payloadBytes(v)
        if (cur.nonEmpty && (cur.size >= maxCount || bytes + b > maxPayloadBytes)) {
          out += cur; cur = Vector.empty; bytes = 0L
        }
        cur :+= v; bytes += b
      }
      if (cur.nonEmpty) out += cur
      Right(out.result())
    }
}

/** Smart constructors of [[VectorFilter]] (section 5.6). */
object Filter {
  def eq(key: String, value: String): VectorFilter = VectorFilter.Eq(key, MetadataValue.Str(value))
  def eqNum(key: String, value: Double): VectorFilter =
    VectorFilter.Eq(key, MetadataValue.Num(value))
  def range(key: String, gte: Option[Double], lte: Option[Double]): VectorFilter =
    VectorFilter.Range(key, None, gte, None, lte)
  def in(key: String, values: Vector[String]): VectorFilter =
    VectorFilter.In(key, values.map(MetadataValue.Str(_)))
  def and(fs: VectorFilter*): VectorFilter = VectorFilter.And(fs.toVector)
  def or(fs: VectorFilter*): VectorFilter = VectorFilter.Or(fs.toVector)

  /**
   * The S3 Vectors filter JSON of `f`: `{"k":{"$eq":v}}`, `{"k":{"$gte":a,"$lte":b}}`,
   * `{"k":{"$in":[…]}}`, `{"k":{"$exists":true}}`, `{"$and":[…]}`, `{"$or":[…]}` (CLASSIC operators
   * only `[V9]`).
   */
  def toJson(f: VectorFilter): ujson.Value = f match {
    case VectorFilter.Eq(k, v) => ujson.Obj(k -> ujson.Obj("$eq" -> v.toJson))
    case VectorFilter.Ne(k, v) => ujson.Obj(k -> ujson.Obj("$ne" -> v.toJson))
    case VectorFilter.Range(k, gt, gte, lt, lte) =>
      ujson.Obj(
        k -> ujson.Obj.from(
          Vector("$gt" -> gt, "$gte" -> gte, "$lt" -> lt, "$lte" -> lte).collect {
            case (op, Some(x)) => op -> ujson.Num(x)
          }
        )
      )
    case VectorFilter.In(k, vs) =>
      ujson.Obj(k -> ujson.Obj("$in" -> ujson.Arr.from(vs.map(_.toJson))))
    case VectorFilter.Nin(k, vs) =>
      ujson.Obj(k -> ujson.Obj("$nin" -> ujson.Arr.from(vs.map(_.toJson))))
    case VectorFilter.Exists(k, e) => ujson.Obj(k -> ujson.Obj("$exists" -> ujson.Bool(e)))
    case VectorFilter.And(fs) => ujson.Obj("$and" -> ujson.Arr.from(fs.map(toJson)))
    case VectorFilter.Or(fs) => ujson.Obj("$or" -> ujson.Arr.from(fs.map(toJson)))
  }
}

/**
 * The query abstraction (section 5.6) for one index: `topK` in 1..100 (`INVALID_TOP_K`), the query
 * vector's dimension equal to the index's (`DIMENSION_MISMATCH`), finite values
 * (`NON_FINITE_VALUE`), and a filter that names only keys declared filterable for the index
 * (`FILTER_KEY_NOT_FILTERABLE`), ranges only on number keys and equality values of the declared
 * type (`FILTER_TYPE_MISMATCH`), non-empty `$and`/`$or`/`$in` lists and at least one range bound
 * (`FILTER_INVALID`). Validation happens before the store is called.
 */
final class VectorQuery(schema: IndexSchema) {

  import VectorQuery.*

  private def invalid(code: String, d: String) = Left(StoreError.validation(code, d))

  def check(
      vector: Vector[Float],
      topK: Int,
      filter: Option[VectorFilter]
  ): Either[StoreError, Unit] =
    if (topK < 1 || topK > MaxTopK) invalid("INVALID_TOP_K", s"topK $topK is outside 1..$MaxTopK")
    else if (vector.size != schema.spec.dimension)
      invalid("DIMENSION_MISMATCH", s"${vector.size} values != dimension ${schema.spec.dimension}")
    else if (vector.exists(f => f.isNaN || f.isInfinite))
      invalid("NON_FINITE_VALUE", "the query vector has a non-finite value")
    else filter.fold[Either[StoreError, Unit]](Right(()))(checkFilter)

  private def checkFilter(f: VectorFilter): Either[StoreError, Unit] = {
    def keyType(k: String): Either[StoreError, KeyType] =
      if (!schema.filterableKeys.contains(k))
        invalid("FILTER_KEY_NOT_FILTERABLE", s"$k is not a filterable key of ${schema.name}")
      else Right(schema.keys(k))
    def value(k: String, t: KeyType, v: MetadataValue): Either[StoreError, Unit] = (t, v) match {
      case (KeyType.Str, MetadataValue.Str(_)) => Right(())
      case (KeyType.StrList(_), MetadataValue.Str(_)) => Right(())
      case (KeyType.Num, MetadataValue.Num(_)) => Right(())
      case _ => invalid("FILTER_TYPE_MISMATCH", s"$k does not take that value type")
    }
    def all(fs: Vector[VectorFilter]) =
      fs.foldLeft[Either[StoreError, Unit]](Right(()))((a, x) => a.flatMap(_ => checkFilter(x)))
    f match {
      case VectorFilter.Eq(k, v) => keyType(k).flatMap(value(k, _, v))
      case VectorFilter.Ne(k, v) => keyType(k).flatMap(value(k, _, v))
      case VectorFilter.Range(k, gt, gte, lt, lte) =>
        keyType(k).flatMap {
          case KeyType.Num if Vector(gt, gte, lt, lte).exists(_.isDefined) => Right(())
          case KeyType.Num => invalid("FILTER_INVALID", s"range on $k has no bound")
          case _ => invalid("FILTER_TYPE_MISMATCH", s"range on non-number key $k")
        }
      case VectorFilter.In(k, vs) =>
        if (vs.isEmpty) invalid("FILTER_INVALID", s"in-list on $k is empty")
        else
          keyType(k).flatMap(t =>
            vs.foldLeft[Either[StoreError, Unit]](Right(()))((a, v) =>
              a.flatMap(_ => value(k, t, v))
            )
          )
      case VectorFilter.Nin(k, vs) =>
        if (vs.isEmpty) invalid("FILTER_INVALID", s"not-in list on $k is empty")
        else
          keyType(k).flatMap(t =>
            vs.foldLeft[Either[StoreError, Unit]](Right(()))((a, v) =>
              a.flatMap(_ => value(k, t, v))
            )
          )
      case VectorFilter.Exists(k, _) => keyType(k).map(_ => ())
      case VectorFilter.And(fs) =>
        if (fs.isEmpty) invalid("FILTER_INVALID", "empty $and") else all(fs)
      case VectorFilter.Or(fs) =>
        if (fs.isEmpty) invalid("FILTER_INVALID", "empty $or") else all(fs)
    }
  }

  /** Validates, then queries `store` (results by ascending distance, as the port returns them). */
  def run(
      store: VectorStore,
      vector: Vector[Float],
      topK: Int,
      filter: Option[VectorFilter],
      returnMetadata: Boolean
  ): Either[StoreError, Vector[VectorMatch]] =
    check(vector, topK, filter).flatMap(_ =>
      store.query(schema.name, vector, topK, filter, returnMetadata)
    )
}

object VectorQuery {

  /** The design's `topK` bound: one 100-result page holds the whole result (section 5.6 `[V9]`). */
  val MaxTopK: Int = 100
}
