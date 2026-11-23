package scholarchain.spark

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets

import scholarchain.core.layout.RunCompletion

/**
 * Review R-S1 F2: the streaming line count of `Files` equals core `RunCompletion.countLines`, the
 * single definition (CONTRACTS.md section 6.4), including a final byte >= 0x80 with no trailing
 * line feed and content longer than one 64 KiB read chunk.
 */
class FilesSuite extends munit.FunSuite {

  private def streamed(bytes: Array[Byte]): Long =
    Files.countLinesStream(new ByteArrayInputStream(bytes))

  private def utf8(s: String): Array[Byte] = s.getBytes(StandardCharsets.UTF_8)

  private val cases: Vector[(String, Array[Byte], Long)] = Vector(
    ("empty", Array.emptyByteArray, 0L),
    ("one line feed", utf8("\n"), 1L),
    ("one line, no line feed", utf8("a"), 1L),
    ("one line", utf8("a\n"), 1L),
    ("two lines, no final line feed", utf8("a\nb"), 2L),
    ("final byte 0xA9 (UTF-8 e-acute), no line feed", utf8("a\nRené"), 2L),
    ("final byte 0xFF, no line feed", Array[Byte]('a'.toByte, '\n'.toByte, 0xff.toByte), 2L),
    ("final byte 0x80 after a line", Array[Byte]('x'.toByte, '\n'.toByte, 0x80.toByte), 2L),
    (
      "70000 bytes ending in 0xC3 0xA9, no line feed",
      Array.fill[Byte](69998)('z'.toByte) ++ Array[Byte](0xc3.toByte, 0xa9.toByte),
      1L
    ),
    ("exactly one chunk of line feeds", Array.fill[Byte](64 * 1024)('\n'.toByte), 65536L)
  )

  cases.foreach { (name, bytes, expected) =>
    test(s"countLinesStream equals RunCompletion.countLines: $name") {
      assertEquals(RunCompletion.countLines(bytes), expected)
      assertEquals(streamed(bytes), expected)
    }
  }
}
