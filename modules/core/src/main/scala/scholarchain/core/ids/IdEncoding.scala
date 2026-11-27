package scholarchain.core.ids

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.Normalizer

/**
 * The single, unambiguous byte encoding that every hashed ScholarChain stable ID uses (formula
 * family `hash-v1`, see modules/core/CONTRACTS.md section 3). Status: approved by the human
 * 2026-11-07 (D1, CONTRACTS.md section 10 item 1).
 *
 * Encoding of the hash input, in order:
 *   1. the domain tag (for example `scholarchain/ce1`) as a string field;
 *   2. each input in the order fixed by the ID kind.
 *
 * Primitive encodings:
 *   - string field: 4-byte unsigned big-endian length of the UTF-8 bytes, then the UTF-8 bytes of
 *     the NFC-normalized string. No trimming or whitespace folding is applied here; callers reject
 *     or normalize whitespace before calling (CONTRACTS.md section 3.2).
 *   - integer field: the decimal rendering (`Integer.toString`), encoded as a string field.
 *   - optional field: one byte 0x00 for absent, or 0x01 followed by the encoded value.
 *   - list field: 4-byte unsigned big-endian element count, then each element as a string field.
 *
 * Because every field carries its own length and every ID kind has a fixed field order and arity,
 * two different input tuples never produce the same byte string.
 */
object IdEncoding {

  /** One encodable hash input. */
  enum Field {
    case Str(value: String)
    case Num(value: Int)
    case Opt(value: Option[Field])
    case Many(values: Vector[String])
  }

  /** Unicode NFC normalization, applied to every string before encoding. */
  def nfc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC)

  /** NFC-normalized UTF-8 bytes. */
  def utf8(s: String): Array[Byte] = nfc(s).getBytes(StandardCharsets.UTF_8)

  private def writeU32(out: ByteArrayOutputStream, n: Int): Unit = {
    out.write((n >>> 24) & 0xff)
    out.write((n >>> 16) & 0xff)
    out.write((n >>> 8) & 0xff)
    out.write(n & 0xff)
  }

  private def writeStr(out: ByteArrayOutputStream, s: String): Unit = {
    val bytes = utf8(s)
    writeU32(out, bytes.length)
    out.write(bytes, 0, bytes.length)
  }

  private def writeField(out: ByteArrayOutputStream, f: Field): Unit = f match {
    case Field.Str(v) => writeStr(out, v)
    case Field.Num(v) => writeStr(out, Integer.toString(v))
    case Field.Opt(None) => out.write(0x00)
    case Field.Opt(Some(inner)) =>
      out.write(0x01)
      writeField(out, inner)
    case Field.Many(vs) =>
      writeU32(out, vs.size)
      vs.foreach(writeStr(out, _))
  }

  /** The exact bytes that are hashed for a domain tag and its ordered fields. */
  def encode(tag: String, fields: Seq[Field]): Array[Byte] = {
    val out = new ByteArrayOutputStream()
    writeStr(out, tag)
    fields.foreach(writeField(out, _))
    out.toByteArray
  }

  /** Lowercase hexadecimal rendering. */
  def hex(bytes: Array[Byte]): String = {
    val sb = new StringBuilder(bytes.length * 2)
    bytes.foreach(b => sb.append(f"${b & 0xff}%02x"))
    sb.toString
  }

  /** SHA-256 (JDK `MessageDigest`) of the given bytes, as 64 lowercase hex characters. */
  def sha256Hex(bytes: Array[Byte]): String =
    hex(MessageDigest.getInstance("SHA-256").digest(bytes))

  /** SHA-256 of the full `encode(tag, fields)` byte string, as 64 lowercase hex characters. */
  def digest(tag: String, fields: Seq[Field]): String = sha256Hex(encode(tag, fields))

  /** Text hash used by chunk and profile IDs: SHA-256 of the NFC UTF-8 bytes of the text. */
  def textHash(text: String): String = sha256Hex(utf8(text))

  private val HexPattern = "^[0-9a-f]{64}$".r

  /** True when `s` is a 64-character lowercase hex SHA-256 rendering. */
  def isSha256Hex(s: String): Boolean = HexPattern.matches(s)

  /**
   * Locale-independent total order on identifiers: unsigned byte-wise comparison of the UTF-8
   * encodings of the **NFC forms** (CONTRACTS.md section 4). Ordering therefore agrees with
   * hashing, which also encodes NFC: two strings that differ only in Unicode normalization compare
   * equal (so such a pair is a self-pair), and the canonical order of a pair is the order of the
   * forms that are hashed.
   */
  def compareUtf8(a: String, b: String): Int = {
    val x = utf8(a)
    val y = utf8(b)
    val n = math.min(x.length, y.length)
    var i = 0
    while (i < n) {
      val c = Integer.compare(x(i) & 0xff, y(i) & 0xff)
      if (c != 0) return c
      i += 1
    }
    Integer.compare(x.length, y.length)
  }

  /**
   * NFC-normalizes, removes duplicates and sorts by `compareUtf8`. Values that differ only in
   * Unicode normalization are one value (they hash identically).
   */
  def sortedDistinct(values: Iterable[String]): Vector[String] =
    values.toVector.map(nfc).distinct.sortWith((a, b) => compareUtf8(a, b) < 0)
}
