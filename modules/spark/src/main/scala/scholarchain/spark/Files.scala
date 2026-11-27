package scholarchain.spark

import java.io.{ByteArrayOutputStream, InputStream}
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{FileSystem, Path}

import scholarchain.core.layout.RunCompletion
import scholarchain.core.model.RunCompleteFile

/**
 * Driver-side file helpers on the Hadoop FileSystem API, so the same code reads `file://`,
 * `hdfs://` and `s3a://` roots. Every listing is of one run folder (bounded by the run's file
 * count, not by data size); file contents are streamed, never held whole except marker-sized files.
 */
object Files {

  def fs(uri: String, conf: Configuration): FileSystem = FileSystem.get(new URI(uri), conf)

  def path(uri: String): Path = new Path(new URI(uri))

  def exists(uri: String, conf: Configuration): Boolean = fs(uri, conf).exists(path(uri))

  def isDirectory(uri: String, conf: Configuration): Boolean = {
    val p = path(uri)
    val f = fs(uri, conf)
    f.exists(p) && f.getFileStatus(p).isDirectory
  }

  /** Names of the regular files directly in a folder (sorted). */
  def fileNames(dirUri: String, conf: Configuration): Vector[String] = {
    val f = fs(dirUri, conf)
    f.listStatus(path(dirUri)).toVector.filter(_.isFile).map(_.getPath.getName).sorted
  }

  /** Reads a small text file (a manifest or a marker) as UTF-8. */
  def readText(uri: String, conf: Configuration): String = {
    val in = fs(uri, conf).open(path(uri))
    try new String(in.readAllBytes(), StandardCharsets.UTF_8)
    finally in.close()
  }

  /**
   * Reads an operator-supplied text file as UTF-8 only if it holds at most `maxBytes` bytes (review
   * R-P11-1A F3). The size is checked from the file status before any byte is read, and the read
   * itself stops as soon as more than `maxBytes` bytes have arrived (at most one 64 KiB buffer
   * beyond the limit), so a file that grows after the check is also refused without being held
   * whole. Left with the reason when the file is too large.
   */
  def readTextBounded(uri: String, maxBytes: Long, conf: Configuration): Either[String, String] = {
    require(maxBytes >= 0 && maxBytes < Int.MaxValue, s"maxBytes out of range: $maxBytes")
    val f = fs(uri, conf)
    val p = path(uri)
    val len = f.getFileStatus(p).getLen
    if (len > maxBytes) Left(s"$len bytes exceed the limit of $maxBytes bytes")
    else {
      val in = f.open(p)
      try {
        val out = new ByteArrayOutputStream()
        val buf = new Array[Byte](64 * 1024)
        var total = 0L
        var n = in.read(buf)
        while (n >= 0 && total <= maxBytes) {
          if (n > 0) {
            out.write(buf, 0, n)
            total += n
          }
          if (total <= maxBytes) n = in.read(buf)
        }
        if (total > maxBytes) Left(s"more than $maxBytes bytes were read (the limit)")
        else Right(new String(out.toByteArray, StandardCharsets.UTF_8))
      } finally in.close()
    }
  }

  /** Writes a small text file as UTF-8, replacing any file at the path. */
  def writeText(uri: String, text: String, conf: Configuration): Unit = {
    val out = fs(uri, conf).create(path(uri), true)
    try out.write(text.getBytes(StandardCharsets.UTF_8))
    finally out.close()
  }

  /**
   * Every regular file under `baseUri` (recursively), as paths relative to it with `/` separators,
   * sorted.
   */
  def listRecursive(baseUri: String, conf: Configuration): Vector[String] = {
    val f = fs(baseUri, conf)
    val base = f.makeQualified(path(baseUri)).toUri.getPath.stripSuffix("/")
    val it = f.listFiles(path(baseUri), true)
    val b = Vector.newBuilder[String]
    while (it.hasNext) {
      val p = it.next().getPath.toUri.getPath
      b += p.stripPrefix(base).stripPrefix("/")
    }
    b.result().sorted
  }

  private def hex(bytes: Array[Byte]): String = bytes.map(b => f"${b & 0xff}%02x").mkString

  private def drain(in: InputStream, sink: Array[Byte] => Int => Unit): Unit = {
    val buf = new Array[Byte](64 * 1024)
    var n = in.read(buf)
    while (n >= 0) {
      if (n > 0) sink(buf)(n)
      n = in.read(buf)
    }
  }

  /**
   * One marker entry (CONTRACTS.md section 6.4): size, SHA-256, and, for a JSON Lines file, its
   * line count after decompression (`RunCompletion.countLines`, applied to the whole decompressed
   * content; the content is streamed in chunks and only the line-feed count and last byte kept).
   */
  def measure(baseUri: String, relPath: String, conf: Configuration): RunCompleteFile = {
    val uri = baseUri.stripSuffix("/") + "/" + relPath
    val f = fs(uri, conf)
    val p = path(uri)
    val bytes = f.getFileStatus(p).getLen
    val md = MessageDigest.getInstance("SHA-256")
    val in = f.open(p)
    try drain(in, buf => n => md.update(buf, 0, n))
    finally in.close()
    val records =
      if (!RunCompletion.isJsonLines(relPath)) None
      else Some(countLines(f.open(p), relPath.endsWith(".gz")))
    RunCompleteFile(relPath, bytes, hex(md.digest()), records)
  }

  /**
   * `RunCompletion.countLines` over a stream (review R-S1 F2): the count of `\n`, plus 1 when the
   * content is non-empty and its last byte is not `\n`. Equal to `RunCompletion.countLines` on the
   * whole decompressed content (tested against it, including a final byte >= 0x80 and no trailing
   * `\n`). The content is streamed in 64 KiB chunks, so memory does not grow with the file; only
   * the line-feed count, the last byte (kept as a `Byte`) and a non-empty flag are kept.
   */
  private[spark] def countLinesStream(in: InputStream): Long = {
    var lines = 0L
    var nonEmpty = false
    var last: Byte = 0
    drain(
      in,
      buf =>
        n => {
          var i = 0
          while (i < n) {
            if (buf(i) == '\n'.toByte) lines += 1
            i += 1
          }
          nonEmpty = true
          last = buf(n - 1)
        }
    )
    if (nonEmpty && last != '\n'.toByte) lines + 1 else lines
  }

  private def countLines(raw: InputStream, gz: Boolean): Long = {
    val in = if (gz) new GZIPInputStream(raw) else raw
    try countLinesStream(in)
    finally in.close()
  }

  /**
   * Renames every regular file directly in `dirUri` whose name ends in `fromSuffix` so that it ends
   * in `toSuffix` instead (a listing of one output folder: bounded by its partition count).
   */
  def renameSuffix(
      dirUri: String,
      fromSuffix: String,
      toSuffix: String,
      conf: Configuration
  ): Unit = {
    val f = fs(dirUri, conf)
    fileNames(dirUri, conf).filter(_.endsWith(fromSuffix)).foreach { name =>
      val target = name.stripSuffix(fromSuffix) + toSuffix
      val dir = path(dirUri)
      if (!f.rename(new Path(dir, name), new Path(dir, target)))
        throw new IllegalStateException(s"could not rename $dirUri/$name to $target")
    }
  }

  /**
   * Best-effort recursive removal; returns an error message when the folder could not be removed.
   */
  def removeQuietly(uri: String, conf: Configuration): Option[String] =
    try {
      val f = fs(uri, conf)
      val p = path(uri)
      if (!f.exists(p) || f.delete(p, true)) None else Some(s"could not remove $uri")
    } catch {
      case scala.util.control.NonFatal(e) =>
        Some(s"could not remove $uri: ${e.getClass.getSimpleName}: ${e.getMessage}")
    }

  /** The decompressed bytes of a small gzip file (test and diagnostics helper). */
  def gunzip(bytes: Array[Byte]): Array[Byte] = {
    val in = new GZIPInputStream(new java.io.ByteArrayInputStream(bytes))
    val out = new ByteArrayOutputStream()
    try drain(in, buf => n => out.write(buf, 0, n))
    finally in.close()
    out.toByteArray
  }
}
