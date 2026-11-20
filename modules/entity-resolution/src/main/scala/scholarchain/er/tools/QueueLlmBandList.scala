package scholarchain.er.tools

import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths, StandardOpenOption}

import scala.util.Try

import scholarchain.er.adjudication.Adjudication
import scholarchain.er.review.QueueRun

/**
 * A read-only tool (ER-G1 item 2; ER.md section 14.8) that writes a targeted list for
 * `ResolveRun --adjudicate-only`. It selects by **queue membership**, never by labels: it reads one
 * sealed `strata.jsonl` and one resolution run's `resolved-decisions`, keeps the queue items whose
 * primary stratum is an LLM-eligible one ([[LlmEligiblePrimaries]]) and whose decision in that run
 * is sendable (`Adjudication.isSendable`), and writes their `mc1:` candidate IDs, sorted, distinct,
 * one per line with a final line feed. It never reads a labels directory.
 *
 * Usage: `QueueLlmBandList <strata.jsonl> <resolution run dir> <hadoop run> <output file>`.
 *
 * The output path is refused (exit 3) when it has a `labels` segment (raw, absolute or real path,
 * as `QueueRun.safeOutput`), or when it exists. Exit 0 written, 1 input refusal, 2 usage, 3 output
 * refused. Counts and input hashes go to standard output.
 */
object QueueLlmBandList {

  /** The primary strata of the LLM-eligible band (`ReviewQueue` stratum names). */
  val LlmEligiblePrimaries: Set[String] = Set("researcher|llm-eligible", "work|llm-eligible")

  /** The result: the selected IDs and the counts printed by [[execute]]. */
  final case class Selection(
      ids: Vector[String],
      queueItems: Int,
      llmPrimary: Int,
      notSendable: Int,
      noDecision: Int
  )

  private def sha256(b: Array[Byte]): String =
    java.security.MessageDigest
      .getInstance("SHA-256")
      .digest(b)
      .map(x => f"${x & 0xff}%02x")
      .mkString

  /**
   * Selects from the strata text and the run's decisions. A strata line without `candidateId` or
   * `primary` is a refusal. A queue item joins the decision whose provenance cites its `mc1:` ID.
   */
  def select(
      strataText: String,
      decisions: Vector[scholarchain.core.model.MatchDecision]
  ): Either[String, Selection] =
    Try(
      strataText
        .split("\n")
        .toVector
        .filter(_.strip().nonEmpty)
        .map { l =>
          val o = ujson.read(l)
          (o("candidateId").str, o("primary").str)
        }
    ).toEither.left.map(_ => "strata.jsonl has a line without candidateId or primary").map { rows =>
      val byCandidate = decisions
        .flatMap(d => d.provenance.sourceRecordIds.filter(_.startsWith("mc1:")).map(_ -> d))
        .groupMap(_._1)(_._2)
      val llm = rows.filter((_, p) => LlmEligiblePrimaries.contains(p)).map(_._1).distinct
      val joined = llm.map(c => c -> byCandidate.getOrElse(c, Vector.empty))
      val noDecision = joined.count(_._2.size != 1)
      val sendable = joined.collect { case (c, Vector(d)) if Adjudication.isSendable(d) => c }
      Selection(
        sendable.sorted,
        rows.size,
        llm.size,
        joined.count(_._2.size == 1) - sendable.size,
        noDecision
      )
    }

  def execute(as: Seq[String], out: PrintStream, err: PrintStream): Int =
    as match {
      case Seq(strata, runDir, hadoopRun, output) =>
        val target = Try(Paths.get(output)).toEither.left
          .map(_ => "invalid output path")
          .flatMap(QueueRun.safeOutput)
          .flatMap(p => Either.cond(!Files.exists(p), p, "output refused: it exists (write-once)"))
        target match {
          case Left(e) => err.println(s"QueueLlmBandList: $e"); 3
          case Right(t) =>
            val r = for {
              bytes <- Try(Files.readAllBytes(Paths.get(strata))).toEither.left
                .map(_ => "cannot read strata.jsonl")
              res <- QueueRun.readResolution(Paths.get(runDir), hadoopRun)
              sel <- select(new String(bytes, StandardCharsets.UTF_8), res.decisions)
              _ <- Either.cond(sel.ids.nonEmpty, (), "no LLM-eligible sendable queue item")
            } yield (sha256(bytes), res, sel)
            r match {
              case Left(e) => err.println(s"QueueLlmBandList: $e"); 1
              case Right((strataSha, res, sel)) =>
                Try(
                  Files.write(
                    t,
                    sel.ids.map(_ + "\n").mkString.getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE
                  )
                ).toEither match {
                  case Left(e) =>
                    err.println(s"QueueLlmBandList: cannot write: ${e.getClass.getSimpleName}"); 1
                  case Right(_) =>
                    out.println(s"strata.jsonl sha256=$strataSha")
                    out.println(s"resolution run ${res.runId}")
                    res.partSha256.foreach((k, v) => out.println(s"  $k sha256=$v"))
                    out.println(
                      s"queue items=${sel.queueItems} llm-eligible-primary=${sel.llmPrimary} " +
                        s"not-sendable=${sel.notSendable} no-unique-decision=${sel.noDecision} " +
                        s"listed=${sel.ids.size}"
                    )
                    out.println(s"wrote $t")
                    0
                }
            }
        }
      case _ =>
        err.println(
          "usage: QueueLlmBandList <strata.jsonl> <resolution run dir> <hadoop run> <output file>"
        )
        2
    }

  def main(as: Array[String]): Unit = sys.exit(execute(as.toSeq, System.out, System.err))
}
