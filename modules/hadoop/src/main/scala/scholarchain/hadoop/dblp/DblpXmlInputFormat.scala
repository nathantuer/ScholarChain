package scholarchain.hadoop.dblp

import java.io.{DataInput, DataOutput, IOException, InputStream}
import java.nio.charset.{Charset, StandardCharsets}

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.compress.CompressionCodecFactory
import org.apache.hadoop.io.{LongWritable, Writable}
import org.apache.hadoop.mapreduce.lib.input.{FileInputFormat, FileSplit}
import org.apache.hadoop.mapreduce.{InputSplit, JobContext, RecordReader, TaskAttemptContext}
import scholarchain.hadoop.common.WritableIo

/** One scanned record as the mapper's input value: element name, status and decoded text. */
class DblpRawRecord extends Writable {
  var recordType: String = ""
  var status: RecordStatus = RecordStatus.Complete
  var text: String = ""

  override def write(out: DataOutput): Unit = {
    WritableIo.writeString(out, recordType)
    out.writeInt(status.code)
    WritableIo.writeString(out, text)
  }

  override def readFields(in: DataInput): Unit = {
    recordType = WritableIo.readString(in)
    status = RecordStatus.fromCode(in.readInt())
    text = WritableIo.readString(in)
  }
}

object DblpXmlInputFormat {

  /** Hadoop configuration key of the per-record byte limit (default [[DefaultMaxRecordBytes]]). */
  val MaxRecordBytesKey = "scholarchain.hadoop.dblp.max-record-bytes"
  val DefaultMaxRecordBytes: Int = 16 * 1024 * 1024

  private val EncodingDecl = "(?s)^\\s*<\\?xml[^>]*?encoding\\s*=\\s*[\"']([A-Za-z0-9._-]+)[\"']".r

  /** Encodings in which the ASCII bytes of tags are single bytes, so the byte scanner is exact. */
  private val Supported = Set("UTF-8", "ISO-8859-1", "US-ASCII")

  /**
   * The file's encoding from its XML declaration (DBLP declares ISO-8859-1), default UTF-8.
   * Encodings outside UTF-8, ISO-8859-1 and US-ASCII are refused (the job fails), because the byte
   * scanner assumes ASCII-compatible single-byte tags.
   */
  def charsetOf(head: Array[Byte]): Charset = {
    val text = new String(head, StandardCharsets.ISO_8859_1)
    val cs = EncodingDecl.findFirstMatchIn(text) match {
      case Some(m) =>
        try Charset.forName(m.group(1))
        catch {
          case e: Exception => throw new IOException(s"unknown XML encoding ${m.group(1)}", e)
        }
      case None => StandardCharsets.UTF_8
    }
    if (!Supported.contains(cs.name()))
      throw new IOException(s"unsupported XML encoding ${cs.name}")
    cs
  }

  /** Opens `file` from byte 0, decompressing when a codec matches its name. */
  def openDecompressed(file: Path, conf: Configuration): InputStream = {
    val fs = file.getFileSystem(conf)
    val raw = fs.open(file)
    Option(new CompressionCodecFactory(conf).getCodec(file)) match {
      case Some(codec) => codec.createInputStream(raw)
      case None => raw
    }
  }

  def readHead(file: Path, conf: Configuration): Array[Byte] = {
    val in = openDecompressed(file, conf)
    try in.readNBytes(512)
    finally in.close()
  }
}

/**
 * Input format of DBLP bulk XML (`dblp.xml`, `dblp.xml.gz`). Uncompressed files are split by size;
 * each split's reader returns the records whose start tag begins inside the split and reads past
 * the split end to finish the last one ([[DblpRecordScanner]]). Compressed files (any Hadoop codec,
 * for example `.gz`) are never split.
 */
class DblpXmlInputFormat extends FileInputFormat[LongWritable, DblpRawRecord] {

  override protected def isSplitable(context: JobContext, file: Path): Boolean =
    new CompressionCodecFactory(context.getConfiguration).getCodec(file) == null

  override def createRecordReader(
      split: InputSplit,
      context: TaskAttemptContext
  ): RecordReader[LongWritable, DblpRawRecord] = new DblpRecordReader
}

/**
 * Record reader of [[DblpXmlInputFormat]]: key = record start byte offset. `recordTypes` and
 * `rootName` configure the scanner (work order HP1: the ORCID reader uses `record:record` and no
 * root); the DBLP values by default.
 */
class DblpRecordReader(
    recordTypes: Vector[(String, Array[Byte])] = DblpRecordTypes.Ascii,
    rootName: Option[Array[Byte]] = Some("dblp".getBytes(StandardCharsets.US_ASCII))
) extends RecordReader[LongWritable, DblpRawRecord] {
  private var scanner: DblpRecordScanner = null
  private var in: InputStream = null
  private var charset: Charset = StandardCharsets.UTF_8
  private var start = 0L
  private var end = 0L
  private var rawIn: org.apache.hadoop.fs.FSDataInputStream = null
  private var compressedLength = 0L
  private val key = new LongWritable()
  private val value = new DblpRawRecord

  override def initialize(split: InputSplit, context: TaskAttemptContext): Unit = {
    val fs = split.asInstanceOf[FileSplit]
    val conf = context.getConfiguration
    val file = fs.getPath
    charset = DblpXmlInputFormat.charsetOf(DblpXmlInputFormat.readHead(file, conf))
    val max = conf.getInt(
      DblpXmlInputFormat.MaxRecordBytesKey,
      DblpXmlInputFormat.DefaultMaxRecordBytes
    )
    val codec = Option(new CompressionCodecFactory(conf).getCodec(file))
    codec match {
      case Some(c) =>
        start = 0L
        end = Long.MaxValue
        val fsys = file.getFileSystem(conf)
        compressedLength = fsys.getFileStatus(file).getLen
        val raw = fsys.open(file)
        rawIn = raw
        in = c.createInputStream(raw)
      case None =>
        start = fs.getStart
        end = fs.getStart + fs.getLength
        val stream = file.getFileSystem(conf).open(file)
        stream.seek(start)
        in = stream
    }
    scanner = new DblpRecordScanner(
      in,
      start,
      end,
      max,
      recordTypes = recordTypes,
      rootName = rootName
    )
  }

  override def nextKeyValue(): Boolean = scanner.next() match {
    case None => false
    case Some(r) =>
      key.set(r.offset)
      value.recordType = r.recordType
      value.status = r.status
      value.text = new String(r.bytes, charset)
      true
  }

  override def getCurrentKey: LongWritable = key
  override def getCurrentValue: DblpRawRecord = value

  /**
   * Uncompressed: decompressed bytes scanned over the split length. Compressed (review R1 NIT-3):
   * compressed bytes consumed (the raw stream's position, which runs ahead of the scanner by at
   * most the codec's buffers) over the file length.
   */
  override def getProgress: Float =
    if (rawIn != null)
      if (compressedLength <= 0) 0f
      else math.min(1f, rawIn.getPos.toFloat / compressedLength.toFloat)
    else if (end == Long.MaxValue || end <= start) 0f
    else math.min(1f, (scanner.position - start).toFloat / (end - start).toFloat)

  override def close(): Unit = if (in != null) in.close()
}
