package scholarchain.storage.runtime

import scholarchain.core.ids.RunIds
import scholarchain.core.model.LoadTarget
import scholarchain.storage.load.{ManifestReader, S3ManifestVerifier}
import scholarchain.storage.ports.{AttrValue, ObjectStore, StoreError}
import scholarchain.storage.repo.*
import scholarchain.storage.retry.{ErrorClass, Retrier}

/**
 * The outcome of [[GraphRunActivation.activate]]: the stores whose `ACTIVE` item was written (with
 * the run each one named before, `None` for a first activation), the stores that already named the
 * run (no write), and the provenance of the check: the verified `S3` manifest (URI and SHA-256),
 * the policy version, the windows and the verifier counters of the tables manifest.
 */
final case class ActivationResult(
    graphRunId: String,
    written: Vector[(StoreInstance, Option[String])],
    unchanged: Vector[StoreInstance],
    manifestUri: String,
    manifestSha256: String,
    policyVersion: String,
    windowLabels: Vector[String],
    counters: Map[String, Long]
)

/**
 * Sets a graph run `ACTIVE` (STORAGE.md section 4.5, "Activation"), fail closed. Every check below
 * is read-only and runs before the first write; any refusal leaves every store untouched.
 *
 * The store set is the one the runtime reads together: `stores.activeStore` (the metric cache's
 * `DYNAMODB#<prefix>`, whose `ACTIVE` the runtime reads), `stores.tablesStore` (the entity-link
 * cache's `RUN#` registration of the `S3` manifest; its `ACTIVE` is not read and not written) and
 * every store in `consistentWith` (the same list that [[LiveGraphRun.open]] takes, for example
 * `NEPTUNE#<cluster resource ID>`; `DYNAMODB` and `S3` stores are also accepted, `S3_VECTORS` is
 * refused with `UNSUPPORTED_STORE`).
 *
 *   1. `INVALID_RUN_ID`: the run, or `replaceActive`, is not a `run1:` ID.
 *   1. The state of the run on each store: the `RUN#` entry (`DYNAMODB`, `S3`) or the
 *      `OCCUPANT#GRAPH` (`NEPTUNE`). `UNKNOWN_RUN` when no store knows the run; `RUN_ABANDONED`
 *      when the Neptune occupant is this run `FAILED` by `abandon-load`; `STORE_INCONSISTENT` when
 *      the Neptune graph holds another run; `PARTIALLY_LOADED` when some stores are `LOADED` and
 *      others are not; `NOT_LOADED` when none is. The detail names every store's state.
 *   1. `STORE_INCONSISTENT` (the detail starts with the underlying code) unless every store of the
 *      set has an intact `RUN#` registration (`CONTENT_HASH_MISMATCH`) with the policy version of
 *      the tables registration (`POLICY_VERSION_MISMATCH`), whose manifest is the registered one
 *      (`MANIFEST_SHA_MISMATCH`, of this run, `GRAPH_RUN_MISMATCH`, and of the registered policy,
 *      `POLICY_VERSION_MISMATCH`, with the store's target) and passes `S3ManifestVerifier` (run
 *      marker, sizes, hashes; `MANIFEST_VERIFICATION_FAILED`), and unless
 *      [[LiveGraphRun.verifyRun]] passes for the tables manifest (also `NO_WINDOWS`).
 *   1. `ACTIVE` of every store that is written (`activeStore` and `consistentWith`): a store whose
 *      `ACTIVE` names another run is switched only when `replaceActive` names exactly that run
 *      (`OTHER_RUN_ACTIVE` otherwise); a `replaceActive` that no store's `ACTIVE` names is
 *      `REPLACE_ACTIVE_MISMATCH`. The registry itself permits the switch (its condition is
 *      `attribute_not_exists(sk) OR version = :v`); the CLI only refuses to do it silently.
 *   1. Writes: [[ArtifactRegistry.activate]] for each store whose `ACTIVE` does not already name
 *      the run, `consistentWith` first and `activeStore` last (the runtime keys off `activeStore`).
 *      Its own preconditions and conditional write apply unchanged; its refusals (`NOT_LOADED`,
 *      `ACTIVATION_RACE`) are returned as they are, naming the stores already written. A repeat
 *      call when every store already names the run writes nothing.
 *
 * Store errors that are not a validation or missing-resource error (throttling, server errors,
 * authorization) are `Left(Left(error))`, not refusals.
 */
object GraphRunActivation {

  private type Out[A] = Either[Either[StoreError, Refusal], A]

  private def refuse(code: String, detail: String): Out[Nothing] = Left(
    Right(Refusal(code, detail))
  )

  /** Validation and missing-resource errors are refusals; other store errors stay errors. */
  private def classify(e: StoreError): Either[StoreError, Refusal] =
    if (e.errorClass == ErrorClass.Validation || e.errorClass == ErrorClass.MissingResource)
      Right(Refusal("STORE_INCONSISTENT", s"${e.code}: ${e.message}"))
    else Left(e)

  private def err[A](e: Either[StoreError, A]): Out[A] = e.left.map(Left(_))

  private enum State {
    case Absent
    case Loaded
    case NotLoaded(state: String)
    case Abandoned
    case OtherRun(graphRunId: String, state: String)
  }

  private def describe(s: State): String = s match {
    case State.Absent => "absent"
    case State.Loaded => "LOADED"
    case State.NotLoaded(x) => x
    case State.Abandoned => "FAILED (abandon-load)"
    case State.OtherRun(g, x) => s"holds $g $x"
  }

  private def lastBy(o: Occupant): Option[String] =
    o.history.lastOption.collect { case AttrValue.M(m) => m.get("by") }.flatten.collect {
      case AttrValue.S(b) => b
    }

  private def stateOf(registry: ArtifactRegistry, store: StoreInstance, run: String): Out[State] =
    store.target match {
      case LoadTarget.Neptune =>
        err(registry.occupant(store, OccupantSlot.Graph)).map {
          case None => State.Absent
          case Some(o) if o.graphRunId != run => State.OtherRun(o.graphRunId, o.state.wire)
          case Some(o) if o.state == OccupantState.Loaded => State.Loaded
          case Some(o) if o.state == OccupantState.Failed && lastBy(o).contains("abandon-load") =>
            State.Abandoned
          case Some(o) => State.NotLoaded(o.state.wire)
        }
      case LoadTarget.DynamoDb | LoadTarget.S3 =>
        err(registry.registryRun(store, run)).map {
          case None => State.Absent
          case Some(r) if r.state == RegistryRunState.Loaded.wire => State.Loaded
          case Some(r) => State.NotLoaded(r.state)
        }
      case LoadTarget.S3Vectors =>
        refuse("UNSUPPORTED_STORE", s"${store.pk}: activation of S3_VECTORS is not supported here")
    }

  /** The manifest target a store's registration names. */
  private def targetOf(store: StoreInstance, stores: LiveGraphRunStores): LoadTarget =
    if (store == stores.tablesStore) LoadTarget.S3 else store.target

  private def checkRegistered(
      registry: ArtifactRegistry,
      objects: ObjectStore,
      retrier: Retrier,
      graphRoot: String,
      store: StoreInstance,
      target: LoadTarget,
      run: String,
      policy: String,
      checkRunId: String
  ): Out[Unit] = {
    def bad(code: String, detail: String): Out[Nothing] =
      refuse("STORE_INCONSISTENT", s"$code: ${store.pk} $detail")
    for {
      reg <- registry.registeredRun(store, run).left.map(classify).flatMap {
        case Some(r) => Right(r)
        case None => bad("NOT_REGISTERED", s"has no RUN#$run")
      }
      _ <-
        if (reg.registration.policyVersion == policy) Right(())
        else bad("POLICY_VERSION_MISMATCH", s"is ${reg.registration.policyVersion}, not $policy")
      read <- ManifestReader
        .read(objects, retrier, reg.registration.manifestUri, Some(target))
        .left
        .flatMap(e => bad(e.code, e.detail))
      _ <-
        if (read.sha256 == reg.registration.manifestSha256) Right(())
        else bad("MANIFEST_SHA_MISMATCH", s"${read.uri} is not the registered manifest")
      _ <-
        if (read.manifest.runId == run) Right(())
        else bad("GRAPH_RUN_MISMATCH", s"manifest is run ${read.manifest.runId}")
      _ <-
        if (read.manifest.policyVersion == policy) Right(())
        else bad("POLICY_VERSION_MISMATCH", s"manifest is ${read.manifest.policyVersion}")
      v <- S3ManifestVerifier
        .verify(objects, retrier, read, graphRoot, checkRunId)
        .left
        .flatMap(e => bad(e.code, e.detail))
      _ <-
        if (v.ok) Right(())
        else
          bad(
            "MANIFEST_VERIFICATION_FAILED",
            s"${v.rejected.size} file(s) rejected: " +
              v.rejected.map(_.reason).distinct.take(5).mkString(", ")
          )
    } yield ()
  }

  def activate(
      registry: ArtifactRegistry,
      objects: ObjectStore,
      retrier: Retrier,
      graphRoot: String,
      stores: LiveGraphRunStores,
      graphRunId: String,
      checkRunId: String,
      consistentWith: Vector[StoreInstance] = Vector.empty,
      replaceActive: Option[String] = None
  ): Out[ActivationResult] = {
    val run = graphRunId
    val all = (Vector(stores.activeStore, stores.tablesStore) ++ consistentWith).distinct
    val writeSet =
      (consistentWith :+ stores.activeStore).distinct.filterNot(_ == stores.tablesStore)
    def states: Out[Vector[(StoreInstance, State)]] =
      all.foldLeft[Out[Vector[(StoreInstance, State)]]](Right(Vector.empty)) { (acc, st) =>
        acc.flatMap(xs => stateOf(registry, st, run).map(s => xs :+ (st -> s)))
      }
    def summary(xs: Vector[(StoreInstance, State)]) =
      xs.map((st, s) => s"${st.pk} ${describe(s)}").mkString("; ")
    def judged(xs: Vector[(StoreInstance, State)]): Out[Unit] = {
      val ss = xs.map(_._2)
      if (ss.forall(_ == State.Absent)) refuse("UNKNOWN_RUN", s"$run: ${summary(xs)}")
      else if (ss.contains(State.Abandoned)) refuse("RUN_ABANDONED", s"$run: ${summary(xs)}")
      else if (ss.exists(_.isInstanceOf[State.OtherRun]))
        refuse("STORE_INCONSISTENT", s"GRAPH_HOLDS_OTHER_RUN: $run: ${summary(xs)}")
      else if (ss.forall(_ == State.Loaded)) Right(())
      else if (ss.contains(State.Loaded)) refuse("PARTIALLY_LOADED", s"$run: ${summary(xs)}")
      else refuse("NOT_LOADED", s"$run: ${summary(xs)}")
    }
    for {
      _ <- (run +: replaceActive.toVector).find(!RunIds.isValid(_)) match {
        case Some(b) => refuse("INVALID_RUN_ID", s"'$b' is not a run1: graph run ID")
        case None => Right(())
      }
      xs <- states
      _ <- judged(xs)
      tables <- LiveGraphRun
        .verifyRun(registry, objects, retrier, graphRoot, stores, run, checkRunId)
        .left
        .map(classify)
      policy = tables.manifestRead.manifest.policyVersion
      _ <- all.filterNot(_ == stores.tablesStore).foldLeft[Out[Unit]](Right(())) { (acc, st) =>
        acc.flatMap(_ =>
          checkRegistered(
            registry,
            objects,
            retrier,
            graphRoot,
            st,
            targetOf(st, stores),
            run,
            policy,
            checkRunId
          )
        )
      }
      current <- writeSet.foldLeft[Out[Vector[(StoreInstance, Option[String])]]](
        Right(Vector.empty)
      ) { (acc, st) => acc.flatMap(cs => err(registry.active(st)).map(a => cs :+ (st -> a))) }
      others = current.collect { case (st, Some(a)) if a != run => st -> a }
      _ <- others.find((_, a) => !replaceActive.contains(a)) match {
        case Some((st, a)) =>
          refuse(
            "OTHER_RUN_ACTIVE",
            s"${st.pk} ACTIVE is $a; to switch to $run, name it with --replace-active $a"
          )
        case None => Right(())
      }
      _ <- replaceActive match {
        case Some(r) if !others.exists(_._2 == r) =>
          refuse(
            "REPLACE_ACTIVE_MISMATCH",
            s"no store's ACTIVE is $r: ${current
                .map((st, a) => s"${st.pk} ${a.getOrElse("none")}")
                .mkString("; ")}"
          )
        case _ => Right(())
      }
      pending = current.filterNot(_._2.contains(run))
      written <- pending.foldLeft[Out[Vector[(StoreInstance, Option[String])]]](
        Right(Vector.empty)
      ) { (acc, entry) =>
        acc.flatMap { done =>
          val (st, before) = entry
          registry.activate(st, run) match {
            case Right(_) => Right(done :+ (st -> before))
            case Left(Right(r)) =>
              Left(
                Right(
                  r.copy(detail =
                    s"${st.pk}: ${r.detail}; ACTIVE already written: " +
                      (if (done.isEmpty) "none" else done.map(_._1.pk).mkString(", "))
                  )
                )
              )
            case Left(Left(e)) => Left(Left(e))
          }
        }
      }
    } yield ActivationResult(
      run,
      written,
      current.filter(_._2.contains(run)).map(_._1),
      tables.manifestRead.uri,
      tables.manifestRead.sha256,
      policy,
      tables.windows.map(_.label),
      tables.verification.counters
    )
  }
}
