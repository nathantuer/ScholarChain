package scholarchain.core.ids

import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.charset.StandardCharsets
import scala.util.Try

import scholarchain.core.model.{RunInput, SourceType}

/**
 * The content of `WorkRecord.abstractTextRef` (CONTRACTS.md section 5.4; Phase 4 proposal, P4-5).
 *
 * An abstract reference points to the abstract field of the **actual input source record that the
 * run read**. It is never the abstract text. It is set only when that input record carries an
 * abstract, and is null otherwise. Form (version `abstract-ref-v1`):
 *
 * {{{
 * <input URI>#abstract-ref-v1;source=<SOURCE wire>;record=<pct(normalized source record ID)>;field=<pct(field path)>
 * }}}
 *
 *   - `<input URI>`: the absolute URI of the input file the run read (for example the raw-zone
 *     object or local sample file), without a fragment; it must be one of the run's
 *     `RunManifest.inputs` URIs or lie under one of them ([[inputError]]).
 *   - `source`: the dataset source of the record (never `SCHOLARCHAIN`).
 *   - `record`: the record's source record ID in the section 2.1 normal form; it locates the record
 *     inside the input.
 *   - `field`: the path of the abstract field inside that record, as the source names it (for
 *     example `abstract` for Crossref or `abstract_inverted_index` for OpenAlex): the source's
 *     field names joined with `.`, with no leading `/` (CONTRACTS.md section 5.4).
 *   - `pct`: percent-encoding of the UTF-8 bytes, keeping only `A-Z a-z 0-9 - . _ ~` and writing
 *     every other byte as `%XX` with upper-case hex. The encoding is canonical: a stored value must
 *     re-encode to itself.
 *
 * A reference implies nothing beyond the input actually read: no raw archive is claimed. Permission
 * to **use** the abstract follows the source license recorded in the dataset manifest (Crossref
 * abstracts, for example, may be under publisher or author copyright).
 */
object AbstractRefs {

  val Version: String = "abstract-ref-v1"

  private def isUnreserved(b: Int): Boolean =
    (b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z') || (b >= '0' && b <= '9') ||
      b == '-' || b == '.' || b == '_' || b == '~'

  /** Canonical percent-encoding of the UTF-8 bytes of `s`. */
  def pct(s: String): String = {
    val sb = new StringBuilder
    s.getBytes(StandardCharsets.UTF_8).foreach { byte =>
      val b = byte & 0xff
      if (isUnreserved(b)) sb.append(b.toChar) else sb.append(f"%%$b%02X")
    }
    sb.toString
  }

  private val HexPair = "^[0-9A-Fa-f]{2}$".r

  /** Decodes [[pct]]; rejects malformed escapes and invalid UTF-8. */
  def unpct(s: String): Either[String, String] = {
    val out = new ByteArrayOutputStream()
    var i = 0
    var error: Option[String] = None
    while (i < s.length && error.isEmpty) {
      val c = s.charAt(i)
      if (c == '%') {
        val hex = s.substring(i + 1, math.min(i + 3, s.length))
        if (HexPair.matches(hex)) { out.write(Integer.parseInt(hex, 16)); i += 3 }
        else error = Some(s"malformed percent escape at index $i in '$s'")
      } else if (c < 0x80) { out.write(c.toInt); i += 1 }
      else error = Some(s"non-ASCII character in percent-encoded value '$s'")
    }
    error.toLeft(()).flatMap { _ =>
      val decoder = StandardCharsets.UTF_8
        .newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
      Try(decoder.decode(java.nio.ByteBuffer.wrap(out.toByteArray)).toString).toOption
        .toRight(s"percent-encoded value '$s' is not valid UTF-8")
    }
  }

  /** A parsed abstract reference. */
  final case class AbstractRef(
      inputUri: String,
      source: SourceType,
      sourceRecordId: String,
      fieldPath: String
  )

  private val EncodedDot = "(?i)%2e".r
  private val EncodedSeparator = "(?i)%2f|%5c".r

  /**
   * Why the URI's path contains a dot segment or an encoded path separator, or None (review A m2).
   * The part after the scheme and before any `?` or `#` is split on `/`; a segment that equals `.`
   * or `..` after decoding `%2E`/`%2e` (so `%2E`, `.%2e`, `%2E%2E` count too) is rejected, and so
   * is any `%2F`, `%2f`, `%5C` or `%5c` (an encoded `/` or `\`, which a lenient decoder could turn
   * into a separator, for example `..%2Fetc`). URIs are never normalized: a reference must name its
   * input by the same plain path the run manifest lists.
   */
  def dotSegmentError(uri: String): Option[String] = {
    val afterScheme = uri.indexOf(':') match {
      case -1 => uri
      case i => uri.substring(i + 1)
    }
    val end = Vector(afterScheme.indexOf('?'), afterScheme.indexOf('#')).filter(_ >= 0)
    val hierarchical = if (end.isEmpty) afterScheme else afterScheme.substring(0, end.min)
    if (EncodedSeparator.findFirstIn(hierarchical).isDefined)
      Some(s"URI '$uri' contains an encoded path separator (%2F or %5C)")
    else if (
      hierarchical
        .split("/", -1)
        .exists(seg => Set(".", "..").contains(EncodedDot.replaceAllIn(seg, ".")))
    )
      Some(s"URI '$uri' contains a '.' or '..' path segment (also when percent-encoded)")
    else None
  }

  private def inputUriError(uri: String): Option[String] =
    if (uri.isEmpty || uri != uri.strip() || uri.exists(Character.isWhitespace))
      Some(s"input URI '$uri' must be non-empty and contain no whitespace")
    else
      Try(new URI(uri)).toOption match {
        case None => Some(s"input URI '$uri' is not a URI")
        case Some(u) if !u.isAbsolute => Some(s"input URI '$uri' must be absolute")
        case Some(u) if u.getRawFragment != null => Some(s"input URI '$uri' must have no fragment")
        case Some(_) => dotSegmentError(uri).map(m => s"input $m")
      }

  /** Renders the reference of one abstract field of one input record. */
  def render(
      inputUri: String,
      source: SourceType,
      sourceRecordId: String,
      fieldPath: String
  ): Either[String, String] =
    for {
      _ <- inputUriError(inputUri).toLeft(())
      _ <-
        if (source == SourceType.ScholarChain)
          Left("an abstract reference names a dataset source record, not SCHOLARCHAIN")
        else Right(())
      _ <- SourceRecordIds.check(source, sourceRecordId).toLeft(())
      _ <-
        if (fieldPath.isEmpty || fieldPath != fieldPath.strip())
          Left("field path must be non-empty without surrounding whitespace")
        else if (fieldPath.startsWith("/"))
          Left(
            s"field path '$fieldPath' must be the source's field names joined with '.', " +
              "without a leading '/' (for example abstract_inverted_index)"
          )
        else Right(())
    } yield s"$inputUri#$Version;source=${source.wire};record=${pct(sourceRecordId)};" +
      s"field=${pct(fieldPath)}"

  private val Fragment = "^abstract-ref-v1;source=([A-Z_]+);record=([^;]+);field=([^;]+)$".r

  /** Parses and validates the syntax of a stored reference. */
  def parse(ref: String): Either[String, AbstractRef] = ref.indexOf('#') match {
    case -1 => Left(s"abstract reference '$ref' has no '#$Version;…' fragment")
    case i =>
      val base = ref.substring(0, i)
      ref.substring(i + 1) match {
        case Fragment(src, rec, field) =>
          for {
            _ <- inputUriError(base).toLeft(())
            source <- SourceType.fromWire(src).toRight(s"unknown source '$src' in '$ref'")
            r <- unpct(rec)
            f <- unpct(field)
            built <- render(base, source, r, f)
            _ <-
              if (built == ref) Right(())
              else Left(s"abstract reference '$ref' is not in canonical form (expected '$built')")
          } yield AbstractRef(base, source, r, f)
        case other =>
          Left(
            s"abstract reference fragment '$other' must be " +
              s"$Version;source=<SOURCE>;record=<pct>;field=<pct>"
          )
      }
  }

  /** Why `ref` cannot be the abstract reference of the work record (source, record ID), or None. */
  def recordError(ref: String, source: SourceType, sourceRecordId: String): Option[String] =
    parse(ref) match {
      case Left(m) => Some(m)
      case Right(r) if r.source != source || r.sourceRecordId != sourceRecordId =>
        Some(
          s"abstract reference names ${r.source.wire} record '${r.sourceRecordId}', but the work " +
            s"is ${source.wire} record '$sourceRecordId'"
        )
      case Right(_) => None
    }

  /**
   * Why the reference's input URI is not an input of the run, or None: it must equal one of the
   * run's input URIs, or lie under one of them (`<input>/…`). Neither the reference's input URI
   * ([[parse]]) nor a run input URI may contain a `.` or `..` segment or an encoded separator
   * ([[dotSegmentError]]); a run input that does is never matched, so `file:///in/../etc/x` is not
   * under `file:///in` and nothing is under `file:///in/..`.
   */
  def inputError(ref: String, inputs: Vector[RunInput]): Option[String] =
    parse(ref) match {
      case Left(m) => Some(m)
      case Right(r) =>
        val under = inputs.exists { in =>
          val u = in.uri.stripSuffix("/")
          dotSegmentError(in.uri).isEmpty &&
          (r.inputUri == in.uri || r.inputUri == u || r.inputUri.startsWith(u + "/"))
        }
        if (under) None
        else Some(s"abstract reference input '${r.inputUri}' is not an input of the run")
    }
}
