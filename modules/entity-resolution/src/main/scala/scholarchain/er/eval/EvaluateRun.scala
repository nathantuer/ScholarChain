package scholarchain.er.eval

import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths, StandardCopyOption}

import scala.util.{Try, Using}

import scholarchain.er.review.QueueRun

/**
 * The evaluation runner `er-eval-v1` (work order ER-E2a item 5; ER.md section 16.5).
 *
 * `EvaluateRun --sealed <dir> --queue-manifest-sha256 <64 lowercase hex> --labels <dir>
 * --resolution-run <dir> --output <dir> [--partial]`
 *
 * Exit codes:
 *   - 0: FULL report written (at least [[Evaluation.MinTestRows]] evaluated test rows after the
 *     decision join, and a verified label manifest)
 *   - 1: an input refusal (a `queue-manifest.json` whose sha256 is not the recorded
 *     `--queue-manifest-sha256`, H19 Q4; an unreadable, tampered or mismatched sealed queue,
 *     labels, label manifest or run; no label manifest, with or without `--partial`, H19 Q3 and H20
 *     Q3), or a write failure
 *   - FULL and PARTIAL both need a valid `labels-manifest.json` (H20 Q3)
 *   - 2: usage (a missing, unknown or repeated flag; a `--queue-manifest-sha256` that is not 64
 *     lowercase hex)
 *   - 3: output refused (a labels path, inside the labels directory by absolute or real path, not
 *     printable ASCII, or an existing non-empty directory); checked before any input is read
 *   - 4: BLOCKED ON HUMAN LABELING (too few labels before the join, or too few evaluated test rows
 *     after it, H19 Q2); nothing is written
 *   - 5: PARTIAL report written (only with `--partial`); not a result
 *
 * The runner reads the labels directory read-only and writes only `evaluation.json` and
 * `evaluation.md`, through a temporary directory beside the output and one atomic rename.
 */
object EvaluateRun {
  val QueueShaFlag: String = "--queue-manifest-sha256"
  val ValueFlags: Vector[String] =
    Vector("--sealed", QueueShaFlag, "--labels", "--resolution-run", "--output")
  val PartialFlag: String = "--partial"

  /**
   * ER-G1 (PROPOSED): optional, both or neither. With them the resolution run is a targeted,
   * adjudicated run checked against the sealed base run by [[Compatibility.check]].
   */
  val BaseRunFlag: String = "--base-run"
  val AdjudicateOnlyFlag: String = "--adjudicate-only"
  val OptionalFlags: Vector[String] = Vector(BaseRunFlag, AdjudicateOnlyFlag)

  val ExitWritten: Int = 0
  val ExitInput: Int = 1
  val ExitUsage: Int = 2
  val ExitOutput: Int = 3
  val ExitBlocked: Int = 4
  val ExitPartial: Int = 5

  final case class Args(
      sealedDir: Path,
      labels: Path,
      resolutionRun: Path,
      output: Path,
      partial: Boolean,
      queueManifestSha256: String,
      baseRun: Option[Path] = None,
      adjudicateOnly: Option[Path] = None
  )

  def parseArgs(as: Seq[String]): Either[String, Args] = {
    val partial = as.count(_ == PartialFlag)
    val rest = as.filterNot(_ == PartialFlag)
    if (partial > 1) Left("usage: a flag is repeated")
    else if (rest.size % 2 != 0) Left("usage: flags take one value each")
    else {
      val pairs = rest.grouped(2).map(p => p(0) -> p(1)).toVector
      val names = pairs.map(_._1)
      if (names.exists(n => !ValueFlags.contains(n) && !OptionalFlags.contains(n)))
        Left("usage: unknown flag")
      else if (names.distinct.size != names.size) Left("usage: a flag is repeated")
      else if (ValueFlags.exists(f => !names.contains(f)))
        Left(s"usage: required flags: ${ValueFlags.mkString(" ")} [$PartialFlag]")
      else if (names.contains(BaseRunFlag) != names.contains(AdjudicateOnlyFlag))
        Left(s"usage: $BaseRunFlag and $AdjudicateOnlyFlag go together (ER-G1)")
      else if (!Evaluation.isSha256Hex(pairs.toMap.apply(QueueShaFlag)))
        Left(s"usage: $QueueShaFlag must be 64 lowercase hex digits (H19 Q4)")
      else {
        val m = pairs.toMap
        Try(
          Args(
            Paths.get(m("--sealed")),
            Paths.get(m("--labels")),
            Paths.get(m("--resolution-run")),
            Paths.get(m("--output")),
            partial == 1,
            m(QueueShaFlag),
            m.get(BaseRunFlag).map(Paths.get(_)),
            m.get(AdjudicateOnlyFlag).map(Paths.get(_))
          )
        ).toEither.left.map(_ => "usage: invalid path")
      }
    }
  }

  /**
   * The output check, before any input is read: [[QueueRun.checkOutput]] (labels segments, ASCII,
   * real path, non-empty), and no output inside the labels directory, whatever its name.
   */
  def checkOutput(a: Args): Either[String, Path] =
    QueueRun.checkOutput(a.output).flatMap { out =>
      val inside = Try {
        val l = a.labels.toAbsolutePath.normalize
        val lr = if (Files.exists(l)) l.toRealPath() else l
        out.startsWith(l) || out.startsWith(lr) ||
        Iterator
          .iterate(out)(_.getParent)
          .takeWhile(_ != null)
          .find(Files.exists(_))
          .exists(e => e.toRealPath().resolve(e.relativize(out)).startsWith(lr))
      }.getOrElse(true)
      Either.cond(!inside, out, "output refused: it is inside the labels directory (P13)")
    }

  private def deleteTree(p: Path): Unit =
    if (Files.exists(p))
      Using.resource(Files.walk(p))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(x => Files.deleteIfExists(x))
      )

  /** Writes `evaluation.json` and `evaluation.md` into `target` in one atomic rename. */
  def write(target: Path, report: ujson.Obj): Either[String, Vector[Path]] =
    Try {
      val parent = Files.createDirectories(target.getParent)
      val stage = Files.createTempDirectory(parent, s".${target.getFileName}.tmp-")
      try {
        Files.write(
          stage.resolve("evaluation.json"),
          (ujson.write(report, indent = 2) + "\n").getBytes(StandardCharsets.UTF_8)
        )
        Files.write(
          stage.resolve("evaluation.md"),
          Evaluation.markdown(report).getBytes(StandardCharsets.UTF_8)
        )
        Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE)
        Vector(target.resolve("evaluation.json"), target.resolve("evaluation.md"))
      } catch {
        case e: Throwable => deleteTree(stage); throw e
      }
    }.toEither.left.map(e => s"cannot write the evaluation: ${e.getClass.getSimpleName}")

  def execute(as: Seq[String], out: PrintStream, err: PrintStream): Int =
    parseArgs(as) match {
      case Left(e) =>
        err.println(s"${Evaluation.Version}: $e"); ExitUsage
      case Right(a) =>
        val result: Either[(Int, String), (String, Vector[Path])] = for {
          target <- checkOutput(a).left.map(ExitOutput -> _)
          q <- Evaluation
            .readSealed(a.sealedDir, a.queueManifestSha256)
            .left
            .map(ExitInput -> _)
          ls <- Labels.read(a.labels).left.map(ExitInput -> _)
          labeled <- Evaluation.joinLabels(ls, q).left.map(ExitInput -> _)
          counts = Evaluation.countsOf(labeled, ls.blankRows)
          // The early refusal on label counts, before the decisions are read.
          status = Evaluation.gate(counts, a.partial)
          _ <- Either.cond(
            status != "BLOCKED",
            (),
            ExitBlocked -> Evaluation.blockedMessage(counts)
          )
          // H19 Q3, H20 Q3: FULL and PARTIAL both require a verified label manifest.
          _ <- Either.cond(
            ls.manifestChecked,
            (),
            ExitInput -> (s"a FULL or PARTIAL report requires ${Labels.ManifestFile} in the " +
              "labels directory (H19 Q3, H20 Q3; format approved (H24 A7))")
          )
          // ER-G1, approved (H24 HQ-B): a targeted, adjudicated run only through the compatibility
          // rule.
          rc <- ((a.baseRun, a.adjudicateOnly) match {
            case (Some(b), Some(l)) =>
              Compatibility.check(q, b, a.resolutionRun, l).map((r, c) => (r, Option(c)))
            case _ =>
              QueueRun
                .readResolution(a.resolutionRun, q.hadoopRun)
                .map(r => (r, Option.empty[ujson.Obj]))
          }: Either[String, (QueueRun.Resolution, Option[ujson.Obj])]).left.map(ExitInput -> _)
          (res, compat) = rc
          report <- Evaluation
            .report(q, ls, labeled, res, status, a.partial, compatibility = compat)
            .left
            .map(ExitInput -> _)
          // H19 Q2: the minimum is re-checked after the join, before anything is written.
          finalStatus = report("status").str
          rows = report("evaluatedTestRows").num.toInt
          _ <- Either.cond(
            finalStatus == "FULL" || finalStatus == "PARTIAL",
            (),
            (if (finalStatus == Evaluation.ManifestRequired) ExitInput else ExitBlocked) ->
              (s"${Evaluation.blockedMessage(counts)} evaluated-test-rows=$rows " +
                s"required-rows=${Evaluation.MinTestRows}")
          )
          files <- write(target, report).left.map(ExitInput -> _)
        } yield (finalStatus, files)
        result match {
          case Left((ExitBlocked, msg)) =>
            out.println(msg); err.println(msg); ExitBlocked
          case Left((code, msg)) =>
            err.println(s"${Evaluation.Version}: $msg"); code
          case Right((status, files)) =>
            out.println(s"${Evaluation.Version}: $status")
            if (status == "PARTIAL")
              out.println(
                s"PARTIAL: fewer than ${Evaluation.MinTestRows} evaluated test rows; not a result"
              )
            files.foreach(f => out.println(s"wrote $f"))
            if (status == "PARTIAL") ExitPartial else ExitWritten
        }
    }

  def main(as: Array[String]): Unit = sys.exit(execute(as.toSeq, System.out, System.err))
}
