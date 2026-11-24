package scholarchain.storage.repo

import scholarchain.core.ids.{IdEncoding, RunIds}
import scholarchain.core.json.Json
import scholarchain.core.model.{LoadFile, LoadTarget, RunManifest}
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.storage.ports.*

/** Run header states (section 4.1). */
enum RunState(val wire: String) {
  case Started extends RunState("STARTED")
  case Succeeded extends RunState("SUCCEEDED")
  case Failed extends RunState("FAILED")
}

/** Step states (section 4.1). */
enum StepState(val wire: String) {
  case Pending extends StepState("PENDING")
  case Running extends StepState("RUNNING")
  case Succeeded extends StepState("SUCCEEDED")
  case Failed extends StepState("FAILED")
  case TimedOut extends StepState("TIMED_OUT")
}

object StepState {
  def fromWire(s: String): Option[StepState] = values.find(_.wire == s)

  /**
   * Legal step transitions. `PENDING → FAILED` covers a step stopped before it ran (for example
   * `OCCUPANT_LOST`); `FAILED → RUNNING` and `TIMED_OUT → RUNNING` are same-run retries (at most 3
   * submissions per file, enforced by the loader with `attempts`).
   */
  val Legal: Set[(StepState, StepState)] = Set(
    Pending -> Running,
    Pending -> Failed,
    Running -> Succeeded,
    Running -> Failed,
    Running -> TimedOut,
    Failed -> Running,
    TimedOut -> Running
  )
}

/** The key of a step: a manifest file by position, or a named task (section 4.1). */
enum StepRef {
  case File(target: LoadTarget, index: Int)
  case Task(target: LoadTarget, name: String)

  /** A batch of an embedding manifest (section 16.5, ruling O9 M5 option (b); S8-1). */
  case Batch(target: LoadTarget, number: Int)

  /**
   * `STEP#<target>#FILE#<i, 5 digits>`, `STEP#<target>#TASK#<name>` or
   * `STEP#<target>#BATCH#<n, 5 digits>`.
   */
  def sk: String = this match {
    case File(t, i) => f"STEP#${t.wire}#FILE#$i%05d"
    case Task(t, n) => s"STEP#${t.wire}#TASK#$n"
    case Batch(t, n) => f"STEP#${t.wire}#BATCH#$n%05d"
  }
}

/** A step as read back. */
final case class StepItem(sk: String, state: StepState, version: Long, attempts: Long, item: Item)

/**
 * `RunLedger` (STORAGE.md section 4.1): state of each load invocation and its steps; audit, never
 * disposable, no TTL. `pk` is the load invocation's run ID; `sk` is `RUN` or a step key. Steps are
 * keyed by the file's position in the manifest, never by content, so identical files (header-only
 * parts with equal SHA-256) get distinct steps.
 */
final class RunLedger(ops: KeyValueOps, itemThresholdBytes: Long) {

  import RunLedger.*

  private def put(item: Item): Either[StoreError, Tracked[IdempotentOutcome]] =
    ItemCodec.checkSize(item, itemThresholdBytes).flatMap(ops.putIdempotent)

  /**
   * Start a load: `PutItem RUN` with `attribute_not_exists(pk)` (create-only). The header holds the
   * core `RunManifest` of the invocation (`record`), which must validate and whose run ID is the
   * key; `graphRunId` must be its single parent.
   */
  def start(
      manifest: RunManifest,
      graphRunId: String,
      manifestUri: String,
      manifestSha256: String
  ): Either[StoreError, Tracked[IdempotentOutcome]] =
    for {
      m <- Validation
        .validate(manifest)
        .left
        .map(es => StoreError.validation("INVALID_RUN_MANIFEST", es.map(_.toString).mkString("; ")))
      _ <-
        if (m.parentRunIds.contains(graphRunId)) Right(())
        else
          Left(StoreError.validation("GRAPH_RUN_NOT_PARENT", s"$graphRunId is not a parent run"))
      _ <-
        if (IdEncoding.isSha256Hex(manifestSha256)) Right(())
        else Left(StoreError.validation("INVALID_SHA256", "manifestSha256 is not 64 lowercase hex"))
      json = Json.canonical(m)
      item = ItemCodec.common(
        ItemKey(m.runId, HeaderSk),
        json,
        m.schemaVersion,
        m.runId,
        m.provenance.sourceRecordIds :+ graphRunId
      ) ++ Map(
        "graphRunId" -> AttrValue.S(graphRunId),
        "stage" -> AttrValue.S(m.stage),
        Attr.State -> AttrValue.S(RunState.Started.wire),
        "manifestUri" -> AttrValue.S(manifestUri),
        "manifestSha256" -> AttrValue.S(manifestSha256),
        "startedAt" -> AttrValue.S(m.startedAt),
        "counters" -> AttrValue.M(Map.empty),
        Attr.Version -> ItemCodec.num(1)
      )
      out <- put(item)
    } yield out

  /**
   * Record a step: `PutItem` create-only, state `PENDING`, version 1, attempts 0. A file step
   * records the manifest entry (`path` as written, `fileSha256`, `fileBytes`); `contentSha256` is
   * the hash of the step's identity, so a rerun is `Unchanged`.
   */
  def recordFileStep(
      loadRunId: String,
      graphRunId: String,
      target: LoadTarget,
      index: Int,
      file: LoadFile
  ): Either[StoreError, Tracked[IdempotentOutcome]] =
    if (!RunIds.isValid(loadRunId))
      Left(StoreError.validation("INVALID_RUN_ID", s"'$loadRunId' is not a run ID"))
    else if (index < 0 || index > 99999)
      Left(StoreError.validation("INVALID_FILE_INDEX", s"file index $index is outside 0..99999"))
    else {
      val ref = StepRef.File(target, index)
      val identity = s"${ref.sk}\n${file.path}\n${file.sha256}\n${file.bytes}"
      put(
        ItemCodec.key(ItemKey(loadRunId, ref.sk)) ++ Map(
          Attr.ContentSha256 -> AttrValue.S(ItemCodec.sha256(identity)),
          Attr.RunId -> AttrValue.S(loadRunId),
          Attr.ProvenanceIds -> ItemCodec.strList(Vector(graphRunId)),
          "target" -> AttrValue.S(target.wire),
          "fileIndex" -> ItemCodec.num(index.toLong),
          "path" -> AttrValue.S(file.path),
          "fileSha256" -> AttrValue.S(file.sha256),
          "fileBytes" -> ItemCodec.num(file.bytes),
          Attr.State -> AttrValue.S(StepState.Pending.wire),
          "attempts" -> ItemCodec.num(0),
          Attr.Version -> ItemCodec.num(1)
        )
      )
    }

  /** Record a task step (for example the success check), create-only, state `PENDING`. */
  def recordTaskStep(
      loadRunId: String,
      graphRunId: String,
      target: LoadTarget,
      name: String
  ): Either[StoreError, Tracked[IdempotentOutcome]] =
    if (!RunIds.isValid(loadRunId))
      Left(StoreError.validation("INVALID_RUN_ID", s"'$loadRunId' is not a run ID"))
    else if (!TaskName.matches(name))
      Left(StoreError.validation("INVALID_TASK_NAME", s"task name '$name' must match $TaskName"))
    else {
      val ref = StepRef.Task(target, name)
      put(
        ItemCodec.key(ItemKey(loadRunId, ref.sk)) ++ Map(
          Attr.ContentSha256 -> AttrValue.S(ItemCodec.sha256(ref.sk)),
          Attr.RunId -> AttrValue.S(loadRunId),
          Attr.ProvenanceIds -> ItemCodec.strList(Vector(graphRunId)),
          "target" -> AttrValue.S(target.wire),
          Attr.State -> AttrValue.S(StepState.Pending.wire),
          "attempts" -> ItemCodec.num(0),
          Attr.Version -> ItemCodec.num(1)
        )
      )
    }

  /**
   * Record a batch step of an embedding ingest attempt (section 16.5; S8-1): `PutItem` create-only,
   * state `PENDING`, version 1, attempts 0, with `attrs` (`index`, `firstUnit`, `lastUnit`,
   * `receiveCount`). The existing step states and transitions apply.
   */
  def recordBatchStep(
      attemptRunId: String,
      graphRunId: String,
      target: LoadTarget,
      number: Int,
      attrs: Map[String, AttrValue]
  ): Either[StoreError, Tracked[IdempotentOutcome]] =
    if (!RunIds.isValid(attemptRunId))
      Left(StoreError.validation("INVALID_RUN_ID", s"'$attemptRunId' is not a run ID"))
    else if (number < 0 || number > 99999)
      Left(StoreError.validation("INVALID_BATCH_NUMBER", s"batch $number is outside 0..99999"))
    else if (attrs.keySet.exists(Reserved.contains))
      Left(StoreError.validation("RESERVED_ATTRIBUTE", "attrs must not set key, state or version"))
    else {
      val ref = StepRef.Batch(target, number)
      put(
        ItemCodec.key(ItemKey(attemptRunId, ref.sk)) ++ attrs ++ Map(
          Attr.ContentSha256 -> AttrValue.S(ItemCodec.sha256(ref.sk)),
          Attr.RunId -> AttrValue.S(attemptRunId),
          Attr.ProvenanceIds -> ItemCodec.strList(Vector(graphRunId)),
          "target" -> AttrValue.S(target.wire),
          "batch" -> ItemCodec.num(number.toLong),
          Attr.State -> AttrValue.S(StepState.Pending.wire),
          "attempts" -> ItemCodec.num(0),
          Attr.Version -> ItemCodec.num(1)
        )
      )
    }

  /**
   * Advance a step: `UpdateItem` with `state = :from AND version = :v`, setting `state = :to`,
   * `version = :v + 1` and `extra` (for example `neptuneLoadId`, `neptuneStatus`, `lastError`).
   * `→ RUNNING` also sets `attempts = attempts + 1` (from the read item). Illegal transitions are
   * refused before any write (`ILLEGAL_TRANSITION`); a stale version or state is
   * `TRANSITION_REFUSED`, never retried. After an ambiguous 500, the read-back counts the update as
   * applied when the item holds `:to` and `:v + 1`.
   */
  def advanceStep(
      loadRunId: String,
      ref: StepRef,
      from: StepState,
      to: StepState,
      version: Long,
      extra: Map[String, AttrValue] = Map.empty
  ): Either[StoreError, Tracked[Unit]] =
    if (!StepState.Legal.contains(from -> to))
      Left(
        StoreError.validation(
          "ILLEGAL_TRANSITION",
          s"step transition ${from.wire} -> ${to.wire} is not allowed"
        )
      )
    else if (extra.keySet.exists(Reserved.contains))
      Left(StoreError.validation("RESERVED_ATTRIBUTE", "extra must not set key, state or version"))
    else {
      val key = ItemKey(loadRunId, ref.sk)
      for {
        current <- ops.get(key)
        attempts <- current.fold[Either[StoreError, Long]](Right(0L))(ItemRead.n(_, "attempts"))
        set = extra ++ Map(
          Attr.State -> AttrValue.S(to.wire),
          Attr.Version -> ItemCodec.num(version + 1)
        ) ++ (if (to == StepState.Running) Map("attempts" -> ItemCodec.num(attempts + 1))
              else Map.empty)
        r <- transition(key, from.wire, to.wire, version, set)
      } yield r
    }

  /** Finish the run: header `STARTED → SUCCEEDED | FAILED` with `endedAt` and `counters`. */
  def finishRun(
      loadRunId: String,
      to: RunState,
      version: Long,
      endedAt: String,
      counters: Map[String, Long]
  ): Either[StoreError, Tracked[Unit]] =
    if (to == RunState.Started)
      Left(StoreError.validation("ILLEGAL_TRANSITION", "run transition STARTED -> STARTED"))
    else
      transition(
        ItemKey(loadRunId, HeaderSk),
        RunState.Started.wire,
        to.wire,
        version,
        Map(
          Attr.State -> AttrValue.S(to.wire),
          Attr.Version -> ItemCodec.num(version + 1),
          "endedAt" -> AttrValue.S(endedAt),
          "counters" -> AttrValue.M(counters.map((k, v) => k -> ItemCodec.num(v)))
        )
      )

  private def transition(
      key: ItemKey,
      from: String,
      to: String,
      version: Long,
      set: Map[String, AttrValue]
  ): Either[StoreError, Tracked[Unit]] = {
    val cond = Condition.And(
      Vector(
        Condition.Equals(Attr.State, AttrValue.S(from)),
        Condition.Equals(Attr.Version, ItemCodec.num(version))
      )
    )
    def applied(i: Item): Boolean =
      i.get(Attr.State).contains(AttrValue.S(to)) &&
        i.get(Attr.Version).contains(ItemCodec.num(version + 1))
    ops.updateWithReadBack(key, cond, set, Set.empty, applied).flatMap {
      case Tracked(UpdateOutcome.Applied, amb) => Right(Tracked((), amb))
      case Tracked(UpdateOutcome.Refused(cur), _) =>
        val now = cur.flatMap(_.get(Attr.State)).collect { case AttrValue.S(s) => s }
        val v = cur.flatMap(_.get(Attr.Version)).collect { case AttrValue.N(n) => n.toString }
        Left(
          StoreError(
            scholarchain.storage.retry.ErrorClass.ConditionalCheckFailed,
            "TRANSITION_REFUSED",
            s"${key.sk}: expected $from at version $version, found " +
              s"${now.getOrElse("(no item)")} at version ${v.getOrElse("-")}"
          )
        )
    }
  }

  /** The header and every step of a load, paged (bound: files + tasks + 1). */
  def readRun(loadRunId: String, bound: Int): Either[StoreError, Vector[Item]] =
    ops.queryAll(loadRunId, None, bound)

  /** The steps of one target (`begins_with(sk, STEP#<target>#)`), paged. */
  def steps(
      loadRunId: String,
      target: LoadTarget,
      bound: Int
  ): Either[StoreError, Vector[StepItem]] =
    ops.queryAll(loadRunId, Some(s"STEP#${target.wire}#"), bound).flatMap { items =>
      val parsed = items.map(stepItem)
      parsed.collectFirst { case Left(e) => e }.toLeft(parsed.collect { case Right(s) => s })
    }

  /** One step, strongly consistent. */
  def step(loadRunId: String, ref: StepRef): Either[StoreError, Option[StepItem]] =
    ops.get(ItemKey(loadRunId, ref.sk)).flatMap {
      case None => Right(None)
      case Some(i) => stepItem(i).map(Some(_))
    }

  /** The header item, strongly consistent. */
  def header(loadRunId: String): Either[StoreError, Option[Item]] =
    ops.get(ItemKey(loadRunId, HeaderSk))
}

object RunLedger {
  val HeaderSk = "RUN"
  val TaskName = "^[a-z][a-z0-9-]{0,63}$".r
  private val Reserved = Set(ItemKey.Pk, ItemKey.Sk, Attr.State, Attr.Version, "attempts")

  def stepItem(i: Item): Either[StoreError, StepItem] =
    for {
      sk <- ItemRead.s(i, ItemKey.Sk)
      st <- ItemRead.s(i, Attr.State)
      state <- StepState
        .fromWire(st)
        .toRight(StoreError.validation("CORRUPT_ITEM", s"unknown step state '$st'"))
      v <- ItemRead.n(i, Attr.Version)
      a <- ItemRead.n(i, "attempts")
    } yield StepItem(sk, state, v, a, i)
}
