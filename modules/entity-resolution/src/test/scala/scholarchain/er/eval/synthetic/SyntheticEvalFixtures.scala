package scholarchain.er.eval.synthetic

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.util.zip.GZIPOutputStream

import scala.jdk.CollectionConverters.*
import scala.util.Using

import scholarchain.core.model.*
import scholarchain.er.eval.*
import scholarchain.er.review.*
import scholarchain.er.review.synthetic.SyntheticQueueFixtures

/**
 * Synthetic evaluation fixtures (work order ER-E2a item 8). Every label here is SYNTHETIC: it is
 * assigned by a fixed arithmetic rule to exercise the harness arithmetic, it is written only into
 * temporary directories, it is never a gold label and it is never reported as a result.
 */
object SyntheticEvalFixtures {
  val HadoopRun: String = "synthetic-hadoop-run"
  val RunId: String = "er-synthetic-run"
  val PartRel: String = "resolved-decisions/part-00000.jsonl.gz"

  def csv(rows: Vector[Vector[String]]): String = Csv.write(Labels.Header +: rows)

  def row(id: String, label: String, note: String = ""): Vector[String] =
    Vector(id, label, "SY", "2026-11-18", note)

  def writeText(p: Path, text: String): Path = {
    Files.createDirectories(p.getParent)
    Files.write(p, text.getBytes(StandardCharsets.UTF_8))
  }

  /** Name, bytes sha256 and modification time of every file under `dir`. */
  def snapshot(dir: Path): Vector[(String, String, Long)] =
    Using
      .resource(Files.walk(dir))(_.iterator().asScala.toVector)
      .sortBy(_.toString)
      .map(p =>
        (
          dir.relativize(p).toString,
          if (Files.isRegularFile(p)) Labels.sha256Hex(Files.readAllBytes(p)) else "dir",
          Files.getLastModifiedTime(p).toMillis
        )
      )

  /** A resolution run directory holding `ds` in one part file. */
  def resolutionRun(run: Path, ds: Vector[MatchDecision], runId: String = RunId): Path = {
    val dir = Files.createDirectories(run.resolve("resolved-decisions"))
    Using.resource(new GZIPOutputStream(Files.newOutputStream(run.resolve(PartRel)))) { g =>
      ds.foreach(d => g.write((upickle.default.write(d) + "\n").getBytes(StandardCharsets.UTF_8)))
    }
    Files.write(dir.resolve("_SUCCESS"), Array.emptyByteArray)
    val m = RunManifest(
      runId,
      1,
      "entity-resolution",
      "synthetic",
      "2026-11-18T00:00:00Z",
      Vector.empty,
      Vector(HadoopRun),
      Map.empty,
      Map("output.resolved-decisions" -> PartRel),
      SyntheticQueueFixtures.prov(SourceType.ScholarChain)
    )
    Files.writeString(run.resolve("run-manifest.json"), upickle.default.write(m) + "\n")
    run
  }

  final case class Env(queue: Queue, sealedDir: Path, run: Path, decisions: Vector[MatchDecision]) {

    /** The sha256 of `queue-manifest.json`, as the human would record it at hand-out (H19 Q4). */
    def queueSha: String =
      Labels.sha256Hex(Files.readAllBytes(sealedDir.resolve(Evaluation.QueueManifestFile)))
  }

  /** Reads a sealed directory whose manifest hash is taken from the directory itself. */
  def readSealedTrusting(dir: Path): Either[String, SealedQueue] =
    Evaluation.readSealed(
      dir,
      Labels.sha256Hex(Files.readAllBytes(dir.resolve(Evaluation.QueueManifestFile)))
    )

  /**
   * A label manifest over the SYNTHETIC label CSVs of `dir` (H19 Q3 tests only; temporary
   * directories only; never a gold-set file).
   */
  def labelManifest(dir: Path): Path = {
    val files = Using
      .resource(Files.list(dir))(_.iterator().asScala.toVector)
      .filter(_.getFileName.toString.endsWith(".csv"))
      .map(p => p.getFileName.toString -> ujson.Str(Labels.sha256Hex(Files.readAllBytes(p))))
    writeText(
      dir.resolve(Labels.ManifestFile),
      ujson.write(ujson.Obj("files" -> ujson.Obj.from(files)))
    )
  }

  lazy val World: SyntheticQueueFixtures.World = SyntheticQueueFixtures.world()

  /** A synthetic queue written by the real generator, and its resolution run, under `root`. */
  def env(root: Path, keep: Int => Boolean = _ => true, citeCandidates: Boolean = false): Env = {
    val w = World
    // ER-G2: with `citeCandidates`, each decision cites its `mc1:` candidate (the world builds
    // candidates and decisions in step), as real decisions do; QueueLlmBandList joins on it.
    val all =
      if (!citeCandidates) w.decisions
      else
        w.decisions.zip(w.candidates).map { (d, c) =>
          d.copy(provenance = d.provenance.copy(sourceRecordIds = Vector(c.candidateId)))
        }
    // `keep` drops decisions by index, to leave SYNTHETIC undecided candidates (H19 Q2 tests).
    val ds = all.zipWithIndex.collect { case (d, i) if keep(i) => d }
    val run = resolutionRun(root.resolve("run"), ds)
    val res =
      QueueRun.readResolution(run, HadoopRun).fold(e => throw new AssertionError(e), identity)
    val q = ReviewQueue.build(w.index, ds)
    val inputs = ujson.Obj(
      "hadoopRun" -> HadoopRun,
      "resolutionRunId" -> res.runId,
      "resolvedDecisionsSha256" -> ujson.Obj.from(res.partSha256.map((k, v) => k -> ujson.Str(v)))
    )
    QueueRun
      .write(q, root.resolve("queue"), inputs)
      .fold(e => throw new AssertionError(e), identity)
    Env(q, root.resolve("queue").resolve(QueueRun.SealedDir), run, ds)
  }

  /** SYNTHETIC rule: item i of `ids` gets MATCH when i is even, else NON_MATCH. */
  def alternating(ids: Vector[String]): Vector[Vector[String]] =
    ids.zipWithIndex.map((id, i) => row(id, if (i % 2 == 0) "MATCH" else "NON_MATCH"))

  def labeled(
      split: String,
      stratum: String,
      id: String,
      label: String,
      band: String = ReviewQueue.Bands(3),
      primary: String = ""
  ): LabeledItem =
    LabeledItem(
      SealedItem(
        id,
        s"mc1:$id",
        split,
        stratum,
        Vector(s"$id-a", s"$id-b"),
        band,
        if (primary.isEmpty) stratum else primary
      ),
      Label(id, label, "SY", "2026-11-18", "", "synthetic.csv", 2)
    )

  def r(outcome: String, label: String, w: Double = 1.0, kind: String = "researcher"): Row =
    Row(s"i-$outcome-$label-$w", "s", kind, "probabilistic", outcome, label, w)
}
