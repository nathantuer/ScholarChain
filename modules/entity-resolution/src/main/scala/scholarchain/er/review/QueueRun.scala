package scholarchain.er.review

import java.io.{BufferedReader, InputStreamReader, PrintStream}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths, StandardCopyOption}
import java.util.Locale
import java.util.zip.GZIPInputStream

import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

import scholarchain.core.model.{MatchDecision, RunManifest}
import scholarchain.er.ResolveRun
import scholarchain.er.input.CuratedIndex

/** RFC 4180 CSV with every field quoted (ER.md section 15.5). UTF-8, CRLF line ends, no BOM. */
object Csv {
  def quote(s: String): String = "\"" + s.replace("\"", "\"\"") + "\""

  def write(rows: Vector[Vector[String]]): String =
    rows.map(_.map(quote).mkString(",")).map(_ + "\r\n").mkString

  /**
   * Spreadsheet formula-injection guard (review R-ER-E1 MINOR-2), applied to `queue.csv` cells
   * only: a cell that starts with `=`, `+`, `-`, `@`, a tab or a CR gets a leading `'`.
   * `queue.jsonl` keeps the values unchanged.
   */
  def neutralize(s: String): String =
    if (s.nonEmpty && "=+-@\t\r".indexOf(s.charAt(0).toInt) >= 0) "'" + s else s

  /**
   * Parses RFC 4180 CSV strictly (review R-ER-E1 NIT-6): a field is either fully quoted or bare; a
   * quote inside a bare field, text after a closing quote, an unterminated quote, a bare CR and
   * rows of different widths throw `IllegalArgumentException`. Line ends are CRLF or LF.
   */
  def parse(text: String): Vector[Vector[String]] = {
    def bad(i: Int, why: String): Nothing =
      throw new IllegalArgumentException(s"CSV: $why at offset $i")
    val n = text.length
    val rows = Vector.newBuilder[Vector[String]]
    var row = Vector.newBuilder[String]
    val f = new StringBuilder
    var i = 0
    def endRow(): Unit = { rows += row.result(); row = Vector.newBuilder[String] }
    while (i < n) {
      if (text.charAt(i) == '"') {
        i += 1
        var closed = false
        while (!closed) {
          if (i >= n) bad(i, "unterminated quoted field")
          val ch = text.charAt(i)
          if (ch == '"') {
            if (i + 1 < n && text.charAt(i + 1) == '"') { f += '"'; i += 2 }
            else { closed = true; i += 1 }
          } else { f += ch; i += 1 }
        }
      } else
        while (i < n && text.charAt(i) != ',' && text.charAt(i) != '\r' && text.charAt(i) != '\n') {
          if (text.charAt(i) == '"') bad(i, "quote inside an unquoted field")
          f += text.charAt(i); i += 1
        }
      row += f.result(); f.clear()
      if (i >= n) endRow()
      else
        text.charAt(i) match {
          case ',' =>
            i += 1
            if (i >= n) { row += ""; endRow() }
          case '\r' =>
            if (i + 1 < n && text.charAt(i + 1) == '\n') { i += 2; endRow() }
            else bad(i, "bare CR")
          case '\n' => i += 1; endRow()
          case _ => bad(i, "text after a closing quote")
        }
    }
    val out = rows.result()
    if (out.map(_.size).distinct.size > 1) bad(0, "rows of different widths")
    out
  }
}

/**
 * Runner of the review queue generator (ER.md section 15.6).
 *
 * {{{
 * QueueRun --curated-root <dir> --hadoop-run <run> --resolution-run <run dir> --output <dir>
 * }}}
 *
 * Exit codes: 0 the queue was written; 1 an input could not be read or does not fit (curated index
 * errors; a resolution run without `run-manifest.json`, whose `parentRunIds` lack `--hadoop-run`,
 * without `resolved-decisions/_SUCCESS`, with a missing or no part file, or with an unreadable
 * decision line; two decisions for one candidate; zero candidates; decisions present but none
 * joined (MINOR-B, O22 Q2); a decision join rate below [[ReviewQueue.MinJoinRate]]); 2 usage (a
 * missing, unknown or repeated flag); 3 the output directory is refused, before any input is read
 * (non-ASCII raw, absolute normalized or real path, a `labels` path segment in any case in the raw,
 * normalized or real path, a real path that cannot be resolved, or it exists and is not empty).
 *
 * Outputs (O21 Q1, O22 Q1), written to a temporary directory beside the output and moved into place
 * in one rename: `labeler/` (`queue.jsonl`, `queue.csv`, `labels-template.csv`; the only files the
 * labeler receives; no candidate ID, no split, no stratum, no band) and `sealed/` (`strata.jsonl`
 * with the candidate ID, candidate source record IDs, split, sampling reason `stratum` (a quota
 * stratum or `fill`), primary stratum `primary` and score `band` per item, the last two naming the
 * item's weighting cell; and `queue-manifest.json`, with the `cells`).
 */
object QueueRun {
  val Flags: Vector[String] =
    Vector("--curated-root", "--hadoop-run", "--resolution-run", "--output")

  val LabelerDir: String = "labeler"
  val SealedDir: String = "sealed"
  val ManifestPath: String = s"$SealedDir/queue-manifest.json"

  /** Recorded in the sealed manifest beside `cells` (ER.md section 15.5). */
  val CellDefinition: String =
    "cells are (primary stratum, band) for every classified candidate and partition them (sum " +
      "of available = candidates). members = available = the cell's candidates; sampled = the " +
      "queue items of the cell, picked by a quota or by fill. Within a cell the quota and fill " +
      "picks together are the cell's lowest sampling-hash prefix. Band `none` (no decision) " +
      "cells are not evaluable. The per-stratum `strata` counts overlap (a quota stratum's " +
      "leftovers are also in fill) and are descriptive only."

  /** The template the labeler fills; no `split` (O21 Q2). */
  val TemplateHeader: Vector[String] =
    Vector("itemId", "label", "labelerInitials", "labelDate", "note")

  final case class Args(curatedRoot: Path, hadoopRun: String, resolutionRun: Path, output: Path)

  def parseArgs(as: Seq[String]): Either[String, Args] =
    if (as.size % 2 != 0) Left("usage: flags take one value each")
    else {
      val pairs = as.grouped(2).map(p => p(0) -> p(1)).toVector
      val names = pairs.map(_._1)
      if (names.exists(n => !Flags.contains(n))) Left("usage: unknown flag")
      else if (names.distinct.size != names.size) Left("usage: a flag is repeated")
      else if (Flags.exists(f => !names.contains(f)))
        Left(s"usage: required flags: ${Flags.mkString(" ")}")
      else {
        val m = pairs.toMap
        Try(
          Args(
            Paths.get(m("--curated-root")),
            m("--hadoop-run"),
            Paths.get(m("--resolution-run")),
            Paths.get(m("--output"))
          )
        ).toEither.left.map(_ => "usage: invalid path")
      }
    }

  private def labelsSegment(p: Path): Boolean =
    p.iterator().asScala.exists(_.toString.toLowerCase(Locale.ROOT) == "labels")

  /** True when the raw path or its absolute, normalized form has a `labels` segment (any case). */
  def underLabels(p: Path): Boolean =
    labelsSegment(p) || labelsSegment(p.toAbsolutePath.normalize)

  /** Printable ASCII only (MINOR-1: no Unicode case folding can hide a `labels` segment). */
  def printableAscii(s: String): Boolean = s.forall(c => c >= 0x20 && c < 0x7f)

  /**
   * The output path, checked once and returned normalized (review R-ER-E1 MINOR-1); every write
   * uses the returned path. Refused: a path that is not printable ASCII; a `labels` segment in the
   * raw or the absolute normalized path; a `labels` segment in the real path of the nearest
   * existing ancestor joined with the rest. The check creates nothing.
   */
  def safeOutput(p: Path): Either[String, Path] =
    Try(p.toAbsolutePath.normalize).toOption match {
      case None => Left("output refused: the path cannot be made absolute")
      // NIT-f: the raw argument and the absolute normalized path are both checked.
      case Some(n) if !printableAscii(p.toString) || !printableAscii(n.toString) =>
        Left("output refused: the path must be printable ASCII")
      case Some(_) if underLabels(p) => Left("output refused: a labels path is human-owned (P13)")
      case Some(n) =>
        // NIT-b: a real-path failure (a broken link, a permission error) is a refusal (exit 3).
        Try(
          Iterator
            .iterate(n)(_.getParent)
            .takeWhile(_ != null)
            .find(Files.exists(_))
            .map(e => e.toRealPath().resolve(e.relativize(n)))
        ).toEither match {
          case Left(e) =>
            Left(s"output refused: cannot resolve its real path (${e.getClass.getSimpleName})")
          // R-ER-E1-3 NIT 3: the real path must be printable ASCII too.
          case Right(real) if real.exists(r => !printableAscii(r.toString)) =>
            Left("output refused: its real path must be printable ASCII")
          case Right(real) if real.exists(labelsSegment) =>
            Left("output refused: its real path has a labels segment (P13)")
          case Right(_) => Right(n)
        }
    }

  private def nonEmptyDir(p: Path): Boolean =
    Files.isDirectory(p) && Using.resource(Files.list(p))(_.findAny().isPresent)

  /**
   * [[safeOutput]] plus the existing-output check (R-ER-E1-3 NIT 1): an existing non-empty
   * directory or an existing non-directory is refused before any input is read.
   */
  def checkOutput(p: Path): Either[String, Path] =
    safeOutput(p).flatMap { target =>
      if (
        Try(nonEmptyDir(target) || (Files.exists(target) && !Files.isDirectory(target)))
          .getOrElse(true)
      )
        Left("output refused: it exists and is not an empty directory")
      else Right(target)
    }

  private def decisionParts(dir: Path): Vector[Path] =
    Using
      .resource(Files.list(dir))(_.iterator().asScala.toVector)
      .filter(p => p.getFileName.toString.endsWith(".jsonl.gz"))
      .sortBy(_.getFileName.toString)

  /** Decodes the decisions of one gzip part file from its bytes. */
  private def decodePart(bytes: Array[Byte]): Vector[MatchDecision] =
    Using
      .resource(
        new BufferedReader(
          new InputStreamReader(
            new GZIPInputStream(new java.io.ByteArrayInputStream(bytes)),
            StandardCharsets.UTF_8
          )
        )
      )(_.lines().iterator().asScala.filter(_.strip().nonEmpty).toVector)
      .map(upickle.default.read[MatchDecision](_))

  /**
   * Reads every decision part file once (review R-ER-E1-2 NIT-e): the same bytes are parsed and
   * hashed, so the recorded sha256 is of exactly the decisions used.
   */
  private def readParts(
      runDir: Path
  ): Either[String, Vector[(Path, Array[Byte], Vector[MatchDecision])]] = {
    val dir = runDir.resolve("resolved-decisions")
    if (!Files.isRegularFile(dir.resolve("_SUCCESS")))
      Left(s"resolution run has no resolved-decisions/_SUCCESS: $runDir")
    else
      Try {
        decisionParts(dir).map { f =>
          val bytes = Files.readAllBytes(f)
          (f, bytes, decodePart(bytes))
        }
      }.toEither.left.map(e => s"cannot read resolution decisions: ${e.getClass.getSimpleName}")
  }

  /** Reads the final decisions of a resolution run (`resolved-decisions`). */
  def readDecisions(runDir: Path): Either[String, Vector[MatchDecision]] =
    readParts(runDir).map(_.flatMap(_._3))

  /**
   * One resolution run as read by the generator (review R-ER-E1 MINOR-3): its run ID, decisions,
   * and the sha256 of every decision part file, keyed by the path relative to the run directory.
   */
  final case class Resolution(
      runId: String,
      decisions: Vector[MatchDecision],
      partSha256: Vector[(String, String)]
  )

  /**
   * Reads a resolution run: its `run-manifest.json` must list `hadoopRun` in `parentRunIds`; every
   * part file named by the manifest (`output.resolved-decisions`) must exist; at least one part
   * file must exist; every part file is hashed (no `absent` fallback).
   */
  def readResolution(runDir: Path, hadoopRun: String): Either[String, Resolution] =
    for {
      m <- Try(
        upickle.default.read[RunManifest](
          Files.readString(runDir.resolve(ResolveRun.ManifestFile)).strip()
        )
      ).toEither.left.map(_ =>
        s"cannot read the resolution run manifest ${ResolveRun.ManifestFile}"
      )
      _ <- Either.cond(
        m.parentRunIds.contains(hadoopRun),
        (),
        s"resolution run ${m.runId} does not name --hadoop-run $hadoopRun in parentRunIds"
      )
      parts <- readParts(runDir)
      named = m.parameters.get("output.resolved-decisions").toVector
      missing = named.filterNot(r => Files.isRegularFile(runDir.resolve(r)))
      _ <- Either.cond(
        missing.isEmpty,
        (),
        s"resolution run part file missing: ${missing.mkString(", ")}"
      )
      _ <- Either.cond(parts.nonEmpty, (), "resolution run has no decision part file")
    } yield Resolution(
      m.runId,
      parts.flatMap(_._3),
      parts.map((p, bytes, _) => runDir.relativize(p).toString -> bytesSha(bytes))
    )

  private def bytesSha(bytes: Array[Byte]): String =
    java.security.MessageDigest
      .getInstance("SHA-256")
      .digest(bytes)
      .map(b => f"${b & 0xff}%02x")
      .mkString

  private def fileSha(p: Path): String = bytesSha(Files.readAllBytes(p))

  /** The file contents of a queue, by path relative to the output directory (all UTF-8). */
  def render(q: Queue): Vector[(String, String)] = {
    val jsonl = q.items.map(i => ujson.write(i.row) + "\n").mkString
    val csv = Csv.write(
      Evidence.CsvHeader +: q.items.map(i => Evidence.csvRow(i.row).map(Csv.neutralize))
    )
    val template = Csv.write(TemplateHeader +: q.items.map(i => Vector(i.itemId, "", "", "", "")))
    val strata = q.items
      .map(i =>
        ujson.write(
          ujson.Obj(
            "itemId" -> i.itemId,
            "candidateId" -> i.candidateId,
            "candidateSourceRecordIds" -> ujson.Arr(
              i.candidateSourceRecordIds.map(s => ujson.Str(s): ujson.Value)*
            ),
            "split" -> i.split,
            "stratum" -> i.stratum,
            "primary" -> i.primary,
            "band" -> i.band
          )
        ) + "\n"
      )
      .mkString
    Vector(
      s"$LabelerDir/queue.jsonl" -> jsonl,
      s"$LabelerDir/queue.csv" -> csv,
      s"$LabelerDir/labels-template.csv" -> template,
      s"$SealedDir/strata.jsonl" -> strata
    )
  }

  private def deleteTree(p: Path): Unit =
    if (Files.exists(p))
      Using.resource(Files.walk(p))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(x => Files.deleteIfExists(x))
      )

  /**
   * Writes the queue into `out` (see the exit codes for refusals). The files are written to a
   * temporary directory beside the output and moved into place in one rename (NIT-4).
   */
  def write(
      q: Queue,
      out: Path,
      inputs: ujson.Obj,
      warnings: Vector[String] = Vector.empty
  ): Either[(Int, String), Vector[Path]] =
    safeOutput(out).left.map(3 -> _).flatMap { target =>
      if (nonEmptyDir(target) || (Files.exists(target) && !Files.isDirectory(target)))
        Left(3 -> "output refused: it exists and is not an empty directory")
      else
        Try {
          val parent = Files.createDirectories(target.getParent)
          val stage = Files.createTempDirectory(parent, s".${target.getFileName}.tmp-")
          try {
            val rels = render(q).map { (rel, text) =>
              val p = stage.resolve(rel)
              Files.createDirectories(p.getParent)
              Files.write(p, text.getBytes(StandardCharsets.UTF_8))
              rel
            }
            val manifest = ujson.Obj(
              "queueVersion" -> ReviewQueue.Version,
              "target" -> ReviewQueue.Target,
              "devPercent" -> ReviewQueue.DevPercent,
              "sampling" -> "sha256(queueVersion LF candidateId), round robin over score bands",
              "itemOrder" -> "sha256(queueVersion/item LF candidateId); independent of sampling",
              "split" -> "sha256(queueVersion/split LF candidateId), first 8 hex mod 100 < devPercent",
              "inputs" -> inputs,
              "candidates" -> q.candidates,
              "joined" -> q.joined,
              "minJoinRate" -> ReviewQueue.MinJoinRate,
              "items" -> q.items.size,
              "splitCounts" -> ujson.Obj(
                "dev" -> q.items.count(_.split == "dev"),
                "test" -> q.testItems
              ),
              "warnings" -> ujson.Arr(warnings.map(w => ujson.Str(w): ujson.Value)*),
              "strata" -> ujson.Arr(
                q.strata.map(s =>
                  ujson.Obj(
                    "name" -> s.name,
                    "quota" -> s.quota,
                    "available" -> s.available,
                    "sampled" -> s.sampled
                  ): ujson.Value
                )*
              ),
              // H19 Q1 (ii): the sampling cells; their populations partition `candidates`.
              "cellDefinition" -> CellDefinition,
              "cells" -> ujson.Arr(
                q.cells.map(c =>
                  ujson.Obj(
                    "stratum" -> c.stratum,
                    "band" -> c.band,
                    "members" -> c.members,
                    "available" -> c.available,
                    "sampled" -> c.sampled
                  ): ujson.Value
                )*
              ),
              "files" -> ujson.Obj.from(rels.map(r => r -> ujson.Str(fileSha(stage.resolve(r)))))
            )
            Files.write(
              stage.resolve(ManifestPath),
              (ujson.write(manifest, indent = 2) + "\n").getBytes(StandardCharsets.UTF_8)
            )
            // NIT-d: no delete before the move. An atomic rename replaces an empty target directory
            // (POSIX rename); if the target changed meanwhile, the move fails and nothing is
            // replaced. A killed run can leave `.<name>.tmp-*` beside the output (ER.md 15.5).
            Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE)
            (rels :+ ManifestPath).map(target.resolve)
          } catch {
            case e: Throwable => deleteTree(stage); throw e
          }
        }.toEither.left.map(e => 1 -> s"cannot write the queue: ${e.getClass.getSimpleName}")
    }

  /**
   * Builds and writes the queue from a loaded index and resolution (MINOR-3, MINOR-4): refuses a
   * duplicate decision or a join rate below [[ReviewQueue.MinJoinRate]] (exit 1), and prints each
   * warning on `err` and records it in the sealed manifest. Manifest inputs name run IDs and paths
   * relative to the resolution run directory, never absolute paths.
   */
  def produce(
      a: Args,
      idx: CuratedIndex,
      res: Resolution,
      err: PrintStream
  ): Either[(Int, String), (Queue, Vector[Path])] =
    for {
      q <- ReviewQueue.buildChecked(idx, res.decisions).left.map(1 -> _)
      // MINOR-B (O22 Q2): an empty or wrong curated root is a refusal, not an empty queue.
      _ <- Either.cond(
        q.candidates > 0,
        (),
        1 -> s"no candidates for --hadoop-run ${a.hadoopRun}; wrong --curated-root?"
      )
      _ <- Either.cond(
        res.decisions.isEmpty || q.joined > 0,
        (),
        1 -> s"${res.decisions.size} decisions, none joins a candidate; wrong --resolution-run?"
      )
      _ <- Either.cond(
        q.joinRate >= ReviewQueue.MinJoinRate,
        (),
        1 -> f"decision join rate ${q.joinRate * 100}%.1f%% (${q.joined} of ${q.candidates}) is below ${ReviewQueue.MinJoinRate * 100}%.0f%%; wrong --resolution-run for --hadoop-run?"
      )
      ws = ReviewQueue.warnings(q)
      _ = ws.foreach(w => err.println(s"${ReviewQueue.Version}: warning: $w"))
      inputs = ujson.Obj(
        "hadoopRun" -> a.hadoopRun,
        "resolutionRunId" -> res.runId,
        "resolvedDecisionsSha256" -> ujson.Obj.from(res.partSha256.map((k, v) => k -> ujson.Str(v)))
      )
      files <- write(q, a.output, inputs, ws)
    } yield (q, files)

  def execute(as: Seq[String], out: PrintStream, err: PrintStream): Int =
    parseArgs(as) match {
      case Left(e) =>
        err.println(s"${ReviewQueue.Version}: $e"); 2
      case Right(a) =>
        val result = for {
          _ <- checkOutput(a.output).left.map(3 -> _)
          idx <- CuratedIndex.load(a.curatedRoot, a.hadoopRun).left.map(1 -> _)
          _ <- Either.cond(idx.errors.isEmpty, (), 1 -> s"curated index errors: ${idx.errors.size}")
          res <- readResolution(a.resolutionRun, a.hadoopRun).left.map(1 -> _)
          r <- produce(a, idx, res, err)
        } yield r
        result match {
          case Left((code, msg)) =>
            err.println(s"${ReviewQueue.Version}: $msg"); code
          case Right((q, files)) =>
            out.println(
              s"${ReviewQueue.Version}: ${q.items.size} items from ${q.candidates} candidates"
            )
            files.foreach(f => out.println(s"wrote $f"))
            0
        }
    }

  def main(as: Array[String]): Unit = sys.exit(execute(as.toSeq, System.out, System.err))
}
