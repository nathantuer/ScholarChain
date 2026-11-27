package scholarchain.core

import scholarchain.core.ids.*
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.normalize.BlockingKeys
import scholarchain.core.validation.{Validation, Validators}
import scholarchain.core.validation.Validators.given

/**
 * Phase 4 pre-entity-resolution records and their IDs (CONTRACTS.md sections 3.5, 4.5, 5.3, 5.5 and
 * 7.1; approved 2026-11-08, G2-1 to G2-4 and G2-8).
 */
class PreResolutionSuite extends munit.FunSuite {

  private def get[A](e: Either[String, A]): A = e.fold(m => fail(m), identity)
  private def errs[A: scholarchain.core.validation.Validator](a: A): Vector[String] =
    Validation.errors(a).map(_.toString)
  private def assertError[A: scholarchain.core.validation.Validator](
      a: A,
      path: String,
      text: String
  )(using
      munit.Location
  ): Unit = {
    val es = Validation.errors(a)
    assert(es.exists(e => e.path == path && e.message.contains(text)), es.mkString("\n"))
  }

  private val S = Samples
  private val P = Phase4Samples
  private val neg = Contracts.Dir + "negative/"

  // ---------------------------------------------------------------------------------------------
  // Proposed IDs.
  // ---------------------------------------------------------------------------------------------

  test("sw1: distinct from wf1 with the same inputs, normalize-first, SCHOLARCHAIN rejected") {
    val sw = get(StableIds.sourceWork(SourceType.Crossref, "10.5555/12345678"))
    val wf = get(StableIds.workFallback(SourceType.Crossref, "10.5555/12345678"))
    assertEquals(sw.drop(4), sw.drop(4).toLowerCase)
    assertNotEquals(sw.drop(4), wf.drop(4))
    assertEquals(
      StableIds.sourceWork(SourceType.Crossref, "https://doi.org/10.5555/12345678"),
      Right(sw)
    )
    assertEquals(
      StableIds.sourceWork(SourceType.OpenAlex, "https://openalex.org/W1000000001"),
      StableIds.sourceWork(SourceType.OpenAlex, "W1000000001")
    )
    assert(StableIds.sourceWork(SourceType.ScholarChain, S.mention1).isLeft)
    assert(StableIds.sourceWork(SourceType.Dblp, " conf/x/Y").isLeft)
    assertEquals(StableIds.kindOf(sw), Some(IdKind.SourceWork))
    // DBLP and Crossref records sharing one DOI have one work ID but two source work IDs.
    assertNotEquals(P.sourceWorkId, sw)
  }

  test("mp1: input order does not matter; self-pairs and non-mention IDs are rejected") {
    val x = get(StableIds.mentionPair(S.mention1, S.mention2))
    assertEquals(StableIds.mentionPair(S.mention2, S.mention1), Right(x))
    assert(StableIds.mentionPair(S.mention1, S.mention1).left.exists(_.contains("self-pair")))
    assert(StableIds.mentionPair(S.mention1, S.workId).isLeft)
    assertEquals(StableIds.kindOf(x), Some(IdKind.MentionPair))
  }

  test("mc1: symmetric kinds are order-free; MENTION_PERSON_RECORD is directed") {
    val (m, o) = (S.mention2, P.openAlexMention2)
    val c = get(StableIds.matchCandidate(MatchCandidateKind.MentionMention, m, o, P.FeatureSet))
    assertEquals(
      StableIds.matchCandidate(MatchCandidateKind.MentionMention, o, m, P.FeatureSet),
      Right(c)
    )
    assertNotEquals(
      StableIds.matchCandidate(MatchCandidateKind.MentionMention, m, o, "example-feature-set-2"),
      Right(c)
    )
    assert(StableIds.matchCandidate(MatchCandidateKind.MentionMention, m, m, P.FeatureSet).isLeft)
    // Wrong side kinds.
    assert(
      StableIds.matchCandidate(MatchCandidateKind.WorkWork, m, o, P.FeatureSet).isLeft,
      "WORK_WORK needs sw1: IDs"
    )
    val person = S.dblpPersonRecordRef
    assert(
      StableIds
        .matchCandidate(MatchCandidateKind.MentionPersonRecord, m, person, P.FeatureSet)
        .isRight
    )
    assert(
      StableIds
        .matchCandidate(MatchCandidateKind.MentionPersonRecord, person, m, P.FeatureSet)
        .isLeft,
      "directed: the mention is on the left"
    )
    val publication = get(StableIds.sourceRecord(Namespace.Dblp, S.DblpKey))
    assert(
      StableIds
        .matchCandidate(MatchCandidateKind.MentionPersonRecord, m, publication, P.FeatureSet)
        .left
        .exists(_.contains("not a reference to a DBLP person record"))
    )
    assertEquals(StableIds.kindOf(c), Some(IdKind.MatchCandidate))
  }

  test("adding the proposed kinds kept every accepted kind and its code") {
    val accepted = Vector("w", "wf", "vn", "vnf", "in", "inf", "tp", "tpf", "r", "sr", "am", "au")
      ++ Vector("ce", "ch", "ge", "ev", "md", "eb", "qp", "cl", "an", "ds", "run", "src")
    // Phase 6 appends pe and ss (signed off by the human on 2026-11-21, Phase 6 decision register,
    // round 2).
    assertEquals(
      IdKind.values.map(_.code).toVector,
      accepted ++ Vector("sw", "mp", "mc") ++ Vector("pe", "ss")
    )
    assertEquals(IdKind.values.map(_.code).distinct.length, IdKind.values.length)
  }

  // ---------------------------------------------------------------------------------------------
  // MentionTeam.
  // ---------------------------------------------------------------------------------------------

  test("MentionTeam: the sample validates; mention IDs are recomputed in position order") {
    assertEquals(errs(P.mentionTeam), Vector.empty)
    val t = P.mentionTeam
    assertError(t.copy(mentionIds = t.mentionIds.reverse), "$.mentionIds[0]", "does not match")
    assertError(t.copy(authorCount = 3), "$.mentionIds", "lists 2 mentions but authorCount is 3")
    assertError(t.copy(authorCount = -1), "$.authorCount", "must not be negative")
    assertError(t.copy(sourceWorkId = "sw1:" + "0" * 64), "$.sourceWorkId", "does not match")
    assertError(t.copy(source = SourceType.ScholarChain), "$.source", "dataset source")
    assertError(
      t.copy(sourceRecordId = "https://dblp.org/rec/conf/example/CarberryS24"),
      "$.sourceRecordId",
      "DBLP"
    )
  }

  test("MentionTeam: a retained work without author positions is one valid team of 0") {
    val sw = get(StableIds.sourceWork(SourceType.Dblp, "conf/example/Proceedings24"))
    val t = P.mentionTeam.copy(
      sourceWorkId = sw,
      sourceRecordId = "conf/example/Proceedings24",
      workId = get(StableIds.work(Namespace.Dblp, "conf/example/Proceedings24")),
      mentionIds = Vector.empty,
      authorCount = 0,
      provenance = P.hadoopProvenance(Vector(sw), P.dblpUpstream)
    )
    assertEquals(errs(t), Vector.empty)
    assertEquals(MentionPairs.expand(t, t.provenance), Right(Vector.empty))
  }

  test("MentionTeam: derived provenance must cite the source work and its source snapshot") {
    val t = P.mentionTeam
    assertError(
      t.copy(provenance = t.provenance.copy(sourceRecordIds = Vector(S.mention1))),
      "$.provenance.sourceRecordIds",
      "must contain the source work ID"
    )
    assertError(
      t.copy(provenance =
        t.provenance
          .copy(upstreamSnapshots = Vector(SnapshotRef(SourceType.OpenAlex, S.OpenAlexSnapshot)))
      ),
      "$.provenance.upstreamSnapshots",
      "must list a snapshot of the record's source DBLP"
    )
    assertError(
      t.copy(provenance = S.dblpProvenance),
      "$.provenance.sourceType",
      "provenance must be SCHOLARCHAIN"
    )
  }

  test("negative fixture: a team listing one mention twice is rejected") {
    val r = Json.parseValidated[MentionTeam](
      Contracts.resource(neg + "mention-team-duplicate-mention.json")
    )
    assert(
      r.left.exists(_.exists(e => e.path == "$.mentionIds" && e.message.contains("duplicates"))),
      r
    )
  }

  // ---------------------------------------------------------------------------------------------
  // MentionAuthorship.
  // ---------------------------------------------------------------------------------------------

  test("MentionAuthorship: the sample validates; position inside 1..authorCount") {
    assertEquals(errs(P.mentionAuthorship), Vector.empty)
    val a = P.mentionAuthorship
    assertError(a.copy(position = 3), "$.position", "outside 1..2")
    assertError(a.copy(position = 0), "$.position", "outside 1..2")
    assertError(a.copy(authorCount = 0), "$.authorCount", "at least 1")
    assertError(a.copy(position = 1), "$.mentionId", "does not match")
  }

  // ---------------------------------------------------------------------------------------------
  // MentionPairCandidate.
  // ---------------------------------------------------------------------------------------------

  test("MentionPairCandidate: the sample validates and equals the expansion of the sample team") {
    assertEquals(errs(P.mentionPair), Vector.empty)
    assertEquals(
      MentionPairs.expand(P.mentionTeam, P.mentionPair.provenance),
      Right(Vector(P.mentionPair))
    )
  }

  test("negative fixture: wrong mention order is rejected, never swapped") {
    val parsed = Json
      .parse[MentionPairCandidate](Contracts.resource(neg + "mention-pair-wrong-order.json"))
      .toOption
      .get
    assertEquals(parsed.mentionA, P.mentionPair.mentionB, "the fixture keeps the wrong order")
    assertError(parsed, "$.mentionB", "pair is not in canonical order")
  }

  test("negative fixture: a position outside the team is rejected") {
    val r = Json.parseValidated[MentionPairCandidate](
      Contracts.resource(neg + "mention-pair-position-outside-team.json")
    )
    assert(
      r.left.exists(_.exists(e => e.path == "$.positionB" && e.message.contains("outside 1..2"))),
      r
    )
  }

  test("negative fixture: a team size below 2 is rejected") {
    val r = Json.parseValidated[MentionPairCandidate](
      Contracts.resource(neg + "mention-pair-team-size-one.json")
    )
    assert(
      r.left.exists(_.exists(e => e.path == "$.teamSize" && e.message.contains("at least 2"))),
      r
    )
  }

  test("MentionPairCandidate: self-pair, equal positions and a wrong pair ID are rejected") {
    val p = P.mentionPair
    assertError(p.copy(mentionB = p.mentionA), "$.mentionB", "self-pair is not allowed")
    assertError(p.copy(positionB = p.positionA), "$.positionB", "must differ")
    assertError(p.copy(pairId = "mp1:" + "0" * 64), "$.pairId", "does not match")
  }

  /** A synthetic DBLP team of `n` authors on its own record key. */
  private def team(n: Int, key: String = "journals/example/Team"): MentionTeam = {
    val sw = get(StableIds.sourceWork(SourceType.Dblp, key))
    MentionTeam(
      sourceWorkId = sw,
      schemaVersion = 1,
      source = SourceType.Dblp,
      sourceRecordId = key,
      workId = get(StableIds.work(Namespace.Dblp, key)),
      year = Some(2020),
      mentionIds =
        (1 to n).toVector.map(i => get(StableIds.authorMention(SourceType.Dblp, key, i))),
      authorCount = n,
      provenance = P.hadoopProvenance(Vector(sw), P.dblpUpstream)
    )
  }

  test("expansion: teams of 1, 2, 3, 4, 7 and 50 give n(n-1)/2 distinct, canonical pairs") {
    Vector(1, 2, 3, 4, 7, 50).foreach { n =>
      val t = team(n)
      assertEquals(errs(t), Vector.empty, s"n=$n")
      val pairs = get(MentionPairs.expand(t, t.provenance).left.map(_.mkString("; ")))
      assertEquals(pairs.size.toLong, MentionPairs.pairCount(n.toLong), s"n=$n")
      assertEquals(pairs.map(_.pairId).distinct.size, pairs.size)
      // Every unordered position pair appears exactly once.
      val positions = pairs.map(p => Set(p.positionA, p.positionB)).toSet
      assertEquals(positions.size, pairs.size)
      pairs.foreach { p =>
        assert(Pairs.isCanonical(p.mentionA, p.mentionB))
        assertEquals(p.teamSize, n)
        assertEquals(p.mentionA, t.mentionIds(p.positionA - 1))
        assertEquals(p.mentionB, t.mentionIds(p.positionB - 1))
      }
      // Sorted by pairId, byte-wise.
      assertEquals(pairs.map(_.pairId), IdEncoding.sortedDistinct(pairs.map(_.pairId)))
    }
    assertEquals(MentionPairs.pairCount(0), 0L)
    assertEquals(MentionPairs.pairCount(3), 3L)
    assertEquals(MentionPairs.pairCount(100000), 4999950000L)
  }

  test("expansion: deterministic, and an invalid team gives errors, not a partial result") {
    val t = team(5)
    assertEquals(MentionPairs.expand(t, t.provenance), MentionPairs.expand(t, t.provenance))
    val broken = t.copy(mentionIds = t.mentionIds.reverse)
    assert(MentionPairs.expand(broken, t.provenance).isLeft)
  }

  test("consolidation: duplicates merge provenance; any other difference is a conflict") {
    val p = P.mentionPair
    val other = p.copy(provenance =
      p.provenance.copy(
        sourceRecordIds = IdEncoding.sortedDistinct(p.provenance.sourceRecordIds :+ S.mention1)
      )
    )
    val merged = get(MentionPairs.consolidate(Vector(p, other, p)).left.map(_.mkString))
    assertEquals(merged.size, 1)
    assertEquals(merged.head.provenance.sourceRecordIds, other.provenance.sourceRecordIds)
    assertEquals(
      MentionPairs.consolidate(Vector(other, p)),
      MentionPairs.consolidate(Vector(p, other))
    )
    val conflict = p.copy(year = Some(2023))
    assert(
      MentionPairs.consolidate(Vector(p, conflict)).left.exists(_.head.contains("conflicting"))
    )
    // Pairs of different works are never merged.
    val t3 = team(3)
    val three = get(MentionPairs.expand(t3, t3.provenance).left.map(_.mkString))
    assertEquals(get(MentionPairs.consolidate(three ++ Vector(p)).left.map(_.mkString)).size, 4)
  }

  // ---------------------------------------------------------------------------------------------
  // MatchCandidate.
  // ---------------------------------------------------------------------------------------------

  test("MatchCandidate: the sample validates; its block keys are the core key functions") {
    assertEquals(errs(P.matchCandidate), Vector.empty)
    assert(
      P.matchCandidate.blockKeys.contains(get(BlockingKeys.surnameInitial("Alex Sample")))
    )
    assert(
      P.matchCandidate.blockKeys.contains(
        get(BlockingKeys.titlePrefix(S.workRecord.title, 3))
      )
    )
  }

  test("MatchCandidate: no decision, score, confidence or threshold field exists") {
    val fields = P.matchCandidate.productElementNames.toVector.map(_.toLowerCase)
    Vector("decision", "score", "confidence", "threshold", "outcome").foreach(f =>
      assert(!fields.exists(_.contains(f)), s"$f in $fields")
    )
  }

  test("MatchCandidate: features must be non-empty and finite (NaN and infinities rejected)") {
    val c = P.matchCandidate
    assertError(c.copy(features = Map.empty), "$.features", "must not be empty")
    assertError(c.copy(features = Map("x" -> Double.NaN)), "$.features.x", "must be finite")
    assertError(
      c.copy(features = Map("x" -> Double.PositiveInfinity)),
      "$.features.x",
      "must be finite"
    )
    assertError(
      c.copy(features = Map("y" -> Double.NegativeInfinity)),
      "$.features.y",
      "must be finite"
    )
    assertError(c.copy(features = Map(" x" -> 1.0)), "$.features. x", "whitespace")
  }

  test("MatchCandidate: block keys are non-empty, well-formed, sorted and distinct") {
    val c = P.matchCandidate
    assertError(c.copy(blockKeys = Vector.empty), "$.blockKeys", "must not be empty")
    assertError(c.copy(blockKeys = Vector("nofunction")), "$.blockKeys[0]", "<function>:<value>")
    assertError(c.copy(blockKeys = Vector("Name-v1:x")), "$.blockKeys[0]", "must match")
    assertError(c.copy(blockKeys = Vector("name-v1: x")), "$.blockKeys[0]", "whitespace")
    assertError(c.copy(blockKeys = Vector("name-v1:")), "$.blockKeys[0]", "empty value")
    assertError(
      c.copy(blockKeys = c.blockKeys :+ c.blockKeys.head),
      "$.blockKeys[2]",
      "sorted and distinct"
    )
    val r = Json.parseValidated[MatchCandidate](
      Contracts.resource(neg + "match-candidate-unsorted-block-keys.json")
    )
    assert(r.left.exists(_.exists(_.message.contains("sorted and distinct"))), r)
  }

  test("MatchCandidate: compared pair order, kinds and self-pairs") {
    val c = P.matchCandidate
    assertError(c.copy(leftId = c.rightId, rightId = c.leftId), "$.rightId", "canonical order")
    val r = Json.parseValidated[MatchCandidate](
      Contracts.resource(neg + "match-candidate-self-pair.json")
    )
    assert(r.left.exists(_.exists(_.message.contains("self-pair"))), r)
    assertError(
      c.copy(candidateKind = MatchCandidateKind.WorkWork),
      "$.rightId",
      "leftId"
    )
  }

  test("MatchCandidate: provenance is SCHOLARCHAIN and cites both compared IDs; ID recomputed") {
    val c = P.matchCandidate
    assertError(
      c.copy(provenance = c.provenance.copy(sourceRecordIds = Vector(c.leftId))),
      "$.provenance.sourceRecordIds",
      "both compared IDs"
    )
    assertError(c.copy(featureSetVersion = "other-set"), "$.candidateId", "does not match")
    assertError(c.copy(featureSetVersion = ""), "$.featureSetVersion", "must not be empty")
  }

  test("MatchCandidate: a mention candidate cannot carry a DBLP-PID equality feature") {
    val c = P.matchCandidate.copy(features = Map("dblpPidEqual" -> 1.0, "nameExact" -> 1.0))
    assertError(c, "$.features.dblpPidEqual", "asserts DBLP-PID equality")
    assertEquals(Validation.errors(c).size, 1)
  }

  test("MatchCandidate: work-to-work and mention-to-person-record candidates validate") {
    val crossref = get(StableIds.sourceWork(SourceType.Crossref, S.Doi))
    val (l, r) = get(Pairs.canonical(P.sourceWorkId, crossref))
    val ww = P.matchCandidate.copy(
      candidateId = get(StableIds.matchCandidate(MatchCandidateKind.WorkWork, l, r, P.FeatureSet)),
      candidateKind = MatchCandidateKind.WorkWork,
      leftId = l,
      rightId = r,
      blockKeys = Vector("title-prefix3-v1:a synthetic study"),
      features = Map("doiEqual" -> 1.0),
      provenance = P.hadoopProvenance(
        Vector(l, r),
        Vector(
          SnapshotRef(SourceType.Crossref, "2026-09-01"),
          SnapshotRef(SourceType.Dblp, S.DblpSnapshot)
        )
      )
    )
    assertEquals(errs(ww), Vector.empty)
    val person = S.dblpPersonRecordRef
    val mp = P.matchCandidate.copy(
      candidateId = get(
        StableIds.matchCandidate(
          MatchCandidateKind.MentionPersonRecord,
          S.mention2,
          person,
          P.FeatureSet
        )
      ),
      candidateKind = MatchCandidateKind.MentionPersonRecord,
      leftId = S.mention2,
      rightId = person,
      blockKeys = Vector("name-surname-initial-v1:sample a"),
      features = Map("dblpPersonNameExact" -> 1.0),
      provenance = P.hadoopProvenance(Vector(S.mention2, person), P.dblpUpstream)
    )
    assertEquals(errs(mp), Vector.empty)
  }

  test("MatchCandidateKind: wire values, unknown values rejected on read") {
    assertEquals(
      MatchCandidateKind.values.map(_.wire).toVector,
      Vector("MENTION_MENTION", "WORK_WORK", "MENTION_PERSON_RECORD")
    )
    val json = Json.canonical(P.matchCandidate).replace("MENTION_MENTION", "MENTION_RESEARCHER")
    assert(
      Json.parse[MatchCandidate](json).left.exists(_.contains("unknown MatchCandidateKind")),
      json
    )
  }

  // ---------------------------------------------------------------------------------------------
  // R3-N1: ingest and linked versions of one mention.
  // ---------------------------------------------------------------------------------------------

  test("R3-N1: the frozen linked mention supersedes the ingest mention under the rule") {
    assertEquals(
      Validators.linkedMentionErrors(S.authorMention2, S.linkedAuthorMention2),
      Vector.empty
    )
  }

  test("R3-N1: a linked version that changes a source field or drops a citation is rejected") {
    val linked = S.linkedAuthorMention2
    def paths(l: AuthorMention) =
      Validators.linkedMentionErrors(S.authorMention2, l).map(_.path)
    assertEquals(paths(linked.copy(rawName = "A. Sample")), Vector("$.linked.rawName"))
    assertEquals(paths(linked.copy(position = 1)), Vector("$.linked.position"))
    assertEquals(
      paths(
        linked.copy(provenance =
          linked.provenance
            .copy(sourceRecordIds = linked.provenance.sourceRecordIds.filterNot(_ == S.mention2))
        )
      ),
      Vector("$.linked.provenance.sourceRecordIds")
    )
    assertEquals(
      paths(linked.copy(provenance = S.dblpProvenance)),
      Vector("$.linked.provenance.sourceType", "$.linked.provenance.sourceRecordIds")
    )
    val withPid = S.authorMention2.copy(sourceAuthorIds = Vector(ExternalId("orcid", S.Orcid)))
    assertEquals(
      Validators.linkedMentionErrors(withPid, linked).map(_.path),
      Vector("$.linked.sourceAuthorIds")
    )
  }

  // ---------------------------------------------------------------------------------------------
  // Review A n5: feature names cannot carry entity-resolution decisions (P4-2).
  // ---------------------------------------------------------------------------------------------

  test("n5: feature-name words split at separators and camel-case boundaries") {
    assertEquals(
      Validators.featureNameWords("titleTokenJaccard"),
      Vector("title", "token", "jaccard")
    )
    assertEquals(Validators.featureNameWords("MLScore"), Vector("ml", "score"))
    assertEquals(Validators.featureNameWords("name_match-v2"), Vector("name", "match", "v2"))
    assertEquals(Validators.featureNameWords("year2Distance"), Vector("year2", "distance"))
    assertEquals(Validators.featureNameWords("MATCH_PROBABILITY"), Vector("match", "probability"))
  }

  test("n5: names equal to, containing or ending in a decision word are rejected") {
    val rejected = Vector(
      "score",
      "Score",
      "decision",
      "threshold",
      "confidence",
      "probability",
      "match",
      "matches",
      "scores",
      "matchScore",
      "nameMatch",
      "isMatch",
      "name_match",
      "name-match",
      "scoreDelta",
      "thresholdGap",
      "MATCH_PROBABILITY",
      "MLScore",
      "er.decision",
      "matchscore",
      "NAMEMATCH",
      "nameexactmatch",
      "titleConfidences",
      "pairProbabilities"
    )
    rejected.foreach { k =>
      assert(Validators.decisionLikeFeatureName(k).isDefined, k)
      val c = P.matchCandidate.copy(features = P.matchCandidate.features + (k -> 1.0))
      assertError(c, s"$$.features.$k", "entity-resolution")
    }
  }

  test("n5: ordinary preliminary feature names pass; the documented over-rejects are rejected") {
    Vector(
      "nameExact",
      "titleTokenJaccard",
      "yearDistance",
      "doiEqual",
      "dblpPersonNameExact",
      "coauthorOverlapCount",
      "matchedTokenCount",
      "scoredTokens",
      "venueEqual"
    ).foreach(k => assertEquals(Validators.decisionLikeFeatureName(k), None, k))
    // Rule 2 deliberately rejects these (CONTRACTS.md section 7.1).
    Vector("yearMismatch", "underscore").foreach(k =>
      assert(Validators.decisionLikeFeatureName(k).isDefined, k)
    )
    // The frozen sample still validates.
    assertEquals(errs(P.matchCandidate), Vector.empty)
  }

  test("n5: the decision-word rule does not apply to MatchDecision features") {
    val d = S.matchDecision
    assertEquals(errs(d.copy(features = d.features + ("nameScore" -> 0.5))), Vector.empty)
  }
}
