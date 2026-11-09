package scholarchain.hadoop

import org.apache.hadoop.io.Text
import scholarchain.core.ids.{RunIds, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validators}
import scholarchain.hadoop.common.{Counters, ShuffleKeys, StableKeyPartitioner, StablePartition}
import scholarchain.hadoop.jobs.Teams

/** Pair generation for teams of 0, 1, 2, 3 and larger, key functions and the partitioner. */
class PairsAndKeysSuite extends munit.FunSuite {

  private val runId = TestSupport.runId(7L)
  private val snapshot = "synthetic-phase4"

  private def work(key: String, n: Int): WorkRecord = {
    val prov =
      Provenance(SourceType.Dblp, snapshot, Vector(key), runId, 1, Vector.empty, None)
    val workId = StableIds.work(scholarchain.core.ids.Namespace.Dblp, key).toOption.get
    WorkRecord(
      workId = workId,
      schemaVersion = 1,
      source = SourceType.Dblp,
      sourceRecordId = key,
      title = "T",
      normalizedTitle = "t",
      year = Some(2024),
      venueId = None,
      doi = None,
      arxivId = None,
      authors = (1 to n).toVector.map { i =>
        AuthorMention(
          StableIds.authorMention(SourceType.Dblp, key, i).toOption.get,
          1,
          workId,
          i,
          s"Author $i",
          s"author $i",
          None,
          Vector.empty,
          Vector.empty,
          prov
        )
      },
      abstractTextRef = None,
      provenance = prov
    )
  }

  private def team(n: Int): MentionTeam =
    Teams.teamOf(work(s"journals/test/N$n", n), runId).toOption.get

  private def pairs(t: MentionTeam): Vector[MentionPairCandidate] = {
    val b = Vector.newBuilder[MentionPairCandidate]
    assertEquals(Teams.foreachPair(t)(b += _), Right(MentionPairs.pairCount(t.authorCount.toLong)))
    b.result()
  }

  private def positions(ps: Vector[MentionPairCandidate]): Set[Set[Int]] =
    ps.map(p => Set(p.positionA, p.positionB)).toSet

  test("teams of 0 and 1 give no pairs; their team record is still valid") {
    import Validators.given
    Vector(0, 1).foreach { n =>
      val t = team(n)
      assertEquals(t.authorCount, n)
      assertEquals(Validation.errors(t), Vector.empty)
      assertEquals(pairs(t), Vector.empty)
    }
  }

  test("a team of 2 gives exactly the pair (1, 2); a team of 3 gives (1,2), (1,3), (2,3)") {
    val p2 = pairs(team(2))
    assertEquals(positions(p2), Set(Set(1, 2)))
    val t3 = team(3)
    val p3 = pairs(t3)
    assertEquals(positions(p3), Set(Set(1, 2), Set(1, 3), Set(2, 3)))
    p3.foreach { p =>
      assertEquals(p.mentionA, t3.mentionIds(p.positionA - 1))
      assertEquals(p.mentionB, t3.mentionIds(p.positionB - 1))
      assert(scholarchain.core.ids.IdEncoding.compareUtf8(p.mentionA, p.mentionB) < 0)
      assertEquals(p.teamSize, 3)
      assertEquals(p.workId, t3.workId)
      assertEquals(p.year, Some(2024))
      assertEquals(p.provenance.sourceRecordIds, Vector(t3.sourceWorkId))
    }
  }

  test("teams of 4, 7 and 50 give n(n-1)/2 pairs, equal to core MentionPairs.expand") {
    import Validators.given
    Vector(4 -> 6, 7 -> 21, 50 -> 1225).foreach { (n, expected) =>
      val t = team(n)
      val ps = pairs(t)
      assertEquals(ps.size, expected)
      assertEquals(ps.map(_.pairId).distinct.size, expected)
      assertEquals(positions(ps), (for { i <- 1 to n; j <- (i + 1) to n } yield Set(i, j)).toSet)
      val reference = MentionPairs.expand(t, t.provenance).toOption.get
      assertEquals(ps.sortBy(_.pairId), reference.sortBy(_.pairId))
      ps.foreach(p => assertEquals(Validation.errors(p), Vector.empty))
    }
  }

  test("authorships: one per position with the team size") {
    val t = team(3)
    val as = (0 until 3).map(Teams.authorship(t, _))
    assertEquals(as.map(_.position), Vector(1, 2, 3))
    assertEquals(as.map(_.mentionId).toVector, t.mentionIds)
    assert(as.forall(_.authorCount == 3))
  }

  test("derived provenance: SCHOLARCHAIN, run-<uuid>, the source work, the upstream snapshot") {
    val t = team(2)
    assertEquals(t.provenance.sourceType, SourceType.ScholarChain)
    assertEquals(Right(t.provenance.snapshot), RunIds.snapshotLabel(runId))
    assertEquals(t.provenance.upstreamSnapshots, Vector(SnapshotRef(SourceType.Dblp, snapshot)))
    assertEquals(
      Right(t.sourceWorkId),
      StableIds.sourceWork(SourceType.Dblp, "journals/test/N2")
    )
  }

  test("merging a team read from two snapshots unions upstream snapshots; a difference conflicts") {
    val a = team(2)
    val b = a.copy(provenance =
      a.provenance.copy(upstreamSnapshots = Vector(SnapshotRef(SourceType.Dblp, "2026-11-01")))
    )
    val merged =
      Teams.mergeAll[MentionTeam](Vector(a, b), _.provenance, (t, p) => t.copy(provenance = p))
    assertEquals(
      merged.map(_.provenance.upstreamSnapshots.map(_.snapshot)),
      Right(Vector("2026-11-01", snapshot))
    )
    val c = a.copy(year = Some(2023))
    assert(
      Teams
        .mergeAll[MentionTeam](Vector(a, c), _.provenance, (t, p) => t.copy(provenance = p))
        .isLeft
    )
  }

  test("shuffle keys sort byte-wise by record key within a tag; offsets are zero-padded") {
    val keys = Vector("W\tS\tb", "W\tS\ta", "R\tu\t" + ShuffleKeys.offset(10), "W\tS\tB")
    val sorted =
      keys.map(new Text(_)).sorted(using Ordering.fromLessThan[Text]((x, y) => x.compareTo(y) < 0))
    assertEquals(
      sorted.map(_.toString),
      Vector("R\tu\t" + ShuffleKeys.offset(10), "W\tS\tB", "W\tS\ta", "W\tS\tb")
    )
    assertEquals(ShuffleKeys.offset(42L), "00000000000000000042")
    assertEquals(ShuffleKeys.split(ShuffleKeys.of("M", "s", "am1:x")), Vector("M", "s", "am1:x"))
  }

  test("partitioner: stable FNV-1a value, within range, equal keys to equal partitions") {
    val p = new StableKeyPartitioner
    // FNV-1a 32-bit of "a" is 0xe40c292c; & 0x7fffffff = 0x640c292c = 1678518572.
    assertEquals(
      StablePartition.of("a".getBytes("UTF-8"), 1, Int.MaxValue),
      1678518572 % Int.MaxValue
    )
    (1 to 7).foreach { n =>
      (0 until 200).foreach { i =>
        val k = new Text(s"P\tmp1:$i")
        val part = p.getPartition(k, new Text(""), n)
        assert(part >= 0 && part < n)
        assertEquals(p.getPartition(new Text(s"P\tmp1:$i"), new Text("x"), n), part)
      }
    }
  }

  test("team-size buckets") {
    assertEquals(
      Vector(0, 1, 4, 5, 9, 10, 50, 100, 999, 1000).map(Counters.teamSizeBucket),
      Vector(
        "SIZE_0000",
        "SIZE_0001",
        "SIZE_0004",
        "SIZE_0005_0009",
        "SIZE_0005_0009",
        "SIZE_0010_0049",
        "SIZE_0050_0099",
        "SIZE_0100_0999",
        "SIZE_0100_0999",
        "SIZE_1000_PLUS"
      )
    )
  }
}
