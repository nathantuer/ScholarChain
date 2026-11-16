package scholarchain.hadoop.jobs

import java.io.{BufferedReader, InputStreamReader}
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream

import scala.collection.mutable.ArrayBuffer
import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.io.{LongWritable, NullWritable, Text}
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import org.apache.hadoop.mapreduce.{Mapper, Reducer}
import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.normalize.{BlockingKeys, TextNormalization}
import scholarchain.hadoop.common.*
import upickle.default.ReadWriter

/**
 * The Hadoop-defined refined block-key functions of `refine-then-chunk-v1` (work order HP3; D1 item
 * 6; HADOOP.md, "Job 4 … `refine-then-chunk-v1`"). Every key has the CONTRACTS.md section 2.3
 * syntax `<function>:<value>`, the function name carries its version, and a key that fails
 * `BlockingKeys.syntaxError` is never returned. Shared normalization comes from core
 * (`name-norm-v1` and the blocking fold); these functions are used by the Hadoop stage only.
 */
object RefineKeys {
  val GivenSurnameFunction = "name-given-surname-v1"
  val CoauthorFunction = "name-coauthor-v1"
  val TitleTokenYearFunction = "title-token-year-v1"
  val TitlePrefixYearFunction = "title-prefix-year-v1"
  val TitleTokenPairFunction = "title-token-pair-v1"

  /** Every function name of this set, with its version. */
  val Functions: Vector[String] = Vector(
    GivenSurnameFunction,
    CoauthorFunction,
    TitleTokenYearFunction,
    TitlePrefixYearFunction,
    TitleTokenPairFunction
  )

  /**
   * The level order of `refine-then-chunk-v1`, recorded in the run manifest's parameters
   * (`refine-work-levels`, `refine-mention-levels`; work order HX4, review W2-NIT-1), so runs with
   * the same function set but another order are told apart. Levels are separated by `,`, in order
   * (level 1 first); `|` separates the level-2 alternatives chosen by the original block's function
   * (`title-token-v1` blocks, then `title-prefix<n>-v1` blocks).
   */
  val WorkLevels: String =
    s"$TitleTokenPairFunction,$TitleTokenYearFunction|$TitlePrefixYearFunction"
  val MentionLevels: String = s"$GivenSurnameFunction,$CoauthorFunction"

  private def checked(key: String): Option[String] =
    if (BlockingKeys.syntaxError(key).isEmpty) Some(key) else None

  private val DblpSuffix = "^(.*\\S)\\s+[0-9]{4}$".r

  private def clean(token: String): String = {
    val sb = new java.lang.StringBuilder(token.length)
    token.codePoints().forEach(cp => if (Character.isLetterOrDigit(cp)) sb.appendCodePoint(cp))
    sb.toString
  }

  /**
   * `name-given-surname-v1:<given tokens> <surname>`: the name split exactly as core
   * `BlockingKeys.surnameInitial` splits it (core `name-norm-v1`, core blocking fold, a trailing
   * DBLP suffix ignored, comma order, tokens keep letters and digits), then every given token
   * followed by the surname, separated by single spaces. None for a name without a given token or
   * without a `name-surname-initial-v1` key; and None, as a guard, whenever the surname and first
   * initial of this split differ from core's key, so a refined mention block always lies inside its
   * `name-surname-initial-v1` block. `Jan van der Berg` gives `name-given-surname-v1:jan van der
   * berg`; `van der Berg, Jan` gives `name-given-surname-v1:jan berg`.
   */
  def givenSurname(rawName: String): Option[String] = {
    def tokens(s: String): Vector[String] = s.split(' ').toVector.map(clean).filter(_.nonEmpty)
    for {
      core <- BlockingKeys.surnameInitial(rawName).toOption
      normalized <- TextNormalization.name(rawName).toOption
      folded = BlockingKeys.fold(normalized) match {
        case DblpSuffix(rest) => rest
        case other => other
      }
      split = folded.indexOf(',') match {
        case -1 =>
          val ts = tokens(folded)
          (ts.lastOption.toVector, ts.dropRight(1))
        case i => (tokens(folded.substring(0, i)), tokens(folded.substring(i + 1)))
      }
      surname <- split._1.lastOption
      first <- split._2.headOption
      initial = new String(Character.toChars(first.codePointAt(0)))
      if core == s"${BlockingKeys.SurnameInitialFunction}:$surname $initial"
      key <- checked(s"$GivenSurnameFunction:${(split._2 :+ surname).mkString(" ")}")
    } yield key
  }

  /**
   * The coauthor contexts of one team (its authors in order): for each author with a
   * `name-surname-initial-v1` key `S`, the triple (`S`, its mention ID, its sorted distinct
   * `name-coauthor-v1:<value of S>|<value of C>` keys, one per other author with a key `C`).
   * Authors without a key, and authors whose team gives no coauthor key, get no context.
   */
  def coauthorContexts(authors: Vector[AuthorMention]): Vector[(String, String, Vector[String])] = {
    val keys = authors.map(a => BlockingKeys.surnameInitial(a.rawName).toOption)
    authors.indices.flatMap { i =>
      keys(i).flatMap { own =>
        val ks = IdEncoding.sortedDistinct(
          authors.indices
            .filter(_ != i)
            .flatMap(j =>
              keys(j).flatMap(c =>
                checked(
                  s"$CoauthorFunction:${BlockingJob.keyValue(own)}|${BlockingJob.keyValue(c)}"
                )
              )
            )
        )
        if (ks.isEmpty) None else Some((own, authors(i).mentionId, ks))
      }
    }.toVector
  }

  /**
   * The level-1 key of one member of the oversize block `blockKey` (human decision 2 of 2026-11-14,
   * work order HX3: the work level 1 is year-free): for a mention its `name-given-surname-v1` key;
   * for a work, in a `title-token-v1` or a `title-prefix<n>-v1` block, its `title-token-pair-v1`
   * key ([[tokenPair]]). None without the input (no given name; fewer than 2 distinct title
   * tokens).
   */
  def level1(
      kind: String,
      blockKey: String,
      r: MemberRefine,
      size: String => Long
  ): Option[String] =
    if (kind == MatchCandidateKind.MentionMention.wire) r.name.flatMap(checked)
    else {
      val fn = BlockingJob.keyFunction(blockKey)
      if (fn == BlockingKeys.TitleTokenFunction || fn.startsWith("title-prefix"))
        tokenPair(r.tokens, size)
      else None
    }

  /**
   * The year companion of a work in the oversize block `blockKey`, used only as the level-2 key
   * inside a level-1 group that is still oversize: in a `title-token-v1:<t>` block
   * `title-token-year-v1:<t>|<year>`, in a `title-prefix<n>-v1:<words>` block
   * `title-prefix-year-v1:<words>|<year>` (the prefix length `n` is not repeated in the value: it
   * is one run parameter, recorded in the run manifest, and the original key with `n` is the first
   * of the written block's `parents`). None without a year.
   */
  def workYear(blockKey: String, r: MemberRefine): Option[String] = {
    val fn = BlockingJob.keyFunction(blockKey)
    val v = BlockingJob.keyValue(blockKey)
    r.year.flatMap { y =>
      if (fn == BlockingKeys.TitleTokenFunction) checked(s"$TitleTokenYearFunction:$v|$y")
      else if (fn.startsWith("title-prefix")) checked(s"$TitlePrefixYearFunction:$v|$y")
      else None
    }
  }

  /**
   * `title-token-pair-v1:<t1>|<t2>`: the two rarest distinct title tokens of a work, rarest by the
   * run's global `title-token-v1` block size (`size(token)`, 1 for a token in no block of 2 or
   * more), ties by UTF-8 byte order; written in byte order. None with fewer than 2 tokens.
   */
  def tokenPair(tokens: Vector[String], size: String => Long): Option[String] = {
    val ts = IdEncoding.sortedDistinct(tokens)
    if (ts.size < 2) None
    else {
      val two = ts
        .sortWith { (a, b) =>
          val (x, y) = (size(a), size(b))
          x < y || (x == y && IdEncoding.compareUtf8(a, b) < 0)
        }
        .take(2)
      val Vector(a, b) = IdEncoding.sortedDistinct(two): @unchecked
      checked(s"$TitleTokenPairFunction:$a|$b")
    }
  }

  /**
   * The level-2 keys of one member, sorted and distinct (work order HX3 item 2: a member enters one
   * level-2 group at most once): its coauthor keys (mention) or its year companion (work,
   * [[workYear]]).
   */
  def level2(kind: String, blockKey: String, r: MemberRefine): Vector[String] =
    IdEncoding.sortedDistinct(
      if (kind == MatchCandidateKind.MentionMention.wire) r.coauthors.flatMap(checked)
      else workYear(blockKey, r).toVector
    )

  /**
   * Folds coauthor contexts (lines `C<mention ID>\t<JSON keys>`, sorted right after the copies of
   * their mention) into the preceding member line; `report(true)` per attached context,
   * `report(false)` per context without its mention (dropped).
   */
  def attachContexts(raw: Iterator[String])(report: Boolean => Unit): Iterator[BlockMember] = {
    val buf = raw.buffered
    def isContext = buf.hasNext && buf.head.startsWith("C")
    def skipOrphans(): Unit = while (isContext) { buf.next(); report(false) }
    new Iterator[BlockMember] {
      def hasNext: Boolean = { skipOrphans(); buf.hasNext }
      def next(): BlockMember = {
        skipOrphans()
        var m = upickle.default.read[BlockMember](buf.next())
        while (isContext) {
          val c = buf.next()
          val tab = c.indexOf('\t')
          if (c.substring(1, tab) == m.id) {
            val ks = upickle.default.read[Vector[String]](c.substring(tab + 1))
            m = m.copy(refine =
              Some(m.refine.getOrElse(MemberRefine()).merge(MemberRefine(coauthors = ks)))
            )
            report(true)
          } else report(false)
        }
        m
      }
    }
  }
}

/**
 * One shuffle entry of `candidate-refine`: a member of one original oversize block with its level-1
 * key (`""` when it has none), its section (0: the level-1 entry, one per member; 1: one entry per
 * level-2 key), the level-2 key of a section-1 entry (`""` in section 0), and all its level-2 keys
 * (sorted, distinct).
 */
final case class RefineEntry(
    l1: String,
    section: Int,
    l2: String,
    l2Keys: Vector[String],
    member: BlockMember
) derives ReadWriter

/** One original oversize block after refinement (`refined-block-v1`, report). */
final case class RefinedBlockReport(
    format: String,
    runId: String,
    candidateKind: String,
    blockKey: String,
    blockSize: Long,
    maxBlockSize: Int,
    policy: String,
    level1Groups: Long,
    level1Oversize: Long,
    level2Groups: Long,
    level2Oversize: Long,
    membersWithoutLevel1Key: Long,
    membersWithoutLevel2Key: Long,
    blocksWritten: Long,
    largestLevel1Group: Long,
    largestLevel2Group: Long,
    largestWrittenBlock: Long,
    pairsImplied: Long,
    pairsEmitted: Long,
    pairsNotEmitted: Long,
    pairsEmittedLevel1: Long,
    pairsEmittedLevel2: Long,
    pairsEmittedChunk: Long,
    pairsNotEmittedLevel1: Long,
    pairsNotEmittedLevel2: Long,
    pairsNotEmittedChunk: Long,
    pairOccurrences: Long,
    pairOccurrencesRepeated: Long
) derives ReadWriter

object RefinedBlockReport {

  /** Size descending, then kind and block key in byte order (deterministic). */
  val ordering: Ordering[RefinedBlockReport] = (a: RefinedBlockReport, b: RefinedBlockReport) =>
    if (a.blockSize != b.blockSize) java.lang.Long.compare(b.blockSize, a.blockSize)
    else if (a.candidateKind != b.candidateKind)
      IdEncoding.compareUtf8(a.candidateKind, b.candidateKind)
    else IdEncoding.compareUtf8(a.blockKey, b.blockKey)

  /**
   * Streaming, for the driver (work order HX5, R21 M3-MINOR-1 and M3-NIT-2; formerly inline in the
   * driver): the total number of `xs`, the `k` largest by [[ordering]] (at most `4k` held at once,
   * trimmed on reaching `4k`), and the largest `largestLevel1Group` and `largestWrittenBlock` of
   * all of them (the derived counters `LARGEST_LEVEL1_GROUP` and `LARGEST_WRITTEN_BLOCK`).
   */
  def countAndTop(
      xs: Iterator[RefinedBlockReport],
      k: Int
  ): (Long, Vector[RefinedBlockReport], Long, Long) = {
    require(k >= 1, s"k must be at least 1, got $k")
    val held = scala.collection.mutable.ArrayBuffer.empty[RefinedBlockReport]
    var n, l1, lw = 0L
    xs.foreach { x =>
      n += 1
      l1 = l1.max(x.largestLevel1Group)
      lw = lw.max(x.largestWrittenBlock)
      held += x
      if (held.size >= 4 * k) {
        val keep = held.sorted(using ordering).take(k)
        held.clear()
        held ++= keep
      }
    }
    (n, held.sorted(using ordering).take(k).toVector, l1, lw)
  }
}

/**
 * The streaming core of the `candidate-refine` reducer (pure, unit-tested without Hadoop). One call
 * is one original oversize block; entries arrive sorted by (level-1 key, section, level-2 key,
 * entity ID). Memory (work order HX3 item 3, review V1-MINOR-1): at most `max` + 1 entries in all
 * buffers together (level-1 group, level-2 group and both chunkers; `Summary.maxHeld` is that
 * total, measured after every addition), plus the one entry being read. The residual chunker of an
 * oversize level-1 group is flushed when that group's first section-1 entry arrives (all its
 * members have been seen by then), so it never coexists with a level-2 buffer; an overflowing
 * buffer is drained entry by entry into its chunker.
 *
 * Entries with equal shuffle keys (one member twice in one group; not produced by job 4, which
 * writes one line per member and block, and the mapper's level-2 keys are distinct) are merged
 * (provenance and level-2 keys unioned, commutative) and counted in `Summary.duplicates`, so no
 * written block holds one member twice and no self-pair can follow (HX3 item 2). Copies whose
 * level-2 key lists differ (as sets) fail the task instead (HX5, R21 M6-MINOR-1), because their
 * section-1 entries would count one pair in several level-2 groups.
 *
 *   - Members without a level-1 key are cut by `chunk-sorted-v1` under the original key.
 *   - A level-1 group of at most `max` members is written whole (level `refine-1`).
 *   - An oversize level-1 group is not written; its members without a level-2 key are cut by
 *     `chunk-sorted-v1` under the level-1 key, and each of its level-2 groups is written whole
 *     (`refine-2`) or, when itself oversize, cut by `chunk-sorted-v1` under the level-2 key.
 *
 * Loss accounting (per original block): `implied = e1 + e2 + ec + n1 + n2 + nc`, where a pair that
 * several level-2 blocks emit (mentions sharing several coauthor keys) is counted once, in the
 * block of its smallest shared level-2 key, and only when it is emitted there (conservative: a pair
 * whose smallest shared group was cut apart is counted as not emitted, its other occurrence as
 * repeated). So `e2` is a lower bound and `n2` an upper bound of the distinct level-2 pairs written
 * and not written (human decision 3 of 2026-11-14); the identities hold exactly.
 */
object RefineSplitter {
  val Level1 = "refine-1"
  val Level2 = "refine-2"
  val Chunk = "chunk"

  final case class Summary(
      size: Long,
      level1Groups: Long,
      level1Oversize: Long,
      level2Groups: Long,
      level2Oversize: Long,
      withoutLevel1: Long,
      withoutLevel2: Long,
      blocksWritten: Long,
      largestLevel1: Long,
      largestLevel2: Long,
      largestWritten: Long,
      maxHeld: Int,
      e1: Long,
      e2: Long,
      ec: Long,
      n1: Long,
      n2: Long,
      nc: Long,
      occurrences: Long,
      repeated: Long,
      duplicates: Long = 0L
  ) {
    def implied: Long = BlockPolicy.pairs(size)
    def emitted: Long = e1 + e2 + ec
    def notEmitted: Long = n1 + n2 + nc
  }

  /** The smallest key (UTF-8 byte order) of two sorted distinct key lists, if any is shared. */
  def smallestShared(a: Vector[String], b: Vector[String]): Option[String] = {
    var i = 0
    var j = 0
    while (i < a.size && j < b.size) {
      val c = IdEncoding.compareUtf8(a(i), b(j))
      if (c == 0) return Some(a(i))
      if (c < 0) i += 1 else j += 1
    }
    None
  }

  /**
   * Refines one original oversize block. `write(blockKey, parents, level, subBlock, oversize,
   * members)` is called for each written block (at least 2 members), in order.
   */
  def run(entries: Iterator[RefineEntry], origKey: String, max: Int)(
      write: (String, Vector[String], String, Int, Boolean, Vector[BlockMember]) => Unit
  ): Summary = {
    require(max >= 2, s"max-block-size must be at least 2, got $max")
    def pairs(n: Long) = BlockPolicy.pairs(n)
    var size, l1Groups, l1Over, l2Groups, l2Over, withoutL1, withoutL2, written = 0L
    var largestL1, largestL2, largestWritten = 0L
    var maxHeld = 0
    var e1, e2, ec, n2, nc, sumL1Pairs, occ, repeated, duplicates = 0L

    // every buffer of entries; maxHeld is their total (HX3 item 3, V1-MINOR-1)
    val held1 = scala.collection.mutable.ArrayDeque.empty[RefineEntry]
    val held2 = scala.collection.mutable.ArrayDeque.empty[RefineEntry]
    var chunked = 0 // entries held by the open chunkers
    def track(): Unit = maxHeld = maxHeld.max(held1.size + held2.size + chunked)

    // writes one block; returns the pairs counted as emitted by it
    def out(
        key: String,
        parents: Vector[String],
        level: String,
        sub: Int,
        oversize: Boolean,
        ms: Vector[RefineEntry],
        distinctBy: Option[String]
    ): Long = {
      write(key, parents, level, sub, oversize, ms.map(_.member))
      written += 1
      largestWritten = largestWritten.max(ms.size.toLong)
      val p = pairs(ms.size.toLong)
      occ += p
      val counted = distinctBy match {
        case None => p
        case Some(k) =>
          var c = 0L
          for (i <- ms.indices; j <- (i + 1) until ms.size)
            if (smallestShared(ms(i).l2Keys, ms(j).l2Keys).contains(k)) c += 1
          c
      }
      repeated += p - counted
      counted
    }

    // chunk-sorted-v1: consecutive sub-blocks of exactly max members, in entity-ID order
    final class Chunker(key: String, parents: Vector[String], distinctBy: Option[String]) {
      private val buf = ArrayBuffer.empty[RefineEntry]
      private var sub = 0
      var emitted = 0L
      def add(e: RefineEntry): Unit = {
        buf += e
        chunked += 1
        track()
        if (buf.size == max) flush()
      }
      def finish(): Unit = flush()
      private def flush(): Unit = {
        if (buf.size >= 2) {
          sub += 1
          emitted += out(key, parents, Chunk, sub, true, buf.toVector, distinctBy)
        }
        chunked -= buf.size
        buf.clear()
      }
    }

    var l1: String = null
    var over1 = false
    var n1Size, resid, e2Here, c2Here = 0L
    var chunk1: Chunker = null

    var l2: String = null
    var over2 = false
    var n2Size = 0L
    var chunk2: Chunker = null

    def endL2(): Unit = if (l2 != null) {
      l2Groups += 1
      largestL2 = largestL2.max(n2Size)
      if (!over2) {
        if (held2.size >= 2)
          e2Here += out(l2, Vector(origKey, l1), Level2, 1, false, held2.toVector, Some(l2))
      } else {
        l2Over += 1
        chunk2.finish()
        c2Here += chunk2.emitted
      }
      held2.clear()
      l2 = null
      over2 = false
      n2Size = 0
      chunk2 = null
    }

    def endL1(): Unit = if (l1 != null) {
      sumL1Pairs += pairs(n1Size)
      if (l1.isEmpty) {
        withoutL1 += n1Size
        chunk1.finish()
        ec += chunk1.emitted
        nc += pairs(n1Size) - chunk1.emitted
      } else {
        l1Groups += 1
        largestL1 = largestL1.max(n1Size)
        if (!over1) {
          if (held1.size >= 2)
            e1 += out(l1, Vector(origKey), Level1, 1, false, held1.toVector, None)
        } else {
          l1Over += 1
          endL2()
          chunk1.finish()
          withoutL2 += resid
          ec += chunk1.emitted + c2Here
          nc += pairs(resid) - chunk1.emitted
          e2 += e2Here
          // work order HX4 (W1-NIT-1): each distinct pair is counted at most once (in its smallest
          // shared level-2 key), so this is never negative on job 4's input. Copies of one member
          // with different level-2 key lists already fail in the merge (HX5); this backstop catches
          // the remaining malformed input that makes the count negative: level-2 entries of a
          // member that has no level-1 entry in the group. It does not prove the counters right on
          // such input (a smaller excess leaves n2 at 0 or above); it only refuses a negative one.
          val n2Here = pairs(n1Size) - pairs(resid) - e2Here - c2Here
          if (n2Here < 0)
            throw new IllegalStateException(
              s"level-2 pairs not emitted is negative ($n2Here) in level-1 group $l1 of " +
                s"$origKey: a level-2 entry has no level-1 entry"
            )
          n2 += n2Here
        }
      }
      held1.clear()
      l1 = null
    }

    def process(e: RefineEntry): Unit = {
      if (l1 == null || e.l1 != l1) {
        endL1()
        l1 = e.l1
        over1 = false
        n1Size = 0
        resid = 0
        e2Here = 0
        c2Here = 0
        chunk1 = if (l1.isEmpty) new Chunker(origKey, Vector.empty, None) else null
      }
      if (e.section == 0) {
        size += 1
        n1Size += 1
        if (l1.isEmpty) chunk1.add(e)
        else if (!over1) {
          held1 += e
          track()
          if (held1.size > max) {
            over1 = true
            chunk1 = new Chunker(l1, Vector(origKey), None)
            // drained entry by entry, so the total held never exceeds max + 1
            while (held1.nonEmpty) {
              val x = held1.removeHead()
              if (x.l2Keys.isEmpty) {
                resid += 1
                chunk1.add(x)
              }
            }
          }
        } else if (e.l2Keys.isEmpty) {
          resid += 1
          chunk1.add(e)
        }
      } else if (over1) {
        if (l2 == null) {
          // the group's first section-1 entry: every member of the group has been seen, so the
          // residual chunk is complete; flushing it here keeps it out of the level-2 buffers' time
          chunk1.finish()
        }
        if (l2 == null || e.l2 != l2) {
          endL2()
          l2 = e.l2
        }
        n2Size += 1
        if (!over2) {
          held2 += e
          track()
          if (held2.size > max) {
            over2 = true
            chunk2 = new Chunker(l2, Vector(origKey, l1), Some(l2))
            while (held2.nonEmpty) chunk2.add(held2.removeHead())
          }
        } else chunk2.add(e)
      }
      // a section-1 entry of a level-1 group that is not oversize is not needed
    }

    // equal shuffle keys are adjacent: merge them (commutative), so a member is never held twice.
    // Work order HX5 (R21 M6-MINOR-1): the copies must carry one level-2 key list (compared as
    // sorted distinct sets). Copies with different lists would be merged in section 0 while their
    // section-1 entries keep one list each, so a pair could be counted in several level-2 groups
    // and the loss counters would be wrong without going negative; the task fails instead. What
    // this check cannot see (it would need state per member): a section-1 entry whose section-0
    // entry is missing or not adjacent to it; the n2 < 0 check below is the backstop for that case.
    var pending: RefineEntry = null
    var pendingKey: String = null
    entries.foreach { e =>
      val k = RefineJob.suffix(e)
      if (pending != null && k == pendingKey) {
        val a = IdEncoding.sortedDistinct(pending.l2Keys)
        val b = IdEncoding.sortedDistinct(e.l2Keys)
        if (a != b)
          throw new IllegalStateException(
            s"copies of member ${e.member.id} in level-1 group ${e.l1} of $origKey carry " +
              s"different level-2 key lists (${a.mkString(",")} vs ${b.mkString(",")})"
          )
        // after the equality check above this union equals `a` (review R22 F1-NIT-1); it is kept
        // so the merge stays commutative and normalized (sorted, distinct) without relying on it
        pending = pending.copy(
          l2Keys = IdEncoding.sortedDistinct(pending.l2Keys ++ e.l2Keys),
          member = pending.member.merge(e.member)
        )
        duplicates += 1
      } else {
        if (pending != null) process(pending)
        pending = e
        pendingKey = k
      }
    }
    if (pending != null) process(pending)
    endL1()
    Summary(
      size,
      l1Groups,
      l1Over,
      l2Groups,
      l2Over,
      withoutL1,
      withoutL2,
      written,
      largestL1,
      largestL2,
      largestWritten,
      maxHeld,
      e1,
      e2,
      ec,
      pairs(size) - sumL1Pairs,
      n2,
      nc,
      occ,
      repeated,
      duplicates
    )
  }
}

/**
 * MapReduce job `candidate-refine` (work order HP3, `refine-then-chunk-v1`; HADOOP.md, "Job 4 …
 * `refine-then-chunk-v1`"). Runs after `candidate-blocking` only under that policy and only when an
 * oversize block was handed over.
 *
 *   - Map: each `oversize-member-v1` line (else a `SCHEMA_FAILURE` reject) gives
 *     `X\t<kind>\t<original key>\t<l1>\u00010\u0001\u0001<id>` and, with a level-1 key, one
 *     `X\t<kind>\t<original key>\t<l1>\u00011\u0001<l2>\u0001<id>` per level-2 key → its
 *     [[RefineEntry]]. The work level-1 key (`title-token-pair-v1`, year-free since work order HX3)
 *     reads the run's `title-token-size-v1` lines (loaded in the mapper's setup).
 *   - Shuffle: [[GroupPrefixPartitioner]] and [[GroupPrefixComparator]], so one reduce call is one
 *     original oversize block, sorted by (level-1 key, section, level-2 key, entity ID).
 *   - Reduce: [[RefineSplitter]]; writes `blocks/part-*` (`candidate-block-v1`, with `parents` and
 *     `refineLevel`) and one `refined-block-v1` report line per original block.
 */
object RefineJob {
  val Name = "candidate-refine"
  val RefinedFormat = "refined-block-v1"

  /** Driver-set: the qualified `title-token-size-v1` part files of this run. */
  val TokenSizeFilesKey = "scholarchain.hadoop.refine.token-size-files"

  val Group = "ScholarChain.Refine"
  val FunctionGroup = "ScholarChain.RefineKeyFunction"
  val OriginalBlocks = "ORIGINAL_BLOCKS"
  val Members = "MEMBERS"
  val MembersWithoutLevel1 = "MEMBERS_WITHOUT_LEVEL1_KEY"
  val MembersWithoutLevel2 = "MEMBERS_WITHOUT_LEVEL2_KEY"
  val Level1Groups = "LEVEL1_GROUPS"
  val Level1Oversize = "LEVEL1_OVERSIZE_GROUPS"
  val Level2Groups = "LEVEL2_GROUPS"
  val Level2Oversize = "LEVEL2_OVERSIZE_GROUPS"
  val BlocksWritten = "BLOCKS_WRITTEN"
  val PairsImplied = "PAIRS_IMPLIED"
  val EmittedLevel1 = "PAIRS_EMITTED_LEVEL1"
  val EmittedLevel2 = "PAIRS_EMITTED_LEVEL2"
  val EmittedChunk = "PAIRS_EMITTED_CHUNK"
  val NotEmittedLevel1 = "PAIRS_NOT_EMITTED_LEVEL1"
  val NotEmittedLevel2 = "PAIRS_NOT_EMITTED_LEVEL2"
  val NotEmittedChunk = "PAIRS_NOT_EMITTED_CHUNK"
  val PairOccurrences = "PAIR_OCCURRENCES"
  val PairOccurrencesRepeated = "PAIR_OCCURRENCES_REPEATED"
  val TokenSizesLoaded = "TOKEN_SIZES_LOADED"

  /** HX3 item 5: the characters of the tokens in the size map (per map task, summed). */
  val TokenSizeChars = "TOKEN_SIZE_CHARS"

  /** HX3 item 2: shuffle entries merged into an equal one (one member twice in one group). */
  val DuplicateEntries = "DUPLICATE_ENTRIES"

  /** Driver-derived (not Hadoop counters): the run's largest groups after refinement. */
  val LargestLevel1Group = "LARGEST_LEVEL1_GROUP"
  val LargestWrittenBlock = "LARGEST_WRITTEN_BLOCK"

  /** Refined blocks the driver lists in `counters.json` (the largest original blocks). */
  val ListedRefinedBlocks = 10

  def setTokenSizeFiles(conf: Configuration, files: Vector[String]): Unit =
    conf.set(TokenSizeFilesKey, upickle.default.write(files))

  def tokenSizeFiles(conf: Configuration): Vector[String] =
    Option(conf.get(TokenSizeFilesKey))
      .map(upickle.default.read[Vector[String]](_))
      .getOrElse(Vector.empty)

  /** The shuffle-key suffix (last field) of one entry. */
  def suffix(e: RefineEntry): String =
    s"${e.l1}\u0001${e.section}\u0001${e.l2}\u0001${e.member.id}"
}

class RefineMapper extends Mapper[LongWritable, Text, Text, Text] {
  private var uri = ""
  private val sizes = new java.util.HashMap[String, java.lang.Long]()

  override def setup(ctx: Mapper[LongWritable, Text, Text, Text]#Context): Unit = {
    val conf = ctx.getConfiguration
    uri = JobSupport.fileUri(ctx.getInputSplit, conf)
    RefineJob.tokenSizeFiles(conf).foreach { f =>
      val p = JobSupport.path(f)
      val r = new BufferedReader(
        new InputStreamReader(
          new GZIPInputStream(p.getFileSystem(conf).open(p)),
          StandardCharsets.UTF_8
        )
      )
      try
        Iterator.continually(r.readLine()).takeWhile(_ != null).foreach { l =>
          val t = upickle.default.read[TokenSize](l)
          sizes.put(t.token, t.size)
        }
      finally r.close()
    }
    ctx.getCounter(RefineJob.Group, RefineJob.TokenSizesLoaded).increment(sizes.size.toLong)
    // HX3 item 5: the token text held by this task's map (UTF-16 chars; per map task, summed)
    var chars = 0L
    sizes.keySet.forEach(t => chars += t.length)
    ctx.getCounter(RefineJob.Group, RefineJob.TokenSizeChars).increment(chars)
  }

  override def map(
      offset: LongWritable,
      value: Text,
      ctx: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit = {
    JobSupport.inc(ctx, Counters.Input)
    val line = value.toString
    Json.parse[OversizeMember](line) match {
      case Left(m) => CandidateJobs.mapReject(ctx, uri, offset.get, line, m)
      case Right(o) if o.format != BlockingJob.OversizeMemberFormat =>
        CandidateJobs.mapReject(ctx, uri, offset.get, line, s"unknown format '${o.format}'")
      case Right(o) =>
        JobSupport.inc(ctx, Counters.Accepted)
        val r = o.member.refine.getOrElse(MemberRefine())
        val size = (t: String) => Option(sizes.get(t)).map(_.longValue).getOrElse(1L)
        val l1 = RefineKeys.level1(o.candidateKind, o.blockKey, r, size)
        // sorted and distinct (HX3 item 2): one section-1 entry per level-2 key and member
        val l2 = if (l1.isEmpty) Vector.empty else RefineKeys.level2(o.candidateKind, o.blockKey, r)
        val member = o.member.written
        def emit(e: RefineEntry): Unit =
          ctx.write(
            ShuffleKeys.of("X", o.candidateKind, o.blockKey, RefineJob.suffix(e)),
            new Text(Json.canonicalLine(e))
          )
        emit(RefineEntry(l1.getOrElse(""), 0, "", l2, member))
        l1.foreach { k =>
          ctx.getCounter(RefineJob.FunctionGroup, BlockingJob.keyFunction(k)).increment(1)
          l2.foreach { k2 =>
            ctx.getCounter(RefineJob.FunctionGroup, BlockingJob.keyFunction(k2)).increment(1)
            emit(RefineEntry(k, 1, k2, l2, member))
          }
        }
    }
  }
}

class RefineReducer extends Reducer[Text, Text, NullWritable, Text] {
  private var mos: MultipleOutputs[NullWritable, Text] = null
  private var runId = ""
  private var max = 0

  override def setup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = {
    mos = new MultipleOutputs(ctx)
    runId = JobKeys.runId(ctx.getConfiguration)
    max = ctx.getConfiguration.getInt(BlockingJob.MaxBlockSizeKey, 0)
    if (max < 2) throw new IllegalArgumentException(s"max-block-size must be at least 2, got $max")
  }

  private def inc(ctx: Reducer[Text, Text, NullWritable, Text]#Context, name: String, n: Long) =
    if (n != 0) ctx.getCounter(RefineJob.Group, name).increment(n)

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      ctx: Reducer[Text, Text, NullWritable, Text]#Context
  ): Unit = {
    val parts = ShuffleKeys.split(key)
    parts.head match {
      case "R" => CandidateJobs.writeRejects(ctx, mos, RefineJob.Name, runId, values)
      case "X" =>
        val kind = parts(1)
        val origKey = parts(2)
        val entries =
          values.asScala.iterator.map(v => upickle.default.read[RefineEntry](v.toString))
        val s = RefineSplitter.run(entries, origKey, max) { (k, parents, level, sub, over, ms) =>
          val b = CandidateBlock(
            BlockingJob.BlockFormat,
            runId,
            kind,
            k,
            BlockingJob.keyFunction(k),
            sub,
            over,
            BlockPolicy.RefineThenChunk.name,
            ms.size,
            ms,
            parents,
            Some(level)
          )
          mos.write(
            Outputs.Blocks,
            NullWritable.get,
            new Text(Json.canonicalLine(b)),
            "blocks/part"
          )
        }
        val r = RefinedBlockReport(
          RefineJob.RefinedFormat,
          runId,
          kind,
          origKey,
          s.size,
          max,
          BlockPolicy.RefineThenChunk.name,
          s.level1Groups,
          s.level1Oversize,
          s.level2Groups,
          s.level2Oversize,
          s.withoutLevel1,
          s.withoutLevel2,
          s.blocksWritten,
          s.largestLevel1,
          s.largestLevel2,
          s.largestWritten,
          s.implied,
          s.emitted,
          s.notEmitted,
          s.e1,
          s.e2,
          s.ec,
          s.n1,
          s.n2,
          s.nc,
          s.occurrences,
          s.repeated
        )
        mos.write(
          Outputs.RefinedBlocks,
          NullWritable.get,
          new Text(Json.canonicalLine(r)),
          "refined-blocks/part"
        )
        inc(ctx, RefineJob.OriginalBlocks, 1)
        inc(ctx, RefineJob.Members, s.size)
        inc(ctx, RefineJob.MembersWithoutLevel1, s.withoutLevel1)
        inc(ctx, RefineJob.MembersWithoutLevel2, s.withoutLevel2)
        inc(ctx, RefineJob.Level1Groups, s.level1Groups)
        inc(ctx, RefineJob.Level1Oversize, s.level1Oversize)
        inc(ctx, RefineJob.Level2Groups, s.level2Groups)
        inc(ctx, RefineJob.Level2Oversize, s.level2Oversize)
        inc(ctx, RefineJob.BlocksWritten, s.blocksWritten)
        inc(ctx, RefineJob.PairsImplied, s.implied)
        inc(ctx, RefineJob.EmittedLevel1, s.e1)
        inc(ctx, RefineJob.EmittedLevel2, s.e2)
        inc(ctx, RefineJob.EmittedChunk, s.ec)
        inc(ctx, RefineJob.NotEmittedLevel1, s.n1)
        inc(ctx, RefineJob.NotEmittedLevel2, s.n2)
        inc(ctx, RefineJob.NotEmittedChunk, s.nc)
        inc(ctx, RefineJob.PairOccurrences, s.occurrences)
        inc(ctx, RefineJob.PairOccurrencesRepeated, s.repeated)
        inc(ctx, RefineJob.DuplicateEntries, s.duplicates)
        JobSupport.inc(ctx, Counters.Duplicate, s.duplicates)
        // the README-named standard counter: pair occurrences written (as job 4), which PD2's
        // candidate-pair-features reconciles with
        JobSupport.inc(ctx, Counters.EmittedPairs, s.occurrences)
      case other => throw new IllegalStateException(s"unknown shuffle tag $other")
    }
  }

  override def cleanup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = mos.close()
}
