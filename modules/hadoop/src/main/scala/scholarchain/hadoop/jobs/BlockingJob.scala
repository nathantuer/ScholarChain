package scholarchain.hadoop.jobs

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.io.{LongWritable, NullWritable, Text, WritableComparator}
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import org.apache.hadoop.mapreduce.{Mapper, Partitioner, Reducer}
import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.normalize.BlockingKeys
import scholarchain.core.validation.Validators
import scholarchain.hadoop.common.*
import upickle.default.ReadWriter

/**
 * The oversize-block policies of README job 4 (HADOOP.md, "Job 4: researcher and work blocking";
 * P4-9). Core checks only the syntax of `oversize-block-policy` (CONTRACTS.md section 8.1); the
 * names below are the ones this stage implements, and any other name is rejected at job setup.
 */
enum BlockPolicy(val name: String) {

  /**
   * Members in entity-ID byte order, cut into consecutive sub-blocks of exactly `max-block-size`
   * members (the last one shorter); every sub-block with at least 2 members is written. Pairs
   * across sub-blocks are not emitted (counted).
   */
  case ChunkSorted extends BlockPolicy("chunk-sorted-v1")

  /** Nothing of an oversize block is written; all its pairs are not emitted (counted). */
  case SkipOversize extends BlockPolicy("skip-oversize-v1")

  /**
   * Work order HP3 (D1 item 6), the default: `candidate-blocking` writes nothing of an oversize
   * block and hands its members to `candidate-refine` ([[RefineJob]]), which re-blocks them by a
   * level-1 and then a level-2 refined key and falls back to `chunk-sorted-v1` for what is still
   * oversize (HADOOP.md, "Job 4 … `refine-then-chunk-v1`").
   */
  case RefineThenChunk extends BlockPolicy("refine-then-chunk-v1")
}

object BlockPolicy {

  /** The policy the Hadoop stage recommends and `LocalSampleRun` uses (work order HP3 item 2). */
  val Default: BlockPolicy = RefineThenChunk

  /** The implemented policy names. */
  val Names: Vector[String] = values.toVector.map(_.name)

  /** The policy of `name`, or why it is rejected (an unknown name fails job setup). */
  def parse(name: String): Either[String, BlockPolicy] =
    values
      .find(_.name == name)
      .toRight(
        s"unknown oversize-block-policy '$name'; the Hadoop stage implements ${Names.mkString(", ")}"
      )

  /** `n(n-1)/2` candidate pairs of a block of `n` distinct members. */
  def pairs(n: Long): Long = if (n < 2) 0L else n * (n - 1) / 2
}

/**
 * One member of a candidate block (`block-member`, part of `candidate-block-v1`): the entity ID
 * (`am1:` mention or `sw1:` source work), and its provenance: the dataset source, the source record
 * IDs of the record it was read from, and every snapshot it was read in (sorted, distinct).
 */
final case class BlockMember(
    id: String,
    source: String,
    sourceRecordIds: Vector[String],
    snapshots: Vector[String],
    refine: Option[MemberRefine] = None
) derives ReadWriter {

  /**
   * This member with the provenance of another copy of the same entity merged in. Commutative (the
   * order of equal shuffle keys is not fixed): provenance is unioned and the refinement data are
   * merged by [[MemberRefine.merge]].
   */
  def merge(o: BlockMember): BlockMember =
    copy(
      sourceRecordIds = IdEncoding.sortedDistinct(sourceRecordIds ++ o.sourceRecordIds),
      snapshots = IdEncoding.sortedDistinct(snapshots ++ o.snapshots),
      refine = (refine, o.refine) match {
        case (Some(a), Some(b)) => Some(a.merge(b))
        case (a, b) => a.orElse(b)
      }
    )

  /** This member as written into a block line (no refinement data). */
  def written: BlockMember = if (refine.isEmpty) this else copy(refine = None)
}

/**
 * The refinement inputs of one block member, carried only under `refine-then-chunk-v1` (work order
 * HP3; never written into a `candidate-block-v1` line): for a mention its `name-given-surname-v1`
 * key and its `name-coauthor-v1` keys, for a work its year and its folded title tokens (the values
 * of its `title-token-v1` keys). Empty fields are omitted from the JSON.
 */
final case class MemberRefine(
    name: Option[String] = None,
    coauthors: Vector[String] = Vector.empty,
    year: Option[Int] = None,
    tokens: Vector[String] = Vector.empty
) derives ReadWriter {

  /** Commutative merge of two copies: the byte-order minimum of each optional, unions of lists. */
  def merge(o: MemberRefine): MemberRefine = {
    def minS(a: Option[String], b: Option[String]) =
      (a ++ b).minOption(using Ordering.fromLessThan[String](IdEncoding.compareUtf8(_, _) < 0))
    MemberRefine(
      minS(name, o.name),
      IdEncoding.sortedDistinct(coauthors ++ o.coauthors),
      (year ++ o.year).minOption,
      IdEncoding.sortedDistinct(tokens ++ o.tokens)
    )
  }
}

/**
 * One written (sub-)block, format `candidate-block-v1` (hadoop-owned working output under `_work/`,
 * the input of PD2; not a curated record and not a core contract).
 */
final case class CandidateBlock(
    format: String,
    runId: String,
    candidateKind: String,
    blockKey: String,
    keyFunction: String,
    subBlock: Int,
    oversize: Boolean,
    policy: String,
    memberCount: Int,
    members: Vector[BlockMember],
    // work order HP3, written by `candidate-refine` only (omitted from the JSON otherwise): the keys
    // of the oversize blocks this block refines (original block, then the level-1 key), which make
    // the written block unique, and its level (`refine-1`, `refine-2` or `chunk`)
    parents: Vector[String] = Vector.empty,
    refineLevel: Option[String] = None
) derives ReadWriter {

  /** The identity of the written block beyond (kind, key, sub-block): its parents (HP3). */
  def scope: String = parents.mkString("\u0002")
}

/**
 * One oversize block (`oversize-block-v1`, report). `pairsDeferred` (HP3, omitted when 0): the
 * implied pairs handed to `candidate-refine` under `refine-then-chunk-v1`, whose `refined-blocks`
 * report line gives their outcome; so `pairsImplied = pairsEmitted + pairsNotEmitted +
 * pairsDeferred` on every line.
 */
final case class OversizeBlockReport(
    format: String,
    runId: String,
    candidateKind: String,
    blockKey: String,
    blockSize: Long,
    maxBlockSize: Int,
    policy: String,
    subBlocksWritten: Int,
    pairsImplied: Long,
    pairsEmitted: Long,
    pairsNotEmitted: Long,
    pairsDeferred: Long = 0L
) derives ReadWriter

object OversizeBlockReport {

  /** Size descending, then kind and block key in byte order (deterministic). */
  val ordering: Ordering[OversizeBlockReport] = (a: OversizeBlockReport, b: OversizeBlockReport) =>
    if (a.blockSize != b.blockSize) java.lang.Long.compare(b.blockSize, a.blockSize)
    else if (a.candidateKind != b.candidateKind)
      IdEncoding.compareUtf8(a.candidateKind, b.candidateKind)
    else IdEncoding.compareUtf8(a.blockKey, b.blockKey)

  /**
   * The total number of `xs` and the `k` largest by [[ordering]], streaming: at most `4k` reports
   * are held at any time, whatever the number of oversize blocks (review R8-MINOR-3; trimmed on
   * reaching `4k`, work order HX5, R21 M3-NIT-2).
   */
  def countAndTop(
      xs: Iterator[OversizeBlockReport],
      k: Int
  ): (Long, Vector[OversizeBlockReport]) = {
    require(k >= 1, s"k must be at least 1, got $k")
    val held = scala.collection.mutable.ArrayBuffer.empty[OversizeBlockReport]
    var n = 0L
    xs.foreach { x =>
      n += 1
      held += x
      if (held.size >= 4 * k) {
        val keep = held.sorted(using ordering).take(k)
        held.clear()
        held ++= keep
      }
    }
    (n, held.sorted(using ordering).take(k).toVector)
  }
}

/** One of the largest blocks (`largest-block-v1`, report). */
final case class LargestBlock(
    format: String,
    runId: String,
    candidateKind: String,
    blockKey: String,
    blockSize: Long,
    oversize: Boolean,
    pairsImplied: Long,
    pairsEmitted: Long,
    pairsNotEmitted: Long,
    pairsDeferred: Long = 0L
) derives ReadWriter

object LargestBlock {

  /** Size descending, then kind and block key in byte order (deterministic). */
  val ordering: Ordering[LargestBlock] = (a: LargestBlock, b: LargestBlock) =>
    if (a.blockSize != b.blockSize) java.lang.Long.compare(b.blockSize, a.blockSize)
    else if (a.candidateKind != b.candidateKind)
      IdEncoding.compareUtf8(a.candidateKind, b.candidateKind)
    else IdEncoding.compareUtf8(a.blockKey, b.blockKey)

  /** The `k` largest of `xs` by [[ordering]]. */
  def top(xs: Iterable[LargestBlock], k: Int): Vector[LargestBlock] =
    xs.toVector.sorted(using ordering).take(k)
}

/**
 * MapReduce job `candidate-blocking` (README Phase 4 job 4, researcher and work blocking; HADOOP.md
 * "Job 4: researcher and work blocking").
 *
 *   - Map: each line of a listed curated `author-mentions` or `works` file (role from the driver's
 *     list) is parsed and validated as a core `AuthorMention` or `WorkRecord` (else a
 *     `SCHEMA_FAILURE` reject); emits `B\t<kind>\t<block key>\t<entity ID>` → its [[BlockMember]]
 *     for every block key of the entity (core `BlockingKeys`).
 *   - Shuffle: partition and group by the key without its last field ([[GroupPrefixPartitioner]],
 *     [[GroupPrefixComparator]]), so one reduce call is one block with its members sorted by entity
 *     ID (secondary sort).
 *   - Reduce: streams the block, merging adjacent copies of one entity, keeping at most
 *     `max-block-size` + 1 members; writes the block (or, when oversize, what its [[BlockPolicy]]
 *     emits) to `blocks/part-*`, the oversize report line, and keeps the task's largest blocks for
 *     `largest-blocks/part-*` (written in `cleanup`).
 */
object BlockingJob {
  val Name = "candidate-blocking"

  val BlockFormat = "candidate-block-v1"
  val OversizeFormat = "oversize-block-v1"
  val LargestFormat = "largest-block-v1"

  /** Largest blocks kept per reducer and reported for the run. */
  val TopBlocks = 10

  /**
   * Oversize blocks the driver lists in `counters.json` and the summary (the largest, by
   * `OversizeBlockReport.ordering`); every oversize block is in the `oversize-blocks` report
   * directory, which the run report names (review R8-MINOR-3).
   */
  val ListedOversizeBlocks = 10

  /** Driver-set: the role (`mentions` or `works`) of each qualified input URI. */
  val RolesKey = "scholarchain.hadoop.blocking-input-roles"
  val MaxBlockSizeKey = "scholarchain.hadoop.max-block-size"
  val PolicyKey = "scholarchain.hadoop.oversize-block-policy"
  val TitlePrefixWordsKey = "scholarchain.hadoop.blocking.title-prefix-words"
  val TitleWordMinLengthKey = "scholarchain.hadoop.blocking.title-word-min-length"

  val MentionsRole = "mentions"
  val WorksRole = "works"

  /** Counter groups and names (HADOOP.md, "Job 4 … Counters"). */
  val Group = "ScholarChain.Blocking"
  val FunctionGroup = "ScholarChain.BlockKeyFunction"
  val SizeGroup = "ScholarChain.BlockSize"
  val MentionRecords = "MENTION_RECORDS"
  val WorkRecords = "WORK_RECORDS"
  val BlockKeys = "BLOCK_KEYS"
  val MentionsWithoutKey = "MENTIONS_WITHOUT_KEY"
  val WorksWithoutPrefixKey = "WORKS_WITHOUT_PREFIX_KEY"
  val WorksWithoutTokenKey = "WORKS_WITHOUT_TOKEN_KEY"
  val Blocks = "BLOCKS"
  val SingletonBlocks = "SINGLETON_BLOCKS"
  val BlocksWritten = "BLOCKS_WRITTEN"
  val OversizeBlocks = "OVERSIZE_BLOCKS"
  val MembersInOversize = "MEMBERS_IN_OVERSIZE_BLOCKS"
  val PairsImplied = "CANDIDATE_PAIRS_IMPLIED"
  val PairsEmitted = "CANDIDATE_PAIRS_EMITTED"
  val PairsNotEmitted = "CANDIDATE_PAIRS_NOT_EMITTED_BY_POLICY"

  /**
   * Work order HP3 (`refine-then-chunk-v1` only): the implied pairs and the members of oversize
   * blocks handed to `candidate-refine`; coauthor contexts read from works and attached to a
   * mention member, or left without one; title-token block sizes written for the level-1 work key
   * (`title-token-pair-v1`, HX3). Identity: `CANDIDATE_PAIRS_IMPLIED = CANDIDATE_PAIRS_EMITTED +
   * CANDIDATE_PAIRS_NOT_EMITTED_BY_POLICY + CANDIDATE_PAIRS_DEFERRED_TO_REFINEMENT`.
   */
  val PairsDeferred = "CANDIDATE_PAIRS_DEFERRED_TO_REFINEMENT"
  val MembersDeferred = "MEMBERS_DEFERRED_TO_REFINEMENT"
  val CoauthorContexts = "COAUTHOR_CONTEXTS"

  /** Work order HX3 item 5: the UTF-8 bytes (key and value) of the coauthor contexts shuffled. */
  val CoauthorContextBytes = "COAUTHOR_CONTEXT_BYTES"

  /**
   * Work order HX3 item 5: the UTF-8 bytes (key and value) of the block members shuffled, under
   * every policy (under `refine-then-chunk-v1` including their `refine` fields). Unlike Hadoop's
   * `MAP_OUTPUT_BYTES` it holds no input path (rejects are not counted), so it is equal for equal
   * records read from different files.
   */
  val MemberBytes = "MEMBER_BYTES"
  val CoauthorContextsAttached = "COAUTHOR_CONTEXTS_ATTACHED"
  val CoauthorContextsUnmatched = "COAUTHOR_CONTEXTS_UNMATCHED"
  val TokenSizeLines = "TITLE_TOKEN_SIZE_LINES"

  /** Working formats of the HP3 hand-over to `candidate-refine`. */
  val OversizeMemberFormat = "oversize-member-v1"
  val TokenSizeFormat = "title-token-size-v1"

  /** Driver-derived (not a Hadoop counter): the size of the run's largest block. */
  val LargestBlockSize = "LARGEST_BLOCK_SIZE"

  def setRoles(conf: Configuration, m: Map[String, String]): Unit =
    conf.set(RolesKey, upickle.default.write(m))

  def roles(conf: Configuration): Map[String, String] =
    Option(conf.get(RolesKey))
      .map(upickle.default.read[Map[String, String]](_))
      .getOrElse(Map.empty)

  /** The function name of a block key (the part before the first `:`). */
  def keyFunction(key: String): String = key.takeWhile(_ != ':')

  /** The keys of one mention: `name-surname-initial-v1` of its raw name, when it has one. */
  def mentionKeys(m: AuthorMention): Vector[String] =
    BlockingKeys.surnameInitial(m.rawName).toOption.toVector

  /**
   * The input of core's title rule for the block keys of `w` (work order HX7, review R22
   * F3-MINOR-1). A DBLP `title` is stored already decoded (markup removed, entities decoded once by
   * the XML parser), so it goes through
   * [[scholarchain.hadoop.dblp.DblpRecordParser.titleNormalizationInput]], the same helper as its
   * `normalizedTitle`: the keys then agree with `normalizedTitle`, and the rule neither decodes the
   * text a second time nor strips decoded text as markup (`&lt;b&gt;` in the XML is the text `<b>`,
   * whose word `b` is kept). OpenAlex and Crossref titles are stored as published, with their
   * markup, and go through the rule unchanged.
   */
  def titleKeyInput(w: WorkRecord): String =
    if (w.source == SourceType.Dblp)
      scholarchain.hadoop.dblp.DblpRecordParser.titleNormalizationInput(w.title)
    else w.title

  /** The keys of one work: its title prefix key (when any) and its title token keys. */
  def workKeys(
      w: WorkRecord,
      prefixWords: Int,
      minLength: Int
  ): (Option[String], Vector[String]) = {
    val input = titleKeyInput(w)
    (
      BlockingKeys.titlePrefix(input, prefixWords).toOption,
      BlockingKeys.titleTokens(input, minLength).getOrElse(Vector.empty)
    )
  }

  /** The value of a block key (the part after the first `:`). */
  def keyValue(key: String): String = key.substring(key.indexOf(':') + 1)
}

/**
 * One member of an oversize block handed to `candidate-refine` (`oversize-member-v1`, `_work/`).
 */
final case class OversizeMember(
    format: String,
    runId: String,
    candidateKind: String,
    blockKey: String,
    member: BlockMember
) derives ReadWriter

/** The size of one `title-token-v1` block (`title-token-size-v1`, `_work/`), sizes >= 2 only. */
final case class TokenSize(format: String, token: String, size: Long) derives ReadWriter

/**
 * The streaming core of the reducer (pure, so the policies are unit-tested without Hadoop). Members
 * arrive sorted by entity ID; adjacent copies of one entity are merged ([[BlockMember.merge]]). At
 * most `max` + 1 members are held at any time, whatever the block size.
 */
object BlockSplitter {

  /** What one block gave: distinct members, oversize flag, written sub-blocks, emitted pairs. */
  final case class Summary(
      size: Long,
      oversize: Boolean,
      subBlocks: Int,
      pairsEmitted: Long,
      duplicates: Long,
      maxHeld: Int
  ) {
    def pairsImplied: Long = BlockPolicy.pairs(size)
    def pairsNotEmitted: Long = pairsImplied - pairsEmitted
  }

  /**
   * Splits one block. `write(subBlock, oversize, members)` is called for each written (sub-)block
   * (at least 2 members), in order, `subBlock` counting from 1.
   */
  def split(
      members: Iterator[BlockMember],
      max: Int,
      policy: BlockPolicy,
      defer: BlockMember => Unit = _ => ()
  )(
      write: (Int, Boolean, Vector[BlockMember]) => Unit
  ): Summary = {
    require(max >= 2, s"max-block-size must be at least 2, got $max")
    val buffer = scala.collection.mutable.ArrayBuffer.empty[BlockMember]
    var n = 0L
    var oversize = false
    var subBlocks = 0
    var emitted = 0L
    var duplicates = 0L
    var maxHeld = 0
    var pending: BlockMember = null
    def flush(ms: Iterable[BlockMember]): Unit = {
      val v = ms.toVector
      if (v.size >= 2) {
        subBlocks += 1
        emitted += BlockPolicy.pairs(v.size.toLong)
        write(subBlocks, oversize, v)
      }
    }
    def add(m: BlockMember): Unit = {
      n += 1
      if (!oversize) {
        buffer += m
        maxHeld = maxHeld.max(buffer.size)
        if (buffer.size > max) {
          oversize = true
          policy match {
            case BlockPolicy.ChunkSorted =>
              flush(buffer.take(max))
              val last = buffer.last
              buffer.clear()
              buffer += last
            case BlockPolicy.SkipOversize => buffer.clear()
            case BlockPolicy.RefineThenChunk =>
              // HP3: the whole oversize block goes to candidate-refine, nothing is written here
              buffer.foreach(defer)
              buffer.clear()
          }
        }
      } else
        policy match {
          case BlockPolicy.ChunkSorted =>
            buffer += m
            maxHeld = maxHeld.max(buffer.size)
            if (buffer.size == max) {
              flush(buffer)
              buffer.clear()
            }
          case BlockPolicy.SkipOversize => ()
          case BlockPolicy.RefineThenChunk => defer(m)
        }
    }
    members.foreach { m =>
      if (pending != null && pending.id == m.id) {
        pending = pending.merge(m)
        duplicates += 1
      } else {
        if (pending != null) add(pending)
        pending = m
      }
    }
    if (pending != null) add(pending)
    // the rest: a whole block, or the last sub-block of an oversize block
    if (!oversize || policy == BlockPolicy.ChunkSorted) flush(buffer)
    Summary(n, oversize, subBlocks, emitted, duplicates, maxHeld)
  }
}

/** The group of a shuffle key: the key without its last tab-separated field. */
object GroupPrefix {

  /** Length in bytes of the group prefix of `bytes(0 until length)`. */
  def length(bytes: Array[Byte], start: Int, length: Int): Int = {
    var i = start + length - 1
    while (i >= start && bytes(i) != '\t') i -= 1
    if (i < start) length else i - start
  }
}

/**
 * Partition = FNV-1a 32-bit hash of the UTF-8 bytes of the key's group ([[GroupPrefix]]) modulo the
 * reduce-task count, so every member of one block reaches one reducer.
 */
class GroupPrefixPartitioner extends Partitioner[Text, Text] {
  override def getPartition(key: Text, value: Text, numPartitions: Int): Int =
    StablePartition.of(
      key.getBytes,
      GroupPrefix.length(key.getBytes, 0, key.getLength),
      numPartitions
    )
}

/** Grouping comparator: compares the groups ([[GroupPrefix]]) of two serialized `Text` keys. */
class GroupPrefixComparator extends WritableComparator(classOf[Text], false) {
  override def compare(
      b1: Array[Byte],
      s1: Int,
      l1: Int,
      b2: Array[Byte],
      s2: Int,
      l2: Int
  ): Int = {
    // a serialized Text is a vint length followed by the UTF-8 bytes
    val n1 = org.apache.hadoop.io.WritableUtils.decodeVIntSize(b1(s1))
    val n2 = org.apache.hadoop.io.WritableUtils.decodeVIntSize(b2(s2))
    WritableComparator.compareBytes(
      b1,
      s1 + n1,
      GroupPrefix.length(b1, s1 + n1, l1 - n1),
      b2,
      s2 + n2,
      GroupPrefix.length(b2, s2 + n2, l2 - n2)
    )
  }

  override def compare(
      a: org.apache.hadoop.io.WritableComparable[?],
      b: org.apache.hadoop.io.WritableComparable[?]
  ): Int = {
    val x = a.asInstanceOf[Text]
    val y = b.asInstanceOf[Text]
    WritableComparator.compareBytes(
      x.getBytes,
      0,
      GroupPrefix.length(x.getBytes, 0, x.getLength),
      y.getBytes,
      0,
      GroupPrefix.length(y.getBytes, 0, y.getLength)
    )
  }
}

class BlockingMapper extends Mapper[LongWritable, Text, Text, Text] {
  private var uri = ""
  private var role = ""
  private var prefixWords = 0
  private var minLength = 0

  override def setup(ctx: Mapper[LongWritable, Text, Text, Text]#Context): Unit = {
    val conf = ctx.getConfiguration
    uri = JobSupport.fileUri(ctx.getInputSplit, conf)
    role = BlockingJob
      .roles(conf)
      .getOrElse(
        uri,
        throw new IllegalStateException(s"input $uri was not listed by the driver")
      )
    prefixWords = conf.getInt(BlockingJob.TitlePrefixWordsKey, 0)
    minLength = conf.getInt(BlockingJob.TitleWordMinLengthKey, 0)
    if (prefixWords < 1 || minLength < 1)
      throw new IllegalStateException("blocking title settings are not set")
    refine = Option(conf.get(BlockingJob.PolicyKey)).contains(BlockPolicy.RefineThenChunk.name)
    // one reader for both call sites of Teams.isOversize (HX4, W3-NIT-3); only refine uses it
    if (refine) teamThreshold = JobKeys.oversizeTeamThreshold(conf)
  }

  // work order HP3: refinement data and coauthor contexts only under refine-then-chunk-v1
  private var refine = false
  private var teamThreshold = 0

  override def map(
      offset: LongWritable,
      value: Text,
      ctx: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit = {
    import Validators.given
    JobSupport.inc(ctx, Counters.Input)
    val line = value.toString
    def reject(errs: Vector[?]): Unit = {
      val e = JobSupport.lineReject(
        uri,
        offset.get,
        line,
        RejectReasons.SchemaFailure,
        errs.take(5).mkString("; ")
      )
      ctx.write(ShuffleKeys.of("R", uri, ShuffleKeys.offset(offset.get)), Values.env(e))
    }
    val key = new Text()
    val out = new Text()
    def emit(kind: MatchCandidateKind, blockKey: String, m: BlockMember): Unit = {
      key.set(
        s"B${ShuffleKeys.Sep}${kind.wire}${ShuffleKeys.Sep}$blockKey${ShuffleKeys.Sep}${m.id}"
      )
      out.set(Json.canonicalLine(m))
      ctx.write(key, out)
      ctx.getCounter(BlockingJob.Group, BlockingJob.BlockKeys).increment(1)
      // HX3 item 5: the member shuffle volume (key and value UTF-8 bytes; no path in it)
      ctx
        .getCounter(BlockingJob.Group, BlockingJob.MemberBytes)
        .increment((key.getLength + out.getLength).toLong)
      ctx.getCounter(BlockingJob.FunctionGroup, BlockingJob.keyFunction(blockKey)).increment(1)
    }
    role match {
      case BlockingJob.MentionsRole =>
        Json.parseValidated[AuthorMention](line) match {
          case Left(errs) => reject(errs)
          case Right(m) =>
            JobSupport.inc(ctx, Counters.Accepted)
            ctx.getCounter(BlockingJob.Group, BlockingJob.MentionRecords).increment(1)
            val member = BlockMember(
              m.mentionId,
              m.provenance.sourceType.wire,
              IdEncoding.sortedDistinct(m.provenance.sourceRecordIds),
              Vector(m.provenance.snapshot),
              if (refine) Some(MemberRefine(name = RefineKeys.givenSurname(m.rawName)))
              else None
            )
            val keys = BlockingJob.mentionKeys(m)
            if (keys.isEmpty)
              ctx.getCounter(BlockingJob.Group, BlockingJob.MentionsWithoutKey).increment(1)
            keys.foreach(k => emit(MatchCandidateKind.MentionMention, k, member))
        }
      case BlockingJob.WorksRole =>
        Json.parseValidated[WorkRecord](line) match {
          case Left(errs) => reject(errs)
          case Right(w) =>
            StableIds.sourceWork(w.source, w.sourceRecordId) match {
              case Left(m) => reject(Vector(m))
              case Right(sw) =>
                JobSupport.inc(ctx, Counters.Accepted)
                ctx.getCounter(BlockingJob.Group, BlockingJob.WorkRecords).increment(1)
                val (prefix, tokens) = BlockingJob.workKeys(w, prefixWords, minLength)
                val member = BlockMember(
                  sw,
                  w.source.wire,
                  IdEncoding.sortedDistinct(w.provenance.sourceRecordIds),
                  Vector(w.provenance.snapshot),
                  if (refine)
                    Some(MemberRefine(year = w.year, tokens = tokens.map(BlockingJob.keyValue)))
                  else None
                )
                // HP3: one coauthor context per author of a team under the oversize-team
                // threshold, keyed next to that author's mention member (key suffix \u0001c); the
                // oversize rule is mention-teams' own (Teams.isOversize; HX3, V1-NIT-2)
                if (
                  refine && w.authors.size >= 2 && !Teams.isOversize(w.authors.size, teamThreshold)
                )
                  RefineKeys.coauthorContexts(w.authors).foreach { (mentionKey, mentionId, ks) =>
                    key.set(
                      s"B${ShuffleKeys.Sep}${MatchCandidateKind.MentionMention.wire}" +
                        s"${ShuffleKeys.Sep}$mentionKey${ShuffleKeys.Sep}$mentionId\u0001c"
                    )
                    out.set(s"C$mentionId\t${upickle.default.write(ks)}")
                    ctx.write(key, out)
                    ctx.getCounter(BlockingJob.Group, BlockingJob.CoauthorContexts).increment(1)
                    // HX3 item 5: the shuffle volume of the contexts (key and value UTF-8 bytes)
                    ctx
                      .getCounter(BlockingJob.Group, BlockingJob.CoauthorContextBytes)
                      .increment((key.getLength + out.getLength).toLong)
                  }
                if (prefix.isEmpty)
                  ctx.getCounter(BlockingJob.Group, BlockingJob.WorksWithoutPrefixKey).increment(1)
                if (tokens.isEmpty)
                  ctx.getCounter(BlockingJob.Group, BlockingJob.WorksWithoutTokenKey).increment(1)
                (prefix.toVector ++ tokens).foreach(k =>
                  emit(MatchCandidateKind.WorkWork, k, member)
                )
            }
        }
      case other => throw new IllegalStateException(s"unknown blocking input role $other")
    }
  }
}

class BlockingReducer extends Reducer[Text, Text, NullWritable, Text] {
  private var mos: MultipleOutputs[NullWritable, Text] = null
  private var runId = ""
  private var max = 0
  private var policy: BlockPolicy = null
  // task-local: this reducer's largest blocks (never shared with another task)
  private val largest = scala.collection.mutable.ArrayBuffer.empty[LargestBlock]

  override def setup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = {
    val conf = ctx.getConfiguration
    mos = new MultipleOutputs(ctx)
    runId = JobKeys.runId(conf)
    max = conf.getInt(BlockingJob.MaxBlockSizeKey, 0)
    if (max < 2) throw new IllegalArgumentException(s"max-block-size must be at least 2, got $max")
    policy = BlockPolicy
      .parse(Option(conf.get(BlockingJob.PolicyKey)).getOrElse(""))
      .fold(m => throw new IllegalArgumentException(m), identity)
  }

  private def inc(ctx: Reducer[Text, Text, NullWritable, Text]#Context, name: String, n: Long) =
    if (n != 0) ctx.getCounter(BlockingJob.Group, name).increment(n)

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      ctx: Reducer[Text, Text, NullWritable, Text]#Context
  ): Unit = {
    val parts = ShuffleKeys.split(key)
    parts.head match {
      case "R" =>
        // streamed (review R8-MINOR-1): the group is one input file, and the secondary sort
        // already orders its rejects by the 20-digit line offset (one reject per line), so no
        // reject is held in memory beyond the one being written
        values.asScala.iterator.foreach { v =>
          val e = Envelope
            .parse(v)
            .fold(m => throw new IllegalStateException(s"bad reject envelope: $m"), identity)
          JobSupport.writeReject(ctx, mos, BlockingJob.Name, runId, e, e.reasonCode, e.reason)
        }
      case "B" => block(parts(1), parts(2), values, ctx)
      case other => throw new IllegalStateException(s"unknown shuffle tag $other")
    }
  }

  /** Streams one block: members arrive sorted by entity ID, copies of one entity adjacent. */
  private def block(
      kind: String,
      blockKey: String,
      values: java.lang.Iterable[Text],
      ctx: Reducer[Text, Text, NullWritable, Text]#Context
  ): Unit = {
    // HP3: coauthor contexts (values `C<mention ID>\t<keys>`, sorted right after the copies of
    // their mention) are folded into that mention; a context without its mention is counted
    var attached = 0L
    var unmatched = 0L
    val members = RefineKeys.attachContexts(values.asScala.iterator.map(_.toString)) {
      (ok: Boolean) => if (ok) attached += 1 else unmatched += 1
    }
    var deferred = 0L
    def defer(m: BlockMember): Unit = {
      val o = OversizeMember(BlockingJob.OversizeMemberFormat, runId, kind, blockKey, m)
      mos.write(
        Outputs.OversizeMembers,
        NullWritable.get,
        new Text(Json.canonicalLine(o)),
        "oversize-members/part"
      )
      deferred += 1
    }
    val s = BlockSplitter.split(members, max, policy, defer) { (subBlock, oversizeNow, v) =>
      val b = CandidateBlock(
        BlockingJob.BlockFormat,
        runId,
        kind,
        blockKey,
        BlockingJob.keyFunction(blockKey),
        subBlock,
        oversizeNow,
        policy.name,
        v.size,
        v.map(_.written)
      )
      mos.write(Outputs.Blocks, NullWritable.get, new Text(Json.canonicalLine(b)), "blocks/part")
      inc(ctx, BlockingJob.BlocksWritten, 1)
    }
    inc(ctx, BlockingJob.CoauthorContextsAttached, attached)
    inc(ctx, BlockingJob.CoauthorContextsUnmatched, unmatched)
    inc(ctx, BlockingJob.MembersDeferred, deferred)
    JobSupport.inc(ctx, Counters.Duplicate, s.duplicates)
    val n = s.size
    val oversize = s.oversize
    val subBlocks = s.subBlocks
    val emitted = s.pairsEmitted
    val implied = BlockPolicy.pairs(n)
    // HP3: an oversize block under refine-then-chunk-v1 is accounted by candidate-refine
    val deferredPairs = if (oversize && policy == BlockPolicy.RefineThenChunk) implied else 0L
    val notEmitted = implied - emitted - deferredPairs
    inc(ctx, BlockingJob.Blocks, 1)
    if (n == 1) inc(ctx, BlockingJob.SingletonBlocks, 1)
    ctx
      .getCounter(BlockingJob.SizeGroup, Counters.teamSizeBucket(n.min(Int.MaxValue).toInt))
      .increment(1)
    inc(ctx, BlockingJob.PairsImplied, implied)
    inc(ctx, BlockingJob.PairsEmitted, emitted)
    // the README-named standard counter carries the same value (review R9-MINOR-2)
    JobSupport.inc(ctx, Counters.EmittedPairs, emitted)
    inc(ctx, BlockingJob.PairsNotEmitted, notEmitted)
    inc(ctx, BlockingJob.PairsDeferred, deferredPairs)
    if (
      policy == BlockPolicy.RefineThenChunk && kind == MatchCandidateKind.WorkWork.wire &&
      BlockingJob.keyFunction(blockKey) == BlockingKeys.TitleTokenFunction && n >= 2
    ) {
      val t = TokenSize(BlockingJob.TokenSizeFormat, BlockingJob.keyValue(blockKey), n)
      mos.write(
        Outputs.TokenSizes,
        NullWritable.get,
        new Text(Json.canonicalLine(t)),
        "token-sizes/part"
      )
      inc(ctx, BlockingJob.TokenSizeLines, 1)
    }
    if (oversize) {
      JobSupport.inc(ctx, Counters.OversizeBlock)
      inc(ctx, BlockingJob.OversizeBlocks, 1)
      inc(ctx, BlockingJob.MembersInOversize, n)
      val r = OversizeBlockReport(
        BlockingJob.OversizeFormat,
        runId,
        kind,
        blockKey,
        n,
        max,
        policy.name,
        subBlocks,
        implied,
        emitted,
        notEmitted,
        deferredPairs
      )
      mos.write(
        Outputs.OversizeBlocks,
        NullWritable.get,
        new Text(Json.canonicalLine(r)),
        "oversize-blocks/part"
      )
    }
    val l = LargestBlock(
      BlockingJob.LargestFormat,
      runId,
      kind,
      blockKey,
      n,
      oversize,
      implied,
      emitted,
      notEmitted,
      deferredPairs
    )
    largest += l
    if (largest.size > 4 * BlockingJob.TopBlocks) {
      val keep = LargestBlock.top(largest, BlockingJob.TopBlocks)
      largest.clear()
      largest ++= keep
    }
  }

  override def cleanup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = {
    LargestBlock.top(largest, BlockingJob.TopBlocks).foreach { l =>
      mos.write(
        Outputs.LargestBlocks,
        NullWritable.get,
        new Text(Json.canonicalLine(l)),
        "largest-blocks/part"
      )
    }
    mos.close()
  }
}
