package scholarchain.hadoop.jobs

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.io.{LongWritable, NullWritable, Text}
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import org.apache.hadoop.mapreduce.{Mapper, Reducer, TaskInputOutputContext}
import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validators}
import scholarchain.hadoop.common.*
import upickle.default.ReadWriter

/**
 * The feature inputs of one entity (`feature-profile-v1`, hadoop-owned working format): its ID and
 * only the fields the features of [[PreliminaryFeatures]] read, copied from its curated records (no
 * provenance, so two snapshots of one record give one equal part).
 */
final case class FeatureProfile(
    id: String,
    workId: Option[String] = None,
    name: Option[String] = None,
    orcid: Option[String] = None,
    title: Option[String] = None,
    doi: Option[String] = None,
    year: Option[Int] = None
) derives ReadWriter {

  /** This profile's fields, each completed from `o` when unset here. */
  def orElse(o: FeatureProfile): FeatureProfile =
    FeatureProfile(
      id,
      workId.orElse(o.workId),
      name.orElse(o.name),
      orcid.orElse(o.orcid),
      title.orElse(o.title),
      doi.orElse(o.doi),
      year.orElse(o.year)
    )
}

object FeatureProfile {

  /** Part tags, in the order the join reducer reads them. */
  val AuthorshipPart = 'A'
  val MentionPart = 'M'
  val WorkPart = 'W'

  def ofMention(m: AuthorMention): FeatureProfile =
    FeatureProfile(m.mentionId, Some(m.workId), Some(m.normalizedName), m.orcid)

  def ofAuthorship(a: MentionAuthorship): FeatureProfile =
    FeatureProfile(a.mentionId, workId = Some(a.workId), year = a.year)

  def ofWork(sourceWorkId: String, w: WorkRecord): FeatureProfile =
    FeatureProfile(
      sourceWorkId,
      workId = Some(w.workId),
      title = Some(w.normalizedTitle),
      doi = w.doi,
      year = w.year
    )
}

/**
 * One block member joined with its profile (`candidate-member-v1`, the working output of
 * `candidate-member-join`). `profile` is None when the member had no curated record part.
 */
final case class JoinedMember(
    format: String,
    runId: String,
    candidateKind: String,
    blockKey: String,
    subBlock: Int,
    member: BlockMember,
    profile: Option[FeatureProfile],
    // work order HP3: the parents of a `candidate-refine` block (omitted when empty), part of the
    // written block's identity
    parents: Vector[String] = Vector.empty
) derives ReadWriter {

  /** The sub-block field of the shuffle keys: the 10-digit sub-block, then the parents (HP3). */
  def subKey: String = CandidateJobs.subKey(subBlock, parents)
}

/**
 * One pair of one written (sub-)block (`candidate-pair-v1`, the working output of
 * `candidate-pair-features`): the candidate ID, the canonical sides with their block members, the
 * block key and the features computed from the two profiles (without `blockKeyCount`, which
 * `match-candidates` adds after de-duplication).
 */
final case class PairOccurrence(
    format: String,
    runId: String,
    candidateKind: String,
    candidateId: String,
    leftId: String,
    rightId: String,
    blockKey: String,
    features: Map[String, Double],
    left: BlockMember,
    right: BlockMember
) derives ReadWriter

/**
 * The deterministic preliminary features of README job 5, feature set
 * `hadoop-preliminary-features-v1` (HADOOP.md, "Job 5 … Feature set"). Pure functions; no score,
 * weight, threshold or decision (P4-2). A feature that cannot be computed is omitted.
 */
object PreliminaryFeatures {
  val Version = "hadoop-preliminary-features-v1"

  val SameSource = "sameSource"

  /**
   * Distinct keys of the written blocks that emitted the pair; depends on `max-block-size` and the
   * oversize-block policy (see [[CandidateJobs.candidate]], review R9-MINOR-3).
   */
  val BlockKeyCount = "blockKeyCount"
  val NormalizedNameEqual = "normalizedNameEqual"
  val NameTokenJaccard = "nameTokenJaccard"
  val OrcidEqual = "orcidEqual"
  val SameWorkId = "sameWorkId"
  val YearDistance = "yearDistance"
  val NormalizedTitleEqual = "normalizedTitleEqual"
  val TitleTokenJaccard = "titleTokenJaccard"
  val WorkIdEqual = "workIdEqual"
  val DoiEqual = "doiEqual"

  /** Every feature a candidate of `kind` can carry, in documentation order. */
  def vocabulary(kind: MatchCandidateKind): Vector[String] = kind match {
    case MatchCandidateKind.MentionMention =>
      Vector(
        SameSource,
        BlockKeyCount,
        NormalizedNameEqual,
        NameTokenJaccard,
        OrcidEqual,
        SameWorkId,
        YearDistance
      )
    case MatchCandidateKind.WorkWork =>
      Vector(
        SameSource,
        BlockKeyCount,
        NormalizedTitleEqual,
        TitleTokenJaccard,
        YearDistance,
        WorkIdEqual,
        DoiEqual
      )
    case MatchCandidateKind.MentionPersonRecord => Vector.empty
  }

  private def flag(b: Boolean): Double = if (b) 1.0 else 0.0

  /**
   * |A ∩ B| / |A ∪ B| of the sets of words of two core-normalized texts, split at the single space
   * that core normalization leaves between words; None when either has no word.
   */
  def wordJaccard(a: String, b: String): Option[Double] = {
    val x = a.split(' ').iterator.filter(_.nonEmpty).toSet
    val y = b.split(' ').iterator.filter(_.nonEmpty).toSet
    if (x.isEmpty || y.isEmpty) None
    else Some((x intersect y).size.toDouble / (x union y).size.toDouble)
  }

  private def both[A, B](l: Option[A], r: Option[A])(f: (A, A) => B): Option[B] =
    for (a <- l; b <- r) yield f(a, b)

  /**
   * The features of one pair (`blockKeyCount` excluded). The sides' block members give
   * `sameSource`; every other feature needs the profiles and is omitted without its input.
   */
  def of(
      kind: MatchCandidateKind,
      left: BlockMember,
      lp: Option[FeatureProfile],
      right: BlockMember,
      rp: Option[FeatureProfile]
  ): Map[String, Double] = {
    def f[A](g: FeatureProfile => Option[A]): (Option[A], Option[A]) =
      (lp.flatMap(g), rp.flatMap(g))
    val common = Vector(SameSource -> Some(flag(left.source == right.source)))
    val year = {
      val (a, b) = f(_.year)
      YearDistance -> both(a, b)((x, y) => math.abs(x - y).toDouble)
    }
    val specific = kind match {
      case MatchCandidateKind.MentionMention =>
        val (n1, n2) = f(_.name)
        val (o1, o2) = f(_.orcid)
        val (w1, w2) = f(_.workId)
        Vector(
          NormalizedNameEqual -> both(n1, n2)((a, b) => flag(a == b)),
          NameTokenJaccard -> both(n1, n2)(wordJaccard).flatten,
          OrcidEqual -> both(o1, o2)((a, b) => flag(a == b)),
          SameWorkId -> both(w1, w2)((a, b) => flag(a == b)),
          year
        )
      case MatchCandidateKind.WorkWork =>
        val (t1, t2) = f(_.title)
        val (w1, w2) = f(_.workId)
        val (d1, d2) = f(_.doi)
        Vector(
          NormalizedTitleEqual -> both(t1, t2)((a, b) => flag(a == b)),
          TitleTokenJaccard -> both(t1, t2)(wordJaccard).flatten,
          year,
          WorkIdEqual -> both(w1, w2)((a, b) => flag(a == b)),
          DoiEqual -> both(d1, d2)((a, b) => flag(a == b))
        )
      case MatchCandidateKind.MentionPersonRecord =>
        throw new IllegalArgumentException("MENTION_PERSON_RECORD is deferred (HADOOP.md, job 5)")
    }
    (common ++ specific).collect { case (k, Some(v)) => k -> v }.toMap
  }
}

/**
 * README Phase 4 job 5 (HADOOP.md, "Job 5: candidate feature construction"): three MapReduce jobs,
 * `candidate-member-join`, `candidate-pair-features` and `match-candidates`.
 */
object CandidateJobs {
  val JoinName = "candidate-member-join"
  val PairsName = "candidate-pair-features"
  val CandidatesName = "match-candidates"

  val MemberFormat = "candidate-member-v1"
  val PairFormat = "candidate-pair-v1"

  /** Driver-set: the role of each qualified input URI of `candidate-member-join`. */
  val RolesKey = "scholarchain.hadoop.candidate-input-roles"

  val BlocksRole = "blocks"
  val MentionsRole = "mentions"
  val WorksRole = "works"
  val AuthorshipsRole = "authorships"

  val JoinGroup = "ScholarChain.CandidateJoin"
  val PairsGroup = "ScholarChain.CandidatePairs"
  val CandidatesGroup = "ScholarChain.MatchCandidates"
  val OmittedGroup = "ScholarChain.FeatureOmitted"

  val BlockLines = "BLOCK_LINES"
  val BlockReferences = "BLOCK_REFERENCES"
  val ProfileParts = "PROFILE_PARTS"
  val MembersJoined = "MEMBERS_JOINED"
  val MembersWithoutRecord = "MEMBERS_WITHOUT_RECORD"
  val MembersAllPartsConflicted = "MEMBERS_ALL_PARTS_CONFLICTED"
  val ProfileConflicts = "PROFILE_CONFLICTS"
  val RecordsWithoutBlock = "RECORDS_WITHOUT_BLOCK"

  val SubBlocks = "SUB_BLOCKS"
  val Members = "MEMBERS"
  val PairOccurrences = "PAIR_OCCURRENCES"

  /**
   * Work order HX3 item 2 (self-pair guard): members of one written block whose entity ID equals
   * the previous member's (not produced by job 4 or `candidate-refine`, which merge copies); each
   * is merged into the previous one, so no pair has `left == right`.
   */
  val DuplicateMembers = "DUPLICATE_MEMBERS_MERGED"

  /**
   * Adds one member of a written block (members arrive sorted by entity ID) to `ms`: a copy of the
   * last member's entity is merged into it (provenance unioned, commutative; the profile is the
   * entity's one join result, equal for every copy) and `true` is returned; otherwise it is
   * appended and `false` is returned. So `ms` never holds one entity twice and no self-pair can be
   * formed.
   */
  def addMember(
      ms: scala.collection.mutable.ArrayBuffer[JoinedMember],
      j: JoinedMember
  ): Boolean =
    if (ms.nonEmpty && ms.last.member.id == j.member.id) {
      val prev = ms.last
      ms(ms.size - 1) = prev.copy(member = prev.member.merge(j.member))
      true
    } else {
      ms += j
      false
    }

  val CandidatesWritten = "CANDIDATES_WRITTEN"
  val DuplicatePairsMerged = "DUPLICATE_PAIRS_MERGED"
  val CandidatesRejected = "CANDIDATES_REJECTED"
  val OccurrencesRejected = "OCCURRENCES_REJECTED"

  /** Candidates written of one kind: `CANDIDATES_<kind wire value>`. */
  def candidatesOf(kind: MatchCandidateKind): String = s"CANDIDATES_${kind.wire}"

  /** The omission counter of one feature: `<kind wire value>.<feature>`. */
  def omitted(kind: MatchCandidateKind, feature: String): String = s"${kind.wire}.$feature"

  def setRoles(conf: Configuration, m: Map[String, String]): Unit =
    conf.set(RolesKey, upickle.default.write(m))

  def roles(conf: Configuration): Map[String, String] =
    Option(conf.get(RolesKey))
      .map(upickle.default.read[Map[String, String]](_))
      .getOrElse(Map.empty)

  /** Zero-padded sub-block number, so numeric order equals byte order. */
  def sub(n: Int): String = f"$n%010d"

  /**
   * The written-block part of the shuffle keys: [[sub]], followed for a `candidate-refine` block by
   * `\u0002` and its parents joined by `\u0002` (block keys hold no control character, so the field
   * is unambiguous); unchanged for every block without parents (work order HP3).
   */
  def subKey(n: Int, parents: Vector[String]): String =
    if (parents.isEmpty) sub(n) else s"${sub(n)}\u0002${parents.mkString("\u0002")}"

  /** The upstream dataset snapshots of a block member. */
  def upstream(m: BlockMember): Either[String, Vector[SnapshotRef]] =
    SourceType
      .fromWire(m.source)
      .toRight(s"unknown member source '${m.source}'")
      .map(s => m.snapshots.map(SnapshotRef(s, _)))

  /**
   * The `MatchCandidate` of one de-duplicated pair: the merged sides, the sorted distinct block
   * keys, the occurrence features plus `blockKeyCount`, derived provenance of `runId`.
   *
   * `blockKeyCount` is the number of distinct keys of the **written** blocks (sub-blocks included)
   * that emitted the pair, not of every key the two entities share: a key whose block was oversize
   * counts only when the pair landed in one written sub-block (`chunk-sorted-v1`), and never under
   * `skip-oversize-v1`. So it depends on `max-block-size` and the oversize-block policy, which are
   * run parameters (run manifest), not part of the feature-set version or the `mc1:` ID (review
   * R9-MINOR-3; HADOOP.md, job 5 feature set).
   */
  def candidate(
      o: PairOccurrence,
      left: BlockMember,
      right: BlockMember,
      blockKeys: Vector[String],
      runId: String
  ): Either[String, MatchCandidate] =
    for {
      kind <- MatchCandidateKind
        .fromWire(o.candidateKind)
        .toRight(s"unknown kind ${o.candidateKind}")
      label <- RunIds.snapshotLabel(runId)
      ul <- upstream(left)
      ur <- upstream(right)
      p0 = Provenance(
        sourceType = SourceType.ScholarChain,
        snapshot = label,
        sourceRecordIds = IdEncoding.sortedDistinct(Vector(o.leftId, o.rightId)),
        runId = runId,
        schemaVersion = SchemaVersions.Current,
        upstreamSnapshots = (ul ++ ur).distinct,
        policyVersion = None
      )
      // core's merge gives the canonical (sorted, distinct) upstream order
      p <- PairConsolidation.mergeProvenance(p0, p0)
    } yield MatchCandidate(
      candidateId = o.candidateId,
      schemaVersion = SchemaVersions.Current,
      candidateKind = kind,
      leftId = o.leftId,
      rightId = o.rightId,
      blockKeys = IdEncoding.sortedDistinct(blockKeys),
      features =
        o.features + (PreliminaryFeatures.BlockKeyCount -> blockKeys.distinct.size.toDouble),
      featureSetVersion = PreliminaryFeatures.Version,
      provenance = p
    )

  /** A map-side `SCHEMA_FAILURE` reject keyed `R\t<uri>\t<offset>` (streamed by the reducers). */
  def mapReject(
      ctx: TaskInputOutputContext[?, ?, Text, Text],
      uri: String,
      offset: Long,
      line: String,
      msg: String
  ): Unit = {
    val e = JobSupport.lineReject(uri, offset, line, RejectReasons.SchemaFailure, msg)
    ctx.write(ShuffleKeys.of("R", uri, ShuffleKeys.offset(offset)), Values.env(e))
  }

  /** Streams the rejects of one input file (already in line-offset order) to `rejects/`. */
  def writeRejects(
      ctx: TaskInputOutputContext[?, ?, ?, ?],
      mos: MultipleOutputs[NullWritable, Text],
      job: String,
      runId: String,
      values: java.lang.Iterable[Text]
  ): Unit =
    values.asScala.iterator.foreach { v =>
      val e = Envelope
        .parse(v)
        .fold(m => throw new IllegalStateException(s"bad reject envelope: $m"), identity)
      JobSupport.writeReject(ctx, mos, job, runId, e, e.reasonCode, e.reason)
    }
}

// ------------------------------------------------------------------ job 5a: candidate-member-join

class CandidateJoinMapper extends Mapper[LongWritable, Text, Text, Text] {
  private var uri = ""
  private var role = ""

  override def setup(ctx: Mapper[LongWritable, Text, Text, Text]#Context): Unit = {
    val conf = ctx.getConfiguration
    uri = JobSupport.fileUri(ctx.getInputSplit, conf)
    role = CandidateJobs
      .roles(conf)
      .getOrElse(uri, throw new IllegalStateException(s"input $uri was not listed by the driver"))
  }

  override def map(
      offset: LongWritable,
      value: Text,
      ctx: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit = {
    import Validators.given
    JobSupport.inc(ctx, Counters.Input)
    val line = value.toString
    def reject(msg: String): Unit = CandidateJobs.mapReject(ctx, uri, offset.get, line, msg)
    def part(tag: Char, p: FeatureProfile): Unit = {
      val json = Json.canonicalLine(p)
      val d = Envelope.sha256(json)
      ctx.write(ShuffleKeys.of("E", p.id, s"0$tag$d"), new Text(s"P$tag$d$json"))
      ctx.getCounter(CandidateJobs.JoinGroup, CandidateJobs.ProfileParts).increment(1)
      JobSupport.inc(ctx, Counters.Accepted)
    }
    role match {
      case CandidateJobs.BlocksRole =>
        Json.parse[CandidateBlock](line) match {
          case Left(m) => reject(m)
          case Right(b) if b.format != BlockingJob.BlockFormat =>
            reject(s"not a ${BlockingJob.BlockFormat} line: format '${b.format}'")
          case Right(b) =>
            JobSupport.inc(ctx, Counters.Accepted)
            ctx.getCounter(CandidateJobs.JoinGroup, CandidateJobs.BlockLines).increment(1)
            b.members.foreach { m =>
              val ref = JoinedMember(
                CandidateJobs.MemberFormat,
                b.runId,
                b.candidateKind,
                b.blockKey,
                b.subBlock,
                m,
                None,
                b.parents
              )
              ctx.write(
                ShuffleKeys.of(
                  "E",
                  m.id,
                  s"1${b.candidateKind}\u0001${b.blockKey}\u0001${ref.subKey}"
                ),
                new Text(s"B${Json.canonicalLine(ref)}")
              )
              ctx.getCounter(CandidateJobs.JoinGroup, CandidateJobs.BlockReferences).increment(1)
            }
        }
      case CandidateJobs.MentionsRole =>
        Json.parseValidated[AuthorMention](line) match {
          case Left(errs) => reject(errs.take(5).mkString("; "))
          case Right(m) => part(FeatureProfile.MentionPart, FeatureProfile.ofMention(m))
        }
      case CandidateJobs.AuthorshipsRole =>
        Json.parseValidated[MentionAuthorship](line) match {
          case Left(errs) => reject(errs.take(5).mkString("; "))
          case Right(a) => part(FeatureProfile.AuthorshipPart, FeatureProfile.ofAuthorship(a))
        }
      case CandidateJobs.WorksRole =>
        Json.parseValidated[WorkRecord](line) match {
          case Left(errs) => reject(errs.take(5).mkString("; "))
          case Right(w) =>
            StableIds.sourceWork(w.source, w.sourceRecordId) match {
              case Left(m) => reject(m)
              case Right(sw) => part(FeatureProfile.WorkPart, FeatureProfile.ofWork(sw, w))
            }
        }
      case other => throw new IllegalStateException(s"unknown candidate input role $other")
    }
  }
}

class CandidateJoinReducer extends Reducer[Text, Text, NullWritable, Text] {
  private var mos: MultipleOutputs[NullWritable, Text] = null
  private var runId = ""

  override def setup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = {
    mos = new MultipleOutputs(ctx)
    runId = JobKeys.runId(ctx.getConfiguration)
  }

  private def inc(ctx: Reducer[Text, Text, NullWritable, Text]#Context, name: String): Unit =
    ctx.getCounter(CandidateJobs.JoinGroup, name).increment(1)

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      ctx: Reducer[Text, Text, NullWritable, Text]#Context
  ): Unit =
    ShuffleKeys.split(key).head match {
      case "R" => CandidateJobs.writeRejects(ctx, mos, CandidateJobs.JoinName, runId, values)
      case "E" =>
        // at most one part per tag is held; references are written as they stream
        val parts = scala.collection.mutable.LinkedHashMap.empty[Char, (String, FeatureProfile)]
        val conflicted = scala.collection.mutable.Set.empty[Char]
        var profile: Option[FeatureProfile] = null
        var refs = 0L
        values.asScala.iterator.foreach { v =>
          val s = v.toString
          s.charAt(0) match {
            case 'P' =>
              val tag = s.charAt(1)
              val d = s.substring(2, 66)
              if (!conflicted(tag)) parts.get(tag) match {
                case None =>
                  parts(tag) = d -> upickle.default.read[FeatureProfile](s.substring(66))
                case Some((d0, _)) if d0 == d => JobSupport.inc(ctx, Counters.Duplicate)
                case Some(_) =>
                  parts.remove(tag)
                  conflicted += tag
                  inc(ctx, CandidateJobs.ProfileConflicts)
                  // the README-named standard counter carries the same value (R9-MINOR-2)
                  JobSupport.inc(ctx, Counters.Conflict)
              }
            case 'B' =>
              if (profile == null)
                profile = parts.values.map(_._2).reduceOption((a, b) => a.orElse(b))
              val ref = upickle.default.read[JoinedMember](s.substring(1))
              // review R9-NIT-1: "without record" only when the entity had no part at all; a
              // member whose every part conflicted is counted on its own (the conflicts are
              // already in PROFILE_CONFLICTS), never in both
              if (profile.isEmpty)
                inc(
                  ctx,
                  if (conflicted.isEmpty) CandidateJobs.MembersWithoutRecord
                  else CandidateJobs.MembersAllPartsConflicted
                )
              val out = ref.copy(runId = runId, profile = profile)
              mos.write(
                Outputs.Members,
                NullWritable.get,
                new Text(Json.canonicalLine(out)),
                "members/part"
              )
              inc(ctx, CandidateJobs.MembersJoined)
              refs += 1
            case other => throw new IllegalStateException(s"unknown join value tag $other")
          }
        }
        if (refs == 0 && (parts.nonEmpty || conflicted.nonEmpty))
          inc(ctx, CandidateJobs.RecordsWithoutBlock)
      case other => throw new IllegalStateException(s"unknown shuffle tag $other")
    }

  override def cleanup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = mos.close()
}

// --------------------------------------------------------------- job 5b: candidate-pair-features

class CandidatePairsMapper extends Mapper[LongWritable, Text, Text, Text] {
  private var uri = ""

  override def setup(ctx: Mapper[LongWritable, Text, Text, Text]#Context): Unit =
    uri = JobSupport.fileUri(ctx.getInputSplit, ctx.getConfiguration)

  override def map(
      offset: LongWritable,
      value: Text,
      ctx: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit = {
    JobSupport.inc(ctx, Counters.Input)
    val line = value.toString
    Json.parse[JoinedMember](line) match {
      case Right(j) if j.format == CandidateJobs.MemberFormat =>
        JobSupport.inc(ctx, Counters.Accepted)
        ctx.write(
          ShuffleKeys
            .of("S", j.candidateKind, j.blockKey, j.subKey, j.member.id),
          value
        )
      case Right(j) =>
        CandidateJobs.mapReject(ctx, uri, offset.get, line, s"unknown format '${j.format}'")
      case Left(m) => CandidateJobs.mapReject(ctx, uri, offset.get, line, m)
    }
  }
}

class CandidatePairsReducer extends Reducer[Text, Text, NullWritable, Text] {
  private var mos: MultipleOutputs[NullWritable, Text] = null
  private var runId = ""
  private var max = 0

  override def setup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = {
    mos = new MultipleOutputs(ctx)
    runId = JobKeys.runId(ctx.getConfiguration)
    max = ctx.getConfiguration.getInt(BlockingJob.MaxBlockSizeKey, 0)
    if (max < 2) throw new IllegalArgumentException(s"max-block-size must be at least 2, got $max")
  }

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      ctx: Reducer[Text, Text, NullWritable, Text]#Context
  ): Unit = {
    val parts = ShuffleKeys.split(key)
    parts.head match {
      case "R" => CandidateJobs.writeRejects(ctx, mos, CandidateJobs.PairsName, runId, values)
      case "S" =>
        val kind = MatchCandidateKind
          .fromWire(parts(1))
          .getOrElse(throw new IllegalStateException(s"unknown candidate kind ${parts(1)}"))
        val blockKey = parts(2)
        // members arrive sorted by entity ID; job 4 wrote at most max-block-size per sub-block
        val ms = scala.collection.mutable.ArrayBuffer.empty[JoinedMember]
        var merged = 0L
        values.asScala.iterator.foreach { v =>
          // HX3 item 2: a second copy of one entity is merged, never paired with itself
          if (CandidateJobs.addMember(ms, upickle.default.read[JoinedMember](v.toString)))
            merged += 1
          if (ms.size > max)
            throw new IllegalStateException(
              s"sub-block ${parts.drop(1).mkString(" ")} has more than max-block-size $max members"
            )
        }
        ctx.getCounter(CandidateJobs.PairsGroup, CandidateJobs.SubBlocks).increment(1)
        ctx.getCounter(CandidateJobs.PairsGroup, CandidateJobs.Members).increment(ms.size.toLong)
        if (merged > 0)
          ctx.getCounter(CandidateJobs.PairsGroup, CandidateJobs.DuplicateMembers).increment(merged)
        var pairs = 0L
        for (i <- ms.indices; j <- (i + 1) until ms.size) {
          val (l, r) =
            if (IdEncoding.compareUtf8(ms(i).member.id, ms(j).member.id) < 0) (ms(i), ms(j))
            else (ms(j), ms(i))
          val id = StableIds
            .matchCandidate(kind, l.member.id, r.member.id, PreliminaryFeatures.Version)
            .fold(m => throw new IllegalStateException(s"candidate ID: $m"), identity)
          val o = PairOccurrence(
            CandidateJobs.PairFormat,
            runId,
            kind.wire,
            id,
            l.member.id,
            r.member.id,
            blockKey,
            PreliminaryFeatures.of(kind, l.member, l.profile, r.member, r.profile),
            l.member,
            r.member
          )
          mos.write(
            Outputs.PairOccurrences,
            NullWritable.get,
            new Text(Json.canonicalLine(o)),
            "pairs/part"
          )
          pairs += 1
        }
        ctx.getCounter(CandidateJobs.PairsGroup, CandidateJobs.PairOccurrences).increment(pairs)
        // the README-named standard counter carries the same value (review R9-MINOR-2)
        JobSupport.inc(ctx, Counters.EmittedPairs, pairs)
      case other => throw new IllegalStateException(s"unknown shuffle tag $other")
    }
  }

  override def cleanup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = mos.close()
}

// ---------------------------------------------------------------------- job 5c: match-candidates

class MatchCandidatesMapper extends Mapper[LongWritable, Text, Text, Text] {
  private var uri = ""

  override def setup(ctx: Mapper[LongWritable, Text, Text, Text]#Context): Unit =
    uri = JobSupport.fileUri(ctx.getInputSplit, ctx.getConfiguration)

  override def map(
      offset: LongWritable,
      value: Text,
      ctx: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit = {
    JobSupport.inc(ctx, Counters.Input)
    val line = value.toString
    Json.parse[PairOccurrence](line) match {
      case Right(o) if o.format == CandidateJobs.PairFormat =>
        JobSupport.inc(ctx, Counters.Accepted)
        ctx.getCounter(CandidateJobs.CandidatesGroup, CandidateJobs.PairOccurrences).increment(1)
        ctx.write(
          ShuffleKeys.of("C", o.candidateId, o.blockKey),
          Values.located(uri, offset.get, line)
        )
      case Right(o) =>
        CandidateJobs.mapReject(ctx, uri, offset.get, line, s"unknown format '${o.format}'")
      case Left(m) => CandidateJobs.mapReject(ctx, uri, offset.get, line, m)
    }
  }
}

class MatchCandidatesReducer extends Reducer[Text, Text, NullWritable, Text] {
  private var mos: MultipleOutputs[NullWritable, Text] = null
  private var runId = ""

  override def setup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = {
    mos = new MultipleOutputs(ctx)
    runId = JobKeys.runId(ctx.getConfiguration)
  }

  private def inc(
      ctx: Reducer[Text, Text, NullWritable, Text]#Context,
      group: String,
      name: String,
      n: Long = 1L
  ): Unit = if (n != 0) ctx.getCounter(group, name).increment(n)

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      ctx: Reducer[Text, Text, NullWritable, Text]#Context
  ): Unit = {
    import Validators.given
    val parts = ShuffleKeys.split(key)
    parts.head match {
      case "R" => CandidateJobs.writeRejects(ctx, mos, CandidateJobs.CandidatesName, runId, values)
      case "C" =>
        // occurrences arrive in block-key order; held: the first occurrence, the block keys and the
        // locations (bounded by the keys the two entities share)
        var first: PairOccurrence = null
        var left: BlockMember = null
        var right: BlockMember = null
        val keys = Vector.newBuilder[String]
        val locs = Vector.newBuilder[Values.Loc]
        var last = ""
        values.asScala.iterator.foreach { v =>
          val loc = Values.parseLocated(v.toString)
          val o = upickle.default.read[PairOccurrence](loc.line)
          locs += loc
          if (first == null) {
            first = o; left = o.left; right = o.right
          } else {
            if (
              o.candidateKind != first.candidateKind || o.leftId != first.leftId ||
              o.rightId != first.rightId || o.features != first.features
            )
              throw new IllegalStateException(
                s"occurrences of ${parts(1)} differ in kind, sides or features"
              )
            left = left.merge(o.left)
            right = right.merge(o.right)
          }
          if (o.blockKey != last) keys += o.blockKey
          last = o.blockKey
        }
        val ls = locs.result()
        CandidateJobs
          .candidate(first, left, right, keys.result(), runId)
          .flatMap(c => Validation.validate(c).left.map(_.take(5).mkString("; "))) match {
          case Left(msg) =>
            ls.foreach { l =>
              val e = JobSupport.conflictReject(l, parts(1))
              JobSupport.writeReject(
                ctx,
                mos,
                CandidateJobs.CandidatesName,
                runId,
                e,
                RejectReasons.SchemaFailure,
                s"match candidate ${parts(1)}: $msg"
              )
            }
            inc(ctx, CandidateJobs.CandidatesGroup, CandidateJobs.CandidatesRejected)
            inc(
              ctx,
              CandidateJobs.CandidatesGroup,
              CandidateJobs.OccurrencesRejected,
              ls.size.toLong
            )
          case Right(c) =>
            mos.write(
              Outputs.MatchCandidates,
              NullWritable.get,
              new Text(Json.canonicalLine(c)),
              "match-candidates/part"
            )
            inc(ctx, CandidateJobs.CandidatesGroup, CandidateJobs.CandidatesWritten)
            // the README-named standard counter: candidate pairs written (R9-MINOR-2)
            JobSupport.inc(ctx, Counters.EmittedPairs)
            inc(ctx, CandidateJobs.CandidatesGroup, CandidateJobs.candidatesOf(c.candidateKind))
            inc(
              ctx,
              CandidateJobs.CandidatesGroup,
              CandidateJobs.DuplicatePairsMerged,
              ls.size - 1L
            )
            JobSupport.inc(ctx, Counters.Duplicate, ls.size - 1L)
            PreliminaryFeatures
              .vocabulary(c.candidateKind)
              .filterNot(c.features.contains)
              .foreach(f =>
                inc(ctx, CandidateJobs.OmittedGroup, CandidateJobs.omitted(c.candidateKind, f))
              )
        }
      case other => throw new IllegalStateException(s"unknown shuffle tag $other")
    }
  }

  override def cleanup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = mos.close()
}
