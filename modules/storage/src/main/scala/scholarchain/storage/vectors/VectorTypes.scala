package scholarchain.storage.vectors

/** Distance metric of an index, fixed at creation `[V9]`. */
enum DistanceMetric(val wire: String) {
  case Cosine extends DistanceMetric("cosine")
  case Euclidean extends DistanceMetric("euclidean")
}

/** Vector bucket index mode (section 5.1): CLASSIC limits are the design budget. */
enum IndexMode(val wire: String) {
  case Classic extends IndexMode("CLASSIC")
  case Enhanced extends IndexMode("ENHANCED")
}

/**
 * The immutable settings of one index (STORAGE.md sections 5.1, 5.2): name, dimension, distance
 * metric, data type (`float32` only `[V9]`) and the non-filterable metadata keys (kept sorted). The
 * single source infra-engineer copies into Terraform.
 */
final case class IndexSpec(
    name: String,
    dimension: Int,
    metric: DistanceMetric,
    dataType: String,
    nonFilterableKeys: Vector[String]
)

object IndexSpec {

  val Float32: String = "float32"
  val MaxDimension: Int = 4096
  val MaxNonFilterableKeys: Int = 10
  val MaxKeyNameLength: Int = 63

  private val NamePattern = "^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$".r

  /** Index name rule `[V9]`: 3-63 of lower-case letters, digits, `-`, `.`; alphanumeric ends. */
  def isValidName(name: String): Boolean = NamePattern.matches(name)

  /** Why `spec` is invalid (empty when valid). Section 5.1 limits. */
  def errors(spec: IndexSpec): Vector[String] =
    Vector(
      Option.when(!isValidName(spec.name))(s"index name '${spec.name}' is not valid"),
      Option.when(spec.dimension < 1 || spec.dimension > MaxDimension)(
        s"dimension ${spec.dimension} is outside 1..$MaxDimension"
      ),
      Option.when(spec.dataType != Float32)(s"data type '${spec.dataType}' is not float32"),
      Option.when(spec.nonFilterableKeys.size > MaxNonFilterableKeys)(
        s"${spec.nonFilterableKeys.size} non-filterable keys > $MaxNonFilterableKeys"
      ),
      Option.when(spec.nonFilterableKeys.distinct.size != spec.nonFilterableKeys.size)(
        "non-filterable keys repeat"
      ),
      Option.when(spec.nonFilterableKeys.exists(k => k.isEmpty || k.length > MaxKeyNameLength))(
        s"a non-filterable key is empty or longer than $MaxKeyNameLength characters"
      )
    ).flatten

  /** The spec with its non-filterable keys sorted (the comparison form). */
  def normalized(spec: IndexSpec): IndexSpec =
    spec.copy(nonFilterableKeys = spec.nonFilterableKeys.sorted)
}

/** A metadata value: string, number, boolean or list of strings `[V9]`. */
enum MetadataValue {
  case Str(value: String)
  case Num(value: Double)
  case Bool(value: Boolean)
  case StrList(values: Vector[String])

  /** The JSON form used to measure metadata size. */
  def toJson: ujson.Value = this match {
    case Str(v) => ujson.Str(v)
    case Num(v) => ujson.Num(v)
    case Bool(v) => ujson.Bool(v)
    case StrList(vs) => ujson.Arr.from(vs.map(ujson.Str(_)))
  }
}

/** One vector with its key and metadata. */
final case class VectorRecord(
    key: String,
    data: Vector[Float],
    metadata: Map[String, MetadataValue]
)

/** A query result: key, distance, and metadata when requested. */
final case class VectorMatch(
    key: String,
    distance: Double,
    metadata: Option[Map[String, MetadataValue]]
)

/** A typed metadata filter (section 5.6): CLASSIC operators only, no `$startsWith`. */
enum VectorFilter {
  case Eq(key: String, value: MetadataValue)
  case Ne(key: String, value: MetadataValue)
  case Range(
      key: String,
      gt: Option[Double],
      gte: Option[Double],
      lt: Option[Double],
      lte: Option[Double]
  )
  case In(key: String, values: Vector[MetadataValue])
  case Nin(key: String, values: Vector[MetadataValue])
  case Exists(key: String, exists: Boolean)
  case And(all: Vector[VectorFilter])
  case Or(any: Vector[VectorFilter])

  /** Every metadata key the filter names. */
  def keys: Set[String] = this match {
    case Eq(k, _) => Set(k)
    case Ne(k, _) => Set(k)
    case Range(k, _, _, _, _) => Set(k)
    case In(k, _) => Set(k)
    case Nin(k, _) => Set(k)
    case Exists(k, _) => Set(k)
    case And(fs) => fs.flatMap(_.keys).toSet
    case Or(fs) => fs.flatMap(_.keys).toSet
  }
}
