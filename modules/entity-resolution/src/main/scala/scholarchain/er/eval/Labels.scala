package scholarchain.er.eval

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.time.LocalDate

import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

import scholarchain.er.review.{Csv, QueueRun}

/** One human label, as read (never written) by the evaluation (ER.md section 16.1). */
final case class Label(
    itemId: String,
    label: String,
    labelerInitials: String,
    labelDate: String,
    note: String,
    file: String,
    line: Int
)

/**
 * The labels of one labels directory. `blankRows` counts template rows whose label, initials and
 * date are all blank (not yet labeled); they are not labels. `files` holds the sha256 of every
 * label CSV that was read, by file name. `manifestChecked` is true when the label manifest was
 * present and every hash matched; the runner requires it for FULL and PARTIAL (H20 Q3).
 */
final case class LabelSet(
    labels: Vector[Label],
    blankRows: Int,
    files: Vector[(String, String)],
    manifestChecked: Boolean
)

/**
 * The label reader (work order ER-E2a item 1). It only lists and reads: it never creates, writes,
 * moves or deletes anything in the labels directory. Every `*.csv` file directly in the directory
 * is a label file; other files are ignored, except the label manifest [[ManifestFile]]. The reader
 * reports whether the manifest was present and matched; `EvaluateRun` refuses every FULL and
 * PARTIAL report without a valid one (H19 Q3, H20 Q3).
 */
object Labels {
  val Header: Vector[String] = QueueRun.TemplateHeader
  val Values: Vector[String] = Vector("MATCH", "NON_MATCH", "UNSURE")

  /**
   * The required freeze manifest (H20 Q3; format approved (H24 A7)), written by the human:
   * `{"files": {"<name>.csv": "<sha256>"}}`.
   */
  val ManifestFile: String = "labels-manifest.json"

  private val DatePattern = "^[0-9]{4}-[0-9]{2}-[0-9]{2}$".r
  private val Bom: Char = 0xfeff.toChar

  def sha256Hex(bytes: Array[Byte]): String =
    java.security.MessageDigest
      .getInstance("SHA-256")
      .digest(bytes)
      .map(b => f"${b & 0xff}%02x")
      .mkString

  private def validDate(s: String): Boolean =
    DatePattern.matches(s) && Try(LocalDate.parse(s)).isSuccess

  /** Parses one label file's text; `name` is used in messages only. */
  def parseFile(name: String, text: String): Either[String, (Vector[Label], Int)] =
    Try(Csv.parse(text.stripPrefix(Bom.toString))).toEither.left
      .map(e => s"label file $name: ${e.getMessage}")
      .flatMap { rows =>
        if (rows.isEmpty) Left(s"label file $name: no header")
        else if (rows.head != Header)
          Left(s"label file $name: header must be ${Header.mkString(",")}")
        else {
          val body = rows.tail.zipWithIndex.map((r, i) => (r, i + 2))
          val errors = Vector.newBuilder[String]
          val labels = Vector.newBuilder[Label]
          var blank = 0
          body.foreach { case (r, line) =>
            val Vector(id, label, initials, date, note) = r: @unchecked
            val where = s"label file $name line $line"
            if (id.strip().isEmpty) errors += s"$where: empty itemId"
            else if (label.isEmpty && initials.isEmpty && date.isEmpty && note.isEmpty) blank += 1
            else if (!Values.contains(label))
              errors += s"$where: label must be one of ${Values.mkString(", ")}"
            else if (initials.strip().isEmpty) errors += s"$where: empty labelerInitials"
            else if (!validDate(date)) errors += s"$where: labelDate must be a valid YYYY-MM-DD"
            else if (label == "UNSURE" && note.strip().isEmpty)
              errors += s"$where: UNSURE needs a note (LABELING.md section 5)"
            else labels += Label(id, label, initials, date, note, name, line)
          }
          val es = errors.result()
          if (es.nonEmpty) Left(es.take(5).mkString("; "))
          else Right((labels.result(), blank))
        }
      }

  private def checkManifest(dir: Path, files: Vector[(String, String)]): Either[String, Boolean] = {
    val m = dir.resolve(ManifestFile)
    if (!Files.exists(m)) Right(false)
    else
      Try(ujson.read(Files.readString(m, StandardCharsets.UTF_8))("files").obj.toMap).toEither.left
        .map(_ => s"label manifest $ManifestFile is unreadable")
        .flatMap { listed =>
          val have = files.toMap
          val bad = (listed.keySet ++ have.keySet).toVector.sorted.filter { f =>
            !listed.get(f).flatMap(v => Try(v.str).toOption).exists(have.get(f).contains)
          }
          if (bad.isEmpty) Right(true)
          else
            Left(s"label manifest mismatch (frozen labels changed): ${bad.take(5).mkString(", ")}")
        }
  }

  /**
   * Reads every label file of `dir`, read-only. Refused (Left): a missing directory, an unreadable
   * file, a header other than [[Header]], a label outside [[Values]], an invalid date, empty
   * initials, an UNSURE without a note, a duplicate item ID (across files), and a label manifest
   * that is unreadable or does not match the files exactly.
   */
  def read(dir: Path): Either[String, LabelSet] =
    if (!Files.isDirectory(dir)) Left(s"labels directory not found: $dir")
    else
      Try(
        Using
          .resource(Files.list(dir))(_.iterator().asScala.toVector)
          .filter(p => p.getFileName.toString.endsWith(".csv") && Files.isRegularFile(p))
          .sortBy(_.getFileName.toString)
          .map(p => p.getFileName.toString -> Files.readAllBytes(p))
      ).toEither.left
        .map(e => s"cannot read the labels directory: ${e.getClass.getSimpleName}")
        .flatMap { raw =>
          val files = raw.map((n, b) => n -> sha256Hex(b))
          for {
            checked <- checkManifest(dir, files)
            parsed <- raw.foldLeft(
              Right(Vector.empty): Either[String, Vector[(Vector[Label], Int)]]
            ) { case (acc, (n, b)) =>
              acc.flatMap(v => parseFile(n, new String(b, StandardCharsets.UTF_8)).map(v :+ _))
            }
            labels = parsed.flatMap(_._1)
            dup = labels
              .groupBy(_.itemId)
              .collect { case (k, v) if v.size > 1 => k }
              .toVector
              .sorted
            _ <- Either.cond(
              dup.isEmpty,
              (),
              s"duplicate label item IDs: ${dup.take(5).mkString(", ")}"
            )
          } yield LabelSet(labels, parsed.map(_._2).sum, files, checked)
        }
}
