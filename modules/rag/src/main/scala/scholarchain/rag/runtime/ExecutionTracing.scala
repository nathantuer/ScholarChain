package scholarchain.rag.runtime

import java.util.Locale

import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.validation.ApiValidators.given

/**
 * The deterministic reads one run issued (R10-2R, MAJ-2; D10-D5). Every rag call site that reads a
 * deterministic store (entity-link cache, metric cache, exact rankings, graph tables, Neptune
 * queries, filter resolution) runs through [[ReadLog.read]], which counts it in the log of the run
 * that is current on the calling thread ([[ReadLog.within]]). A stage that has nothing to do for
 * the plan reaches no such call, so it counts nothing. Outside a run nothing is counted.
 *
 * The read stages run synchronously on the thread of `RuntimeWorkflow.run`. R10-4R (NIT-4): the
 * count is an atomic counter owned by the run's log, so marks from several threads are never lost;
 * a thread the run starts inherits the run's scope (`DynamicVariable` is inheritable); and work
 * handed to a pool thread, which does not inherit the scope, counts its reads in the same log by
 * capturing it on the run thread ([[ReadLog.capture]], then [[ReadLog#read]]). A read on a pool
 * thread that skips the capture is not counted: it can only under-record, never fabricate a mode.
 */
private[runtime] final class ReadLog {
  private val n = new java.util.concurrent.atomic.AtomicInteger(0)

  private[runtime] def mark(): Unit = { n.incrementAndGet(); () }

  /** How many deterministic reads the run issued so far. */
  def issued: Int = n.get()

  /** Counts one deterministic read in this (captured) log, on any thread, then performs it. */
  def read[A](f: => A): A = {
    mark()
    f
  }
}

private[runtime] object ReadLog {
  private val current = new scala.util.DynamicVariable[Option[ReadLog]](None)

  /** Runs `f` with `log` as the current run's log. */
  def within[A](log: ReadLog)(f: => A): A = current.withValue(Some(log))(f)

  /**
   * The current run's log, captured on the run thread (R10-4R, NIT-4), for a read handed to another
   * thread: `ReadLog.capture()` there, then `log.read(…)` on the other thread.
   */
  def capture(): Option[ReadLog] = current.value

  /** Counts one deterministic read in the current run's log, then performs it. */
  def read[A](f: => A): A = {
    current.value.foreach(_.mark())
    f
  }
}

/**
 * What the workflow observed while it ran (R10-1 item 7; D10-D5), the only input of the execution
 * trace. Every field is set from the run itself, never from configuration:
 *
 * @param graphReadsRan
 *   deterministic reads were issued: since R10-2R (MAJ-2) true only when at least one read call
 *   site ([[ReadLog.read]]: entity-link cache, metric cache, rankings, graph tables, Neptune,
 *   filter resolution) was reached in this run; a read stage that ran with nothing to read for the
 *   plan does not count.
 * @param semantic
 *   what the semantic stage's retrieval reported, when the stage ran (`None`: not configured, or
 *   skipped because the time budget was spent).
 * @param appliedFilters
 *   the eligibility filters the read stages applied (`StageOutput.filters`).
 */
final case class TraceObservations(
    graphReadsRan: Boolean,
    semantic: Option[SemanticObservation],
    appliedFilters: Vector[EligibilityFilter]
)

/**
 * Builds the core `QueryExecutionTrace` of one run (R10-1 item 7; D10-D5; RAG.md section 13.14).
 * RECORDED items carry only observed values; NOT_APPLICABLE marks an activity this run did not
 * perform; NOT_INSTRUMENTED marks what the runtime cannot observe. No counter is invented.
 */
object ExecutionTracing {

  /** Retrieval mode token: the deterministic graph, table and metric-cache reads ran. */
  val GraphMode: String = "deterministic-graph"

  /** Retrieval mode token: the semantic (vector) context retrieval ran. */
  val SemanticMode: String = "semantic-vector"

  def build(
      queryId: String,
      prov: RuntimeProvenance,
      o: TraceObservations,
      recordedAt: String
  ): Either[String, QueryExecutionTrace] = {
    def recordedOr[A](values: Vector[A], otherwise: Traced[A]): Traced[A] =
      if (values.nonEmpty) Traced.recorded(values) else otherwise
    val modes =
      Option.when(o.graphReadsRan)(GraphMode).toVector ++ o.semantic.map(_ => SemanticMode)
    val retrieved = o.semantic.filter(_.retrieved)
    val eligibility = o.appliedFilters.map(f =>
      MetadataFilter(
        s"eligibility.${f.kind.wire.toLowerCase(Locale.ROOT)}",
        f.resolvedId.getOrElse(f.value)
      )
    )
    val filters = (eligibility ++ retrieved.toVector.flatMap(_.filters)).distinct
    for {
      p <- prov.of(Vector(queryId))
      t = QueryExecutionTrace(
        queryId = queryId,
        schemaVersion = 1,
        runId = prov.runtimeRunId,
        retrievalModes = recordedOr(modes, Traced.notApplicable),
        // Template IDs, retries and cache hits happen inside storage (CypherQueries, the
        // retriers, the metric and entity-link caches), which reports none of them to rag.
        queryTemplateIds = Traced.notInstrumented,
        indexesQueried = o.semantic match {
          case None => Traced.notApplicable
          case Some(s) if !s.retrieved => Traced.notInstrumented
          case Some(s) => recordedOr(s.indexes, Traced.notApplicable)
        },
        metadataFilters =
          if (o.semantic.exists(!_.retrieved)) Traced.notInstrumented
          else recordedOr(filters, Traced.notApplicable),
        // Deterministic evidence is never scored (exact rankings; bundle order is stage order);
        // a semantic hit's score comes from the vector store, whose composition rag cannot see.
        scoreComponents =
          if (o.semantic.isDefined) Traced.notInstrumented else Traced.notApplicable,
        retryCounters = Traced.notInstrumented,
        cacheCounters = Traced.notInstrumented,
        recordedAt = recordedAt,
        provenance = p
      )
      _ <- Validation.validate(t).left.map(_.map(_.toString).mkString("; "))
    } yield t
  }
}
