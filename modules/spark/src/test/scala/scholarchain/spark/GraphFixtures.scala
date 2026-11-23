package scholarchain.spark

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.{Files as JFiles, Path}
import java.security.MessageDigest
import java.util.Comparator
import java.util.zip.GZIPOutputStream

import scala.jdk.CollectionConverters.*

import upickle.default.ReadWriter

import scholarchain.core.ids.{IdEncoding, IdentityAnchor, Pairs, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.layout.{CuratedLayout, ResolutionLayout, RunCompletion}
import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.Validators.given
import scholarchain.core.validation.{Validation, Validator}

/**
 * A hand-built synthetic curated and entity-resolution tree (work order S1 item 6), written with
 * the core codecs. Never the real HP5 or entity-resolution outputs.
 *
 * Two sources (DBLP, OPENALEX), three source works, two resolved works:
 *   - DBLP `conf/x/A20` (2019; Ann at 1, Bob at 2) and OpenAlex `W40001` (2020; Ann at 1, with
 *     institution I30001; venue S20001) are one paper, resolved to `w1:doi:10.1000/a`. Their years
 *     disagree (one `RESOLVED_WORK_YEAR_DISAGREEMENT`; year 2019 by `ResolvedWorkYear`).
 *   - OpenAlex `W40002` (2021; Ann at 1 with institution I30001, Cat at 2; venue S20001) resolves
 *     to itself, `w1:openalex:W40002`.
 *
 * Researchers: Ann (`r1:orcid:0000-0002-1825-0097`, 3 mentions, CLUSTERED); Bob (singleton, one
 * REJECTED decision, SINGLETON); Cat (singleton, one REJECTED and one UNRESOLVED decision,
 * SINGLETON_UNDECIDED). Topic T10001 is linked to both OpenAlex works.
 */
object GraphFixtures {

  val HadoopRun = "run1:00000000-0000-4000-8000-0000000000a1"
  val ErRun = "run1:00000000-0000-4000-8000-0000000000b2"
  val GraphRunId = "run1:00000000-0000-4000-8000-0000000000c3"
  val HadoopLabel = "run-00000000-0000-4000-8000-0000000000a1"
  val ErLabel = "run-00000000-0000-4000-8000-0000000000b2"

  val DblpSnap = "rolling-2026-11-16"
  val OaSnap = "api-2026-11-16"

  private def r[A](e: Either[String, A]): A =
    e.fold(m => throw new IllegalStateException(m), identity)

  val DblpKey = "conf/x/A20"
  val OaW1 = "W40001"
  val OaW2 = "W40002"

  val WorkA = "w1:doi:10.1000/a"
  val WorkW2: String = r(StableIds.work(scholarchain.core.ids.Namespace.OpenAlex, OaW2))
  val Topic1: String = r(StableIds.topic("T10001"))
  val Venue1: String = r(StableIds.venue(scholarchain.core.ids.Namespace.OpenAlex, "S20001"))
  val Inst1: String = r(StableIds.institution("I30001"))

  val SwA: String = r(StableIds.sourceWork(SourceType.Dblp, DblpKey))
  val SwW1: String = r(StableIds.sourceWork(SourceType.OpenAlex, OaW1))
  val SwW2: String = r(StableIds.sourceWork(SourceType.OpenAlex, OaW2))

  val M1: String = r(StableIds.authorMention(SourceType.Dblp, DblpKey, 1)) // Ann
  val M2: String = r(StableIds.authorMention(SourceType.Dblp, DblpKey, 2)) // Bob
  val M3: String = r(StableIds.authorMention(SourceType.OpenAlex, OaW1, 1)) // Ann
  val M4: String = r(StableIds.authorMention(SourceType.OpenAlex, OaW2, 1)) // Ann
  val M5: String = r(StableIds.authorMention(SourceType.OpenAlex, OaW2, 2)) // Cat

  val Orcid = "0000-0002-1825-0097"
  val Ann: String = r(StableIds.researcherFromOrcid(Orcid))
  val Bob: String = r(StableIds.scholarChainResearcher(IdentityAnchor.Mention(M2)))
  val Cat: String = r(StableIds.scholarChainResearcher(IdentityAnchor.Mention(M5)))

  private val ErPolicy = "er-v1"
  def md(a: String, b: String): String = r(StableIds.matchDecision(a, b, ErPolicy, ErRun))
  val MdAnn13: String = md(M1, M3)
  val MdAnn14: String = md(M1, M4)
  val MdBobCat: String = md(M2, M5)
  val MdCatOpen: String = md(M1, M5)
  val MdWork: String = md(SwA, SwW1)

  def au(work: String, mention: String, researcher: String): String =
    r(StableIds.authorship(work, mention, researcher))

  private val dblpRef = SnapshotRef(SourceType.Dblp, DblpSnap)
  private val oaRef = SnapshotRef(SourceType.OpenAlex, OaSnap)
  private val hadoopRef = SnapshotRef(SourceType.ScholarChain, HadoopLabel)

  private def own(src: SourceType, snap: String, recordId: String): Provenance =
    Provenance(src, snap, Vector(recordId), HadoopRun, 1, Vector.empty, None)

  private def derived(
      ids: Seq[String],
      ups: Seq[SnapshotRef],
      run: String,
      label: String,
      policy: Option[String]
  ) =
    Provenance(
      SourceType.ScholarChain,
      label,
      IdEncoding.sortedDistinct(ids),
      run,
      1,
      ups.toVector,
      policy
    )

  private def mention(
      src: SourceType,
      snap: String,
      key: String,
      workId: String,
      pos: Int,
      name: String,
      inst: Vector[String]
  ) =
    AuthorMention(
      mentionId = r(StableIds.authorMention(src, key, pos)),
      schemaVersion = 1,
      workId = workId,
      position = pos,
      rawName = name,
      normalizedName = name.toLowerCase(java.util.Locale.ROOT),
      orcid = None,
      sourceAuthorIds = Vector.empty,
      institutionIds = inst,
      provenance = own(src, snap, key)
    )

  val works: Vector[WorkRecord] = Vector(
    WorkRecord(
      WorkA,
      1,
      SourceType.Dblp,
      DblpKey,
      "Paper A",
      "paper a",
      Some(2019),
      None,
      Some("10.1000/a"),
      None,
      Vector(
        mention(SourceType.Dblp, DblpSnap, DblpKey, WorkA, 1, "Ann Lee", Vector.empty),
        mention(SourceType.Dblp, DblpSnap, DblpKey, WorkA, 2, "Bob Ray", Vector.empty)
      ),
      None,
      own(SourceType.Dblp, DblpSnap, DblpKey)
    ),
    WorkRecord(
      WorkA,
      1,
      SourceType.OpenAlex,
      OaW1,
      "Paper A (OA)",
      "paper a oa",
      Some(2020),
      Some(Venue1),
      Some("10.1000/a"),
      None,
      Vector(mention(SourceType.OpenAlex, OaSnap, OaW1, WorkA, 1, "Ann Lee", Vector(Inst1))),
      None,
      own(SourceType.OpenAlex, OaSnap, OaW1)
    ),
    WorkRecord(
      WorkW2,
      1,
      SourceType.OpenAlex,
      OaW2,
      "Paper B",
      "paper b",
      Some(2021),
      Some(Venue1),
      None,
      None,
      Vector(
        mention(SourceType.OpenAlex, OaSnap, OaW2, WorkW2, 1, "Ann Lee", Vector(Inst1)),
        mention(SourceType.OpenAlex, OaSnap, OaW2, WorkW2, 2, "Cat Day", Vector.empty)
      ),
      None,
      own(SourceType.OpenAlex, OaSnap, OaW2)
    )
  )

  private def snapOf(w: WorkRecord): SnapshotRef =
    if (w.source == SourceType.Dblp) dblpRef else oaRef
  private def swOf(w: WorkRecord): String = r(StableIds.sourceWork(w.source, w.sourceRecordId))

  def teamsOf(ws: Vector[WorkRecord]): Vector[MentionTeam] = ws.map(w =>
    MentionTeam(
      swOf(w),
      1,
      w.source,
      w.sourceRecordId,
      w.workId,
      w.year,
      w.authors.map(_.mentionId),
      w.authors.size,
      derived(Seq(swOf(w)), Seq(snapOf(w)), HadoopRun, HadoopLabel, None)
    )
  )

  val teams: Vector[MentionTeam] = teamsOf(works)

  def mentionAuthorshipsOf(ws: Vector[WorkRecord]): Vector[MentionAuthorship] = ws.flatMap(w =>
    w.authors.map(a =>
      MentionAuthorship(
        a.mentionId,
        1,
        swOf(w),
        w.source,
        w.sourceRecordId,
        w.workId,
        a.position,
        w.authors.size,
        w.year,
        derived(Seq(swOf(w)), Seq(snapOf(w)), HadoopRun, HadoopLabel, None)
      )
    )
  )

  val mentionAuthorships: Vector[MentionAuthorship] = mentionAuthorshipsOf(works)

  def pairsOf(ws: Vector[WorkRecord]): Vector[MentionPairCandidate] =
    ws.filter(_.authors.size == 2).map { w =>
      val (a, b) = r(Pairs.canonical(w.authors(0).mentionId, w.authors(1).mentionId))
      val pa = w.authors.find(_.mentionId == a).get.position
      val pb = w.authors.find(_.mentionId == b).get.position
      MentionPairCandidate(
        r(StableIds.mentionPair(a, b)),
        1,
        a,
        b,
        pa,
        pb,
        2,
        swOf(w),
        w.source,
        w.sourceRecordId,
        w.workId,
        w.year,
        derived(Seq(swOf(w)), Seq(snapOf(w)), HadoopRun, HadoopLabel, None)
      )
    }

  val pairs: Vector[MentionPairCandidate] = pairsOf(works)

  /**
   * `n` extra DBLP works `conf/x/J01`... (2019; Ann at 1, Bob at 2), each its own resolved work
   * `w1:doi:10.1000/jNN`: with n = 21, Ann and Bob share 22 works in `w2016-2020` (review R-S2 F5).
   */
  def jointWorks(count: Int): Vector[WorkRecord] = (1 to count).toVector.map { i =>
    val key = f"conf/x/J$i%02d"
    val id = f"w1:doi:10.1000/j$i%02d"
    WorkRecord(
      id,
      1,
      SourceType.Dblp,
      key,
      s"Joint $i",
      s"joint $i",
      Some(2019),
      None,
      Some(f"10.1000/j$i%02d"),
      None,
      Vector(
        mention(SourceType.Dblp, DblpSnap, key, id, 1, "Ann Lee", Vector.empty),
        mention(SourceType.Dblp, DblpSnap, key, id, 2, "Bob Ray", Vector.empty)
      ),
      None,
      own(SourceType.Dblp, DblpSnap, key)
    )
  }

  val topics: Vector[Topic] =
    Vector(
      Topic(Topic1, 1, "Graphs", None, Vector.empty, own(SourceType.OpenAlex, OaSnap, "T10001"))
    )
  val workTopics: Vector[SourceWorkTopic] = Vector(OaW1 -> SwW1, OaW2 -> SwW2).map((key, sw) =>
    SourceWorkTopic(
      sw,
      1,
      SourceType.OpenAlex,
      key,
      works.find(_.sourceRecordId == key).get.workId,
      "topics/0",
      Some(Topic1),
      "Graphs",
      Some(0.9),
      own(SourceType.OpenAlex, OaSnap, key)
    )
  )
  val venues: Vector[Venue] =
    Vector(
      Venue(
        Venue1,
        1,
        "Journal of Graphs",
        VenueType.Journal,
        Vector.empty,
        own(SourceType.OpenAlex, OaSnap, "S20001")
      )
    )
  val institutions: Vector[Institution] =
    Vector(
      Institution(
        Inst1,
        1,
        "Uni A",
        Some("US"),
        Vector.empty,
        own(SourceType.OpenAlex, OaSnap, "I30001")
      )
    )

  private val erUps = Seq(dblpRef, oaRef)
  private def cr(
      id: String,
      name: String,
      mentions: Vector[String],
      orcid: Option[String],
      anchor: ExternalId
  ) =
    CanonicalResearcher(
      id,
      1,
      name,
      Vector(name),
      orcid,
      anchor,
      Vector.empty,
      IdEncoding.sortedDistinct(mentions),
      Vector.empty,
      "er-cluster-v1",
      derived(mentions, erUps, ErRun, ErLabel, Some("er-cluster-v1"))
    )

  val researchers: Vector[CanonicalResearcher] = Vector(
    cr(Ann, "Ann Lee", Vector(M1, M3, M4), Some(Orcid), ExternalId("orcid", Orcid)),
    cr(Bob, "Bob Ray", Vector(M2), None, ExternalId("mention", M2)),
    cr(Cat, "Cat Day", Vector(M5), None, ExternalId("mention", M5))
  )

  val resolvedWorkOf: Map[String, String] = Map(SwA -> WorkA, SwW1 -> WorkA, SwW2 -> WorkW2)
  private val swOfMention: Map[String, String] =
    Map(M1 -> SwA, M2 -> SwA, M3 -> SwW1, M4 -> SwW2, M5 -> SwW2)

  def authorship(
      m: String,
      researcher: String,
      decision: Option[String],
      conf: Double
  ): AuthorshipRecord = {
    val work = resolvedWorkOf(swOfMention(m))
    val pos = mentionAuthorships.find(_.mentionId == m).get.position
    AuthorshipRecord(
      au(work, m, researcher),
      1,
      work,
      m,
      researcher,
      pos,
      decision,
      conf,
      derived(Seq(m, swOfMention(m)) ++ decision, erUps, ErRun, ErLabel, Some("er-authorship-v1"))
    )
  }

  val authorships: Vector[AuthorshipRecord] = Vector(
    authorship(M1, Ann, Some(MdAnn13), 0.99),
    authorship(M3, Ann, Some(MdAnn13), 0.99),
    authorship(M4, Ann, Some(MdAnn14), 0.97),
    authorship(M2, Bob, None, 1.0),
    authorship(M5, Cat, None, 1.0)
  )

  val resolvedWorks: Vector[ResolvedWork] = Vector(
    ResolvedWork(
      SwA,
      1,
      WorkA,
      WorkA,
      IdEncoding.sortedDistinct(Seq(SwA, SwW1)),
      Vector(MdWork),
      ResolvedWork.PolicyVersion,
      ErRun
    ),
    ResolvedWork(
      SwW1,
      1,
      WorkA,
      WorkA,
      IdEncoding.sortedDistinct(Seq(SwA, SwW1)),
      Vector(MdWork),
      ResolvedWork.PolicyVersion,
      ErRun
    ),
    ResolvedWork(
      SwW2,
      1,
      WorkW2,
      WorkW2,
      Vector(SwW2),
      Vector.empty,
      ResolvedWork.PolicyVersion,
      ErRun
    )
  )

  private def decision(a: String, b: String, outcome: MatchOutcome): MatchDecision =
    MatchDecision(
      md(a, b),
      1,
      a,
      b,
      Map("score" -> 0.5),
      Vector("fixture"),
      None,
      outcome,
      0.5,
      Vector("FIXTURE"),
      ErPolicy,
      "2026-11-16T00:00:00Z",
      ErRun,
      derived(Seq(a, b), Seq(hadoopRef), ErRun, ErLabel, Some(ErPolicy))
    )

  val decisions: Vector[MatchDecision] = Vector(
    decision(M1, M3, MatchOutcome.Accepted),
    decision(M1, M4, MatchOutcome.Accepted),
    decision(M2, M5, MatchOutcome.Rejected),
    decision(M1, M5, MatchOutcome.Unresolved),
    decision(SwA, SwW1, MatchOutcome.Accepted)
  )

  // ---------------------------------------------------------------------------------------------
  // Writing.
  // ---------------------------------------------------------------------------------------------

  /** The roots of one written tree (absolute `file://` URIs without a trailing slash). */
  final case class Tree(base: Path, curatedRoot: String, erRoot: String, graphRoot: String) {
    def erRunDir: Path =
      base.resolve("er").resolve("derived/entity-resolution").resolve(s"run=$ErLabel")
    def graphDir: Path = base.resolve("graph-out")
  }

  def uri(p: Path): String = p.toUri.toString.stripSuffix("/")

  def gzLines[A: ReadWriter](records: Seq[A]): Array[Byte] = {
    val bos = new ByteArrayOutputStream()
    val gz = new GZIPOutputStream(bos)
    records.foreach(a => gz.write((Json.canonicalLine(a) + "\n").getBytes(StandardCharsets.UTF_8)))
    gz.close()
    bos.toByteArray
  }

  private def localPath(folderUri: String): Path = Path.of(new java.net.URI(folderUri))

  private def writeFolder[A: ReadWriter: Validator](
      folderUri: String,
      file: String,
      records: Seq[A]
  ): Unit = {
    records.foreach(a =>
      assert(Validation.errors(a).isEmpty, s"fixture record invalid: ${Validation.errors(a)}")
    )
    val dir = JFiles.createDirectories(localPath(folderUri))
    JFiles.write(dir.resolve(file), gzLines(records))
    JFiles.write(dir.resolve("_SUCCESS"), Array.emptyByteArray)
  }

  private def manifest(
      runId: String,
      label: String,
      stage: String,
      inputs: Vector[RunInput],
      parents: Vector[String],
      policies: Map[String, String]
  ) =
    RunManifest(
      runId,
      1,
      stage,
      s"fixture-$stage",
      "2026-11-16T00:00:00Z",
      inputs,
      parents,
      policies,
      Map.empty,
      Provenance(
        SourceType.ScholarChain,
        label,
        IdEncoding.sortedDistinct(
          inputs.map(i => r(StableIds.datasetSnapshot(i.sourceType, i.snapshot)))
        ),
        runId,
        1,
        inputs.map(i => SnapshotRef(i.sourceType, i.snapshot)).distinct,
        None
      )
    )

  /**
   * Writes the tree under `base`. `erParentRun` replaces the Hadoop run recorded in the
   * entity-resolution manifest (the mismatch test). `hadoopPolicies` and `erPolicies` replace the
   * policy versions of the two run manifests (the policy-version tests). The ER marker is written
   * last, over the files.
   */
  def write(
      base: Path,
      erParentRun: String = HadoopRun,
      hadoopPolicies: Map[String, String] = Map("curated-layout" -> CuratedLayout.Version),
      erPolicies: Map[String, String] = InputDiscovery.ExpectedErPolicyVersions ++ Map(
        "scoring" -> "er-v1"
      ),
      joint: Int = 0
  ): Tree = {
    val extra = jointWorks(joint)
    val allWorks = works ++ extra
    val extraAuthorships = extra.flatMap { w =>
      val sw = swOf(w)
      w.authors.map { m =>
        val who = if (m.position == 1) Ann else Bob
        AuthorshipRecord(
          au(w.workId, m.mentionId, who),
          1,
          w.workId,
          m.mentionId,
          who,
          m.position,
          None,
          1.0,
          derived(Seq(m.mentionId, sw), erUps, ErRun, ErLabel, Some("er-authorship-v1"))
        )
      }
    }
    def extraMentions(pos: Int) = extra.map(_.authors(pos - 1).mentionId)
    val allResearchers =
      if (joint == 0) researchers
      else
        Vector(
          cr(
            Ann,
            "Ann Lee",
            Vector(M1, M3, M4) ++ extraMentions(1),
            Some(Orcid),
            ExternalId("orcid", Orcid)
          ),
          cr(Bob, "Bob Ray", Vector(M2) ++ extraMentions(2), None, ExternalId("mention", M2)),
          researchers(2)
        )
    val allResolved = resolvedWorks ++ extra.map(w =>
      ResolvedWork(
        swOf(w),
        1,
        w.workId,
        w.workId,
        Vector(swOf(w)),
        Vector.empty,
        ResolvedWork.PolicyVersion,
        ErRun
      )
    )
    val curatedRoot = uri(base.resolve("curated-root"))
    val erRoot = uri(base.resolve("er"))
    val graphRoot = uri(base.resolve("graph-out"))
    import CuratedLayout.RecordTypes as RT
    def sn(rt: String, src: SourceType, snap: String) = r(
      CuratedLayout.sourceNormalized(curatedRoot, rt, src, snap, HadoopRun)
    )
    def dv(rt: String) = r(CuratedLayout.derived(curatedRoot, rt, HadoopRun))
    val part = "part-r-00000.jsonl.gz"
    writeFolder(
      sn(RT.Works, SourceType.Dblp, DblpSnap),
      part,
      allWorks.filter(_.source == SourceType.Dblp)
    )
    writeFolder(
      sn(RT.Works, SourceType.OpenAlex, OaSnap),
      part,
      works.filter(_.source == SourceType.OpenAlex)
    )
    writeFolder(
      sn(RT.AuthorMentions, SourceType.Dblp, DblpSnap),
      part,
      allWorks.filter(_.source == SourceType.Dblp).flatMap(_.authors)
    )
    writeFolder(
      sn(RT.AuthorMentions, SourceType.OpenAlex, OaSnap),
      part,
      works.filter(_.source == SourceType.OpenAlex).flatMap(_.authors)
    )
    writeFolder(sn(RT.Topics, SourceType.OpenAlex, OaSnap), part, topics)
    writeFolder(sn(RT.WorkTopics, SourceType.OpenAlex, OaSnap), part, workTopics)
    writeFolder(sn(RT.Venues, SourceType.OpenAlex, OaSnap), part, venues)
    writeFolder(sn(RT.Institutions, SourceType.OpenAlex, OaSnap), part, institutions)
    // An empty but complete optional folder (DBLP produces no topics): only _SUCCESS.
    JFiles.createDirectories(localPath(sn(RT.Topics, SourceType.Dblp, DblpSnap)))
    JFiles.write(
      localPath(sn(RT.Topics, SourceType.Dblp, DblpSnap)).resolve("_SUCCESS"),
      Array.emptyByteArray
    )
    writeFolder(dv(RT.MentionTeams), part, teamsOf(allWorks))
    writeFolder(dv(RT.MentionAuthorships), part, mentionAuthorshipsOf(allWorks))
    writeFolder(dv(RT.MentionPairCandidates), part, pairsOf(allWorks))
    val hadoopManifestUri = r(CuratedLayout.runManifest(curatedRoot, HadoopRun))
    val hm = manifest(
      HadoopRun,
      HadoopLabel,
      "hadoop-ingest",
      Vector(
        RunInput(SourceType.Dblp, DblpSnap, "file:///fixture/dblp.xml"),
        RunInput(SourceType.OpenAlex, OaSnap, "file:///fixture/oa.jsonl")
      ),
      Vector.empty,
      hadoopPolicies
    )
    JFiles.createDirectories(localPath(hadoopManifestUri).getParent)
    JFiles.writeString(localPath(hadoopManifestUri), Json.canonicalLine(hm) + "\n")

    import ResolutionLayout.Dirs
    def er(name: String) = r(ResolutionLayout.dir(erRoot, ErRun, name))
    writeFolder(er(Dirs.CanonicalResearchers), "part-00000.jsonl.gz", allResearchers)
    writeFolder(er(Dirs.Authorships), "part-00000.jsonl.gz", authorships ++ extraAuthorships)
    writeFolder(er(Dirs.ResolvedWorks), "resolved-works.jsonl.gz", allResolved)
    writeFolder(er(Dirs.ResolvedDecisions), "part-00000.jsonl.gz", decisions)
    writeFolder(er(Dirs.MatchDecisions), "part-00000.jsonl.gz", decisions)
    val em = manifest(
      ErRun,
      ErLabel,
      "entity-resolution",
      Vector(RunInput(SourceType.ScholarChain, HadoopLabel, dv(RT.MentionTeams))),
      Vector(erParentRun),
      erPolicies
    )
    val runDir = localPath(r(ResolutionLayout.runDir(erRoot, ErRun)))
    JFiles.writeString(
      runDir.resolve(ResolutionLayout.Files.RunManifest),
      Json.canonicalLine(em) + "\n"
    )
    writeErMarker(runDir)
    Tree(base, curatedRoot, erRoot, graphRoot)
  }

  /** (Re)writes the ER marker from the current folder listing. */
  def writeErMarker(runDir: Path): Unit = {
    val marker = r(
      RunCompletion
        .build(
          ErRun,
          "entity-resolution",
          Seq(HadoopRun),
          InputDiscovery.ExpectedErPolicyVersions,
          "fixture",
          listing(runDir)
        )
        .left
        .map(_.mkString("; "))
    )
    JFiles.writeString(runDir.resolve(RunCompletion.FileName), RunCompletion.render(marker))
  }

  /** Marker entries of every regular file under `dir`, relative to it. */
  def listing(dir: Path): Vector[RunCompleteFile] = {
    val s = JFiles.walk(dir)
    try
      s.iterator().asScala.filter(p => JFiles.isRegularFile(p)).toVector.map { p =>
        val rel = dir.relativize(p).toString.replace('\\', '/')
        val bytes = JFiles.readAllBytes(p)
        val sha =
          MessageDigest.getInstance("SHA-256").digest(bytes).map(b => f"${b & 0xff}%02x").mkString
        val records =
          if (rel.endsWith(".jsonl.gz")) Some(RunCompletion.countLines(Files.gunzip(bytes)))
          else if (rel.endsWith(".jsonl")) Some(RunCompletion.countLines(bytes))
          else None
        RunCompleteFile(rel, bytes.length.toLong, sha, records)
      }
    finally s.close()
  }

  def deleteRecursively(p: Path): Unit =
    if (JFiles.exists(p)) {
      val s = JFiles.walk(p)
      try s.sorted(Comparator.reverseOrder[Path]()).forEach(f => JFiles.delete(f))
      finally s.close()
    }

  /** Every regular file under `p` (empty when `p` does not exist). */
  def filesUnder(p: Path): Vector[Path] =
    if (!JFiles.exists(p)) Vector.empty
    else {
      val s = JFiles.walk(p)
      try s.iterator().asScala.filter(x => JFiles.isRegularFile(x)).toVector
      finally s.close()
    }

  val ConfigText: String =
    """scholarchain.graph {
      |  windows { first-end = 2015, second-start = 2016, second-end = 2020, third-start = 2021, query-window = true }
      |  shuffle-partitions = 4
      |  checkpoint-interval = 2
      |  paths { max-hops = 4, max-sources = 50, sampled-sources = 10, benchmark-pairs = "default" }
      |  communities { label-propagation-iterations = 10 }
      |  metrics { max-listed-works = 20 }
      |}
      |""".stripMargin
}
