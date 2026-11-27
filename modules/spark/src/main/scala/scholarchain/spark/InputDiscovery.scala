package scholarchain.spark

import org.apache.hadoop.conf.Configuration

import scholarchain.core.ids.RunIds
import scholarchain.core.json.Json
import scholarchain.core.layout.{CuratedLayout, JsonLinesFiles, ResolutionLayout, RunCompletion}
import scholarchain.core.model.{ResolvedWork, RunInput, RunManifest, SourceType}
import scholarchain.core.validation.{GraphValidators, Validation}
import scholarchain.core.validation.Validators.given

/** One input record folder that passed discovery, with the data files selected by the D4-3 rule. */
final case class InputFolder(
    recordType: String,
    folderUri: String,
    dataFiles: Vector[String],
    input: RunInput
) {

  /** Absolute URIs of the data files. */
  def dataFileUris: Vector[String] = dataFiles.map(folderUri + _)
}

/** Everything a graph run reads, after discovery passed (CONTRACTS.md section 6.5, D4-5). */
final case class DiscoveredInputs(
    hadoopManifest: RunManifest,
    erManifest: RunManifest,
    curated: Map[String, Vector[InputFolder]],
    resolution: Map[String, InputFolder]
) {

  /** Every folder read, in a stable order (record type, then URI). */
  def allFolders: Vector[InputFolder] =
    (curated.values.flatten ++ resolution.values).toVector.sortBy(f => (f.recordType, f.folderUri))

  def curatedFolders(recordType: String): Vector[InputFolder] =
    curated.getOrElse(recordType, Vector.empty)
}

/**
 * The Phase 6 discovery rule (CONTRACTS.md section 6.5; D4-5) and the D4-3 reading rule, applied
 * before any job and before a SparkSession exists. Explicit roots and run IDs only, never "latest".
 * Any failure is a Left with every message; the caller exits 1 and writes nothing under the graph
 * root.
 *
 * Folder rules (documented in SPARK.md, "Input discovery"):
 *   - Hadoop derived folders `mention-teams`, `mention-authorships`, `mention-pair-candidates`:
 *     required.
 *   - Hadoop source-normalized folders, one per (source, snapshot) input of the Hadoop run
 *     manifest: `works` and `author-mentions` required; `topics`, `work-topics`, `venues`,
 *     `institutions` and `source-work-attributes` optional (a source may not produce them, for
 *     example DBLP has no topics), but a folder that exists must be complete.
 *   - Entity-resolution folders `canonical-researchers`, `authorships`, `resolved-works`,
 *     `resolved-decisions`: required.
 *   - Every folder used must hold `_SUCCESS` (section 6.3).
 */
object InputDiscovery {

  /**
   * The policy versions a graph run requires in the entity-resolution run manifest. Phase 11 (human
   * decision G11-1): `cluster` is `er-cluster-v2`, the cluster policy with the cannot-link rule.
   * Output under the superseded `er-cluster-v1` (written before the cannot-link fix) is refused,
   * fail closed, so it is never silently turned into a graph.
   */
  val ExpectedErPolicyVersions: Map[String, String] = Map(
    "resolved-works" -> ResolvedWork.PolicyVersion,
    "authorship" -> "er-authorship-v1",
    "cluster" -> "er-cluster-v2"
  )

  /**
   * Policy versions that an entity-resolution run manifest records only when the matching stage ran
   * (the adjudication entries exist only for a run with adjudication settings, ER.md section 11.2).
   * When such a key is present it must hold the given value. Phase 11 (human decision G11-2):
   * `adjudication-mapping` is `er-adjudication-map-v2`; a run under the superseded
   * `er-adjudication-map-v1` (every LLM ACCEPT accepted) is refused, fail closed.
   */
  val ExpectedErPolicyVersionsIfPresent: Map[String, String] = Map(
    "adjudication-mapping" -> "er-adjudication-map-v2"
  )

  /** Errors for every present conditional ER policy version that differs from the expected one. */
  def conditionalErPolicyErrors(manifest: RunManifest): Vector[String] =
    ExpectedErPolicyVersionsIfPresent.toVector.sorted.flatMap { (k, v) =>
      manifest.policyVersions.get(k) match {
        case Some(x) if x != v => Vector(s"policy version '$k' is '$x', expected '$v'")
        case _ => Vector.empty
      }
    }

  /** The policy versions a graph run requires in the Hadoop run manifest. */
  val ExpectedHadoopPolicyVersions: Map[String, String] = Map(
    "curated-layout" -> CuratedLayout.Version
  )

  val HadoopStage: String = "hadoop-ingest"

  import CuratedLayout.RecordTypes as RT

  val RequiredDerived: Vector[String] =
    Vector(RT.MentionTeams, RT.MentionAuthorships, RT.MentionPairCandidates)
  val RequiredSourceNormalized: Vector[String] = Vector(RT.Works, RT.AuthorMentions)
  val OptionalSourceNormalized: Vector[String] =
    Vector(RT.Topics, RT.WorkTopics, RT.Venues, RT.Institutions, RT.SourceWorkAttributes)

  import ResolutionLayout.Dirs
  val ResolutionFolders: Vector[String] =
    Vector(Dirs.CanonicalResearchers, Dirs.Authorships, Dirs.ResolvedWorks, Dirs.ResolvedDecisions)

  private type R[A] = Either[Vector[String], A]

  private def one[A](e: Either[String, A]): R[A] = e.left.map(Vector(_))

  /** Applies the discovery rule. */
  def discover(
      curatedRoot: String,
      hadoopRunId: String,
      erRoot: String,
      erRunId: String,
      conf: Configuration
  ): Either[Vector[String], DiscoveredInputs] =
    for {
      hadoopManifest <- readHadoopManifest(curatedRoot, hadoopRunId, conf)
      erManifest <- readErManifest(erRoot, erRunId, hadoopRunId, conf)
      curated <- curatedFolders(curatedRoot, hadoopRunId, hadoopManifest, conf)
      resolution <- resolutionFolders(erRoot, erRunId, conf)
    } yield DiscoveredInputs(hadoopManifest, erManifest, curated, resolution)

  private def readManifest(uri: String, what: String, conf: Configuration): R[RunManifest] =
    if (!Files.exists(uri, conf)) Left(Vector(s"$what run manifest is missing: $uri"))
    else {
      val text = Files.readText(uri, conf)
      Json
        .parse[RunManifest](text.stripSuffix("\n"))
        .left
        .map(m => Vector(s"$what run manifest $uri does not parse: $m"))
        .flatMap(m =>
          Validation
            .validate(m)
            .left
            .map(es => es.map(e => s"$what run manifest $uri is invalid: $e"))
        )
    }

  private def readHadoopManifest(
      root: String,
      runId: String,
      conf: Configuration
  ): R[RunManifest] =
    for {
      uri <- one(CuratedLayout.runManifest(root, runId))
      m <- readManifest(uri, "Hadoop", conf)
      _ <- {
        val b = Vector.newBuilder[String]
        if (m.runId != runId) b += s"Hadoop run manifest runId '${m.runId}' is not '$runId'"
        if (m.stage != HadoopStage)
          b += s"Hadoop run manifest stage '${m.stage}' is not '$HadoopStage'"
        ExpectedHadoopPolicyVersions.toVector.sorted.foreach { (k, v) =>
          m.policyVersions.get(k) match {
            case None => b += s"Hadoop run manifest has no policy version '$k' (expected '$v')"
            case Some(x) if x != v =>
              b += s"Hadoop run manifest policy version '$k' is '$x', expected '$v'"
            case _ => ()
          }
        }
        val es = b.result()
        if (es.isEmpty) Right(()) else Left(es)
      }
    } yield m

  private def readErManifest(
      root: String,
      erRunId: String,
      hadoopRunId: String,
      conf: Configuration
  ): R[RunManifest] =
    for {
      runDir <- one(ResolutionLayout.runDir(root, erRunId))
      _ <-
        if (Files.isDirectory(runDir, conf)) Right(())
        else Left(Vector(s"entity-resolution run folder is missing: $runDir"))
      manifestUri <- one(ResolutionLayout.file(root, erRunId, ResolutionLayout.Files.RunManifest))
      manifest <- readManifest(manifestUri, "entity-resolution", conf)
      markerUri <- one(ResolutionLayout.file(root, erRunId, ResolutionLayout.Files.RunComplete))
      _ <-
        if (Files.exists(markerUri, conf)) Right(())
        else Left(Vector(s"entity-resolution run marker is missing: $markerUri"))
      marker <- RunCompletion
        .parse(Files.readText(markerUri, conf))
        .left
        .map(es => es.map(e => s"entity-resolution run marker $markerUri is invalid: $e"))
      _ <- {
        val es = GraphValidators.discoveryErrors(
          manifest,
          erRunId,
          hadoopRunId,
          ExpectedErPolicyVersions,
          marker
        ) ++ conditionalErPolicyErrors(manifest)
        if (es.isEmpty) Right(()) else Left(es)
      }
      _ <- {
        val listing = Files.listRecursive(runDir, conf).map(p => Files.measure(runDir, p, conf))
        val mismatches = RunCompletion.verify(marker, listing)
        if (mismatches.isEmpty) Right(())
        else
          Left(
            mismatches
              .map(m => s"entity-resolution run folder does not verify against its marker: $m")
          )
      }
    } yield manifest

  private def folder(
      recordType: String,
      uri: String,
      input: RunInput,
      required: Boolean,
      conf: Configuration
  ): R[Option[InputFolder]] =
    if (!Files.isDirectory(uri, conf))
      if (required) Left(Vector(s"required input folder is missing: $uri")) else Right(None)
    else
      JsonLinesFiles
        .readableDataFiles(Files.fileNames(uri, conf))
        .left
        .map(m => Vector(s"input folder $uri is not readable: $m"))
        .map(files => Some(InputFolder(recordType, uri, files, input)))

  private def curatedFolders(
      root: String,
      runId: String,
      manifest: RunManifest,
      conf: Configuration
  ): R[Map[String, Vector[InputFolder]]] = {
    val runLabel = RunIds.snapshotLabel(runId).toOption.getOrElse("")
    val snapshots = manifest.inputs.map(i => (i.sourceType, i.snapshot)).distinct.sortBy { (s, l) =>
      (s.wire, l)
    }
    val derived = RequiredDerived.map { rt =>
      one(CuratedLayout.derived(root, rt, runId)).flatMap(uri =>
        folder(rt, uri, RunInput(SourceType.ScholarChain, runLabel, uri), required = true, conf)
      )
    }
    val normalized = for {
      (source, snapshot) <- snapshots
      (rt, required) <- RequiredSourceNormalized.map(_ -> true) ++
        OptionalSourceNormalized.map(_ -> false)
    } yield one(CuratedLayout.sourceNormalized(root, rt, source, snapshot, runId)).flatMap(uri =>
      folder(rt, uri, RunInput(source, snapshot, uri), required, conf)
    )
    val all = derived ++ normalized
    val errs = all.collect { case Left(es) => es }.flatten
    if (errs.nonEmpty) Left(errs)
    else Right(all.collect { case Right(Some(f)) => f }.groupBy(_.recordType))
  }

  private def resolutionFolders(
      root: String,
      runId: String,
      conf: Configuration
  ): R[Map[String, InputFolder]] = {
    val runLabel = RunIds.snapshotLabel(runId).toOption.getOrElse("")
    val all = ResolutionFolders.map { name =>
      one(ResolutionLayout.dir(root, runId, name)).flatMap(uri =>
        folder(name, uri, RunInput(SourceType.ScholarChain, runLabel, uri), required = true, conf)
      )
    }
    val errs = all.collect { case Left(es) => es }.flatten
    if (errs.nonEmpty) Left(errs)
    else Right(all.collect { case Right(Some(f)) => f.recordType -> f }.toMap)
  }
}
