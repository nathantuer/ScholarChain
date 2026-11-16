package scholarchain.hadoop.dblp

import java.io.InputStream

/** DBLP record element names (`datasets/schemas/dblp.md`, "Record structure"). */
object DblpRecordTypes {

  /** Every record element of the bulk XML. Records do not nest. */
  val All: Vector[String] = Vector(
    "article",
    "inproceedings",
    "proceedings",
    "book",
    "incollection",
    "phdthesis",
    "mastersthesis",
    "www",
    "data"
  )

  /** `www` records are person or web pages, not publications (no team, no work). */
  val Www: String = "www"

  val Ascii: Vector[(String, Array[Byte])] =
    All.map(t => t -> t.getBytes(java.nio.charset.StandardCharsets.US_ASCII))
}

/** How a scanned record ended. */
enum RecordStatus(val code: Int) {

  /** Ended with its own end tag. */
  case Complete extends RecordStatus(0)

  /** No end tag before the next record start tag, the root end tag `</dblp>`, or end of input. */
  case Unclosed extends RecordStatus(1)

  /** Cut at the byte limit before its end tag. */
  case Oversize extends RecordStatus(2)
}

object RecordStatus {
  def fromCode(c: Int): RecordStatus =
    values.find(_.code == c).getOrElse(throw new IllegalArgumentException(s"status code $c"))
}

/**
 * Hard bound on a scanner loop (review R2-NIT-5): every loop iteration of [[DblpRecordScanner]]
 * reports the scanner's byte position, and an iteration that leaves the position where the previous
 * one left it is a stall. More than `maxStalls` consecutive stalls throw
 * [[ScannerStalledException]] instead of spinning, so a regression that stops consuming input fails
 * the task (and a test) at once and never leaves a spinning thread. A correct loop iteration either
 * consumes at least one byte or ends its loop, so one call of `next()` (the guard is reset at its
 * start) has at most one consecutive stall: the first step of a loop can repeat the position of the
 * last step of the loop before it, and every later step follows a consumed byte (traced in review
 * R3, NIT-2). The scan runs on the caller's thread; the guard starts no thread or process.
 *
 * Not final: [[DblpRecordScanner]] takes its guard as a constructor parameter, so a test can inject
 * a recording guard and check that every scanner loop reports to it (review R3-MINOR-2).
 */
class ProgressGuard(val maxStalls: Int) {
  require(maxStalls >= 2, "maxStalls must be at least 2")
  private var last = Long.MinValue
  private var stalls = 0

  /** Consecutive stalls seen so far (for tests). */
  def currentStalls: Int = stalls

  /** Forgets the last position: a new call of the guarded operation starts counting afresh. */
  def reset(): Unit = {
    last = Long.MinValue
    stalls = 0
  }

  def step(position: Long): Unit =
    if (position != last) {
      last = position
      stalls = 0
    } else {
      stalls += 1
      if (stalls > maxStalls)
        throw new ScannerStalledException(
          s"DBLP scanner made no progress at byte $position for $stalls consecutive steps"
        )
    }
}

/** A scanner loop stopped consuming input (a bug, never a property of the input). */
final class ScannerStalledException(msg: String) extends IllegalStateException(msg)

object DblpRecordScanner {

  /** Consecutive non-advancing loop iterations allowed before [[ScannerStalledException]]. */
  val MaxStalls: Int = 8
}

/** One record as bytes: `offset` is the byte position of the `<` of its start tag. */
final case class ScannedRecord(
    offset: Long,
    recordType: String,
    bytes: Array[Byte],
    status: RecordStatus
)

/**
 * Lexical record splitter for the DBLP bulk XML, used by [[DblpXmlInputFormat]] (README Phase 4 job
 * 1: "read complete DBLP publication records without splitting an XML record across mappers"), and,
 * with its record element names and root element as parameters, by the ORCID input format
 * (`record:record`, no root; work order HP1, review R16 S2-NIT-1). Below, "record element name"
 * means `recordTypes` (the DBLP names by default) and `</dblp` means the configured root end tag.
 *
 * '''Rule.''' A record start is every byte position holding `<` + a record element name
 * ([[DblpRecordTypes.All]]) + one of space, tab, line feed, carriage return, `>` or `/`. Whether a
 * position is a record start depends only on the next 16 bytes, never on what came before, so every
 * reader, whatever byte it starts at, sees the same set of record starts. A record extends from its
 * start to the end of its own end tag (`</name` + optional whitespace + `>`), or, when that end tag
 * is missing, up to (not including) the next record start, the root end tag `</dblp` or the end of
 * input (status [[RecordStatus.Unclosed]]), or up to the byte limit (status
 * [[RecordStatus.Oversize]]). Every byte of the end tag, including its whitespace run, counts
 * against the byte limit, and the scanner never looks more than 16 bytes ahead, so an end tag with
 * an arbitrarily long whitespace run ends the record as oversize instead of stalling the reader.
 *
 * '''Splits.''' A reader over the byte range `[start, end)` of a file returns exactly the records
 * whose start lies in `[start, end)`, reading past `end` to finish the last one. Because the set of
 * record starts is the same for every reader, every record is returned by exactly one split: no
 * record is lost or read twice, whatever the split size (tested for every split size of a sample
 * document and with the Hadoop local runner).
 *
 * Text cannot contain a record start: in well-formed XML a literal `<` in text is escaped
 * (`&lt;article`), and child elements such as `<booktitle>` fail the delimiter test. A comment or
 * CDATA section that contains a record start tag would start a (rejected) record; DBLP has none
 * inside its record list.
 *
 * @param in
 *   the input, positioned at byte `startOffset` of the file (decompressed bytes for gzip input)
 * @param startOffset
 *   byte position of the first byte of `in` in the file
 * @param endOffset
 *   records starting at or after this position belong to the next split (`Long.MaxValue` for an
 *   unsplit file)
 * @param maxRecordBytes
 *   byte limit of one record
 * @param guard
 *   the progress bound stepped by every loop of [[next]] (review R2-NIT-5); injectable so a test
 *   can observe the steps (review R3-MINOR-2). Production code uses the default.
 */
final class DblpRecordScanner(
    in: InputStream,
    startOffset: Long,
    endOffset: Long,
    maxRecordBytes: Int,
    guard: ProgressGuard = new ProgressGuard(DblpRecordScanner.MaxStalls),
    /**
     * Record element names and their ASCII bytes (work order HP1: the ORCID normalizer reuses the
     * scanner with `record:record`); the DBLP record elements by default. Each name is at most 14
     * bytes, so the look-ahead stays within 16 bytes.
     */
    recordTypes: Vector[(String, Array[Byte])] = DblpRecordTypes.Ascii,
    /** The root element whose end tag ends an unclosed record (`dblp`); None for none. */
    rootName: Option[Array[Byte]] = Some(
      "dblp".getBytes(java.nio.charset.StandardCharsets.US_ASCII)
    )
) {
  require(recordTypes.nonEmpty, "no record element names")
  require(recordTypes.forall(_._2.length <= 14), "record names longer than 14 bytes")
  // review R16 S2-NIT-3: the end tag is built from the name, so the bytes must be the name's
  // review R17 T3-NIT-3: US-ASCII encoding maps a non-ASCII character to `?`, so the name itself
  // must be ASCII (else `é` with the byte `?` would pass)
  require(
    recordTypes.forall((t, b) =>
      t.nonEmpty && t.forall(_ < '\u0080') && java.util.Arrays
        .equals(b, t.getBytes(java.nio.charset.StandardCharsets.US_ASCII))
    ),
    "record element bytes must be the non-empty US-ASCII bytes of their name"
  )
  // review R16 S2-NIT-2: `</` + root + one byte stays within the 16-byte look-ahead
  require(
    rootName.forall(r => r.nonEmpty && r.length <= 13),
    "root element name must be 1 to 13 bytes"
  )
  require(maxRecordBytes >= 64, "maxRecordBytes must be at least 64")

  private val buf = new Array[Byte](64 * 1024)
  private var len = 0
  private var idx = 0
  private var eof = false
  private var pos = startOffset

  // Every loop of next() steps `guard` (review R2-NIT-5). The read loop of fill() is bounded on its
  // own: each read adds at least one byte or ends the input (a read of 0 bytes throws), and it
  // stops once byte `need` (at most 16) is buffered.

  /** Byte position of the next unread byte. */
  def position: Long = pos

  /**
   * Makes byte `need` (relative to `idx`) available unless the input ends first. Every caller peeks
   * at most 16 bytes ahead, far below the buffer size, so the buffer always has room to read into:
   * a read for zero bytes is never issued (review R1 MAJOR-1). An input stream that returns 0 for a
   * non-empty read breaks the `InputStream` contract and fails the task instead of being retried
   * forever.
   */
  private def fill(need: Int): Unit = {
    if (need >= buf.length)
      throw new IllegalArgumentException(s"look-ahead $need exceeds the scanner buffer")
    if (idx > 0) {
      System.arraycopy(buf, idx, buf, 0, len - idx)
      len -= idx
      idx = 0
    }
    while (!eof && len <= need) {
      val n = in.read(buf, len, buf.length - len)
      if (n < 0) eof = true
      else if (n == 0)
        throw new java.io.IOException("input stream returned 0 bytes for a non-empty read")
      else len += n
    }
  }

  private def peek(i: Int): Int = {
    if (idx + i >= len) fill(i)
    if (idx + i < len) buf(idx + i) & 0xff else -1
  }

  private def advance(n: Int): Unit = {
    idx += n
    pos += n
  }

  private def isDelimiter(c: Int): Boolean =
    c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '>' || c == '/'

  private def isSpace(c: Int): Boolean = c == ' ' || c == '\t' || c == '\n' || c == '\r'

  private def nameAt(offset: Int, name: Array[Byte]): Boolean = {
    var i = 0
    while (i < name.length && peek(offset + i) == name(i)) i += 1
    i == name.length
  }

  /** The record type whose start tag begins at the current position, if any. */
  private def startTagHere: Option[String] =
    if (peek(0) != '<') None
    else
      recordTypes.collectFirst {
        case (t, b) if nameAt(1, b) && isDelimiter(peek(1 + b.length)) => t
      }

  private def rootEndHere: Boolean = rootName.exists { root =>
    peek(0) == '<' && peek(1) == '/' && nameAt(2, root) && {
      val c = peek(2 + root.length)
      c == '>' || isSpace(c)
    }
  }

  /**
   * True when `</name` followed by whitespace or `>` starts at the current position: the start of
   * an end tag of `name`. Looks at most `3 + name.length` bytes ahead (bounded; review R1 MAJOR-1).
   */
  private def endTagStartHere(name: Array[Byte]): Boolean =
    peek(0) == '<' && peek(1) == '/' && nameAt(2, name) && {
      val c = peek(2 + name.length)
      c == '>' || isSpace(c)
    }

  private final class Bytes {
    var data = new Array[Byte](4096)
    var size = 0
    def add(b: Int): Unit = {
      if (size == data.length) data = java.util.Arrays.copyOf(data, data.length * 2)
      data(size) = b.toByte
      size += 1
    }
    def result: Array[Byte] = java.util.Arrays.copyOf(data, size)
  }

  /** The next record that starts before `endOffset`, or None when this split has no more. */
  def next(): Option[ScannedRecord] = {
    // a call after the end returns None again at the same position: that is not a stall
    guard.reset()
    var found: Option[String] = None
    while (found.isEmpty) {
      guard.step(pos)
      if (pos >= endOffset || peek(0) < 0) return None
      found = startTagHere
      if (found.isEmpty) advance(1)
    }
    val recordType = found.get
    val name = recordType.getBytes(java.nio.charset.StandardCharsets.US_ASCII)
    val start = pos
    val out = new Bytes
    // the '<' and the element name
    var i = 0
    while (i < 1 + name.length) { guard.step(pos); out.add(peek(0)); advance(1); i += 1 }
    var status: Option[RecordStatus] = None
    while (status.isEmpty) {
      guard.step(pos)
      val c = peek(0)
      if (c < 0) status = Some(RecordStatus.Unclosed)
      else if (out.size >= maxRecordBytes) status = Some(RecordStatus.Oversize)
      else if (c == '<' && endTagStartHere(name)) {
        // The end tag is consumed byte by byte, never looked ahead: `</name`, any amount of
        // whitespace, then `>`. Every byte counts against the record limit, so an end tag with an
        // unbounded whitespace run ends as OVERSIZE at the limit (review R1 MAJOR-1). Without the
        // closing `>` the bytes are record text (not well-formed XML; the parser rejects it).
        var k = 0
        val head = 2 + name.length
        while (k < head && out.size < maxRecordBytes) {
          guard.step(pos); out.add(peek(0)); advance(1); k += 1
        }
        while (out.size < maxRecordBytes && isSpace(peek(0))) {
          guard.step(pos); out.add(peek(0)); advance(1)
        }
        if (out.size < maxRecordBytes && peek(0) == '>') {
          out.add('>'); advance(1)
          status = Some(RecordStatus.Complete)
        }
      } else if (c == '<' && (startTagHere.isDefined || rootEndHere))
        status = Some(RecordStatus.Unclosed)
      else { out.add(c); advance(1) }
    }
    Some(ScannedRecord(start, recordType, out.result, status.get))
  }
}
