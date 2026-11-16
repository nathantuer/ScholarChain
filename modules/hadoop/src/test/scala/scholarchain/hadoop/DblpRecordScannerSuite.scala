package scholarchain.hadoop

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files

import scholarchain.hadoop.dblp.{
  DblpRecordScanner,
  ProgressGuard,
  RecordStatus,
  ScannedRecord,
  ScannerStalledException
}

/** Record boundaries of the lexical DBLP scanner, independent of Hadoop. */
class DblpRecordScannerSuite extends munit.FunSuite {

  private def scanRange(
      bytes: Array[Byte],
      start: Int,
      end: Long,
      max: Int
  ): Vector[ScannedRecord] = {
    val in = new ByteArrayInputStream(bytes, start, bytes.length - start)
    val s = new DblpRecordScanner(in, start.toLong, end, max)
    Iterator.continually(s.next()).takeWhile(_.isDefined).map(_.get).toVector
  }

  private def scanAll(bytes: Array[Byte], max: Int = 1 << 20): Vector[ScannedRecord] =
    scanRange(bytes, 0, Long.MaxValue, max)

  /** Records from all splits of size `size`, in split order. */
  private def scanSplits(bytes: Array[Byte], size: Int, max: Int = 1 << 20): Vector[ScannedRecord] =
    (0 until bytes.length by size).toVector.flatMap(s =>
      scanRange(bytes, s, math.min(bytes.length.toLong, s.toLong + size), max)
    )

  private def text(r: ScannedRecord): String = new String(r.bytes, StandardCharsets.ISO_8859_1)

  private val doc =
    """<?xml version="1.0" encoding="ISO-8859-1"?>
      |<!DOCTYPE dblp SYSTEM "dblp.dtd">
      |<dblp>
      |<article mdate="2024-01-01" key="a/b/One"><author>X</author><title>T &lt;/article&gt; &lt;www key="z"&gt;</title><booktitle>B</booktitle></article>
      |<www key="homepages/zz/1"><author>Y</author><title>Home Page</title></www  >
      |<data key="d/e/Two"><title>Data</title></data>
      |<book key="b/c/Three"><title>Unclosed
      |<proceedings key="p/q/Four"><title>P</title></proceedings>
      |<mastersthesis key="m/n/Five"><title>Last unclosed
      |</dblp>
      |""".stripMargin.getBytes(StandardCharsets.ISO_8859_1)

  test("a whole document gives every record once, with its status and type") {
    val rs = scanAll(doc)
    assertEquals(
      rs.map(r => (r.recordType, r.status)),
      Vector(
        "article" -> RecordStatus.Complete,
        "www" -> RecordStatus.Complete,
        "data" -> RecordStatus.Complete,
        "book" -> RecordStatus.Unclosed,
        "proceedings" -> RecordStatus.Complete,
        "mastersthesis" -> RecordStatus.Unclosed
      )
    )
    assert(text(rs(0)).endsWith("</article>"), text(rs(0)))
    assert(text(rs(0)).contains("&lt;/article&gt;"), "escaped end tag is text, not a boundary")
    assert(text(rs(0)).contains("<booktitle>"), "<booktitle> is not a <book> start tag")
    assert(text(rs(1)).endsWith("</www  >"), "end tag with whitespace before '>'")
    assert(
      text(rs(3)).startsWith("<book key=\"b/c/Three\">") && !text(rs(3)).contains("<proceedings")
    )
    assert(!text(rs(5)).contains("</dblp>"), "the root end tag ends an unclosed record")
    rs.foreach(r => assertEquals(doc(r.offset.toInt).toChar, '<'))
  }

  test("every split size gives exactly the records of the whole document, once each") {
    val whole = scanAll(doc).map(r => (r.offset, r.recordType, r.status, text(r)))
    (1 to doc.length + 1).foreach { size =>
      val split = scanSplits(doc, size).map(r => (r.offset, r.recordType, r.status, text(r)))
      assertEquals(split, whole, s"split size $size")
    }
  }

  test("a record start exactly at a split boundary belongs to the later split") {
    val whole = scanAll(doc)
    val second = whole(1).offset.toInt
    val first = scanRange(doc, 0, second.toLong, 1 << 20)
    val rest = scanRange(doc, second, doc.length.toLong, 1 << 20)
    assertEquals(first.map(_.offset), Vector(whole(0).offset))
    assertEquals(rest.head.offset, second.toLong)
  }

  test("an oversize record is cut at the limit and the next record is still found") {
    val big = ("<dblp><article key=\"a/b/Big\"><title>" + ("x" * 500) +
      "</title></article><data key=\"d/e/Small\"><title>S</title></data></dblp>")
      .getBytes(StandardCharsets.US_ASCII)
    val rs = scanAll(big, max = 100)
    assertEquals(rs.map(_.status), Vector(RecordStatus.Oversize, RecordStatus.Complete))
    assertEquals(rs(0).bytes.length, 100)
    (1 to big.length).foreach(size =>
      assertEquals(scanSplits(big, size, 100).map(_.offset), rs.map(_.offset), s"size $size")
    )
  }

  // R1 MAJOR-1: an end tag whose whitespace run is longer than the 64 KiB buffer used to spin
  // forever (a read for 0 bytes). R2-NIT-5: a regression is caught by the scanner's own hard bound
  // (ProgressGuard, ScannerStalledException), which throws on the test thread; no timeout thread,
  // Future or subprocess is used, so nothing can be left running.

  private def longEndTag(spaces: Int): Array[Byte] =
    ("<dblp><article key=\"a/b/Ws\"><title>T</title></article" + (" " * spaces) +
      "><data key=\"d/e/After\"><title>S</title></data></dblp>").getBytes(StandardCharsets.US_ASCII)

  test("MAJOR-1: more than 64 KiB of whitespace inside an end tag completes the record") {
    val bytes = longEndTag(70000)
    val rs = scanAll(bytes)
    assertEquals(
      rs.map(r => (r.recordType, r.status)).toVector,
      Vector("article" -> RecordStatus.Complete, "data" -> RecordStatus.Complete)
    )
    assert(text(rs(0)).endsWith(" " * 100 + ">"))
    val articleEnd = new String(bytes, StandardCharsets.US_ASCII).indexOf("><data") + 1
    assertEquals(rs(0).offset + rs(0).bytes.length, articleEnd.toLong)
    assertEquals(rs(1).offset, articleEnd.toLong)
    // every split size that cuts through the whitespace run gives the same records
    Vector(1000, 65536, 65537, 70001).foreach { size =>
      assertEquals(scanSplits(bytes, size).map(_.offset), rs.map(_.offset), s"size $size")
    }
  }

  test("MAJOR-1: an end tag whose whitespace run exceeds the record limit is OVERSIZE") {
    val bytes = longEndTag(200000)
    val rs = scanAll(bytes, max = 100000)
    assertEquals(rs.map(_.status), Vector(RecordStatus.Oversize, RecordStatus.Complete))
    assertEquals(rs(0).bytes.length, 100000)
    assertEquals(rs(1).recordType, "data")
  }

  test("MAJOR-1: a stream that returns 0 bytes for a non-empty read fails instead of spinning") {
    val zero = new java.io.InputStream {
      override def read(): Int = -1
      override def read(b: Array[Byte], off: Int, len: Int): Int = 0
    }
    val s = new DblpRecordScanner(zero, 0L, Long.MaxValue, 1 << 20)
    intercept[java.io.IOException](s.next())
  }

  /**
   * Live threads, other than the caller, executing code of this suite (its stubs and scans). Other
   * suites (the local-runner pipeline) may run the scanner in parallel, so only this suite's own
   * frames are looked for.
   */
  private def threadsInThisSuite(): Vector[String] = {
    import scala.jdk.CollectionConverters.*
    Thread.getAllStackTraces.asScala.toVector.collect {
      case (t, frames)
          if t != Thread.currentThread() && t.isAlive &&
            frames.exists(_.getClassName.startsWith(classOf[DblpRecordScannerSuite].getName)) =>
        t.getName
    }
  }

  test("R2-NIT-5: the hard progress bound stops a deliberately spinning loop on the test thread") {
    val guard = new ProgressGuard(DblpRecordScanner.MaxStalls)
    // a stub with the shape of the MAJOR-1 regression: a loop that never consumes a byte
    val stuckAt = 1234L
    var iterations = 0L
    val started = System.nanoTime()
    val e = intercept[ScannerStalledException] {
      while (true) { guard.step(stuckAt); iterations += 1 }
    }
    val elapsedMs = (System.nanoTime() - started) / 1000000L
    // first step records the position; MaxStalls stalls are allowed; the next one throws
    assertEquals(iterations, DblpRecordScanner.MaxStalls.toLong + 1L)
    assert(e.getMessage.contains("no progress at byte 1234"), e.getMessage)
    assert(elapsedMs < 5000L, s"bound took $elapsedMs ms")
    // nothing keeps running: the loop ran on this thread and ended with the exception
    assertEquals(threadsInThisSuite(), Vector.empty)
    // progress resets the count; reset() forgets the position
    val g = new ProgressGuard(2)
    g.step(1L); g.step(1L); g.step(1L); g.step(2L)
    assertEquals(g.currentStalls, 0)
    g.step(2L); g.reset(); g.step(2L)
    assertEquals(g.currentStalls, 0)
    intercept[IllegalArgumentException](new ProgressGuard(1))
  }

  test("R2-NIT-5: correct scans stay within the bound, also when next() is called after the end") {
    // every fixture shape above (unclosed, oversize, long end tags, root end) scans without a stall
    // exception; a finished scanner keeps answering None at the same position
    val s = new DblpRecordScanner(new ByteArrayInputStream(doc), 0L, Long.MaxValue, 1 << 20)
    val rs = Iterator.continually(s.next()).takeWhile(_.isDefined).toVector
    assertEquals(rs.size, 6)
    (1 to 50).foreach(_ => assertEquals(s.next(), None))
    assertEquals(scanAll(longEndTag(70000)).size, 2)
    assertEquals(scanAll(longEndTag(200000), max = 100000).size, 2)
    assertEquals(threadsInThisSuite(), Vector.empty)
  }

  /** A guard that records every reported position and the largest stall run it saw. */
  private final class RecordingGuard extends ProgressGuard(DblpRecordScanner.MaxStalls) {
    val seen = scala.collection.mutable.ArrayBuffer.empty[Long]
    var maxRun = 0
    override def step(position: Long): Unit = {
      seen += position
      super.step(position)
      maxRun = math.max(maxRun, currentStalls)
    }
  }

  test("R3-MINOR-2: every scanner loop reports to the injected guard; at most one stall in a row") {
    // junk before the record (start-tag search loop), the element name (name loop), body bytes
    // (main loop), the end tag head `</article` (end-tag loop) and a whitespace run inside the end
    // tag (whitespace loop). Only the final `>` is consumed without a loop.
    val text = "junk <article key=\"a/b/C\"><title>T</title></article \n\t >tail"
    val bytes = text.getBytes(StandardCharsets.US_ASCII)
    val g = new RecordingGuard
    val s = new DblpRecordScanner(new ByteArrayInputStream(bytes), 0L, Long.MaxValue, 1 << 20, g)
    val r = s.next().get
    assertEquals(r.status, RecordStatus.Complete)
    val close = text.indexOf('>', text.indexOf("</article"))
    assertEquals(s.position, close + 1L)
    // removing the guard.step call of any loop leaves positions of that loop unreported
    val missing = (0L until close.toLong).filterNot(g.seen.toSet)
    assertEquals(missing, Vector.empty, "positions consumed without a guard step")
    assertEquals(g.seen.toSet.contains(text.indexOf(" \n\t >").toLong + 1), true)
    assert(g.maxRun <= 1, s"stall run ${g.maxRun}")
    // the end of input is guarded too, and the same injected guard is used on the next call
    val before = g.seen.size
    assertEquals(s.next(), None)
    assert(g.seen.size > before)
    assert(g.maxRun <= 1, s"stall run ${g.maxRun}")
  }

  test("the split-stress fixture: all 141 records at their sidecar offsets for many split sizes") {
    val bytes = Files.readAllBytes(TestSupport.sample(TestSupport.SplitStress))
    val sidecar = ujson.read(
      Files.readString(TestSupport.sample(TestSupport.SplitStress + ".provenance.json"))
    )
    val expected = sidecar("expected")("records").arr.toVector.map(r =>
      (r("start").num.toLong, r("end").num.toLong, r("type").str)
    )
    assertEquals(expected.size, 141)
    val whole = scanAll(bytes)
    assertEquals(whole.map(r => (r.offset, r.offset + r.bytes.length, r.recordType)), expected)
    assert(whole.forall(_.status == RecordStatus.Complete))
    Vector(97, 1024, 4096, 16384, 65536).foreach { size =>
      assertEquals(scanSplits(bytes, size).map(_.offset), whole.map(_.offset), s"size $size")
    }
  }

  // ------------------------------------- R16 S2-MINOR-1: the record-name and root parameters

  private def ascii(s: String): Array[Byte] = s.getBytes(StandardCharsets.US_ASCII)

  private def scanWith(
      bytes: Array[Byte],
      types: Vector[(String, Array[Byte])],
      root: Option[Array[Byte]],
      start: Int = 0,
      end: Long = Long.MaxValue
  ): Vector[ScannedRecord] = {
    val in = new ByteArrayInputStream(bytes, start, bytes.length - start)
    val s = new DblpRecordScanner(
      in,
      start.toLong,
      end,
      1 << 20,
      new ProgressGuard(DblpRecordScanner.MaxStalls),
      types,
      root
    )
    Iterator.continually(s.next()).takeWhile(_.isDefined).map(_.get).toVector
  }

  private def splitsWith(
      bytes: Array[Byte],
      size: Int,
      types: Vector[(String, Array[Byte])],
      root: Option[Array[Byte]]
  ): Vector[ScannedRecord] =
    (0 until bytes.length by size).toVector.flatMap(s =>
      scanWith(bytes, types, root, s, math.min(bytes.length.toLong, s.toLong + size))
    )

  /** A 14-byte name (the longest allowed) and a prefixed name, as the ORCID reader uses. */
  private val Name14 = "abcdefghijklmn"
  private val custom: Vector[(String, Array[Byte])] =
    Vector("record:record", Name14).map(t => t -> ascii(t))

  private val customDoc = ascii(
    "<root>\n" +
      "<record:record a=\"1\">x</record:record>\n" +
      s"<$Name14 k=\"2\">y</$Name14 >\n" +
      "<record:recordx>not a start</record:recordx>\n" +
      "<record:record a=\"3\">unclosed before the root end\n" +
      "</root>\n" +
      "<record:record a=\"4\">z</record:record>\n" +
      "<record:record a=\"5\">last, unclosed, no root after it"
  )

  test("R16 S2-MINOR-1: a 14-byte name, a custom root, an unclosed last record with no root") {
    val withRoot = scanWith(customDoc, custom, Some(ascii("root")))
    assertEquals(
      withRoot.map(r => (r.recordType, r.status)),
      Vector(
        "record:record" -> RecordStatus.Complete,
        Name14 -> RecordStatus.Complete,
        "record:record" -> RecordStatus.Unclosed, // ends at </root>
        "record:record" -> RecordStatus.Complete,
        "record:record" -> RecordStatus.Unclosed // end of input
      )
    )
    assert(text(withRoot(2)).endsWith("root end\n"), text(withRoot(2)))
    assert(text(withRoot(4)).endsWith("no root after it"), text(withRoot(4)))
    // `record:recordx` fails the delimiter test: not a record start
    assert(!withRoot.exists(r => text(r).startsWith("<record:recordx")))
    // without a root, </root> is record text: the third record runs to the next record start
    val noRoot = scanWith(customDoc, custom, None)
    assertEquals(noRoot.map(_.offset), withRoot.map(_.offset))
    assertEquals(noRoot(2).status, RecordStatus.Unclosed)
    assert(text(noRoot(2)).endsWith("</root>\n"), text(noRoot(2)))
    assertEquals(noRoot(4).status, RecordStatus.Unclosed)
    // parameter bounds (R16 S2-NIT-2, S2-NIT-3)
    intercept[IllegalArgumentException](
      scanWith(customDoc, Vector("abcdefghijklmno" -> ascii("abcdefghijklmno")), None)
    )
    intercept[IllegalArgumentException](
      scanWith(customDoc, Vector("record:record" -> ascii("other")), None)
    )
    intercept[IllegalArgumentException](scanWith(customDoc, Vector.empty, None))
    // review R17 T3-NIT-3: a non-ASCII name whose US-ASCII bytes (`?`) match is refused
    val nonAscii = "récord"
    intercept[IllegalArgumentException](
      scanWith(customDoc, Vector(nonAscii -> ascii(nonAscii)), None)
    )
    intercept[IllegalArgumentException](scanWith(customDoc, custom, Some(ascii("abcdefghijklmn"))))
    intercept[IllegalArgumentException](scanWith(customDoc, custom, Some(Array.emptyByteArray)))
  }

  test("R16 S2-MINOR-1: every split size of the custom document, with and without a root") {
    Vector(Some(ascii("root")), None).foreach { root =>
      val whole = scanWith(customDoc, custom, root)
      (1 to customDoc.length).foreach { size =>
        val got = splitsWith(customDoc, size, custom, root)
        assertEquals(
          got.map(r => (r.offset, text(r), r.status)),
          whole.map(r => (r.offset, text(r), r.status)),
          s"size $size"
        )
      }
    }
  }

  test("R16 S2-MINOR-1: every split size of the ORCID fixtures yields each record once") {
    val orcid = Vector("record:record" -> ascii("record:record"))
    val p4 = "orcid/phase4"
    // full range on the malformed fixture and the four summaries; every 7th size on the two
    // larger multi-record fixtures (bounded test time; the rule is position-local either way)
    val files = Vector(
      s"$p4/malformed/orcid-records-phase4.synthetic.malformed.xml" -> 1,
      s"$p4/synthetic/018/0000-0000-0001-1018-summary.synthetic.xml" -> 1,
      s"$p4/synthetic/026/0000-0000-0001-1026-summary.synthetic.xml" -> 1,
      s"$p4/synthetic/034/0000-0000-0001-1034-summary.synthetic.xml" -> 1,
      s"$p4/synthetic/042/0000-0000-0001-1042-summary.synthetic.xml" -> 1,
      s"$p4/noncanonical/orcid-records-phase4.synthetic.noncanonical.xml" -> 7,
      s"$p4/external-id-rule/orcid-records-phase4.synthetic.external-id-rule.xml" -> 7
    )
    files.foreach { (f, step) =>
      val bytes = Files.readAllBytes(TestSupport.sample(f))
      val whole = scanWith(bytes, orcid, None)
      assert(whole.nonEmpty, f)
      (1 to bytes.length by step).foreach { size =>
        assertEquals(
          splitsWith(bytes, size, orcid, None).map(_.offset),
          whole.map(_.offset),
          s"$f size $size"
        )
      }
    }
  }
}
