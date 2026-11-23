package scholarchain.storage.graph

import java.nio.ByteBuffer
import java.nio.charset.{CharacterCodingException, CodingErrorAction, StandardCharsets}

import scala.collection.mutable

import scholarchain.core.ids.{IdEncoding, IdKind, Pairs, StableIds}
import scholarchain.core.model.{LoadFile, LoadManifest, LoadTarget, TimeWindow}
import scholarchain.storage.load.RejectedRecord
import scholarchain.storage.uri.S3Uri

/** RFC 4180 parsing (`\n` or `\r\n` line ends, quoted fields with doubled quotes `[V3]`). */
object Rfc4180 {

  /**
   * Rows of `text`. A final line break is optional; every other line, including an empty one, is a
   * row. An unterminated quoted field, or a quote inside an unquoted field, is `Left`.
   */
  def parse(text: String): Either[String, Vector[Vector[String]]] = {
    val rows = Vector.newBuilder[Vector[String]]
    var row = Vector.newBuilder[String]
    val field = new StringBuilder
    var inQuotes = false
    var quotedField = false
    var afterQuote = false
    var i = 0
    var error: Option[String] = None
    def endField(): Unit = {
      row += field.toString; field.clear(); quotedField = false; afterQuote = false
    }
    def endRow(): Unit = { endField(); rows += row.result(); row = Vector.newBuilder[String] }
    while (i < text.length && error.isEmpty) {
      val c = text.charAt(i)
      if (inQuotes) {
        if (c == '"' && i + 1 < text.length && text.charAt(i + 1) == '"') {
          field += '"'; i += 1
        } else if (c == '"') { inQuotes = false; afterQuote = true }
        else field += c
      } else
        c match {
          case '"' if field.isEmpty && !quotedField => inQuotes = true; quotedField = true
          case '"' => error = Some(s"a quote inside an unquoted field at character $i")
          case ',' => endField()
          case '\r' if i + 1 < text.length && text.charAt(i + 1) == '\n' => ()
          case '\n' => endRow()
          case _ if afterQuote => error = Some(s"text after a closing quote at character $i")
          case other => field += other
        }
      i += 1
    }
    if (error.isEmpty && inQuotes) error = Some("an unterminated quoted field")
    error match {
      case Some(e) => Left(e)
      case None =>
        if (field.nonEmpty || quotedField || afterQuote) endRow()
        else {
          val pending = row.result()
          if (pending.nonEmpty) { row = Vector.newBuilder[String]; row ++= pending; endRow() }
        }
        Right(rows.result())
    }
  }
}

/** One downloaded manifest file: its position in the manifest, its entry and its bytes. */
final case class CsvFile(index: Int, file: LoadFile, bytes: Array[Byte])

/**
 * Result of [[NeptuneCsvValidator.validate]]. `elementCounts` are data rows per `~label` of the
 * files that parsed; `counters` are `filesChecked`, `rowsChecked`, `rejectedRecords`.
 */
final case class CsvValidation(
    rejected: Vector[RejectedRecord],
    elementCounts: Map[String, Long],
    counters: Map[String, Long]
) {
  def ok: Boolean = rejected.isEmpty
}

/**
 * `NeptuneCsvValidator` (STORAGE.md section 3.7): checks every Neptune CSV file of a `NEPTUNE` load
 * manifest before any load request. Any rejection fails the target (no partial graph). Reason
 * codes, each a [[RejectedRecord]] with the record's `~id` (or the file path for a file-level
 * failure):
 *
 *   - file level: `UNKNOWN_FILE_SET`, `FILE_NOT_DOWNLOADED`, `SIZE_MISMATCH`, `HASH_MISMATCH`,
 *     `BOM_PRESENT`, `INVALID_UTF8`, `CSV_MALFORMED`, `EMPTY_FILE`, `HEADER_MISMATCH`,
 *     `ROW_COUNT_MISMATCH`;
 *   - row level: `COLUMN_COUNT_MISMATCH`, `LABEL_MISMATCH`, `INVALID_ID`, `DUPLICATE_ID`,
 *     `INVALID_TYPED_VALUE`, `RUN_ID_MISMATCH`, `POLICY_VERSION_MISMATCH`, `EDGE_ENDPOINT_MISSING`,
 *     `EDGE_ENDPOINT_WRONG_LABEL`;
 *   - `COAUTHORED_WITH`: `NON_CANONICAL_PAIR`, `INVALID_COAUTHOR_EDGE_ID`, `INVALID_WINDOW_LABEL`,
 *     `INVALID_COAUTHOR_COUNTS`, `SUPPORTING_WORKS_INVALID`, `SUPPORTING_WORKS_ABOVE_COUNT`,
 *     `SUPPORTING_WORKS_REF_MISSING`, `SUPPORTING_WORKS_REF_INVALID`, `COAUTHOR_EVIDENCE_MISSING`.
 *
 * Details name IDs, columns and counts, never other record text. `~id` values are compared byte for
 * byte and never rewritten (gate item 2).
 */
object NeptuneCsvValidator {

  private val TypedColumn = "^[A-Za-z]+:(Int|Long|Double)(\\(single\\))?$".r
  private val IntPattern = "^-?[0-9]+$".r
  private val DoublePattern = "^-?[0-9]+(\\.[0-9]+)?([eE][-+]?[0-9]+)?$".r

  private final case class Row(
      file: CsvFile,
      set: NeptuneFileSet,
      cells: Map[String, String]
  ) {
    def id: String = cells.getOrElse("~id", "")
  }

  private def decode(bytes: Array[Byte]): Either[String, String] =
    try
      Right(
        StandardCharsets.UTF_8
          .newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(bytes))
          .toString
      )
    catch { case e: CharacterCodingException => Left(e.getClass.getSimpleName) }

  /**
   * Validates `files` (every file of `manifest`, downloaded) against the manifest and, for
   * `supportingWorksRef`, the run's `S3` load manifest.
   */
  def validate(
      manifest: LoadManifest,
      files: Vector[CsvFile],
      s3Manifest: Option[LoadManifest],
      loadRunId: String
  ): CsvValidation = {
    val rejected = Vector.newBuilder[RejectedRecord]
    def reject(f: LoadFile, recordId: String, reason: String, detail: String): Unit =
      rejected += RejectedRecord(
        LoadTarget.Neptune,
        None,
        if (recordId.isEmpty) f.path else recordId,
        reason,
        detail,
        f.path,
        f.sha256,
        manifest.runId,
        loadRunId
      )

    // Pass 1: every file to rows.
    val rows = Vector.newBuilder[Row]
    val byIndex = files.map(f => f.index -> f).toMap
    manifest.files.zipWithIndex.foreach { (entry, index) =>
      NeptuneFileSets.of(entry.path) match {
        case None =>
          reject(entry, "", "UNKNOWN_FILE_SET", "the path is not in a loaded Neptune CSV file set")
        case Some(set) =>
          byIndex.get(index) match {
            case None => reject(entry, "", "FILE_NOT_DOWNLOADED", s"file $index was not read")
            case Some(cf) => rows ++= fileRows(cf, set, reject)
          }
      }
    }
    val all = rows.result()

    // Pass 2: IDs, duplicates, run and policy, typed values.
    val vertexLabel = mutable.Map.empty[String, String]
    val seenEdges = mutable.Set.empty[String]
    all.foreach { r =>
      val f = r.file.file
      if (r.cells.getOrElse("~label", "") != r.set.label)
        reject(f, r.id, "LABEL_MISMATCH", s"~label is not ${r.set.label}")
      if (!NeptuneFileSets.validId(r.set.idKinds, r.id))
        reject(f, r.id, "INVALID_ID", s"~id is not a valid ${r.set.label} stable ID")
      else if (r.set.vertex) {
        if (vertexLabel.contains(r.id)) reject(f, r.id, "DUPLICATE_ID", "vertex ~id repeats")
        else vertexLabel(r.id) = r.set.label
      } else if (!seenEdges.add(r.id)) reject(f, r.id, "DUPLICATE_ID", "edge ~id repeats")
      if (r.cells.getOrElse("runId", "") != manifest.runId)
        reject(f, r.id, "RUN_ID_MISMATCH", s"runId is not the manifest run ${manifest.runId}")
      if (r.cells.getOrElse("policyVersion", "") != manifest.policyVersion)
        reject(
          f,
          r.id,
          "POLICY_VERSION_MISMATCH",
          s"policyVersion is not ${manifest.policyVersion}"
        )
      r.set.header.foreach {
        case col @ TypedColumn(tpe, _) =>
          val key = col.takeWhile(_ != ':')
          val v = r.cells.getOrElse(key, "")
          val ok = v.isEmpty || (tpe match {
            case "Double" => DoublePattern.matches(v)
            case "Int" => IntPattern.matches(v) && v.toIntOption.isDefined
            case _ => IntPattern.matches(v) && v.toLongOption.isDefined
          })
          if (!ok) reject(f, r.id, "INVALID_TYPED_VALUE", s"column $col is not a $tpe")
        case _ => ()
      }
    }

    // Pass 3: endpoints and evidence.
    val edges = all.filterNot(_.set.vertex)
    val authored: Set[(String, String)] = edges
      .filter(_.set.label == NeptuneFileSets.Authored.label)
      .map(e => (e.cells.getOrElse("~from", ""), e.cells.getOrElse("~to", "")))
      .toSet
    edges.foreach { e =>
      val f = e.file.file
      val (fromLabels, toLabels) = e.set.endpointLabels
      Vector("~from" -> fromLabels, "~to" -> toLabels).foreach { (col, labels) =>
        val v = e.cells.getOrElse(col, "")
        vertexLabel.get(v) match {
          case None =>
            reject(f, e.id, "EDGE_ENDPOINT_MISSING", s"$col $v is not a vertex of the manifest")
          case Some(l) if !labels.contains(l) =>
            reject(
              f,
              e.id,
              "EDGE_ENDPOINT_WRONG_LABEL",
              s"$col $v is a $l, expected ${labels.toVector.sorted.mkString(" or ")}"
            )
          case _ => ()
        }
      }
      if (e.set.label == NeptuneFileSets.CoauthoredWith.label)
        coauthored(e, vertexLabel, authored, s3Manifest, (r, d) => reject(f, e.id, r, d))
    }

    // Row counts and element counts.
    val rowsByIndex = all.groupBy(_.file.index).view.mapValues(_.size.toLong).toMap
    val elementCounts = all.groupBy(_.set.label).view.mapValues(_.size.toLong).toMap
    val out = rejected.result()
    CsvValidation(
      out,
      elementCounts,
      Map(
        "filesChecked" -> manifest.files.size.toLong,
        "rowsChecked" -> rowsByIndex.values.sum,
        "rejectedRecords" -> out.size.toLong
      )
    )
  }

  private def fileRows(
      cf: CsvFile,
      set: NeptuneFileSet,
      reject: (LoadFile, String, String, String) => Unit
  ): Vector[Row] = {
    val f = cf.file
    val bytes = cf.bytes
    if (bytes.length.toLong != f.bytes) {
      reject(f, "", "SIZE_MISMATCH", s"read ${bytes.length} bytes, manifest ${f.bytes}")
      Vector.empty
    } else if (IdEncoding.sha256Hex(bytes) != f.sha256) {
      reject(f, "", "HASH_MISMATCH", "the SHA-256 of the bytes read differs from the manifest")
      Vector.empty
    } else if (
      bytes.length >= 3 && (bytes(0) & 0xff) == 0xef && (bytes(1) & 0xff) == 0xbb &&
      (bytes(2) & 0xff) == 0xbf
    ) {
      reject(f, "", "BOM_PRESENT", "the file starts with a UTF-8 byte order mark")
      Vector.empty
    } else
      decode(bytes) match {
        case Left(e) =>
          reject(f, "", "INVALID_UTF8", s"the file is not valid UTF-8 ($e)")
          Vector.empty
        case Right(text) =>
          Rfc4180.parse(text) match {
            case Left(e) =>
              reject(f, "", "CSV_MALFORMED", e)
              Vector.empty
            case Right(rows) if rows.isEmpty =>
              reject(f, "", "EMPTY_FILE", "the file has no header row")
              Vector.empty
            case Right(rows) if rows.head != set.header =>
              reject(
                f,
                "",
                "HEADER_MISMATCH",
                s"header is not the ${set.name} header (${set.header.size} columns)"
              )
              Vector.empty
            case Right(rows) =>
              val header = rows.head
              val data = rows.tail
              if (data.size.toLong != f.records)
                reject(
                  f,
                  "",
                  "ROW_COUNT_MISMATCH",
                  s"${data.size} data rows, manifest ${f.records}"
                )
              data.zipWithIndex.flatMap { (cells, i) =>
                if (cells.size != header.size) {
                  reject(
                    f,
                    cells.headOption.getOrElse(""),
                    "COLUMN_COUNT_MISMATCH",
                    s"data row ${i + 1} has ${cells.size} columns, header ${header.size}"
                  )
                  None
                } else
                  Some(Row(cf, set, header.map(_.takeWhile(_ != ':')).zip(cells).toMap))
              }
          }
      }
  }

  /** The `COAUTHORED_WITH` checks of section 3.7 on one edge row. */
  private def coauthored(
      e: Row,
      vertexLabel: collection.Map[String, String],
      authored: Set[(String, String)],
      s3Manifest: Option[LoadManifest],
      reject: (String, String) => Unit
  ): Unit = {
    val c = e.cells
    val from = c.getOrElse("~from", "")
    val to = c.getOrElse("~to", "")
    if (from == to || !Pairs.isCanonical(from, to))
      reject("NON_CANONICAL_PAIR", s"$from and $to are not in canonical order")
    val ce = c.getOrElse("coauthorEdgeId", "")
    if (StableIds.validate(IdKind.CoauthorEdge, ce).isLeft)
      reject("INVALID_COAUTHOR_EDGE_ID", s"coauthorEdgeId '$ce' is not a ce1: ID")
    val window = c.getOrElse("windowLabel", "")
    if (!TimeWindow.isWindowLabel(window))
      reject("INVALID_WINDOW_LABEL", s"windowLabel '$window' is not a window label")
    def long(k: String) = c.get(k).flatMap(_.toLongOption)
    val joint = long("jointPublicationCount")
    val first = long("firstCollaborationYear")
    val last = long("lastCollaborationYear")
    val ambiguous = long("ambiguousWorkCount")
    val excluded = long("excludedUndatedWorkCount")
    val countProblems = Vector(
      Option.when(!joint.exists(_ >= 1))("jointPublicationCount must be an integer >= 1"),
      Option.when(first.isEmpty || last.isEmpty || first.zip(last).exists(_ > _))(
        "firstCollaborationYear must be <= lastCollaborationYear"
      ),
      Option.when(!ambiguous.exists(a => a >= 0 && joint.forall(a <= _)))(
        "ambiguousWorkCount must be in 0..jointPublicationCount"
      ),
      Option.when(!excluded.exists(_ >= 0))("excludedUndatedWorkCount must be >= 0")
    ).flatten
    if (countProblems.nonEmpty) reject("INVALID_COAUTHOR_COUNTS", countProblems.mkString("; "))

    val listText = c.getOrElse("supportingWorkIds", "")
    val ref = c.getOrElse("supportingWorksRef", "")
    val listed = if (listText.isEmpty) Vector.empty else listText.split(" ", -1).toVector
    val listValid =
      listed.forall(w => w.nonEmpty && StableIds.validateAny(StableIds.WorkKinds, w).isRight) &&
        listed == IdEncoding.sortedDistinct(listed)
    if (!listValid)
      reject(
        "SUPPORTING_WORKS_INVALID",
        "supportingWorkIds must be sorted, distinct work IDs separated by one space"
      )
    joint.foreach { n =>
      if (listed.size.toLong > n)
        reject("SUPPORTING_WORKS_ABOVE_COUNT", s"lists ${listed.size} works, count is $n")
      else if (listed.size.toLong < n && ref.isEmpty)
        reject(
          "SUPPORTING_WORKS_REF_MISSING",
          s"lists ${listed.size} of $n works and has no supportingWorksRef"
        )
    }
    if (ref.nonEmpty) refCheck(ref, s3Manifest).foreach(reject("SUPPORTING_WORKS_REF_INVALID", _))
    if (listValid)
      listed.foreach { w =>
        if (!vertexLabel.get(w).contains(NeptuneFileSets.Work.label))
          reject("COAUTHOR_EVIDENCE_MISSING", s"supporting work $w is not a Work vertex")
        else
          Vector(from, to).foreach { r =>
            if (!authored.contains((r, w)))
              reject("COAUTHOR_EVIDENCE_MISSING", s"no AUTHORED edge from $r to $w")
          }
      }
  }

  /**
   * Why `ref` does not point inside a `coauthor-candidates` folder listed in the run's `S3` load
   * manifest, or `None`.
   */
  def refCheck(ref: String, s3Manifest: Option[LoadManifest]): Option[String] =
    S3Uri.parse(if (ref.endsWith("/")) ref + "x" else ref) match {
      case Left(e) => Some(s"supportingWorksRef does not parse (${e.reason.code})")
      case Right(loc) =>
        val key = if (ref.endsWith("/")) loc.key.dropRight(1) else loc.key
        if (!key.contains("/type=coauthor-candidates/"))
          Some("supportingWorksRef is not a coauthor-candidates folder")
        else
          s3Manifest match {
            case None => Some("no S3 load manifest was given to resolve supportingWorksRef")
            case Some(m) if m.target != LoadTarget.S3 =>
              Some(s"the given manifest has target ${m.target.wire}, not S3")
            case Some(m) =>
              val folder = if (key.endsWith("/")) key else key + "/"
              val listed = m.files.exists { f =>
                S3Uri.parse(f.path).exists(l => l.bucket == loc.bucket && l.key.startsWith(folder))
              }
              Option.when(!listed)("supportingWorksRef names no file of the S3 load manifest")
          }
    }
}
