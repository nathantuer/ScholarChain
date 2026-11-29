package scholarchain.storage.repo

import scholarchain.core.ids.{IdEncoding, RunIds}
import scholarchain.core.model.LoadTarget
import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass

/** A physical store: `<LoadTarget wire>#<instance>` (section 4.5). */
final case class StoreInstance(target: LoadTarget, instance: String) {
  def pk: String = s"${target.wire}#$instance"
}

/** An exclusive slot of a store: the Neptune graph or one S3 Vectors index (section 4.5). */
enum OccupantSlot {
  case Graph
  case Index(name: String)

  def sk: String = this match {
    case Graph => "OCCUPANT#GRAPH"
    case Index(n) => s"OCCUPANT#$n"
  }
}

/** Occupant states (section 4.5). */
enum OccupantState(val wire: String) {
  case Loading extends OccupantState("LOADING")
  case Loaded extends OccupantState("LOADED")
  case Failed extends OccupantState("FAILED")
}

object OccupantState {
  def fromWire(s: String): Option[OccupantState] = values.find(_.wire == s)
}

/** The occupant item as read. */
final case class Occupant(
    graphRunId: String,
    state: OccupantState,
    loadRunId: String,
    version: Long,
    history: Vector[AttrValue]
)

/** `RUN#` registry states: a record of the last outcome, not the lock (section 4.5). */
enum RegistryRunState(val wire: String) {
  case Verified extends RegistryRunState("VERIFIED")
  case Loading extends RegistryRunState("LOADING")
  case Loaded extends RegistryRunState("LOADED")
  case Failed extends RegistryRunState("FAILED")
}

/** The `RUN#<graphRunId>` entry as read. */
final case class RegistryRun(
    graphRunId: String,
    state: String,
    loadRunIds: Vector[String],
    version: Long
)

/** The immutable part of a `RUN#` entry (its `contentSha256` covers only these fields). */
final case class RunRegistration(
    graphRunId: String,
    manifestUri: String,
    manifestSha256: String,
    fileCount: Long,
    records: Long,
    policyVersion: String
)

/** A `RUN#` entry with its registration ([[ArtifactRegistry.registeredRun]]). */
final case class RegisteredRun(run: RegistryRun, registration: RunRegistration)

/**
 * A refusal of a claim, transition or activation, with the section 4.5 code:
 * `GRAPH_HOLDS_OTHER_RUN`, `INDEX_HOLDS_OTHER_RUN`, `OCCUPANT_BUSY`, `OCCUPANT_LOST`, `NOT_HOLDER`,
 * `CONFIRM_RUN_MISMATCH`, `NO_OCCUPANT`, `NOT_LOADED`, `NOT_REGISTERED`, `ACTIVATION_RACE`,
 * `LOAD_RUN_APPEND_FAILED`.
 */
final case class Refusal(code: String, detail: String, occupant: Option[Occupant] = None)

/**
 * `ArtifactRegistry` (STORAGE.md section 4.5): which graph run occupies each exclusive store (the
 * Neptune graph, each S3 Vectors index), which runs were registered and loaded, and the active run
 * per store. Every occupant transition is one conditional write on one item:
 *
 *   1. absent → `LOADING`: `PutItem`, `attribute_not_exists(sk)`.
 *   1. `FAILED` → `LOADING` (same run): `graphRunId = :run AND state = :failed AND version = :v`.
 *   1. `LOADED` → `LOADING` (same run): `graphRunId = :run AND state = :loaded AND version = :v`.
 *   1. `LOADING` → `LOADED` (holder): `state = :loading AND loadRunId = :me AND version = :v`.
 *   1. `LOADING` → `FAILED` (holder, or the human's `abandon-load` naming the holder): `state =
 *      :loading AND loadRunId = :holder AND version = :v`.
 *
 * Transitions 1-3 set `loadRunId = :me`; every transition sets `version = :v + 1` and appends to
 * `history` (last 50). No loader operation removes an occupant or changes its `graphRunId`. A
 * failed claim is followed by a strongly consistent read that names the refusal; a version race
 * alone is retried once. An ambiguous 500 is resolved by read-back (`loadRunId = :me`, version
 * `:v + 1`).
 */
final class ArtifactRegistry(ops: KeyValueOps, clock: () => String) {

  import ArtifactRegistry.*

  private def occupantKey(store: StoreInstance, slot: OccupantSlot) = ItemKey(store.pk, slot.sk)

  private def checkSlot(store: StoreInstance, slot: OccupantSlot): Either[StoreError, Unit] =
    (store.target, slot) match {
      case (LoadTarget.Neptune, OccupantSlot.Graph) => Right(())
      case (LoadTarget.S3Vectors, OccupantSlot.Index(n)) if n.nonEmpty => Right(())
      case _ =>
        Left(
          StoreError.validation(
            "NO_OCCUPANT_SLOT",
            s"${store.target.wire} has no occupant slot ${slot.sk} (section 4.5)"
          )
        )
    }

  private def runIds(ids: String*): Either[StoreError, Unit] =
    ids.find(!RunIds.isValid(_)) match {
      case Some(bad) => Left(StoreError.validation("INVALID_RUN_ID", s"'$bad' is not a run ID"))
      case None => Right(())
    }

  /** The occupant, strongly consistent. */
  def occupant(store: StoreInstance, slot: OccupantSlot): Either[StoreError, Option[Occupant]] =
    ops.get(occupantKey(store, slot)).flatMap {
      case None => Right(None)
      case Some(i) => decodeOccupant(i).map(Some(_))
    }

  private def holdsOther(store: StoreInstance): String =
    if (store.target == LoadTarget.Neptune) "GRAPH_HOLDS_OTHER_RUN" else "INDEX_HOLDS_OTHER_RUN"

  private def historyEntry(loadRunId: String, from: String, to: String, by: String): AttrValue =
    AttrValue.M(
      Map(
        "loadRunId" -> AttrValue.S(loadRunId),
        "from" -> AttrValue.S(from),
        "to" -> AttrValue.S(to),
        "at" -> AttrValue.S(clock()),
        "by" -> AttrValue.S(by)
      )
    )

  private def appended(h: Vector[AttrValue], e: AttrValue): AttrValue =
    AttrValue.L((h :+ e).takeRight(HistoryLimit))

  /**
   * Claim (transitions 1-3), before the first load request or vector write. Right(occupant after
   * the claim) or a [[Refusal]]; a store error is `Left(Left(error))`.
   */
  def claim(
      store: StoreInstance,
      slot: OccupantSlot,
      graphRunId: String,
      loadRunId: String
  ): Either[Either[StoreError, Refusal], Tracked[Occupant]] = {
    def attempt(
        tries: Int,
        ambiguous: Boolean
    ): Either[Either[StoreError, Refusal], Tracked[Occupant]] =
      occupant(store, slot).left.map(Left(_)).flatMap { current =>
        current match {
          case Some(o) if o.graphRunId != graphRunId =>
            Left(
              Right(
                Refusal(
                  holdsOther(store),
                  s"occupied by ${o.graphRunId} (${o.state.wire})",
                  Some(o)
                )
              )
            )
          case Some(o) if o.state == OccupantState.Loading && o.loadRunId == loadRunId =>
            Right(Tracked(o, ambiguous)) // this invocation already holds it (applied earlier)
          case Some(o) if o.state == OccupantState.Loading =>
            Left(
              Right(
                Refusal("OCCUPANT_BUSY", s"$graphRunId is LOADING under ${o.loadRunId}", Some(o))
              )
            )
          case _ =>
            val key = occupantKey(store, slot)
            val now = clock()
            val write: Either[StoreError, Tracked[UpdateOutcome]] = current match {
              case None =>
                val item = ItemCodec.key(key) ++ Map(
                  "graphRunId" -> AttrValue.S(graphRunId),
                  Attr.State -> AttrValue.S(OccupantState.Loading.wire),
                  "loadRunId" -> AttrValue.S(loadRunId),
                  "claimedAt" -> AttrValue.S(now),
                  "updatedAt" -> AttrValue.S(now),
                  Attr.Version -> ItemCodec.num(1),
                  "history" -> appended(
                    Vector.empty,
                    historyEntry(loadRunId, "ABSENT", "LOADING", "claim")
                  )
                )
                val (r, earlier) =
                  ops.retrier.tracked(
                    ops.table.put(item, Some(Condition.AttributeNotExists(ItemKey.Sk)))
                  )
                r.map {
                  case WriteOutcome.Written =>
                    Tracked(
                      UpdateOutcome.Applied,
                      earlier.exists(scholarchain.storage.retry.Retrier.mayHaveApplied)
                    )
                  case WriteOutcome.ConditionFailed(old) =>
                    Tracked(
                      UpdateOutcome.Refused(old),
                      earlier.exists(scholarchain.storage.retry.Retrier.mayHaveApplied)
                    )
                }
              case Some(o) =>
                val cond = Condition.And(
                  Vector(
                    Condition.Equals("graphRunId", AttrValue.S(graphRunId)),
                    Condition.Equals(Attr.State, AttrValue.S(o.state.wire)),
                    Condition.Equals(Attr.Version, ItemCodec.num(o.version))
                  )
                )
                val set = Map(
                  Attr.State -> AttrValue.S(OccupantState.Loading.wire),
                  "loadRunId" -> AttrValue.S(loadRunId),
                  "claimedAt" -> AttrValue.S(now),
                  "updatedAt" -> AttrValue.S(now),
                  Attr.Version -> ItemCodec.num(o.version + 1),
                  "history" -> appended(
                    o.history,
                    historyEntry(loadRunId, o.state.wire, "LOADING", "claim")
                  )
                )
                ops.updateWithReadBack(key, cond, set, Set.empty, _ => false)
            }
            write.left.map(Left(_)).flatMap {
              case Tracked(UpdateOutcome.Applied, amb) =>
                occupant(store, slot).left.map(Left(_)).flatMap {
                  case Some(o) => Right(Tracked(o, ambiguous || amb))
                  case None =>
                    Left(Right(Refusal("NO_OCCUPANT", "occupant vanished after the claim")))
                }
              case Tracked(UpdateOutcome.Refused(_), amb) =>
                // Re-read and name the refusal; a pure version race is retried once.
                if (tries < 2) attempt(tries + 1, ambiguous || amb)
                else
                  occupant(store, slot).left.map(Left(_)).flatMap {
                    case Some(o) if o.state == OccupantState.Loading && o.loadRunId == loadRunId =>
                      Right(Tracked(o, true))
                    case other =>
                      Left(
                        Right(
                          Refusal("OCCUPANT_BUSY", "the claim lost a version race twice", other)
                        )
                      )
                  }
            }
        }
      }
    runIds(graphRunId, loadRunId).left
      .map(Left(_))
      .flatMap(_ => checkSlot(store, slot).left.map(Left(_)))
      .flatMap(_ => attempt(1, false))
  }

  /**
   * Holder re-check (R-D7-2 MINOR-2): a strongly consistent `GetItem` before each `StartLoaderJob`
   * or `PutVectors` batch. Right(occupant) only when `state = LOADING AND loadRunId = :me`;
   * otherwise `OCCUPANT_LOST`, and the caller sends nothing more and makes no transition.
   */
  def confirmHolder(
      store: StoreInstance,
      slot: OccupantSlot,
      loadRunId: String
  ): Either[Either[StoreError, Refusal], Occupant] =
    occupant(store, slot).left.map(Left(_)).flatMap {
      case Some(o) if o.state == OccupantState.Loading && o.loadRunId == loadRunId => Right(o)
      case other =>
        Left(
          Right(
            Refusal(
              "OCCUPANT_LOST",
              s"occupant is ${other
                  .fold("absent")(o => s"${o.state.wire} under ${o.loadRunId} for ${o.graphRunId}")}",
              other
            )
          )
        )
    }

  private def finish(
      store: StoreInstance,
      slot: OccupantSlot,
      holder: String,
      to: OccupantState,
      by: String,
      expectedGraphRunId: Option[String]
  ): Either[Either[StoreError, Refusal], Tracked[Occupant]] =
    runIds(holder).left.map(Left(_)).flatMap { _ =>
      occupant(store, slot).left.map(Left(_)).flatMap {
        case None => Left(Right(Refusal("NO_OCCUPANT", s"no occupant at ${store.pk} ${slot.sk}")))
        case Some(o) if expectedGraphRunId.exists(_ != o.graphRunId) =>
          Left(Right(Refusal("CONFIRM_RUN_MISMATCH", s"occupant is ${o.graphRunId}", Some(o))))
        case Some(o) if o.state != OccupantState.Loading || o.loadRunId != holder =>
          val code = if (by == "abandon-load") "NOT_HOLDER" else "OCCUPANT_LOST"
          Left(Right(Refusal(code, s"occupant is ${o.state.wire} under ${o.loadRunId}", Some(o))))
        case Some(o) =>
          val key = occupantKey(store, slot)
          val cond = Condition.And(
            Vector(
              Condition.Equals(Attr.State, AttrValue.S(OccupantState.Loading.wire)),
              Condition.Equals("loadRunId", AttrValue.S(holder)),
              Condition.Equals(Attr.Version, ItemCodec.num(o.version))
            )
          )
          val set = Map(
            Attr.State -> AttrValue.S(to.wire),
            "updatedAt" -> AttrValue.S(clock()),
            Attr.Version -> ItemCodec.num(o.version + 1),
            "history" -> appended(
              o.history,
              historyEntry(holder, OccupantState.Loading.wire, to.wire, by)
            )
          )
          def applied(i: Item) =
            i.get(Attr.State).contains(AttrValue.S(to.wire)) &&
              i.get("loadRunId").contains(AttrValue.S(holder)) &&
              i.get(Attr.Version).contains(ItemCodec.num(o.version + 1))
          ops.updateWithReadBack(key, cond, set, Set.empty, applied).left.map(Left(_)).flatMap {
            case Tracked(UpdateOutcome.Applied, amb) =>
              occupant(store, slot).left
                .map(Left(_))
                .flatMap(
                  _.toRight(Right(Refusal("NO_OCCUPANT", "occupant vanished"))).map(Tracked(_, amb))
                )
            case Tracked(UpdateOutcome.Refused(cur), _) =>
              val now = cur.flatMap(i => decodeOccupant(i).toOption)
              Left(Right(Refusal("OCCUPANT_LOST", "the transition lost its condition", now)))
          }
      }
    }

  /** Transition 4: the holder, after the success check passed. */
  def markLoaded(
      store: StoreInstance,
      slot: OccupantSlot,
      loadRunId: String
  ): Either[Either[StoreError, Refusal], Tracked[Occupant]] =
    finish(store, slot, loadRunId, OccupantState.Loaded, "loader", None)

  /** Transition 5 by the holder on any failure. */
  def markFailed(
      store: StoreInstance,
      slot: OccupantSlot,
      loadRunId: String
  ): Either[Either[StoreError, Refusal], Tracked[Occupant]] =
    finish(store, slot, loadRunId, OccupantState.Failed, "loader", None)

  /**
   * Transition 5 by the human's `abandon-load --load-run <holder> --confirm-run <graphRunId>`: only
   * the named holder of the confirmed graph run, in state `LOADING`, is moved to `FAILED`; data is
   * untouched. Anything else is refused (`NOT_HOLDER`, `CONFIRM_RUN_MISMATCH`).
   */
  def abandonLoad(
      store: StoreInstance,
      slot: OccupantSlot,
      holderLoadRunId: String,
      confirmGraphRunId: String
  ): Either[Either[StoreError, Refusal], Tracked[Occupant]] =
    finish(
      store,
      slot,
      holderLoadRunId,
      OccupantState.Failed,
      "abandon-load",
      Some(confirmGraphRunId)
    )

  private def runKey(store: StoreInstance, graphRunId: String) =
    ItemKey(store.pk, s"RUN#$graphRunId")

  /** The `RUN#` entry, strongly consistent. */
  def registryRun(
      store: StoreInstance,
      graphRunId: String
  ): Either[StoreError, Option[RegistryRun]] =
    ops.get(runKey(store, graphRunId)).flatMap {
      case None => Right(None)
      case Some(i) => decodeRun(i).map(Some(_))
    }

  /**
   * The `RUN#` entry with its immutable registration (manifest URI and SHA-256, counts, policy
   * version), strongly consistent. The item's `contentSha256` is recomputed from the registration
   * fields and must match (`CONTENT_HASH_MISMATCH`), so a hand-edited manifest URI is refused.
   */
  def registeredRun(
      store: StoreInstance,
      graphRunId: String
  ): Either[StoreError, Option[RegisteredRun]] =
    ops.get(runKey(store, graphRunId)).flatMap {
      case None => Right(None)
      case Some(i) =>
        for {
          run <- decodeRun(i)
          uri <- ItemRead.s(i, "manifestUri")
          sha <- ItemRead.s(i, "manifestSha256")
          files <- ItemRead.n(i, "fileCount")
          records <- ItemRead.n(i, "records")
          policy <- ItemRead.s(i, "policyVersion")
          reg = RunRegistration(run.graphRunId, uri, sha, files, records, policy)
          stored <- ItemRead.s(i, Attr.ContentSha256)
          _ <-
            if (stored == registrationSha256(reg)) Right(())
            else
              Left(
                StoreError.validation(
                  "CONTENT_HASH_MISMATCH",
                  s"RUN#$graphRunId at ${store.pk}: registration hash differs"
                )
              )
        } yield Some(RegisteredRun(run, reg))
    }

  /**
   * Register a run for a store (`putIdempotent` of the `RUN#` entry, state `VERIFIED`, empty
   * `loadRunIds`, version 1). A rerun with the same registration is `Unchanged`.
   */
  def registerRun(
      store: StoreInstance,
      r: RunRegistration
  ): Either[StoreError, Tracked[IdempotentOutcome]] =
    for {
      _ <- runIds(r.graphRunId)
      _ <-
        if (IdEncoding.isSha256Hex(r.manifestSha256)) Right(())
        else Left(StoreError.validation("INVALID_SHA256", "manifestSha256 is not 64 lowercase hex"))
      item = ItemCodec.key(runKey(store, r.graphRunId)) ++ Map(
        Attr.ContentSha256 -> AttrValue.S(registrationSha256(r)),
        Attr.RunId -> AttrValue.S(r.graphRunId),
        Attr.ProvenanceIds -> ItemCodec.strList(Vector(r.graphRunId)),
        "manifestUri" -> AttrValue.S(r.manifestUri),
        "manifestSha256" -> AttrValue.S(r.manifestSha256),
        "fileCount" -> ItemCodec.num(r.fileCount),
        "records" -> ItemCodec.num(r.records),
        "policyVersion" -> AttrValue.S(r.policyVersion),
        Attr.State -> AttrValue.S(RegistryRunState.Verified.wire),
        "loadRunIds" -> AttrValue.L(Vector.empty),
        Attr.Version -> ItemCodec.num(1)
      )
      out <- ops.putIdempotent(item)
    } yield out

  /**
   * Register the invocation before the first load request (R-D7-2 MINOR-1): append `loadRunId` to
   * the `RUN#` entry's `loadRunIds` with a conditional `UpdateItem` on `version` (append-only;
   * already present is a no-op). The entry must exist (`NOT_REGISTERED`; [[registerRun]] first). A
   * version race is re-read and retried, at most 3 attempts; then `LOAD_RUN_APPEND_FAILED`.
   */
  def appendLoadRun(
      store: StoreInstance,
      graphRunId: String,
      loadRunId: String
  ): Either[Either[StoreError, Refusal], Tracked[RegistryRun]] = {
    def loop(tries: Int, amb: Boolean): Either[Either[StoreError, Refusal], Tracked[RegistryRun]] =
      registryRun(store, graphRunId).left.map(Left(_)).flatMap {
        case None => Left(Right(Refusal("NOT_REGISTERED", s"no RUN#$graphRunId at ${store.pk}")))
        case Some(r) if r.loadRunIds.contains(loadRunId) => Right(Tracked(r, amb))
        case Some(r) =>
          val cond = Condition.Equals(Attr.Version, ItemCodec.num(r.version))
          val set = Map(
            "loadRunIds" -> ItemCodec.strList(r.loadRunIds :+ loadRunId),
            Attr.Version -> ItemCodec.num(r.version + 1)
          )
          def applied(i: Item) =
            ItemRead.strings(i, "loadRunIds").toOption.exists(_.contains(loadRunId))
          ops
            .updateWithReadBack(runKey(store, graphRunId), cond, set, Set.empty, applied)
            .left
            .map(Left(_))
            .flatMap {
              case Tracked(UpdateOutcome.Applied, a) =>
                registryRun(store, graphRunId).left.map(Left(_)).flatMap {
                  case Some(now) => Right(Tracked(now, amb || a))
                  case None => Left(Right(Refusal("NOT_REGISTERED", "RUN# entry vanished")))
                }
              case Tracked(UpdateOutcome.Refused(_), a) =>
                if (tries < 3) loop(tries + 1, amb || a)
                else Left(Right(Refusal("LOAD_RUN_APPEND_FAILED", "version race 3 times")))
            }
      }
    runIds(graphRunId, loadRunId).left.map(Left(_)).flatMap(_ => loop(1, false))
  }

  /** Record the last outcome of a run for a store: `UpdateItem RUN#…`, condition `version = :v`. */
  def recordRunOutcome(
      store: StoreInstance,
      graphRunId: String,
      state: RegistryRunState,
      version: Long
  ): Either[Either[StoreError, Refusal], Tracked[Unit]] = {
    def applied(i: Item) =
      i.get(Attr.State).contains(AttrValue.S(state.wire)) &&
        i.get(Attr.Version).contains(ItemCodec.num(version + 1))
    ops
      .updateWithReadBack(
        runKey(store, graphRunId),
        Condition.And(
          Vector(
            Condition.AttributeExists(ItemKey.Sk),
            Condition.Equals(Attr.Version, ItemCodec.num(version))
          )
        ),
        Map(Attr.State -> AttrValue.S(state.wire), Attr.Version -> ItemCodec.num(version + 1)),
        Set.empty,
        applied
      )
      .left
      .map(Left(_))
      .flatMap {
        case Tracked(UpdateOutcome.Applied, a) => Right(Tracked((), a))
        case Tracked(UpdateOutcome.Refused(_), _) =>
          Left(Right(Refusal("VERSION_CONFLICT", s"RUN#$graphRunId is not at version $version")))
      }
  }

  private val activeSk = "ACTIVE"

  /** The active graph run of a store (`GetItem (<store>, ACTIVE)`), strongly consistent. */
  def active(store: StoreInstance): Either[StoreError, Option[String]] =
    ops.get(ItemKey(store.pk, activeSk)).flatMap {
      case None => Right(None)
      case Some(i) => ItemRead.s(i, "graphRunId").map(Some(_))
    }

  /**
   * Activate a run (section 4.5): for `NEPTUNE` only when `OCCUPANT#GRAPH` is this run `LOADED`;
   * for `S3_VECTORS` only when every named index occupant is this run `LOADED`; for `DYNAMODB` and
   * `S3` only when the `RUN#` entry is `LOADED` (`NOT_LOADED` otherwise). Then `UpdateItem ACTIVE`
   * with `attribute_not_exists(sk)` (first activation) or `version = :v`; a race is
   * `ACTIVATION_RACE`.
   */
  def activate(
      store: StoreInstance,
      graphRunId: String,
      indexes: Vector[String] = Vector.empty
  ): Either[Either[StoreError, Refusal], Tracked[Unit]] = {
    def loadedOccupant(slot: OccupantSlot): Either[Either[StoreError, Refusal], Unit] =
      occupant(store, slot).left.map(Left(_)).flatMap {
        case Some(o) if o.graphRunId == graphRunId && o.state == OccupantState.Loaded => Right(())
        case other =>
          Left(
            Right(
              Refusal(
                "NOT_LOADED",
                s"${slot.sk} is ${other.fold("absent")(o => s"${o.graphRunId} ${o.state.wire}")}",
                other
              )
            )
          )
      }
    val precondition: Either[Either[StoreError, Refusal], Unit] = store.target match {
      case LoadTarget.Neptune => loadedOccupant(OccupantSlot.Graph)
      case LoadTarget.S3Vectors =>
        if (indexes.isEmpty) Left(Right(Refusal("NOT_LOADED", "no index named for S3_VECTORS")))
        else
          indexes.foldLeft[Either[Either[StoreError, Refusal], Unit]](Right(())) { (acc, n) =>
            acc.flatMap(_ => loadedOccupant(OccupantSlot.Index(n)))
          }
      case LoadTarget.DynamoDb | LoadTarget.S3 =>
        registryRun(store, graphRunId).left.map(Left(_)).flatMap {
          case Some(r) if r.state == RegistryRunState.Loaded.wire => Right(())
          case other =>
            Left(
              Right(Refusal("NOT_LOADED", s"RUN#$graphRunId is ${other.fold("absent")(_.state)}"))
            )
        }
    }
    for {
      _ <- runIds(graphRunId).left.map(Left(_))
      _ <- precondition
      cur <- ops.get(ItemKey(store.pk, activeSk)).left.map(Left(_))
      v <- cur.fold[Either[Either[StoreError, Refusal], Long]](Right(0L))(i =>
        ItemRead.n(i, Attr.Version).left.map(Left(_))
      )
      cond =
        if (cur.isEmpty) Condition.AttributeNotExists(ItemKey.Sk)
        else Condition.Equals(Attr.Version, ItemCodec.num(v))
      set = Map(
        "graphRunId" -> AttrValue.S(graphRunId),
        "activatedAt" -> AttrValue.S(clock()),
        Attr.Version -> ItemCodec.num(v + 1)
      )
      out <- ops
        .updateWithReadBack(
          ItemKey(store.pk, activeSk),
          cond,
          set,
          Set.empty,
          i =>
            i.get("graphRunId").contains(AttrValue.S(graphRunId)) &&
              i.get(Attr.Version).contains(ItemCodec.num(v + 1))
        )
        .left
        .map(Left(_))
        .flatMap {
          case Tracked(UpdateOutcome.Applied, a) => Right(Tracked((), a))
          case Tracked(UpdateOutcome.Refused(_), _) =>
            Left(Right(Refusal("ACTIVATION_RACE", s"ACTIVE changed from version $v")))
        }
    } yield out
  }

  /** Runs registered for a store: `Query pk = :store AND begins_with(sk, "RUN#")`, paged. */
  def runs(store: StoreInstance, bound: Int): Either[StoreError, Vector[RegistryRun]] =
    ops.queryAll(store.pk, Some("RUN#"), bound).flatMap { items =>
      val rs = items.map(decodeRun)
      rs.collectFirst { case Left(e) => e }.toLeft(rs.collect { case Right(r) => r })
    }
}

object ArtifactRegistry {

  /** Occupant history entries kept (section 4.5: the last 50). */
  val HistoryLimit: Int = 50

  /** The `contentSha256` of a `RUN#` entry: the registration fields, one per line. */
  def registrationSha256(r: RunRegistration): String =
    ItemCodec.sha256(
      Vector(
        r.graphRunId,
        r.manifestUri,
        r.manifestSha256,
        r.fileCount.toString,
        r.records.toString,
        r.policyVersion
      ).mkString("\n")
    )

  def decodeOccupant(i: Item): Either[StoreError, Occupant] =
    for {
      g <- ItemRead.s(i, "graphRunId")
      s <- ItemRead.s(i, Attr.State)
      st <- OccupantState
        .fromWire(s)
        .toRight(StoreError.validation("CORRUPT_ITEM", s"unknown occupant state '$s'"))
      l <- ItemRead.s(i, "loadRunId")
      v <- ItemRead.n(i, Attr.Version)
    } yield Occupant(
      g,
      st,
      l,
      v,
      i.get("history").collect { case AttrValue.L(xs) => xs }.getOrElse(Vector.empty)
    )

  def decodeRun(i: Item): Either[StoreError, RegistryRun] =
    for {
      g <- ItemRead.s(i, Attr.RunId)
      s <- ItemRead.s(i, Attr.State)
      ids <- ItemRead.strings(i, "loadRunIds")
      v <- ItemRead.n(i, Attr.Version)
    } yield RegistryRun(g, s, ids, v)

  /** Refusal or store error as a single error, for callers that only report. */
  def asStoreError(e: Either[StoreError, Refusal]): StoreError = e match {
    case Left(err) => err
    case Right(r) => StoreError(ErrorClass.ConditionalCheckFailed, r.code, r.detail)
  }
}
