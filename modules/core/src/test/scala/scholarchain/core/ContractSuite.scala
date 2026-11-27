package scholarchain.core

import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validators}
import scholarchain.core.validation.Validators.given

/** Frozen JSON wire examples under src/test/resources/contracts/v1/ (CONTRACTS.md section 6). */
class ContractSuite extends munit.FunSuite {

  private def checkFrozen[A](c: Contract[A]): Unit = {
    given upickle.default.ReadWriter[A] = c.rw
    given scholarchain.core.validation.Validator[A] = c.validator
    val frozen = Contracts.resource(Contracts.Dir + c.file)
    // 1. Parse, then validate: a valid example must pass.
    val parsed = Json.parseValidated[A](frozen)
    assert(parsed.isRight, s"${c.file}: $parsed")
    val value = parsed.toOption.get
    // The frozen example is exactly the documented sample value.
    assertEquals(value, c.sample)
    // 2. Re-serialize to the exact frozen bytes with the canonical rendering.
    assertEquals(Json.canonical(value), frozen)
    // 3. Round trip through both renderings gives an equal value.
    assertEquals(Json.parse[A](Json.compact(value)), Right(value))
    assertEquals(Json.parse[A](Json.canonical(value)), Right(value))
  }

  Contracts.all.foreach(c => test(s"frozen contract ${c.file}")(checkFrozen(c)))

  test("there is a frozen example for every record type and schema version 1 in each") {
    assertEquals(Contracts.accepted.size, 21)
    assertEquals(Contracts.phase4.size, 10)
    assertEquals(Contracts.phase6.size, 14)
    assertEquals(Contracts.phase9.size, 2)
    assertEquals(Contracts.phase10.size, 4)
    assertEquals(Contracts.all.size, 51)
    assertEquals(Contracts.all.map(_.file).distinct.size, 51)
    Contracts.all.foreach { c =>
      val js = ujson.read(Contracts.resource(Contracts.Dir + c.file))
      assertEquals(js("schemaVersion").num, 1.0, c.file)
    }
  }

  test("NEW-L7: a dblp-pid appears only where provenance shows the entity-resolution link") {
    // CONTRACTS.md section 3.6: a mention ingested from the supported bulk XML (dblp.xml under
    // dblp.dtd) carries no source-supplied PID; in these fixtures a PID enters only as an
    // entity-resolution-attached PID, evidenced by a recorded match decision (md1:).
    val ingest = Samples.workRecord.authors
    ingest.foreach { m =>
      assertEquals(m.provenance.sourceType, SourceType.Dblp)
      assert(!m.sourceAuthorIds.exists(_.namespace == "dblp-pid"), m.mentionId)
    }
    val pidCarriers: Vector[(String, Provenance)] = Vector(
      "author-mention.json" -> Samples.linkedAuthorMention2.provenance,
      "canonical-researcher.json" -> Samples.canonicalResearcher.provenance
    )
    assert(Samples.linkedAuthorMention2.sourceAuthorIds.exists(_.namespace == "dblp-pid"))
    pidCarriers.foreach { (file, p) =>
      assertEquals(p.sourceType, SourceType.ScholarChain, file)
      assertEquals(p.policyVersion, Some(Samples.ErPolicy), file)
      assert(p.sourceRecordIds.contains(Samples.matchDecisionId), file)
    }
    // The linked mention is the ingest mention plus the PID: its ID is unchanged.
    assertEquals(Samples.linkedAuthorMention2.mentionId, Samples.authorMention2.mentionId)
    // Every frozen JSON file: a dblp-pid inside sourceAuthorIds never sits under DBLP provenance.
    def check(file: String, js: ujson.Value): Unit = js match {
      case o: ujson.Obj =>
        val ids = o.value.get("sourceAuthorIds").map(_.arr.toVector).getOrElse(Vector.empty)
        if (ids.exists(_("namespace").str == "dblp-pid"))
          assertNotEquals(o("provenance")("sourceType").str, "DBLP", file)
        o.value.values.foreach(check(file, _))
      case a: ujson.Arr => a.value.foreach(check(file, _))
      case _ => ()
    }
    Contracts.all.foreach(c =>
      check(c.file, ujson.read(Contracts.resource(Contracts.Dir + c.file)))
    )
  }

  test("R3-L1: the linked PID, the cited DBLP person record and the match decision agree") {
    import scholarchain.core.ids.{IdentityAnchor, StableIds}
    val md = Samples.matchDecision
    val linked = Samples.linkedAuthorMention2
    val researcher = Samples.canonicalResearcher
    val ref = Samples.dblpPersonRecordRef
    // The cited person record is the section 2.1 DBLP record key in a src1: reference, and it
    // yields exactly the PID that the linked records carry.
    assertEquals(ref, s"src1:dblp:${Samples.DblpPersonKey}")
    assertEquals(StableIds.dblpPidOfPersonRecord(ref), Right(Samples.DblpPid))
    val linkedPids = linked.sourceAuthorIds.filter(_.namespace == "dblp-pid").map(_.id)
    assertEquals(linkedPids, Vector(Samples.DblpPid))
    assertEquals(researcher.identityAnchor.namespace, "dblp-pid")
    assertEquals(researcher.identityAnchor.id, Samples.DblpPid)
    assertEquals(
      Right(researcher.researcherId),
      StableIds.scholarChainResearcher(IdentityAnchor.DblpPerson(Samples.DblpPid))
    )
    // Every DBLP person record cited anywhere in the chain yields that one PID.
    Vector(md.provenance, linked.provenance, researcher.provenance).foreach { p =>
      val cited = p.sourceRecordIds.filter(_.startsWith("src1:"))
      assertEquals(cited, Vector(ref))
      assertEquals(cited.map(StableIds.dblpPidOfPersonRecord), Vector(Right(Samples.DblpPid)))
    }
    // The decision's inputs: the ingest mention (no source-supplied PID) and the person record,
    // both cited.
    assertEquals(md.sourceId, Samples.authorMention2.mentionId)
    assertEquals(Samples.authorMention2.sourceAuthorIds, Vector.empty)
    assertEquals(md.provenance.sourceRecordIds, Vector(md.sourceId, ref))
    assertEquals(md.targetId, researcher.researcherId)
    assertEquals(linked.mentionId, md.sourceId)
    assert(linked.provenance.sourceRecordIds.contains(md.decisionId))
    assert(researcher.provenance.sourceRecordIds.contains(md.decisionId))
    assertEquals(Samples.authorship.matchDecisionId, Some(md.decisionId))
    // Nothing in the decision asserts DBLP-PID equality.
    val tokens = md.features.keys.toVector ++ md.rulesFired ++ md.reasonCodes
    assert(!tokens.exists(Validators.assertsDblpPidEquality), tokens)
  }

  test("finding 6: every frozen SCHOLARCHAIN dblp-pid carrier cites md1: and its person record") {
    import scholarchain.core.ids.StableIds
    val carriers: Vector[(String, Provenance, Vector[String])] = Vector(
      (
        "author-mention.json",
        Samples.linkedAuthorMention2.provenance,
        Samples.linkedAuthorMention2.sourceAuthorIds.filter(_.namespace == "dblp-pid").map(_.id)
      ),
      (
        "canonical-researcher.json",
        Samples.canonicalResearcher.provenance,
        (Samples.canonicalResearcher.identityAnchor +: Samples.canonicalResearcher.externalIds)
          .filter(_.namespace == "dblp-pid")
          .map(_.id)
      )
    )
    carriers.foreach { (file, p, pids) =>
      assert(pids.nonEmpty, file)
      assert(p.sourceRecordIds.exists(_.startsWith("md1:")), file)
      val cited = p.sourceRecordIds.flatMap(s => StableIds.dblpPidOfPersonRecord(s).toOption)
      pids.foreach(pid => assert(cited.contains(pid), s"$file: $pid"))
    }
    assertEquals(
      Validators.attachedPidCitationErrors(
        "$",
        Samples.canonicalResearcher.provenance,
        Vector("$.identityAnchor" -> Samples.canonicalResearcher.identityAnchor)
      ),
      Vector.empty
    )
  }

  test("finding 7: the canonical researcher carries no unsourced name variant") {
    assertEquals(Samples.canonicalResearcher.nameVariants, Vector("Alex Sample"))
    assert(Samples.canonicalResearcher.nameVariants.forall(_ == Samples.authorMention2.rawName))
  }

  private val neg = Contracts.Dir + "negative/"

  test("negative R3-L1: PID equality for a PID-less mention is rejected (the old example)") {
    val json = Contracts.resource(neg + "match-decision-pid-equality-without-pid.json")
    val parsed = Json.parse[MatchDecision](json).toOption.get
    // The old frozen example: same decision ID, only the evidence differs.
    assertEquals(parsed.decisionId, Samples.matchDecisionId)
    val errs = Validation.errors(parsed)
    val m = Samples.mention2
    def msg(t: String) =
      s"'$t' asserts DBLP-PID equality, but '$m' is an author mention, and the supported " +
        "DBLP mention source, the bulk XML (dblp.xml under dblp.dtd), supplies no author PID, " +
        "so PID equality cannot be evidence for it (CONTRACTS.md section 3.6); name equality " +
        "is separate evidence, not PID evidence; cite the DBLP person record as " +
        "src1:dblp:homepages/<pid>"
    assertEquals(
      errs.map(_.toString),
      Vector(
        s"$$.features.dblpPidEqual: ${msg("dblpPidEqual")}",
        s"$$.rulesFired[0]: ${msg("exact-dblp-pid")}",
        s"$$.reasonCodes[0]: ${msg("DBLP_PID_MATCH")}"
      )
    )
  }

  test("negative: unknown enum value is rejected on read") {
    val r = Json.parse[AnswerClaim](Contracts.resource(neg + "unknown-enum-value.json"))
    assert(r.left.exists(_.contains("unknown VerificationStatus value 'PROBABLY_TRUE'")), r)
    assert(r.left.exists(_.contains("verificationStatus")), r)
  }

  test("negative: unsupported schema version parses but fails validation") {
    val json = Contracts.resource(neg + "unsupported-schema-version.json")
    assert(Json.parse[WorkRecord](json).isRight)
    val r = Json.parseValidated[WorkRecord](json)
    val msgs = r.left.toOption.get.map(_.toString)
    assert(msgs.contains("$.schemaVersion: unsupported schema version 2 (supported: 1)"), msgs)
  }

  test("negative: missing provenance is rejected") {
    val r = Json.parseValidated[Venue](Contracts.resource(neg + "missing-provenance.json"))
    assert(r.left.exists(_.exists(_.message.contains("provenance"))), r)
  }

  test("negative: provenance with empty sourceRecordIds is rejected") {
    val r =
      Json.parseValidated[Venue](
        Contracts.resource(neg + "provenance-empty-source-record-ids.json")
      )
    assert(r.left.exists(_.exists(_.path == "$.provenance.sourceRecordIds")), r)
  }

  test("negative: wrong pair order is rejected, never swapped") {
    val json = Contracts.resource(neg + "wrong-pair-order.json")
    val parsed = Json.parse[CoauthorEdge](json).toOption.get
    assert(parsed.researcherA > parsed.researcherB, "fixture keeps the wrong order after parsing")
    val errs = Validation.errors(parsed)
    assert(errs.exists(_.message.contains("not in canonical order")), errs)
  }

  test("negative: inverted collaboration years are rejected") {
    val r = Json.parseValidated[CoauthorEdge](
      Contracts.resource(neg + "inverted-collaboration-years.json")
    )
    assert(r.left.exists(_.exists(_.message.contains("exceeds lastCollaborationYear"))), r)
  }

  test("negative: confidence outside [0, 1] is rejected") {
    val r =
      Json.parseValidated[MatchDecision](Contracts.resource(neg + "confidence-out-of-range.json"))
    assert(r.left.exists(_.exists(_.path == "$.confidence")), r)
    // The fixture carries only this one defect (review 03 R3-L1 repair).
    assertEquals(r.left.toOption.get.map(_.path), Vector("$.confidence"))
  }

  test("negative: a snapshot label containing ':' is rejected") {
    val r = Json.parseValidated[Venue](Contracts.resource(neg + "snapshot-with-colon.json"))
    assert(r.left.exists(_.exists(_.path == "$.provenance.snapshot")), r)
  }

  test("negative: a URL-form source record ID is rejected, not rewritten") {
    val json = Contracts.resource(neg + "non-normalized-source-record-id.json")
    val parsed = Json.parse[Institution](json).toOption.get
    assertEquals(parsed.provenance.sourceRecordIds, Vector("https://openalex.org/I1000000001"))
    val errs = Validation.errors(parsed)
    assert(
      errs.exists(e =>
        e.path == "$.provenance.sourceRecordIds[0]" &&
          e.message.contains("not in normalized form (expected 'I1000000001')")
      ),
      errs
    )
  }

  test("Validators summary: every frozen example has zero errors") {
    Contracts.all.foreach { c =>
      assertEquals(c.validator.errors(c.sample, "$"), Vector.empty, c.file)
    }
  }

  test("every graph node type maps to the documented ID kinds (no kind is missing or extra)") {
    import scholarchain.core.ids.IdKind
    val expected = Set(
      IdKind.OrcidResearcher,
      IdKind.ScholarChainResearcher,
      IdKind.AuthorMention,
      IdKind.Work,
      IdKind.WorkFallback,
      IdKind.Venue,
      IdKind.VenueFallback,
      IdKind.Institution,
      IdKind.InstitutionFallback,
      IdKind.Topic,
      IdKind.TopicFallback,
      IdKind.TextUnit,
      IdKind.DatasetSnapshot
    )
    assertEquals(Validators.AnyNodeKinds, expected)
    assertEquals(Validators.nodeKinds(GraphNodeType.TextChunk), Set(IdKind.TextUnit))
    assert(!Validators.AnyNodeKinds.contains(IdKind.CoauthorEdge), "edges are not nodes")
  }

  test("L8: the field set of every v1 record is pinned (a field change needs a new version)") {
    val pinned = ujson.read(Contracts.resource(Contracts.Dir + "field-sets.json")).obj
    assertEquals(pinned.keySet.toSet, Contracts.all.map(_.file).toSet)
    Contracts.all.foreach { c =>
      val expected = pinned(c.file).arr.toVector.map(_.str)
      val frozenKeys = ujson.read(Contracts.resource(Contracts.Dir + c.file)).obj.keys.toVector
      assertEquals(frozenKeys.sorted, expected, s"${c.file}: frozen JSON keys")
      val declared = c.sample.asInstanceOf[Product].productElementNames.toVector
      assertEquals(declared.sorted, expected, s"${c.file}: Scala fields")
    }
  }
}
