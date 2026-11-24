package scholarchain.storage.repo

import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.IdentityStatus
import scholarchain.core.normalize.TextNormalization
import scholarchain.storage.ports.*
import upickle.default.ReadWriter

/** How a lookup key links to a researcher (section 4.2). */
enum LinkKind(val wire: String, val keyPrefix: String) {
  case Orcid extends LinkKind("ORCID", "orcid:")
  case DblpPid extends LinkKind("DBLP_PID", "dblp-pid:")
  case OpenAlex extends LinkKind("OPENALEX", "openalex:")
  case Mention extends LinkKind("MENTION", "mention:")
  case Name extends LinkKind("NAME", "name:")
}

object LinkKind {
  def fromWire(s: String): Option[LinkKind] = values.find(_.wire == s)
  given ReadWriter[LinkKind] =
    scholarchain.storage.load.WireCodec("LinkKind", values.toSeq, _.wire)
}

/**
 * One entity link (section 4.2): a lookup key to one researcher of one graph run. `evidenceIds`
 * name the `RESOLVES_TO` edge, `md1:` decision or `au1:` authorship behind the link, or the
 * researcher node and its open decisions (provenance).
 *
 * @param evidenceIdsOmitted
 *   evidence IDs left out by the loader's per-item evidence bound (section 4.2, S7-5); 0 means
 *   `evidenceIds` is complete. A default value, so it is absent from the canonical JSON when 0.
 */
final case class EntityLink(
    lookupKey: String,
    graphRunId: String,
    researcherId: String,
    identityStatus: String,
    displayName: String,
    linkKind: LinkKind,
    evidenceIds: Vector[String],
    evidenceIdsOmitted: Long = 0L
) derives ReadWriter

object EntityLink {

  /** The `name:` key of a raw name: `name:` + core `TextNormalization.name(raw)`. */
  def nameKey(raw: String): Either[String, String] =
    TextNormalization.name(raw).map(n => LinkKind.Name.keyPrefix + n)

  /** Why `l` cannot be stored (empty when valid). */
  def errors(l: EntityLink): Vector[String] =
    Vector(
      Option.when(!l.lookupKey.startsWith(l.linkKind.keyPrefix))(
        s"lookup key must start with '${l.linkKind.keyPrefix}' for ${l.linkKind.wire}"
      ),
      Option.when(l.lookupKey.length <= l.linkKind.keyPrefix.length)("lookup key has no value"),
      Option.when(!RunIds.isValid(l.graphRunId))(s"graphRunId '${l.graphRunId}' is not a run ID"),
      StableIds.validateAny(StableIds.ResearcherKinds, l.researcherId).left.toOption,
      Option.when(IdentityStatus.fromWire(l.identityStatus).isEmpty)(
        s"identityStatus '${l.identityStatus}' is unknown"
      ),
      Option.when(l.displayName.strip().isEmpty)("displayName is blank"),
      Option.when(l.evidenceIds.isEmpty)("evidenceIds must not be empty (provenance)"),
      // R-P7-4 NIT-A (S8-1): an off-contract ID is named by a hash prefix, never echoed.
      l.evidenceIds
        .find(e => StableIds.kindOf(e).isEmpty)
        .map(e =>
          s"an evidence ID (sha256=${IdEncoding.sha256Hex(e.getBytes("UTF-8")).take(16)}) is not a stable ID"
        ),
      Option.when(l.evidenceIdsOmitted < 0L)("evidenceIdsOmitted is negative")
    ).flatten
}

/**
 * `EntityLinkCache` (STORAGE.md section 4.2): `pk` the lookup key (`orcid:`, `dblp-pid:`,
 * `openalex:`, `mention:`, `name:`), `sk` `<graphRunId>#<researcherId>`. Loaded with
 * `putIdempotent`; read with a paged `Query` bounded by configuration (default 20; more is
 * `RESULT_BOUND_EXCEEDED`). No TTL.
 */
final class EntityLinkCache(ops: KeyValueOps, itemThresholdBytes: Long, resultBound: Int) {

  def item(l: EntityLink): Either[StoreError, Item] = {
    val es = EntityLink.errors(l)
    if (es.nonEmpty) Left(StoreError.validation("INVALID_ENTITY_LINK", es.mkString("; ")))
    else {
      val json = Json.canonical(l)
      val key = ItemKey(l.lookupKey, s"${l.graphRunId}#${l.researcherId}")
      ItemCodec.checkSize(
        ItemCodec.common(
          key,
          json,
          EntityLinkCache.SchemaVersion,
          l.graphRunId,
          IdEncoding.sortedDistinct(l.evidenceIds)
        ) ++
          Map(
            "researcherId" -> AttrValue.S(l.researcherId),
            "graphRunId" -> AttrValue.S(l.graphRunId),
            "identityStatus" -> AttrValue.S(l.identityStatus),
            "displayName" -> AttrValue.S(l.displayName),
            "linkKind" -> AttrValue.S(l.linkKind.wire),
            "evidenceIds" -> ItemCodec.strList(l.evidenceIds)
          ) ++ Option
            .when(l.evidenceIdsOmitted > 0L)(
              "evidenceIdsOmitted" -> ItemCodec.num(l.evidenceIdsOmitted)
            )
            .toMap,
        itemThresholdBytes
      )
    }
  }

  def put(l: EntityLink): Either[StoreError, Tracked[IdempotentOutcome]] =
    item(l).flatMap(ops.putIdempotent)

  /** Researchers for a key in a graph run: `Query pk = :key AND begins_with(sk, :run#)`. */
  def lookup(lookupKey: String, graphRunId: String): Either[StoreError, Vector[EntityLink]] =
    if (!RunIds.isValid(graphRunId))
      Left(StoreError.validation("INVALID_RUN_ID", s"'$graphRunId' is not a run ID"))
    else
      ItemKey
        .validate(ItemKey(lookupKey, s"$graphRunId#"))
        .flatMap(_ => ops.queryAll(lookupKey, Some(s"$graphRunId#"), resultBound))
        .flatMap { items =>
          val ls = items.map(i =>
            EntityLinkCache
              .checkSchemaVersion(i)
              .flatMap(ItemCodec.verifiedRecord)
              .flatMap(j =>
                Json.parse[EntityLink](j).left.map(m => StoreError.validation("CORRUPT_ITEM", m))
              )
          )
          ls.collectFirst { case Left(e) => e }.toLeft(ls.collect { case Right(l) => l })
        }
}

object EntityLinkCache {

  /**
   * Item `schemaVersion` written since S8-1 (R-P7-3 NIT-6): 2, because `evidenceIdsOmitted` was
   * added after version 1. Nothing has been loaded yet; readers accept 1 and 2.
   */
  val SchemaVersion: Int = 2
  val ReadableSchemaVersions: Set[Long] = Set(1L, 2L)

  /** The item when its `schemaVersion` is readable, else `CORRUPT_ITEM`. */
  def checkSchemaVersion(i: Item): Either[StoreError, Item] =
    i.get(Attr.SchemaVersion) match {
      case Some(AttrValue.N(n)) if n.isValidLong && ReadableSchemaVersions.contains(n.toLong) =>
        Right(i)
      case other =>
        Left(
          StoreError.validation(
            "CORRUPT_ITEM",
            s"entity-link schemaVersion ${other.fold("absent")(_ => "unsupported")}"
          )
        )
    }
}
