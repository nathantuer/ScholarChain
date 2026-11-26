package scholarchain.core

import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, ValidationError, Validator}
import scholarchain.core.validation.Validators.given

class ValidationSuite extends munit.FunSuite {

  private def errs[A: Validator](a: A): Vector[ValidationError] = Validation.errors(a)

  private def assertRejects[A: Validator](a: A, path: String, fragment: String)(using
      munit.Location
  ): Unit = {
    val es = errs(a)
    assert(
      es.exists(e => e.path == path && e.message.contains(fragment)),
      s"expected an error at $path containing '$fragment', got: ${es.mkString("; ")}"
    )
  }

  private val p = Samples.dblpProvenance

  // --------------------------------------------------------------------------------------------
  // Provenance (shared contract S4).
  // --------------------------------------------------------------------------------------------

  test("provenance: each S4 field is required") {
    val v = Samples.venue
    assertRejects(
      v.copy(provenance = p.copy(sourceRecordIds = Vector.empty)),
      "$.provenance.sourceRecordIds",
      "must not be empty"
    )
    assertRejects(
      v.copy(provenance = p.copy(sourceRecordIds = Vector(" x"))),
      "$.provenance.sourceRecordIds[0]",
      "whitespace"
    )
    assertRejects(
      v.copy(provenance = p.copy(snapshot = "")),
      "$.provenance.snapshot",
      "missing or malformed"
    )
    assertRejects(
      v.copy(provenance = p.copy(snapshot = "unresolved")),
      "$.provenance.snapshot",
      "missing or malformed"
    )
    assertRejects(v.copy(provenance = p.copy(runId = "")), "$.provenance.runId", "malformed Run ID")
    assertRejects(
      v.copy(provenance = p.copy(runId = "run-42")),
      "$.provenance.runId",
      "malformed Run ID"
    )
    assertRejects(
      v.copy(provenance = p.copy(schemaVersion = 2)),
      "$.provenance.schemaVersion",
      "unsupported schema version 2"
    )
  }

  test("provenance schemaVersion must equal the record's schemaVersion") {
    val v = Samples.venue.copy(schemaVersion = 1, provenance = p.copy(schemaVersion = 0))
    assertRejects(v, "$.provenance.schemaVersion", "differs from the record's 1")
  }

  test("derived provenance needs upstream snapshots and its run ID as snapshot") {
    val d = Samples.coauthorEdge.provenance
    assertEquals(errs(d), Vector.empty)
    assertRejects(
      d.copy(upstreamSnapshots = Vector.empty),
      "$.upstreamSnapshots",
      "upstream snapshots"
    )
    assertRejects(d.copy(snapshot = "2026-10-01"), "$.snapshot", "must be run-<uuid> of its run ID")
    assertRejects(d.copy(snapshot = d.runId), "$.snapshot", "missing or malformed")
  }

  test("M2/M3: a snapshot label containing ':' is rejected everywhere it appears") {
    val colon = "release:2026"
    assertRejects(
      Samples.venue.copy(provenance = p.copy(snapshot = colon)),
      "$.provenance.snapshot",
      "missing or malformed"
    )
    val d = Samples.coauthorEdge.provenance
    assertRejects(
      Samples.coauthorEdge
        .copy(provenance = d.copy(upstreamSnapshots = Vector(SnapshotRef(SourceType.Dblp, colon)))),
      "$.provenance.upstreamSnapshots[0].snapshot",
      "malformed snapshot label"
    )
    val rt = Samples.queryPlan.provenance
    assertRejects(
      Samples.queryPlan.copy(provenance =
        rt.copy(upstreamSnapshots = Vector(SnapshotRef(SourceType.ScholarChain, "2026-10-01")))
      ),
      "$.provenance.upstreamSnapshots[0].snapshot",
      "must be run-<uuid>"
    )
    val r = Samples.runManifest
    assertRejects(
      r.copy(inputs = r.inputs.map(_.copy(snapshot = "run1:3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21"))),
      "$.inputs[0].snapshot",
      "malformed snapshot label"
    )
  }

  test("M1: provenance sourceRecordIds must be in the source's normalized form") {
    val oa = Samples.institution.provenance
    assertRejects(
      Samples.institution
        .copy(provenance = oa.copy(sourceRecordIds = Vector("https://openalex.org/I1000000001"))),
      "$.provenance.sourceRecordIds[0]",
      "not in normalized form (expected 'I1000000001')"
    )
    val cr = p.copy(sourceType = SourceType.Crossref, sourceRecordIds = Vector("10.5555/ABC"))
    assertRejects(
      Samples.venue.copy(provenance = cr),
      "$.provenance.sourceRecordIds[0]",
      "expected '10.5555/abc'"
    )
    assertEquals(
      errs(Samples.venue.copy(provenance = cr.copy(sourceRecordIds = Vector("10.5555/abc")))),
      Vector.empty
    )
    val d = Samples.coauthorEdge.provenance
    assertRejects(
      Samples.coauthorEdge.copy(provenance = d.copy(sourceRecordIds = Vector("conf/x/Y"))),
      "$.provenance.sourceRecordIds[0]",
      "not a ScholarChain stable ID"
    )
    val w = Samples.workRecord
    assertRejects(
      w.copy(sourceRecordId = "https://dblp.org/rec/conf/example/CarberryS24"),
      "$.sourceRecordId",
      "DBLP source record ID"
    )
  }

  test("every record type rejects missing provenance content") {
    val bad = p.copy(sourceRecordIds = Vector.empty)
    val path = "$.provenance.sourceRecordIds"
    assertRejects(Samples.workRecord.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.authorMention1.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.canonicalResearcher.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.authorship.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.publicationTeam.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.pairCandidate.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.coauthorEdge.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.researcherMetrics.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.institution.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.topic.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.matchDecision.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.graphNode.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.graphEdge.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.chunkEvidence.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.evidenceBundle.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.queryPlan.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.answerClaim.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.answerResponse.copy(provenance = bad), path, "must not be empty")
    assertRejects(Samples.runManifest.copy(provenance = bad), path, "must not be empty")
  }

  // --------------------------------------------------------------------------------------------
  // Confidence boundaries.
  // --------------------------------------------------------------------------------------------

  test("confidence boundaries: 0 and 1 pass; -epsilon, 1+epsilon, NaN and infinities fail") {
    val d = Samples.matchDecision
    assertEquals(errs(d.copy(confidence = 0.0)), Vector.empty)
    assertEquals(errs(d.copy(confidence = 1.0)), Vector.empty)
    assertEquals(errs(d.copy(confidence = Double.MinPositiveValue)), Vector.empty)
    val eps = Math.ulp(1.0)
    assertRejects(d.copy(confidence = -Double.MinPositiveValue), "$.confidence", "outside [0, 1]")
    assertRejects(d.copy(confidence = 1.0 + eps), "$.confidence", "outside [0, 1]")
    assertRejects(d.copy(confidence = Double.NaN), "$.confidence", "finite")
    assertRejects(d.copy(confidence = Double.PositiveInfinity), "$.confidence", "finite")
    assertRejects(d.copy(confidence = Double.NegativeInfinity), "$.confidence", "finite")
    assertRejects(Samples.authorship.copy(confidence = 1.5), "$.confidence", "outside [0, 1]")
  }

  test("match decision features must be finite and its run ID must match provenance") {
    val d = Samples.matchDecision
    assertRejects(d.copy(features = Map("x" -> Double.NaN)), "$.features.x", "finite")
    assertRejects(d.copy(decidedAt = "2026-11-05 12:00"), "$.decidedAt", "ISO-8601")
    assertRejects(d.copy(reasonCodes = Vector.empty), "$.reasonCodes", "must not be empty")
    val otherRun = "run1:00000000-0000-4000-8000-000000000000"
    assertRejects(d.copy(runId = otherRun), "$.runId", "must equal provenance.runId")
  }

  // --------------------------------------------------------------------------------------------
  // Schema versions and stable IDs.
  // --------------------------------------------------------------------------------------------

  test("unsupported schema versions are rejected for every record type") {
    def bump[A: Validator](a: A, f: (A, Int) => A): Unit =
      assertRejects(f(a, 99), "$.schemaVersion", "unsupported schema version 99")
    bump(Samples.workRecord, (a, v) => a.copy(schemaVersion = v))
    bump(Samples.coauthorEdge, (a, v) => a.copy(schemaVersion = v))
    bump(Samples.researcherMetrics, (a, v) => a.copy(schemaVersion = v))
    bump(Samples.graphEdge, (a, v) => a.copy(schemaVersion = v))
    bump(Samples.answerResponse, (a, v) => a.copy(schemaVersion = v))
    bump(Samples.runManifest, (a, v) => a.copy(schemaVersion = v))
    bump(Samples.matchDecision, (a, v) => a.copy(schemaVersion = v))
  }

  test("malformed stable IDs are rejected") {
    assertRejects(
      Samples.coauthorEdge.copy(edgeId = "ce1:nothex"),
      "$.edgeId",
      "does not match its formula"
    )
    assertRejects(Samples.workRecord.copy(venueId = Some("venue-1")), "$.venueId", "not a valid")
    assertRejects(
      Samples.authorship.copy(researcherId = "researcher-1"),
      "$.researcherId",
      "not a valid"
    )
    assertRejects(Samples.graphNode.copy(nodeId = Samples.workId), "$.nodeId", "not a valid")
    assertRejects(
      Samples.answerClaim.copy(evidenceIds = Vector("ev1:bad")),
      "$.evidenceIds[0]",
      "malformed Evidence ID"
    )
  }

  test("stored IDs must match their formula") {
    val e = Samples.coauthorEdge
    assertRejects(
      e.copy(policyVersion = "graph-policy-2"),
      "$.edgeId",
      "does not match its formula"
    )
    assertRejects(e.copy(windowStartYear = 2019), "$.edgeId", "does not match its formula")
    val g = Samples.graphEdge
    assertRejects(g.copy(policyVersion = "other"), "$.edgeId", "does not match its formula")
    assertRejects(
      Samples.chunkEvidence.copy(sourceUri = "s3://b/other.json"),
      "$.evidenceId",
      "does not match"
    )
    assertRejects(Samples.answerClaim.copy(text = "Changed text."), "$.claimId", "does not match")
    assertRejects(Samples.queryPlan.copy(question = "Other?"), "$.queryId", "does not match")
    val w = Samples.workRecord
    val swapped = w.copy(authors = w.authors.map(a => a.copy(mentionId = Samples.mention1)))
    assertRejects(swapped, "$.authors[1].mentionId", "does not match its formula")
    val r = Samples.canonicalResearcher
    assertRejects(
      r.copy(identityAnchor = ExternalId("dblp-pid", "00/0002")),
      "$.researcherId",
      "does not match"
    )
  }

  test("an ORCID researcher must be anchored on, and carry, the same ORCID") {
    val r = Samples.canonicalResearcher.copy(
      researcherId = Samples.researcherA,
      orcid = Some(Samples.Orcid),
      identityAnchor = ExternalId("orcid", Samples.Orcid)
    )
    assertEquals(errs(r), Vector.empty)
    assertRejects(r.copy(orcid = None), "$.orcid", "must equal the ORCID")
    assertRejects(
      r.copy(identityAnchor = ExternalId("dblp-pid", "00/0001")),
      "$.identityAnchor",
      "same ORCID"
    )
  }

  // --------------------------------------------------------------------------------------------
  // Year windows.
  // --------------------------------------------------------------------------------------------

  test("start year greater than end year is rejected everywhere") {
    val e = Samples.coauthorEdge
    assertRejects(
      e.copy(windowStartYear = 2026, windowEndYear = 2025),
      "$.window",
      "start year 2026 exceeds end year 2025"
    )
    assertRejects(
      e.copy(firstCollaborationYear = 2025, lastCollaborationYear = 2024),
      "$.firstCollaborationYear",
      "exceeds lastCollaborationYear"
    )
    val m = Samples.researcherMetrics
    assertRejects(
      m.copy(windowStartYear = 2030),
      "$.window",
      "start year 2030 exceeds end year 2025"
    )
    val c = Samples.pairCandidate
    assertRejects(
      c.copy(firstYear = Some(2025), lastYear = Some(2023)),
      "$.firstYear",
      "exceeds lastYear"
    )
    val q = Samples.queryPlan
    assertRejects(
      q.copy(windowStartYear = Some(2026), windowEndYear = Some(2020)),
      "$.window",
      "exceeds end year"
    )
    assertRejects(q.copy(windowEndYear = None), "$.window", "both be set")
    val g = Samples.graphEdge
    val props = g.properties
      .updated("firstCollaborationYear", "2025")
      .updated("lastCollaborationYear", "2023")
    assertRejects(g.copy(properties = props), "$.properties.firstCollaborationYear", "exceeds")
  }

  test("equal start and end years are allowed; collaboration years must lie in the window") {
    val e = Samples.coauthorEdge
    val single = e.copy(firstCollaborationYear = 2024, lastCollaborationYear = 2024)
    assertEquals(errs(single), Vector.empty)
    assertRejects(
      e.copy(firstCollaborationYear = 2019),
      "$.firstCollaborationYear",
      "inside the graph window"
    )
  }

  // --------------------------------------------------------------------------------------------
  // Counts and internal consistency.
  // --------------------------------------------------------------------------------------------

  test("coauthor edge counts must agree with the work list") {
    val e = Samples.coauthorEdge
    assertRejects(e.copy(jointPublicationCount = 0), "$.jointPublicationCount", "at least 1")
    assertRejects(
      e.copy(jointPublicationCount = 3),
      "$.jointPublicationCount",
      "must equal the number of listed works"
    )
    assertRejects(e.copy(workIdsComplete = false), "$.supportingWorksRef", "is required")
    assertRejects(
      e.copy(representativeWorkIds = e.representativeWorkIds.reverse),
      "$.representativeWorkIds[1]",
      "sorted and distinct"
    )
  }

  test("researcher metrics counts are non-negative and consistent") {
    val m = Samples.researcherMetrics
    assertRejects(m.copy(publicationCount = -1), "$.publicationCount", "negative")
    assertRejects(m.copy(distinctCoauthorCount = 9), "$.distinctCoauthorCount", "must not exceed")
    assertRejects(
      m.copy(averageCoauthorsPerPaper = 2.0),
      "$.averageCoauthorsPerPaper",
      "must equal"
    )
    assertRejects(m.copy(weightedDegree = Double.NaN), "$.weightedDegree", "finite")
    assertRejects(m.copy(coreness = Some(-1)), "$.coreness", "negative")
    assertRejects(m.copy(componentId = " "), "$.componentId", "blank")
  }

  test("work records: positions, DOI form, title and provenance consistency") {
    val w = Samples.workRecord
    assertRejects(w.copy(title = "  "), "$.title", "blank")
    assertRejects(w.copy(doi = Some("10.5555/UPPER")), "$.doi", "normalized form")
    assertRejects(w.copy(doi = None), "$.doi", "requires the same DOI")
    assertRejects(w.copy(year = Some(99)), "$.year", "outside 1000..9999")
    assertRejects(w.copy(authors = w.authors.reverse), "$.authors[0].position", "1..n in order")
    assertRejects(
      w.copy(source = SourceType.OpenAlex),
      "$.provenance.sourceType",
      "must equal source"
    )
    assertRejects(
      w.copy(sourceRecordId = "conf/example/Other24"),
      "$.provenance.sourceRecordIds",
      "must contain"
    )
  }

  test("publication team: sorted distinct researchers, no more than authorCount") {
    val t = Samples.publicationTeam
    assertRejects(
      t.copy(researcherIds = t.researcherIds.reverse),
      "$.researcherIds[1]",
      "sorted and distinct"
    )
    assertRejects(t.copy(authorCount = 1), "$.researcherIds", "exceed authorCount")
    assertRejects(t.copy(authorCount = 0), "$.authorCount", "at least 1")
  }

  test("graph edges: endpoint kinds, COAUTHORED_WITH properties, canonical order") {
    val g = Samples.graphEdge
    assertRejects(
      g.copy(properties = g.properties - "jointPublicationCount"),
      "$.properties",
      "requires properties jointPublicationCount"
    )
    assertRejects(
      g.copy(properties = g.properties - "supportingWorkIds"),
      "$.properties",
      "supportingWorkIds or supportingWorksRef"
    )
    assertRejects(
      g.copy(properties = g.properties.updated("jointPublicationCount", "0")),
      "$.properties.jointPublicationCount",
      "at least 1"
    )
    assertRejects(g.copy(fromId = g.toId, toId = g.fromId), "$.toId", "not in canonical order")
    assertRejects(g.copy(toId = Samples.workId), "$.toId", "not a valid")
    assertRejects(
      g.copy(sourceEvidenceIds = Vector.empty),
      "$.sourceEvidenceIds",
      "must not be empty"
    )
  }

  test("L6: COAUTHORED_WITH supportingWorkIds is parsed and checked against the count") {
    val g = Samples.graphEdge
    val listed = g.properties("supportingWorkIds")
    val first = listed.split(" ").head
    assertRejects(
      g.copy(properties = g.properties.updated("jointPublicationCount", "3")),
      "$.properties.supportingWorkIds",
      "supportingWorksRef is required"
    )
    val truncated = g.properties
      .updated("jointPublicationCount", "3")
      .updated("supportingWorksRef", "s3://example-derived-bucket-placeholder/x.json")
    assertEquals(errs(g.copy(properties = truncated)), Vector.empty)
    assertRejects(
      g.copy(properties = g.properties.updated("jointPublicationCount", "1")),
      "$.properties.supportingWorkIds",
      "lists 2 works but jointPublicationCount is 1"
    )
    assertRejects(
      g.copy(properties = g.properties.updated("supportingWorkIds", first)),
      "$.properties.supportingWorkIds",
      "lists 1 of 2 works"
    )
    assertRejects(
      g.copy(properties = g.properties.updated("supportingWorkIds", listed.replace(" ", "  "))),
      "$.properties.supportingWorkIds",
      "separated by a single space"
    )
    assertRejects(
      g.copy(properties =
        g.properties.updated("supportingWorkIds", listed.split(" ").reverse.mkString(" "))
      ),
      "$.properties.supportingWorkIds[1]",
      "sorted and distinct"
    )
    assertRejects(
      g.copy(properties = g.properties.updated("supportingWorkIds", s"$first not-a-work")),
      "$.properties.supportingWorkIds[1]",
      "not a valid"
    )
    assertRejects(
      g.copy(properties = (g.properties - "supportingWorkIds").updated("supportingWorksRef", "x")),
      "$.properties.supportingWorksRef",
      "absolute URI"
    )
  }

  test("R3-L1: a decision involving an author mention cannot assert DBLP-PID equality") {
    import scholarchain.core.validation.Validators
    val d = Samples.matchDecision
    // Every spelling of the reserved vocabulary is recognised; other tokens are not.
    Vector("dblpPidEqual", "exact-dblp-pid", "DBLP_PID_MATCH", "dblp.pid", "DblpPID")
      .foreach(t => assert(Validators.assertsDblpPidEquality(t), t))
    Vector("dblpPersonNameExact", "exact-dblp-person-name", "nameSimilarity", "dblp-person-id")
      .foreach(t => assert(!Validators.assertsDblpPidEquality(t), t))
    // A mention source: each offending feature, rule and reason code is reported at its path.
    assertRejects(
      d.copy(features = d.features.updated("dblpPidEqual", 1.0)),
      "$.features.dblpPidEqual",
      "asserts DBLP-PID equality"
    )
    assertRejects(
      d.copy(rulesFired = d.rulesFired :+ "exact-dblp-pid"),
      "$.rulesFired[1]",
      "supplies no author PID, so PID equality cannot be evidence for it"
    )
    assertRejects(
      d.copy(reasonCodes = Vector("DBLP_PID_MATCH")),
      "$.reasonCodes[0]",
      "is an author mention"
    )
    // A mention target is treated the same way (either side).
    val swapped = d.copy(sourceId = Samples.researcherB, targetId = Samples.mention2)
    val swappedPid = swapped.copy(
      decisionId = StableIds
        .matchDecision(swapped.sourceId, swapped.targetId, swapped.policyVersion, swapped.runId)
        .toOption
        .get,
      reasonCodes = Vector("DBLP_PID_MATCH")
    )
    assertRejects(swappedPid, "$.reasonCodes[0]", "asserts DBLP-PID equality")
    // Between two researchers, PID equality is not decidable from the record alone: allowed.
    val merge = d.copy(sourceId = Samples.researcherA, targetId = Samples.researcherB)
    val mergePid = merge.copy(
      decisionId = StableIds
        .matchDecision(merge.sourceId, merge.targetId, merge.policyVersion, merge.runId)
        .toOption
        .get,
      features = Map("dblpPidEqual" -> 1.0),
      rulesFired = Vector("exact-dblp-pid"),
      reasonCodes = Vector("DBLP_PID_MATCH")
    )
    assertEquals(errs(mergePid), Vector.empty)
  }

  test("R3-L1: SCHOLARCHAIN provenance may cite a DBLP record by a src1: reference") {
    val r = Samples.canonicalResearcher
    val withRef =
      (ids: Vector[String]) => r.copy(provenance = r.provenance.copy(sourceRecordIds = ids))
    assertEquals(errs(withRef(r.provenance.sourceRecordIds)), Vector.empty)
    // The bare record key is a DBLP source record ID, not a ScholarChain stable ID.
    assertRejects(
      withRef(Vector(Samples.mention2, Samples.DblpPersonKey)),
      "$.provenance.sourceRecordIds[1]",
      "is not a ScholarChain stable ID"
    )
    assertRejects(
      withRef(Vector(Samples.mention2, "src1:dblp:https://dblp.org/pid/00/0001")),
      "$.provenance.sourceRecordIds[1]",
      "is not a ScholarChain stable ID"
    )
  }

  test("finding 6: a SCHOLARCHAIN dblp-pid must cite an md1: decision and its person record") {
    val m = Samples.linkedAuthorMention2
    val r = Samples.canonicalResearcher
    val sr = "$.provenance.sourceRecordIds"
    // The corrected fixtures pass.
    assertEquals(errs(m), Vector.empty)
    assertEquals(errs(r), Vector.empty)
    def mWith(ids: Vector[String]) = m.copy(provenance = m.provenance.copy(sourceRecordIds = ids))
    def rWith(ids: Vector[String]) = r.copy(provenance = r.provenance.copy(sourceRecordIds = ids))
    // A src1: person record that yields another PID (homepages/99/9999 for PID 00/0001) fails.
    val wrongRef = "src1:dblp:homepages/99/9999"
    val mismatched = Vector(Samples.mention2, Samples.matchDecisionId, wrongRef)
    assertRejects(
      mWith(mismatched),
      sr,
      "must cite the DBLP person record src1:dblp:homepages/00/0001"
    )
    assertRejects(mWith(mismatched), sr, "cited person records yield: 99/9999")
    assertRejects(
      rWith(mismatched),
      sr,
      "carries dblp-pid '00/0001' (at $.identityAnchor, $.externalIds[0])"
    )
    // A src1: reference to a publication record yields no PID.
    assertRejects(
      mWith(Vector(Samples.mention2, Samples.matchDecisionId, s"src1:dblp:${Samples.DblpKey}")),
      sr,
      "cited person records yield: none"
    )
    // A missing src1: fails.
    val noSrc = Vector(Samples.mention2, Samples.matchDecisionId)
    assertRejects(mWith(noSrc), sr, "src1:dblp:homepages/00/0001")
    assertRejects(rWith(noSrc), sr, "src1:dblp:homepages/00/0001")
    // A missing md1: fails, and only that error is reported.
    val noMd = Vector(Samples.mention2, Samples.dblpPersonRecordRef)
    assertRejects(mWith(noMd), sr, "must cite the md1: match decision")
    assertEquals(errs(rWith(noMd)).map(_.path), Vector(sr))
    // Both missing: both errors.
    assertEquals(errs(mWith(Vector(Samples.mention2))).size, 2)
    // A second PID needs its own person record.
    val twoPids = r.copy(externalIds = r.externalIds :+ ExternalId("dblp-pid", "00/0002"))
    assertRejects(twoPids, sr, "src1:dblp:homepages/00/0002")
    // Source-supplied PIDs (the source's own provenance) are not affected.
    val sourceSupplied = Samples.authorMention2.copy(
      sourceAuthorIds = Vector(ExternalId("dblp-pid", Samples.DblpPid))
    )
    assertEquals(errs(sourceSupplied), Vector.empty)
    // A SCHOLARCHAIN record without a dblp-pid needs no such citation.
    val noPid = r.copy(
      researcherId = Samples.researcherA,
      orcid = Some(Samples.Orcid),
      identityAnchor = ExternalId("orcid", Samples.Orcid),
      externalIds = Vector.empty,
      provenance = r.provenance.copy(sourceRecordIds = Vector(Samples.mention2))
    )
    assertEquals(errs(noPid), Vector.empty)
    // Other record types with externalIds follow the same rule.
    val v = Samples.venue.copy(
      externalIds = Vector(ExternalId("dblp-pid", Samples.DblpPid)),
      provenance = Samples.derivedProvenance(Vector(Samples.mention2), Some(Samples.ErPolicy))
    )
    assertRejects(v, sr, "must cite the md1: match decision")
  }

  test("match decision source and target must be ScholarChain stable IDs") {
    val d = Samples.matchDecision
    assertRejects(d.copy(sourceId = "https://openalex.org/A1"), "$.sourceId", "not a ScholarChain")
    assertRejects(d.copy(targetId = "A1"), "$.targetId", "not a ScholarChain")
  }

  test("run manifest provenance lists the ds1: IDs of its inputs") {
    val r = Samples.runManifest
    assertEquals(r.provenance.sourceRecordIds, Vector("ds1:dblp:2026-10-01"))
    assertRejects(
      r.copy(provenance = r.provenance.copy(sourceRecordIds = Vector("ds1:dblp:2026-09-01"))),
      "$.provenance.sourceRecordIds",
      "ds1: IDs of the inputs"
    )
    assertRejects(r.copy(inputs = Vector.empty), "$.inputs", "must not be empty")
  }

  test("evidence items: type-specific requirements and finite score") {
    val e = Samples.chunkEvidence
    assertRejects(e.copy(text = None), "$.text", "requires text")
    assertRejects(e.copy(score = Double.PositiveInfinity), "$.score", "finite")
    assertRejects(e.copy(sourceUri = "relative/path"), "$.sourceUri", "absolute URI")
    assertRejects(
      Samples.edgeEvidence.copy(graphPath = Some(Vector.empty)),
      "$.graphPath",
      "must not be empty"
    )
  }

  test("claims and answers: verification status rules (H9-2)") {
    val c = Samples.answerClaim
    assertRejects(
      c.copy(evidenceIds = Vector.empty, assertions = Vector.empty),
      "$.evidenceIds",
      "VERIFIED requires at least one evidence ID"
    )
    assertRejects(
      c.copy(verificationStatus = VerificationStatus.Unsupported),
      "$.uncertainty",
      "UNSUPPORTED requires an uncertainty"
    )
    // UNSUPPORTED is the only status that needs no evidence.
    val labeled = c.copy(
      verificationStatus = VerificationStatus.Unsupported,
      uncertainty = Some("No stored record covers this statement."),
      evidenceIds = Vector.empty,
      assertions = Vector.empty
    )
    assertEquals(errs(labeled), Vector.empty)
    // CONFLICTING and PARTIALLY_SUPPORTED require evidence and an uncertainty statement.
    Vector(VerificationStatus.Conflicting, VerificationStatus.PartiallySupported).foreach { s =>
      val noEvidence = labeled.copy(verificationStatus = s)
      assertRejects(noEvidence, "$.evidenceIds", s"${s.wire} requires at least one evidence ID")
      assertRejects(c.copy(verificationStatus = s), "$.uncertainty", "requires an uncertainty")
    }
    val a = Samples.answerResponse
    assertRejects(
      a.copy(claims = Vector.empty),
      "$.verificationStatus",
      "VERIFIED requires at least one claim"
    )
    assertRejects(
      a.copy(claims = a.claims.map(_.copy(ordinal = 3))),
      "$.claims[0].ordinal",
      "0..n-1"
    )
  }

  test("run manifest: run ID, stage, timestamps, parents, SCHOLARCHAIN provenance") {
    val r = Samples.runManifest
    assertRejects(r.copy(stage = "Hadoop Ingest"), "$.stage", "must match")
    assertRejects(r.copy(startedAt = "yesterday"), "$.startedAt", "ISO-8601")
    assertRejects(r.copy(parentRunIds = Vector(r.runId)), "$.parentRunIds[0]", "its own parent")
    assertRejects(
      r.copy(provenance = r.provenance.copy(sourceType = SourceType.Dblp)),
      "$.provenance.sourceType",
      "SCHOLARCHAIN"
    )
  }

  test("errors accumulate rather than stopping at the first") {
    val bad = Samples.coauthorEdge.copy(
      schemaVersion = 7,
      windowStartYear = 2030,
      jointPublicationCount = -1,
      provenance = p.copy(sourceRecordIds = Vector.empty)
    )
    val paths = errs(bad).map(_.path).toSet
    assert(
      Set("$.schemaVersion", "$.window", "$.jointPublicationCount", "$.provenance.sourceRecordIds")
        .subsetOf(paths),
      paths
    )
  }

  test("validate returns Right for valid records and Left with every error otherwise") {
    assertEquals(Validation.validate(Samples.workRecord), Right(Samples.workRecord))
    assert(Validation.validate(Samples.workRecord.copy(title = "")).isLeft)
  }
}
