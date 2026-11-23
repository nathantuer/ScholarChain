package scholarchain.core.layout

import scholarchain.core.ids.{IdEncoding, Pairs, RunIds}
import scholarchain.core.json.Json
import scholarchain.core.model.{RunComplete, RunCompleteFile}

/** One difference between a run folder listing and its marker (D4-4; CONTRACTS.md section 6.4). */
enum RunCompleteMismatch(val path: String) {

  /** Listed in the marker, absent from the folder. */
  case Missing(override val path: String) extends RunCompleteMismatch(path)

  /** Present in the folder, not listed in the marker. */
  case Extra(override val path: String) extends RunCompleteMismatch(path)

  case Size(override val path: String, expected: Long, actual: Long)
      extends RunCompleteMismatch(path)

  case Hash(override val path: String, expected: String, actual: String)
      extends RunCompleteMismatch(path)

  case Count(override val path: String, expected: Option[Long], actual: Option[Long])
      extends RunCompleteMismatch(path)
}

/**
 * The run completion marker `_RUN_COMPLETE.json`, format `run-complete-v1` (D4-4; CONTRACTS.md
 * section 6.4; approved 2026-11-21 (G6-0, DP-4/DP-6)). Pure functions only: the caller lists the
 * run folder and measures each file (bytes, SHA-256, and the line count of a JSON Lines file);
 * nothing here touches a file system.
 *
 * Writer rules (section 6.4): the marker is written last, after every `_SUCCESS`; on a local file
 * system through a temporary file and a rename; on S3 as the last object. A reader refuses a run
 * folder without a valid marker, or whose listing does not verify against it.
 */
object RunCompletion {

  val Format: String = "run-complete-v1"

  val FileName: String = "_RUN_COMPLETE.json"

  private val StagePattern = "^[a-z][a-z0-9-]*$".r

  /** True for a JSON Lines file name (`.jsonl` or `.jsonl.gz`), which must carry a record count. */
  def isJsonLines(path: String): Boolean =
    path.endsWith(".jsonl") || path.endsWith(".jsonl.gz")

  /**
   * The `records` count of a JSON Lines file (CONTRACTS.md section 6.4), on its **decompressed**
   * bytes: the number of `\n`-terminated lines, plus 1 when the content is non-empty and does not
   * end in `\n`. Empty content counts 0. Pure; every writer of a marker uses this one definition.
   */
  def countLines(bytes: Array[Byte]): Long = {
    var lines = 0L
    var i = 0
    while (i < bytes.length) {
      if (bytes(i) == '\n'.toByte) lines += 1
      i += 1
    }
    if (bytes.nonEmpty && bytes(bytes.length - 1) != '\n'.toByte) lines + 1 else lines
  }

  private def baseName(path: String): String = path.substring(path.lastIndexOf('/') + 1)

  /** Why `path` is not a valid relative marker path, or None. */
  def pathError(path: String): Option[String] =
    if (path.isEmpty) Some("path must not be empty")
    else if (path.startsWith("/")) Some(s"path '$path' must be relative to the run folder")
    else if (path.contains('\\')) Some(s"path '$path' must use '/' separators")
    else if (path.exists(c => Character.isISOControl(c)))
      Some(s"path '$path' must not contain control characters")
    else if (path.split("/", -1).exists(s => s.isEmpty || s == "." || s == ".."))
      Some(s"path '$path' must have no empty, '.' or '..' segment")
    else if (baseName(path) == FileName) Some(s"path '$path' is a marker; a marker never lists one")
    else None

  /** Every rule of a marker, as messages with a JSON-path-like location. */
  def errors(m: RunComplete): Vector[(String, String)] = {
    val b = Vector.newBuilder[(String, String)]
    def add(cond: Boolean, path: String, msg: => String): Unit = if (!cond) b += (path -> msg)
    add(m.format == Format, "$.format", s"must be '$Format', got '${m.format}'")
    add(RunIds.isValid(m.runId), "$.runId", s"must be a run1: run ID, got '${m.runId}'")
    add(StagePattern.matches(m.stage), "$.stage", s"must match [a-z][a-z0-9-]*, got '${m.stage}'")
    m.parentRunIds.zipWithIndex.foreach { (p, i) =>
      add(RunIds.isValid(p), s"$$.parentRunIds[$i]", s"must be a run1: run ID, got '$p'")
      add(p != m.runId, s"$$.parentRunIds[$i]", "a run cannot be its own parent")
    }
    m.parentRunIds.zip(m.parentRunIds.drop(1)).zipWithIndex.foreach { case ((a, c), i) =>
      add(Pairs.isCanonical(a, c), s"$$.parentRunIds[${i + 1}]", "must be sorted and distinct")
    }
    m.policyVersions.toVector.sortBy(_._1).foreach { (k, v) =>
      add(k.nonEmpty && k == k.strip(), s"$$.policyVersions.$k", "key must be a non-empty token")
      add(v.strip().nonEmpty, s"$$.policyVersions.$k", "must not be blank")
    }
    add(m.codeVersion.strip().nonEmpty, "$.codeVersion", "must not be blank")
    m.files.zipWithIndex.foreach { (f, i) =>
      val p = s"$$.files[$i]"
      pathError(f.path).foreach(msg => b += (s"$p.path" -> msg))
      add(f.bytes >= 0, s"$p.bytes", s"must not be negative, got ${f.bytes}")
      add(IdEncoding.isSha256Hex(f.sha256), s"$p.sha256", "must be 64 lowercase hex characters")
      if (isJsonLines(f.path))
        add(
          f.records.exists(_ >= 0),
          s"$p.records",
          "a JSON Lines file must carry a non-negative line count"
        )
      else add(f.records.isEmpty, s"$p.records", "must be null for a file that is not JSON Lines")
    }
    m.files.zip(m.files.drop(1)).zipWithIndex.foreach { case ((a, c), i) =>
      add(
        Pairs.isCanonical(a.path, c.path),
        s"$$.files[${i + 1}].path",
        s"files must be sorted by path and distinct ('${a.path}' then '${c.path}')"
      )
    }
    b.result()
  }

  /**
   * Builds the marker of a run from the listing of its folder. `markerPath` is the marker's own
   * path relative to the run folder ([[FileName]] for a run folder that holds it directly); its
   * entry, if listed, is dropped. Parent run IDs are sorted and deduplicated, files sorted by path.
   * Left with every error when the result does not validate, including a duplicate path.
   */
  def build(
      runId: String,
      stage: String,
      parentRunIds: Iterable[String],
      policyVersions: Map[String, String],
      codeVersion: String,
      listing: Iterable[RunCompleteFile],
      markerPath: String = FileName
  ): Either[Vector[String], RunComplete] = {
    val files = listing.toVector
      .filterNot(_.path == markerPath)
      .sortWith((a, c) => IdEncoding.compareUtf8(a.path, c.path) < 0)
    val m = RunComplete(
      format = Format,
      runId = runId,
      stage = stage,
      parentRunIds = IdEncoding.sortedDistinct(parentRunIds),
      policyVersions = policyVersions,
      codeVersion = codeVersion,
      files = files
    )
    val es = errors(m)
    if (es.isEmpty) Right(m) else Left(es.map((p, msg) => s"$p: $msg"))
  }

  /**
   * Every difference between a folder listing and the marker: missing, extra, size, hash and count
   * mismatches, sorted by path (byte-wise), then by kind in that order. The marker's own entry
   * (`markerPath`) in the listing is ignored. Empty means the listing verifies.
   */
  def verify(
      marker: RunComplete,
      listing: Iterable[RunCompleteFile],
      markerPath: String = FileName
  ): Vector[RunCompleteMismatch] = {
    val expected = marker.files.map(f => f.path -> f).toMap
    val actual = listing.toVector.filterNot(_.path == markerPath).map(f => f.path -> f).toMap
    val paths = IdEncoding.sortedDistinct(expected.keys ++ actual.keys)
    paths.flatMap { p =>
      (expected.get(p), actual.get(p)) match {
        case (Some(_), None) => Vector(RunCompleteMismatch.Missing(p))
        case (None, Some(_)) => Vector(RunCompleteMismatch.Extra(p))
        case (Some(e), Some(a)) =>
          Vector(
            Option.when(e.bytes != a.bytes)(RunCompleteMismatch.Size(p, e.bytes, a.bytes)),
            Option.when(e.sha256 != a.sha256)(RunCompleteMismatch.Hash(p, e.sha256, a.sha256)),
            Option.when(e.records != a.records)(RunCompleteMismatch.Count(p, e.records, a.records))
          ).flatten
        case (None, None) => Vector.empty
      }
    }
  }

  /** The marker file content: one canonical JSON line plus `\n` (section 6.1 line form). */
  def render(m: RunComplete): String = Json.canonicalLine(m) + "\n"

  /**
   * Parses marker file content: exactly one line ending in `\n`, a valid `run-complete-v1` marker.
   * A reader refuses the run folder on Left.
   */
  def parse(text: String): Either[Vector[String], RunComplete] =
    if (!text.endsWith("\n") || text.dropRight(1).contains('\n'))
      Left(Vector("marker must be exactly one line ending in a line feed"))
    else
      Json
        .parse[RunComplete](text.dropRight(1))
        .left
        .map(Vector(_))
        .flatMap { m =>
          val es = errors(m)
          if (es.isEmpty) Right(m) else Left(es.map((p, msg) => s"$p: $msg"))
        }
}
