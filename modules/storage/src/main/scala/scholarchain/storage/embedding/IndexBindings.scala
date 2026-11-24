package scholarchain.storage.embedding

import scholarchain.core.ids.RunIds
import scholarchain.storage.ports.*
import scholarchain.storage.repo.*
import scholarchain.storage.retry.ErrorClass

/** The binding of one index as read (section 16.5). */
final case class IndexBinding(
    index: String,
    graphRunId: String,
    embeddingModel: String,
    dimension: Int,
    metric: String,
    ingestRunIds: Vector[String],
    version: Long
)

/**
 * Index bindings (STORAGE.md section 16.5): one item per index, pk `S3_VECTORS#<vector bucket>`
 * (the [[StoreInstance]]), sk `INDEX#<index>`, created create-only by the first ingest with the
 * graph run, the embedding model version, dimension and metric; `ingestRunIds` is append-only. A
 * later ingest with another model, dimension or metric is refused for the whole index before any
 * write (`INDEX_MODEL_MISMATCH`); another graph run `INDEX_HOLDS_OTHER_RUN`. This is how the stored
 * model is known to retrieval (section 16.7).
 */
final class IndexBindings(ops: KeyValueOps) {

  private def key(store: StoreInstance, index: String) = ItemKey(store.pk, s"INDEX#$index")

  private def decode(i: Item): Either[StoreError, IndexBinding] =
    for {
      sk <- ItemRead.s(i, ItemKey.Sk)
      g <- ItemRead.s(i, "graphRunId")
      m <- ItemRead.s(i, "embeddingModel")
      d <- ItemRead.n(i, "dimension")
      me <- ItemRead.s(i, "metric")
      runs <- ItemRead.strings(i, "ingestRunIds")
      v <- ItemRead.n(i, Attr.Version)
    } yield IndexBinding(sk.stripPrefix("INDEX#"), g, m, d.toInt, me, runs, v)

  def get(store: StoreInstance, index: String): Either[StoreError, Option[IndexBinding]] =
    ops.get(key(store, index)).flatMap {
      case None => Right(None)
      case Some(i) => decode(i).map(Some(_))
    }

  /**
   * The binding for (graph run, model, dimension, metric): created when absent; an equal existing
   * binding is returned; a different one is a refusal (`INDEX_MODEL_MISMATCH`,
   * `INDEX_HOLDS_OTHER_RUN`).
   */
  def bind(
      store: StoreInstance,
      index: String,
      graphRunId: String,
      model: EmbeddingModelDescriptor
  ): Either[Either[StoreError, Refusal], IndexBinding] = {
    def compare(b: IndexBinding): Either[Either[StoreError, Refusal], IndexBinding] =
      if (b.graphRunId != graphRunId)
        Left(Right(Refusal("INDEX_HOLDS_OTHER_RUN", s"$index is bound to ${b.graphRunId}")))
      else if (
        b.embeddingModel != model.version || b.dimension != model.dimension ||
        b.metric != model.metric
      )
        Left(
          Right(
            Refusal(
              "INDEX_MODEL_MISMATCH",
              s"$index is bound to ${b.embeddingModel} (d${b.dimension}, ${b.metric}), not ${model.version}"
            )
          )
        )
      else Right(b)
    if (!RunIds.isValid(graphRunId))
      Left(Left(StoreError.validation("INVALID_RUN_ID", s"'$graphRunId' is not a run ID")))
    else
      get(store, index).left.map(Left(_)).flatMap {
        case Some(b) => compare(b)
        case None =>
          val item = ItemCodec.key(key(store, index)) ++ Map(
            Attr.RunId -> AttrValue.S(graphRunId),
            "graphRunId" -> AttrValue.S(graphRunId),
            "embeddingModel" -> AttrValue.S(model.version),
            "dimension" -> ItemCodec.num(model.dimension.toLong),
            "metric" -> AttrValue.S(model.metric),
            "ingestRunIds" -> AttrValue.L(Vector.empty),
            Attr.Version -> ItemCodec.num(1)
          )
          ops.retrier(ops.table.put(item, Some(Condition.AttributeNotExists(ItemKey.Pk)))) match {
            case Left(e) => Left(Left(e))
            case Right(WriteOutcome.Written) =>
              Right(
                IndexBinding(
                  index,
                  graphRunId,
                  model.version,
                  model.dimension,
                  model.metric,
                  Vector(),
                  1L
                )
              )
            case Right(WriteOutcome.ConditionFailed(_)) =>
              get(store, index).left.map(Left(_)).flatMap {
                case Some(b) => compare(b)
                case None =>
                  Left(Left(StoreError(ErrorClass.Validation, "BINDING_VANISHED", index)))
              }
          }
      }
  }

  /** Appends `ingestRunId` to `ingestRunIds` (append-only; present is a no-op; 3 version races). */
  def appendIngestRun(
      store: StoreInstance,
      index: String,
      ingestRunId: String
  ): Either[Either[StoreError, Refusal], IndexBinding] = {
    def loop(tries: Int): Either[Either[StoreError, Refusal], IndexBinding] =
      get(store, index).left.map(Left(_)).flatMap {
        case None => Left(Right(Refusal("NOT_BOUND", s"no binding for $index")))
        case Some(b) if b.ingestRunIds.contains(ingestRunId) => Right(b)
        case Some(b) =>
          val set = Map(
            "ingestRunIds" -> ItemCodec.strList(b.ingestRunIds :+ ingestRunId),
            Attr.Version -> ItemCodec.num(b.version + 1)
          )
          ops
            .updateWithReadBack(
              key(store, index),
              Condition.Equals(Attr.Version, ItemCodec.num(b.version)),
              set,
              Set.empty,
              i => ItemRead.strings(i, "ingestRunIds").toOption.exists(_.contains(ingestRunId))
            )
            .left
            .map(Left(_))
            .flatMap {
              case Tracked(UpdateOutcome.Applied, _) =>
                Right(b.copy(ingestRunIds = b.ingestRunIds :+ ingestRunId, version = b.version + 1))
              case Tracked(UpdateOutcome.Refused(_), _) =>
                if (tries < 3) loop(tries + 1)
                else Left(Right(Refusal("INGEST_RUN_APPEND_FAILED", "version race 3 times")))
            }
      }
    loop(1)
  }
}
