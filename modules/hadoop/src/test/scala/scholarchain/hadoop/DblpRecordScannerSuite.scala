package scholarchain.hadoop

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files

import scholarchain.hadoop.dblp.{DblpRecordScanner, RecordStatus, ScannedRecord}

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
}
