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

  private[dblp] val Ascii: Vector[(String, Array[Byte])] =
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

/** One record as bytes: `offset` is the byte position of the `<` of its start tag. */
final case class ScannedRecord(
    offset: Long,
    recordType: String,
    bytes: Array[Byte],
    status: RecordStatus
)

/**
 * Lexical record splitter for the DBLP bulk XML, used by [[DblpXmlInputFormat]] (README Phase 4 job
 * 1: "read complete DBLP publication records without splitting an XML record across mappers").
 *
 * '''Rule.''' A record start is every byte position holding `<` + a record element name
 * ([[DblpRecordTypes.All]]) + one of space, tab, line feed, carriage return, `>` or `/`. Whether a
 * position is a record start depends only on the next 16 bytes, never on what came before, so every
 * reader, whatever byte it starts at, sees the same set of record starts. A record extends from its
 * start to the end of its own end tag (`</name` + optional whitespace + `>`), or, when that end tag
 * is missing, up to (not including) the next record start, the root end tag `</dblp` or the end of
 * input (status [[RecordStatus.Unclosed]]), or up to the byte limit (status
 * [[RecordStatus.Oversize]]).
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
 */
final class DblpRecordScanner(
    in: InputStream,
    startOffset: Long,
    endOffset: Long,
    maxRecordBytes: Int
) {
  require(maxRecordBytes >= 64, "maxRecordBytes must be at least 64")

  private val buf = new Array[Byte](64 * 1024)
  private var len = 0
  private var idx = 0
  private var eof = false
  private var pos = startOffset

  /** Byte position of the next unread byte. */
  def position: Long = pos

  private def fill(need: Int): Unit = {
    if (idx > 0) {
      System.arraycopy(buf, idx, buf, 0, len - idx)
      len -= idx
      idx = 0
    }
    while (!eof && len <= need) {
      val n = in.read(buf, len, buf.length - len)
      if (n < 0) eof = true else len += n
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
      DblpRecordTypes.Ascii.collectFirst {
        case (t, b) if nameAt(1, b) && isDelimiter(peek(1 + b.length)) => t
      }

  private val RootName = "dblp".getBytes(java.nio.charset.StandardCharsets.US_ASCII)

  private def rootEndHere: Boolean =
    peek(0) == '<' && peek(1) == '/' && nameAt(2, RootName) && {
      val c = peek(2 + RootName.length)
      c == '>' || isSpace(c)
    }

  /** Length of the end tag of `name` at the current position, or 0. */
  private def endTagHere(name: Array[Byte]): Int =
    if (peek(0) != '<' || peek(1) != '/' || !nameAt(2, name)) 0
    else {
      var i = 2 + name.length
      while (isSpace(peek(i))) i += 1
      if (peek(i) == '>') i + 1 else 0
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
    var found: Option[String] = None
    while (found.isEmpty) {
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
    while (i < 1 + name.length) { out.add(peek(0)); advance(1); i += 1 }
    var status: Option[RecordStatus] = None
    while (status.isEmpty) {
      val c = peek(0)
      if (c < 0) status = Some(RecordStatus.Unclosed)
      else if (out.size >= maxRecordBytes) status = Some(RecordStatus.Oversize)
      else if (c == '<') {
        val endLen = endTagHere(name)
        if (endLen > 0) {
          var k = 0
          while (k < endLen) { out.add(peek(0)); advance(1); k += 1 }
          status = Some(RecordStatus.Complete)
        } else if (startTagHere.isDefined || rootEndHere) status = Some(RecordStatus.Unclosed)
        else { out.add(c); advance(1) }
      } else { out.add(c); advance(1) }
    }
    Some(ScannedRecord(start, recordType, out.result, status.get))
  }
}
