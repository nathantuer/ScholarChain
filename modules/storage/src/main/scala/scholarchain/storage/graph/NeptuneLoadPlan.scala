package scholarchain.storage.graph

import scholarchain.core.model.{LoadFile, LoadManifest, LoadTarget}
import scholarchain.storage.ports.{LoaderJobState, LoaderJobStatus, ObjectStore, StoreError}
import scholarchain.storage.retry.Retrier
import scholarchain.storage.uri.S3Uri

/** One load request of the plan: the manifest file, its file set and the `s3://` source. */
final case class PlannedLoad(index: Int, file: LoadFile, fileSet: NeptuneFileSet, source: String)

/**
 * The load plan of a `NEPTUNE` manifest (STORAGE.md section 3.1): one request per manifest file,
 * vertex files before edge files (manifest order within each group), every source rendered with
 * `S3Uri.render` (`s3a://` to `s3://`). `expectedCounts` sums the manifest `records` per label for
 * the success check (section 3.2).
 */
final case class NeptuneLoadPlan(vertices: Vector[PlannedLoad], edges: Vector[PlannedLoad]) {
  def all: Vector[PlannedLoad] = vertices ++ edges

  def expectedCounts: Map[String, Long] =
    all.groupBy(_.fileSet.label).view.mapValues(_.map(_.file.records).sum).toMap
}

/** A plan refusal: code (`PLAN_INVALID_SOURCE`, `UNKNOWN_FILE_SET`, …), file path, detail. */
final case class PlanProblem(code: String, path: String, detail: String)

object NeptuneLoadPlan {

  /** Builds the plan; every file that cannot be planned is a [[PlanProblem]]. */
  def build(manifest: LoadManifest): Either[Vector[PlanProblem], NeptuneLoadPlan] =
    if (manifest.target != LoadTarget.Neptune)
      Left(Vector(PlanProblem("TARGET_MISMATCH", "", s"target ${manifest.target.wire}")))
    else {
      val planned = manifest.files.zipWithIndex.map { (f, i) =>
        (NeptuneFileSets.of(f.path), S3Uri.parse(f.path)) match {
          case (None, _) =>
            Left(PlanProblem("UNKNOWN_FILE_SET", f.path, "not in a loaded file set"))
          case (_, Left(e)) => Left(PlanProblem("PLAN_INVALID_SOURCE", f.path, e.reason.code))
          case (Some(set), Right(loc)) => Right(PlannedLoad(i, f, set, S3Uri.render(loc)))
        }
      }
      val problems = planned.collect { case Left(p) => p }
      if (problems.nonEmpty) Left(problems)
      else {
        val loads = planned.collect { case Right(p) => p }
        Right(NeptuneLoadPlan(loads.filter(_.fileSet.vertex), loads.filterNot(_.fileSet.vertex)))
      }
    }

  /**
   * `SOURCE_PREFIX_NOT_UNIQUE` (section 3.1): a loader `source` is a key prefix `[V1]`, so another
   * object whose key starts with a file's full key would also be loaded. Lists at most two keys
   * under each source; any key other than the file's own is a problem.
   */
  def checkPrefixes(
      objects: ObjectStore,
      retrier: Retrier,
      plan: NeptuneLoadPlan
  ): Either[StoreError, Vector[PlanProblem]] =
    plan.all.foldLeft[Either[StoreError, Vector[PlanProblem]]](Right(Vector.empty)) { (acc, p) =>
      acc.flatMap { found =>
        val loc = S3Uri.parse(p.source).toOption.get
        retrier(objects.listKeys(loc.bucket, loc.key, 2)).map { l =>
          val others = l.keys.filter(_ != loc.key)
          if (others.isEmpty && !l.truncated) found
          else
            found :+ PlanProblem(
              "SOURCE_PREFIX_NOT_UNIQUE",
              p.file.path,
              s"another object starts with the key (${others.headOption.getOrElse("truncated")})"
            )
        }
      }
    }
}

/** What the loader does with one status (section 3.2; classes are the design's). */
enum StatusClass {

  /** `LOAD_NOT_STARTED`, `LOAD_IN_QUEUE`, `LOAD_IN_PROGRESS`: poll again. */
  case Continue

  /** `LOAD_COMPLETED` with no parsing, datatype or insert errors. */
  case Succeeded

  /** Resubmit the same file (at most 3 submissions per file). */
  case Retryable

  /** Fail the target; `code` is the reason in the report. */
  case Failed(code: String)
}

object LoaderStatus {

  /** Section 3.2 classification of one status read. */
  def classify(s: LoaderJobState): StatusClass = s.status match {
    case LoaderJobStatus.NotStarted | LoaderJobStatus.InQueue | LoaderJobStatus.InProgress =>
      StatusClass.Continue
    case LoaderJobStatus.Completed =>
      if (s.parsingErrors == 0L && s.datatypeMismatchErrors == 0L && s.insertErrors == 0L)
        StatusClass.Succeeded
      else StatusClass.Failed("LOAD_COMPLETED_WITH_ERRORS")
    case LoaderJobStatus.CommittedWithWriteConflicts | LoaderJobStatus.DataDeadlock |
        LoaderJobStatus.S3ReadError =>
      StatusClass.Retryable
    case LoaderJobStatus.DependencyNotSatisfied =>
      // `dependencies` is never sent, so this is an invariant violation (section 3.2).
      StatusClass.Failed("DEPENDENCY_INVARIANT_VIOLATED")
    case LoaderJobStatus.Unknown(_) => StatusClass.Failed("UNKNOWN_LOAD_STATUS")
    case other => StatusClass.Failed(other.wire)
  }
}
