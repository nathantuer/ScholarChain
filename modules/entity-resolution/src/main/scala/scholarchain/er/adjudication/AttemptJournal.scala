package scholarchain.er.adjudication

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, StandardOpenOption}
import java.time.{Clock, Instant}

import scala.util.Try

/**
 * ER-G3 (MINOR-C, H24 HQ-A): the attempt journal `attempt-journal.jsonl` in the provenance
 * directory. One line is appended and forced to disk **before** each live request leaves, so an
 * attempt is counted even when the call faults or the run crashes or fails afterwards. A line holds
 * only the decision ID, the attempt number (1 for the first send, 2 for the one retry) and the
 * timestamp; never prompt text, response text or credentials:
 *
 * `{"attempt":1,"decisionId":"md1:…","journal":"er-attempt-journal-v1","sentAt":"<ISO-8601 UTC>"}`
 *
 * Every append and every count holds the provenance store's writer lock (`provenance.lock`, the
 * same `CREATE_NEW` lock file the store uses); an existing lock is never broken (fail closed). An
 * unreadable journal, or a line that is not exactly this form, makes [[count]] a Left, and the
 * cumulative cap then refuses the run (fail closed). The journal is append-only; deleting or
 * editing it is not a reset (ER.md section 14.8).
 *
 * The journal is a local safeguard, not a spending guarantee: the human records the Bedrock usage
 * from CloudWatch and Billing in the gate record.
 */
final class AttemptJournal(dir: Path, clock: Clock = Clock.systemUTC()) {
  def path: Path = dir.resolve(AttemptJournal.FileName)
  def lockFile: Path = ProvenanceStore(dir).lockFile

  private def locked[A](body: => A): Either[String, A] = {
    var created = false
    try {
      Files.createDirectories(dir)
      Files.createFile(lockFile)
      created = true
      Right(body)
    } catch {
      case _: java.nio.file.FileAlreadyExistsException =>
        Left(s"attempt journal: lock file $lockFile exists (fail closed; never broken)")
      case e: Exception =>
        Left(s"attempt journal: ${e.getClass.getSimpleName} (fail closed)")
    } finally if (created) Try(Files.deleteIfExists(lockFile)): Unit
  }

  /** Appends one line and forces it to disk; called before the request is sent. */
  def append(decisionId: String, attempt: Int): Either[String, Unit] =
    if (attempt < 1) Left("attempt journal: attempt numbers start at 1")
    else
      locked {
        val line = AttemptJournal.line(decisionId, attempt, Instant.now(clock).toString)
        val ch = FileChannel.open(
          path,
          StandardOpenOption.CREATE,
          StandardOpenOption.WRITE,
          StandardOpenOption.APPEND
        )
        try {
          val buf = ByteBuffer.wrap((line + "\n").getBytes(StandardCharsets.US_ASCII))
          while (buf.hasRemaining) ch.write(buf)
          ch.force(true)
        } finally ch.close()
      }

  /** The number of journaled sends; 0 when there is no journal; a Left when it is unreadable. */
  def count: Either[String, Int] =
    locked {
      if (!Files.exists(path)) Right(0)
      else {
        val text = Files.readString(path, StandardCharsets.US_ASCII)
        val lines = if (text.isEmpty) Vector.empty else text.split("\n", -1).toVector
        if (lines.nonEmpty && lines.last.nonEmpty)
          Left("attempt journal: missing final newline (fail closed)")
        else {
          val body = lines.dropRight(1)
          val bad = body.indexWhere(l => !AttemptJournal.valid(l))
          if (bad >= 0) Left(s"attempt journal: line ${bad + 1} is malformed (fail closed)")
          else Right(body.size)
        }
      }
    }.flatten
}

object AttemptJournal {
  val FileName: String = "attempt-journal.jsonl"
  val Version: String = "er-attempt-journal-v1"
  val Keys: Set[String] = Set("attempt", "decisionId", "journal", "sentAt")

  def line(decisionId: String, attempt: Int, sentAt: String): String =
    Adjudication.canonical(
      ujson.Obj(
        "attempt" -> attempt,
        "decisionId" -> decisionId,
        "journal" -> Version,
        "sentAt" -> sentAt
      )
    )

  /** True for a canonical journal line with a positive integer attempt. */
  def valid(l: String): Boolean =
    Try {
      val o = ujson.read(l).obj
      o.keySet.toSet == Keys && o("journal").str == Version && o("decisionId").str.nonEmpty &&
      o("sentAt").str.nonEmpty && {
        val n = o("attempt").num
        n >= 1 && n == n.floor
      } && Adjudication.canonical(ujson.Obj.from(o)) == l
    }.getOrElse(false)
}
