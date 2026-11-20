package scholarchain.er.eval

import java.io.{BufferedReader, BufferedWriter, InputStreamReader, OutputStreamWriter}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths, StandardCopyOption}
import java.util.Locale
import java.util.zip.{GZIPInputStream, GZIPOutputStream}

import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

import scholarchain.core.json.Json
import scholarchain.core.model.{MatchDecision, RunManifest}
import scholarchain.er.ResolveRun

/**
 * ER-G2 item 7, revised by ER-G3: an offline, read-only harness (test scope, not a suite) that
 * shows the `er-eval-compat-v3` pass path on a real pair of runs. It never reads a labels
 * directory.
 *
 * Usage: `CompatibilityHarness <sealed dir> <queue-manifest sha256> <base run dir> <adjudicated run
 * dir> <adjudicate-only list> <synthetic copy dir>`.
 *
 *   1. It checks the adjudicated run as built; a `fake` run must be refused.
 *   2. (NIT-1) The copy directory is refused when it has a `labels` segment (any case), lies inside
 *      the repository, or exists.
 *   3. It copies the run and makes it a SYNTHETIC copy ([[synthesize]]): manifest
 *      `adjudication.mode` `replay`, and (MINOR-A) the fake model ID and every `fake-`
 *      `modelVersion` replaced by [[SyntheticModel]], which names no model. The copy's decisions
 *      are the fake run's: it shows the rule's pass path only and is never a result. It prints the
 *      compatibility record.
 */
object CompatibilityHarness {

  /** The model ID of a SYNTHETIC copy: not `fake-` (MINOR-A), and no Bedrock model. */
  val SyntheticModel: String = "synthetic-copy-not-a-model"

  private def copyTree(from: Path, to: Path): Unit =
    Using.resource(Files.walk(from))(_.iterator().asScala.toVector).foreach { p =>
      val t = to.resolve(from.relativize(p).toString)
      if (Files.isDirectory(p)) Files.createDirectories(t)
      else Files.copy(p, t, StandardCopyOption.COPY_ATTRIBUTES)
    }

  /** The repository root: the nearest ancestor of the working directory that holds `.git`. */
  def repositoryRoot(): Option[Path] =
    Iterator
      .iterate(Paths.get("").toAbsolutePath.normalize)(_.getParent)
      .takeWhile(_ != null)
      .find(p => Files.exists(p.resolve(".git")))

  /**
   * NIT-1: the copy directory, absolute and normalized, or the refusal: a `labels` segment in any
   * case (raw or absolute), a path inside `repo` (by absolute or real path of its nearest existing
   * ancestor), or an existing path.
   */
  def safeCopyTarget(p: Path, repo: Option[Path]): Either[String, Path] = {
    val abs = p.toAbsolutePath.normalize
    def labels(x: Path) =
      x.iterator().asScala.exists(_.toString.toLowerCase(Locale.ROOT) == "labels")
    val real = Iterator
      .iterate(abs)(_.getParent)
      .takeWhile(_ != null)
      .find(Files.exists(_))
      .map(e => e.toRealPath().resolve(e.relativize(abs)))
      .getOrElse(abs)
    val inside = repo.exists { r =>
      val rr = Try(r.toRealPath()).getOrElse(r)
      abs.startsWith(r) || real.startsWith(rr)
    }
    if (labels(p) || labels(abs) || labels(real)) Left(s"copy refused: a labels segment: $p")
    else if (repo.isEmpty) Left("copy refused: the repository root is unknown (fail closed)")
    else if (inside) Left(s"copy refused: inside the repository: $p")
    else if (Files.exists(abs)) Left(s"copy refused: $p exists")
    else Right(abs)
  }

  private def fakeFree(d: MatchDecision): MatchDecision =
    d.copy(modelVersion = d.modelVersion.map { v =>
      if (Compatibility.isFakeModel(v)) SyntheticModel + v.dropWhile(_ != '@') else v
    })

  private def rewriteDecisions(f: Path): Unit = {
    val ls = Using.resource(
      new BufferedReader(
        new InputStreamReader(new GZIPInputStream(Files.newInputStream(f)), StandardCharsets.UTF_8)
      )
    )(_.lines().iterator().asScala.toVector.filter(_.nonEmpty))
    val out = ls.map(l => Json.canonicalLine(fakeFree(upickle.default.read[MatchDecision](l))))
    Using.resource(
      new BufferedWriter(
        new OutputStreamWriter(
          new GZIPOutputStream(Files.newOutputStream(f)),
          StandardCharsets.UTF_8
        )
      )
    )(w => out.foreach(x => { w.write(x); w.write("\n") }))
  }

  /**
   * Makes `copy` (a copy of a run) a SYNTHETIC replay copy: mode `replay`; a `fake-` model ID
   * becomes [[SyntheticModel]]; every `fake-` `modelVersion` in `match-decisions` and
   * `resolved-decisions` becomes `SyntheticModel@<prompt version>`.
   */
  def synthesize(copy: Path): Unit = {
    val mf = copy.resolve(ResolveRun.ManifestFile)
    val m = upickle.default.read[RunManifest](Files.readString(mf).strip())
    val model = m.parameters.get("adjudication.model-id").filter(Compatibility.isFakeModel)
    val m2 = m.copy(parameters =
      m.parameters.updated("adjudication.mode", "replay") ++
        model.map(_ => "adjudication.model-id" -> SyntheticModel)
    )
    Files.writeString(mf, upickle.default.write(m2) + "\n")
    Vector("output.match-decisions", "output.resolved-decisions")
      .flatMap(k => ResolveRun.Outputs.toMap.get(k))
      .map(copy.resolve)
      .filter(Files.isRegularFile(_))
      .foreach(rewriteDecisions)
  }

  def main(as: Array[String]): Unit = as.toSeq match {
    // ER-G4 item 5: the MAJOR-1 reproduction alone, on real runs, without a sealed queue (so no
    // queue directory is read). Each run is reproduced from its own match-decisions and timed.
    case Seq("--reproduce", hadoopRun, dirs*) if dirs.nonEmpty =>
      dirs.foreach { d =>
        val t0 = System.nanoTime()
        val r = Compatibility.reproduceRun(Paths.get(d), hadoopRun)
        val ms = (System.nanoTime() - t0) / 1000000L
        println(
          s"reproduce $d: " + r.fold(
            e => s"REFUSED: $e",
            x =>
              s"REPRODUCED resolved-decisions=${x.clusters.decisions.size} " +
                s"researchers=${x.researchers.size} works=${x.works.size} " +
                s"authorships=${x.authorships.size}"
          ) + s" wallMillis=$ms"
        )
      }
    case Seq(sealedDir, sha, base, adj, list, copy) =>
      val c = safeCopyTarget(Paths.get(copy), repositoryRoot()).fold(sys.error, identity)
      val q = Evaluation
        .readSealed(Paths.get(sealedDir), sha)
        .fold(e => sys.error(s"sealed queue: $e"), identity)
      val (b, a, l) = (Paths.get(base), Paths.get(adj), Paths.get(list))
      println(
        "as built: " + Compatibility
          .check(q, b, a, l)
          .fold(e => s"REFUSED: $e", (_, r) => s"PASSED ${ujson.write(r)}")
      )
      copyTree(a, c)
      synthesize(c)
      val t0 = System.nanoTime()
      val checked = Compatibility.check(q, b, c, l)
      val ms = (System.nanoTime() - t0) / 1000000L
      println(
        "synthetic copy (never a result): " + checked
          .fold(e => s"REFUSED: $e", (_, r) => s"PASSED ${ujson.write(r, indent = 2)}")
      )
      println(s"v3 check wall time (synthetic copy, including the recomputation): $ms ms")
    case _ =>
      System.err.println(
        "usage: CompatibilityHarness <sealed dir> <queue sha256> <base run> <adjudicated run> " +
          "<list> <synthetic copy dir>"
      )
      sys.exit(2)
  }
}
