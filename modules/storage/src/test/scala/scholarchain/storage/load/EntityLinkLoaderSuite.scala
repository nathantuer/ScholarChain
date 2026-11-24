package scholarchain.storage.load

import java.nio.charset.StandardCharsets

import munit.FunSuite
import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.Json
import scholarchain.core.model.{GraphEdge, GraphEdgeType, GraphNode, GraphNodeType, LoadTarget}
import scholarchain.storage.fixtures.EntityLinkFixtures.*
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.fixtures.{ServiceErrors, SwitchTable}
import scholarchain.storage.ports.{AttrValue, ItemKey}
import scholarchain.storage.repo.*
import scholarchain.storage.testkit.{FakeKeyValueTable, FakeObjectStore, InjectedFailure}
import scholarchain.storage.uri.S3Location

/**
 * `EntityLinkLoader` on the fakes (STORAGE.md section 4.2, work order S7-5): idempotent reload,
 * ambiguous names kept per researcher, collapse of repeated (key, researcher) pairs, the evidence
 * bound, source references, every validation rejection before any write, every failure with a valid
 * written report, content conflict, graph-run mismatch. Never touches AWS.
 */
class EntityLinkLoaderSuite extends FunSuite {

  private val Now = "2026-11-23T10:00:00Z"
  private val Store = StoreInstance(LoadTarget.DynamoDb, "scholarchain-example-entity-link-cache")
  private val Sources: Map[String, Long] =
    Map(ResearcherKey -> 2L, MentionKey -> 3L, EdgeKey -> 3L, WorkKey -> 5L)

  private val nameKey = get(scholarchain.storage.repo.EntityLink.nameKey(Name))
  private val shortNameKey = get(scholarchain.storage.repo.EntityLink.nameKey("J. Carberry"))

  private final class Env(
      researchers: Vector[GraphNode] = Vector(rA, rB),
      mentions: Vector[GraphNode] = Vector(n1, n2, n3),
      edges: Vector[GraphEdge] = Vector(e1, e2, e3),
      files: Map[String, Long] = Map.empty,
      omit: Set[String] = Set.empty,
      tamper: Map[String, String] = Map.empty,
      resultBound: Int = 20,
      maxEvidenceIds: Int = EntityLinkLoader.DefaultMaxEvidenceIds,
      threshold: Long = 300000L
  ) {
    val counts: Map[String, Long] = Sources ++ Map(
      ResearcherKey -> researchers.size.toLong,
      MentionKey -> mentions.size.toLong,
      EdgeKey -> edges.size.toLong
    ) ++ files
    val objects: FakeObjectStore = s3Store(counts.filter(_._2 >= 0), omit, tamper)
    val table: FakeKeyValueTable = fakeTable()
    val cacheTable = new SwitchTable(table)
    val registryTable = new SwitchTable(fakeTable())
    val ledgerTable = new SwitchTable(fakeTable())
    val cache = new EntityLinkCache(ops(cacheTable), threshold, 20)
    val registry = new ArtifactRegistry(ops(registryTable), () => Now)
    val ledger = new RunLedger(ops(ledgerTable), 300000L)
    var nodes: scholarchain.storage.load.RecordSource[GraphNode] =
      nodeSource(researchers.map(Right(_)), mentions.map(Right(_)))
    var edgeRows: scholarchain.storage.load.RecordSource[GraphEdge] =
      edgeSource(edges.map(Right(_)))
    def config =
      EntityLinkLoaderConfig(StoreRoot, GraphRoot, Store, "code-v1", resultBound, maxEvidenceIds)
    def load(run: String = LoadRunA, manifest: String = S3ManifestUri): LoadResult =
      new EntityLinkLoader(objects, cache, registry, ledger, retrier, () => Now, config)
        .load(manifest, run, nodes, edgeRows)
    def run: Option[RegistryRun] = registry.registryRun(Store, GraphRunId).toOption.flatten
    def ledgerState(run: String = LoadRunA): Option[AttrValue] =
      ledger.header(run).toOption.flatten.flatMap(_.get(Attr.State))
    def links(key: String, graphRun: String = GraphRunId): Vector[EntityLink] =
      cache.lookup(key, graphRun).fold(e => fail(e.toString), identity)
  }

  private def sorted(ids: String*): Vector[String] = IdEncoding.sortedDistinct(ids.toVector)

  private def text(store: FakeObjectStore, uri: String): String =
    store
      .get(get(scholarchain.storage.uri.S3Uri.parse(uri).left.map(_.message)))
      .toOption
      .flatten
      .map(o => new String(o.bytes, StandardCharsets.UTF_8))
      .getOrElse("")

  /** The report is written and valid, and neither it nor the rejected records hold a name. */
  private def assertReportClean(e: Env, r: LoadResult)(using munit.Location): LoadReport = {
    assertEquals(r.reportError, None)
    val uri = r.reportUri.getOrElse(fail("no report written"))
    val stored = ServiceErrors.storedReport(e.objects, uri)
    assertEquals(stored, r.report.toRight(Vector("no report")))
    val all = (text(e.objects, uri) + r.rejected.map(RejectedRecord.toLine).mkString).toLowerCase
    assert(!all.contains("carberry"), all)
    stored.toOption.get
  }

  // Idempotency.

  test("first load created = 7, reload unchanged = 7, byte-identical table, RUN# LOADED") {
    val e = new Env
    val r1 = e.load()
    assertEquals(r1.outcome, LoadOutcome.Succeeded, r1.detail)
    assertEquals((r1.counter("created"), r1.counter("unchanged")), (7L, 0L))
    assertEquals(
      (r1.counter("mentionLinks"), r1.counter("nameLinks"), r1.counter("orcidLinks")),
      (3L, 3L, 1L)
    )
    assertEquals(
      (r1.counter("rowsRead"), r1.counter("contributions"), r1.counter("collapsedContributions")),
      (8L, 9L, 2L)
    )
    assertEquals((r1.counter("manifestFiles"), r1.counter("sourceFiles")), (4L, 3L))
    val state = e.table.snapshot
    val r2 = e.load(LoadRunB)
    assertEquals(r2.outcome, LoadOutcome.Succeeded, r2.detail)
    assertEquals((r2.counter("created"), r2.counter("unchanged")), (0L, 7L))
    assertEquals(e.table.snapshot, state)
    assertEquals(
      e.run.map(r => (r.state, r.loadRunIds)),
      Some(("LOADED", Vector(LoadRunA, LoadRunB)))
    )
    assertEquals(e.ledgerState(), Some(AttrValue.S("SUCCEEDED")))
    val report = assertReportClean(e, r1)
    assertEquals(report.target, LoadTarget.DynamoDb)
    assertEquals(report.manifestUri, S3ManifestUri)
    assertEquals(report.parameters("entityLinks.sourceManifestTarget"), "S3")
    assert(r1.reportUri.get.contains("target=dynamodb"), r1.reportUri.get)
  }

  test("items of another graph run coexist under the same key; lookups stay per run") {
    val e = new Env
    val other = EntityLink(
      s"orcid:$Orcid",
      OtherGraphRunId,
      researcherA,
      "SINGLETON",
      "Josiah Carberry",
      LinkKind.Orcid,
      Vector(researcherA)
    )
    assertEquals(e.cache.put(other).map(_.value), Right(IdempotentOutcome.Created))
    val r = e.load()
    assertEquals(r.outcome, LoadOutcome.Succeeded, r.detail)
    assertEquals(r.counter("created"), 7L)
    assertEquals(e.links(s"orcid:$Orcid", OtherGraphRunId), Vector(other))
    assertEquals(e.links(s"orcid:$Orcid").map(_.identityStatus), Vector("CLUSTERED"))
  }

  // Ambiguity.

  test("an ambiguous name keeps one item per researcher with its own status; counted") {
    val e = new Env(resultBound = 1)
    val r = e.load()
    assertEquals(r.outcome, LoadOutcome.Succeeded, r.detail)
    assertEquals(
      e.links(nameKey).map(l => (l.researcherId, l.identityStatus, l.displayName)).sorted,
      Vector(
        (researcherA, "CLUSTERED", Name),
        (researcherB, "SINGLETON_UNDECIDED", Name)
      ).sorted
    )
    assertEquals((r.counter("ambiguousKeys"), r.counter("keysOverResultBound")), (1L, 1L))
    val w = r.report.get.issues.find(_.code == "KEYS_OVER_RESULT_BOUND")
    assertEquals(w.map(_.severity), Some(IssueSeverity.Warning))
    assertEquals(e.links(s"mention:$m3").map(_.identityStatus), Vector("SINGLETON_UNDECIDED"))
    assertReportClean(e, r)
  }

  test("a singleton researcher's links all carry SINGLETON_UNDECIDED from the researcher node") {
    val e = new Env
    e.load()
    val bLinks =
      Vector(s"mention:$m3", nameKey).flatMap(e.links(_)).filter(_.researcherId == researcherB)
    assertEquals(bLinks.map(_.identityStatus).distinct, Vector("SINGLETON_UNDECIDED"))
    assertEquals(bLinks.size, 2)
  }

  // Collapse and source references.

  test("repeated (key, researcher) pairs collapse into one item with the ordered evidence union") {
    val e = new Env
    e.load()
    val a = e.links(nameKey).find(_.researcherId == researcherA).get
    assertEquals(a.evidenceIds, sorted(researcherA, e1.edgeId, md1, au1))
    assertEquals(a.linkKind, LinkKind.Name)
    assertEquals(a.evidenceIdsOmitted, 0L)
    val b = e.links(nameKey).find(_.researcherId == researcherB).get
    assertEquals(b.evidenceIds, sorted(researcherB, mdOpen, e3.edgeId, au3))
    assertEquals(e.links(shortNameKey).map(_.evidenceIds), Vector(sorted(e2.edgeId, au2)))
  }

  test("identical repeated rows are counted in duplicateSkipped and change nothing") {
    val e = new Env(mentions = Vector(n1, n2, n3, n2), edges = Vector(e1, e2, e3, e1))
    val r = e.load()
    assertEquals(r.outcome, LoadOutcome.Succeeded, r.detail)
    assertEquals((r.counter("duplicateSkipped"), r.counter("created")), (2L, 7L))
  }

  test(
    "source references: every item's evidence resolves to an input edge, decision, authorship or researcher"
  ) {
    val e = new Env
    e.load()
    val all = (Vector(s"mention:$m1", s"mention:$m2", s"mention:$m3", nameKey, shortNameKey) :+
      s"orcid:$Orcid").flatMap(e.links(_))
    assertEquals(all.size, 7)
    all.foreach(l => assert(l.evidenceIds.toSet.subsetOf(inputIds), l.toString))
    assertEquals(e.links(s"mention:$m1").map(_.evidenceIds), Vector(sorted(e1.edgeId, md1, au1)))
    assertEquals(e.links(s"mention:$m2").map(_.evidenceIds), Vector(sorted(e2.edgeId, au2)))
    assertEquals(e.links(s"mention:$m3").map(_.researcherId), Vector(researcherB))
    assertEquals(e.links(s"orcid:$Orcid").map(_.evidenceIds), Vector(Vector(researcherA)))
    // provenanceIds attribute holds the same IDs.
    e.table.snapshot.foreach { i =>
      assertEquals(i.get(Attr.ProvenanceIds), i.get("evidenceIds"))
      assertEquals(i.get(Attr.RunId), Some(AttrValue.S(GraphRunId)))
    }
  }

  // Evidence bound.

  test("boundEvidence takes whole groups in key order and counts what it leaves out") {
    val g =
      Vector("am1:b" -> Vector("x3", "x4"), "am1:a" -> Vector("x1", "x2"), "r1:z" -> Vector("x5"))
    assertEquals(EntityLinkLoader.boundEvidence(g, 10), (Vector("x1", "x2", "x3", "x4", "x5"), 0L))
    assertEquals(EntityLinkLoader.boundEvidence(g, 3), (Vector("x1", "x2"), 3L))
    assertEquals(EntityLinkLoader.boundEvidence(g, 4), (Vector("x1", "x2", "x3", "x4"), 1L))
    assertEquals(
      EntityLinkLoader.boundEvidence(Vector("a" -> Vector("y2", "y1", "y3")), 2),
      (Vector("y1", "y2"), 1L)
    )
    // A shared ID is counted once.
    assertEquals(
      EntityLinkLoader.boundEvidence(Vector("a" -> Vector("x1"), "b" -> Vector("x1", "x2")), 1),
      (Vector("x1"), 1L)
    )
  }

  test("boundEvidence takes the lead (researcher-node) group first, then the rest in key order") {
    val g =
      Vector("am1:b" -> Vector("x3", "x4"), "am1:a" -> Vector("x1", "x2"), "r1:z" -> Vector("x5"))
    // Without a lead, "r1:z" sorts last and is the group left out at bound 4.
    assertEquals(EntityLinkLoader.boundEvidence(g, 4), (Vector("x1", "x2", "x3", "x4"), 1L))
    // With the lead, x5 is kept first; then am1:a fits (3), am1:b does not.
    assertEquals(
      EntityLinkLoader.boundEvidence(g, 4, lead = Some("r1:z")),
      (Vector("x1", "x2", "x5"), 2L)
    )
    assertEquals(
      EntityLinkLoader.boundEvidence(g, 1, lead = Some("r1:z")),
      (Vector("x5"), 4L)
    )
    // A lead that names no group changes nothing.
    assertEquals(
      EntityLinkLoader.boundEvidence(g, 4, lead = Some("r1:none")),
      EntityLinkLoader.boundEvidence(g, 4)
    )
  }

  test("the loader applies the bound per item, keeps the researcher node first, and warns") {
    val e = new Env(maxEvidenceIds = 3)
    val r = e.load()
    assertEquals(r.outcome, LoadOutcome.Succeeded, r.detail)
    assertEquals((r.counter("evidenceBoundReached"), r.counter("evidenceIdsOmitted")), (2L, 5L))
    // A: node group [researcherA] first (1 ID); m1's group (3 IDs) would pass 3, so it is left out.
    val a = e.links(nameKey).find(_.researcherId == researcherA).get
    assertEquals((a.evidenceIds, a.evidenceIdsOmitted), (Vector(researcherA), 3L))
    // B: node group [researcherB, mdOpen] first (2 IDs); m3's group (2 IDs) is left out.
    val b = e.links(nameKey).find(_.researcherId == researcherB).get
    assertEquals((b.evidenceIds, b.evidenceIdsOmitted), (sorted(researcherB, mdOpen), 2L))
    val item = e.table.snapshot
      .find(i => ItemKey.of(i).contains(ItemKey(nameKey, s"$GraphRunId#$researcherA")))
      .get
    assertEquals(item.get("evidenceIdsOmitted"), Some(ItemCodec.num(3)))
    assertEquals(
      r.report.get.issues.find(_.code == "EVIDENCE_BOUND_REACHED").map(_.severity),
      Some(IssueSeverity.Warning)
    )
    // A complete item has no evidenceIdsOmitted, in the item or in its JSON.
    val m = e.table.snapshot.find(i => ItemKey.of(i).exists(_.pk == s"mention:$m1")).get
    assertEquals(m.get("evidenceIdsOmitted"), None)
    assert(!Json.canonical(e.links(s"mention:$m1").head).contains("evidenceIdsOmitted"))
  }

  test(
    "an item at the default bound fits the default 300,000-byte threshold; the bound is checked"
  ) {
    val c = new EntityLinkCache(ops(fakeTable()), 300000L, 20)
    val ids = (0 until EntityLinkLoader.DefaultMaxEvidenceIds).toVector.map(i =>
      get(
        scholarchain.core.ids.StableIds.authorship(
          workId,
          get(
            scholarchain.core.ids.StableIds
              .authorMention(scholarchain.core.model.SourceType.Dblp, s"journals/x/W$i", 1)
          ),
          researcherA
        )
      )
    )
    assertEquals(ids.map(_.length).distinct, Vector(68))
    val longKey = "name:" + "a" * 2043
    val link = EntityLink(
      longKey,
      GraphRunId,
      researcherA,
      "CLUSTERED",
      "b" * 1024,
      LinkKind.Name,
      IdEncoding.sortedDistinct(ids)
    )
    assert(c.item(link).isRight, c.item(link).left.map(_.message).toString)
    val cfg = EntityLinkLoaderConfig(StoreRoot, GraphRoot, Store, "v", 20, 1001)
    assert(cfg.errors.exists(_.contains("maxEvidenceIds")), cfg.errors.toString)
    val e = new Env
    val bad =
      new EntityLinkLoader(e.objects, e.cache, e.registry, e.ledger, retrier, () => Now, cfg)
        .load(S3ManifestUri, LoadRunA, e.nodes, e.edgeRows)
    assertEquals(bad.code, Some("INVALID_CONFIG"))
    assertEquals(e.table.snapshot, Vector())
  }

  test("an item over a smaller configured threshold is ITEM_TOO_LARGE before any write") {
    val e = new Env(threshold = 1200L)
    val r = e.load()
    assertEquals(r.code, Some("VALIDATION_FAILED"))
    assert(
      r.rejected.nonEmpty && r.rejected.forall(_.reason == "ITEM_TOO_LARGE"),
      r.rejected.toString
    )
    assertEquals(e.table.snapshot, Vector())
    assertReportClean(e, r)
  }

  // Validation before write.

  private def assertRejected(e: Env, r: LoadResult, reasons: Vector[String])(using
      munit.Location
  ): Unit = {
    assertEquals(r.code, Some("VALIDATION_FAILED"), r.detail)
    assertEquals(r.rejected.map(_.reason).sorted, reasons.sorted)
    assertEquals(e.table.snapshot, Vector())
    assertEquals(e.run, None)
    assertEquals(e.ledgerState(), Some(AttrValue.S("FAILED")))
    assert(r.rejected.forall(x => x.graphRunId == GraphRunId && x.loadRunId == LoadRunA))
    assertReportClean(e, r)
  }

  test("a mention without a RESOLVES_TO edge, and one with two, are rejected") {
    val extra = resolves(
      m1,
      researcherB,
      "SINGLETON_UNDECIDED",
      None,
      get(scholarchain.core.ids.StableIds.authorship(workId, m1, researcherB))
    )
    val e = new Env(edges = Vector(e1, e2, extra))
    val r = e.load()
    assertRejected(e, r, Vector("MENTION_MULTIPLE_RESOLVES_TO", "MENTION_WITHOUT_RESOLVES_TO"))
    assertEquals(
      r.rejected.map(x => (x.reason, x.recordId)),
      Vector(("MENTION_MULTIPLE_RESOLVES_TO", m1), ("MENTION_WITHOUT_RESOLVES_TO", m3))
    )
  }

  test("an edge whose mention or researcher is not in the run is EDGE_ENDPOINT_MISSING") {
    val toMissing = resolves(m3, researcherB, "SINGLETON_UNDECIDED", None, au3)
    val fromMissing = resolves(
      m4,
      researcherA,
      "CLUSTERED",
      None,
      get(scholarchain.core.ids.StableIds.authorship(workId, m4, researcherA))
    )
    val e = new Env(researchers = Vector(rA), edges = Vector(e1, e2, toMissing, fromMissing))
    val r = e.load()
    assertRejected(e, r, Vector("EDGE_ENDPOINT_MISSING", "EDGE_ENDPOINT_MISSING"))
  }

  test("an edge of the wrong type and a node of the wrong type are rejected") {
    val authored = e3.copy(edgeType = GraphEdgeType.Authored)
    val work = rB.copy(nodeType = GraphNodeType.Work)
    val e = new Env(researchers = Vector(rA, work), edges = Vector(e1, e2, authored))
    val r = e.load()
    assert(r.rejected.exists(_.reason == "WRONG_EDGE_TYPE"))
    assert(r.rejected.exists(_.reason == "WRONG_NODE_TYPE"))
    assertEquals(r.code, Some("VALIDATION_FAILED"))
    assertEquals(e.table.snapshot, Vector())
    assertReportClean(e, r)
  }

  test("a blank name, a missing property and a name key over 2,048 bytes are rejected") {
    val blank = mention(m2, "   ", "CLUSTERED")
    val long = mention(m3, "Carberry " + "a" * 2100, "SINGLETON_UNDECIDED")
    val noName = rA.copy(properties = rA.properties - "displayName")
    val e = new Env(researchers = Vector(noName, rB), mentions = Vector(n1, blank, long))
    val r1 = e.load()
    assertRejected(e, r1, Vector("BLANK_NAME", "MISSING_PROPERTY"))
    val e2 = new Env(mentions = Vector(n1, n2, long))
    val r2 = e2.load()
    assertRejected(e2, r2, Vector("KEY_TOO_LONG"))
    assert(r2.rejected.head.recordId.startsWith("name:sha256="), r2.rejected.head.recordId)
  }

  test("an invalid stable ID, another graph run and differing duplicates are rejected") {
    val badId = e2.copy(edgeId = "ge1:" + "0" * 64)
    val otherRun = e3.copy(provenance = e3.provenance.copy(runId = OtherGraphRunId))
    val renamed = rA.copy(label = "J. Carberry")
    val e = new Env(researchers = Vector(rA, rB, renamed), edges = Vector(e1, badId, otherRun))
    val r = e.load()
    assertRejected(
      e,
      r,
      Vector(
        "DUPLICATE_KEY_CONFLICT",
        "DUPLICATE_KEY_CONFLICT",
        "GRAPH_RUN_MISMATCH",
        "INVALID_RECORD"
      )
    )
    // NIT-3: the result and the stored rejected-records file are in (reason, recordId) order,
    // whatever order the records were found in.
    assertEquals(
      r.rejected.map(x => (x.reason, x.recordId)),
      Vector(
        ("DUPLICATE_KEY_CONFLICT", researcherA),
        ("DUPLICATE_KEY_CONFLICT", researcherA),
        ("GRAPH_RUN_MISMATCH", e3.edgeId),
        ("INVALID_RECORD", "ge1:" + "0" * 64)
      )
    )
    val rejUri = get(
      scholarchain.storage.layout.StorageLayout
        .rejectedRecords(StoreRoot, LoadTarget.DynamoDb, GraphRunId, LoadRunA)
    )
    assertEquals(ServiceErrors.storedRejected(e.objects, rejUri), r.rejected.map(Right(_)))
  }

  test("LoadBook.sortedRejected orders by reason, then recordId, then source path, byte-wise") {
    def rec(reason: String, id: String, path: String) =
      RejectedRecord(LoadTarget.DynamoDb, None, id, reason, "d", path, "h", GraphRunId, LoadRunA)
    val in = Vector(
      rec("Z_REASON", "a", "p1"),
      rec("A_REASON", "b", "p2"),
      rec("A_REASON", "b", "p1"),
      rec("A_REASON", "Ab", "p3")
    )
    assertEquals(
      LoadBook.sortedRejected(in).map(x => (x.reason, x.recordId, x.sourcePath)),
      Vector(
        ("A_REASON", "Ab", "p3"),
        ("A_REASON", "b", "p1"),
        ("A_REASON", "b", "p2"),
        ("Z_REASON", "a", "p1")
      )
    )
  }

  test("an identity status that disagrees with the researcher node is rejected") {
    val e = new Env(mentions = Vector(n1, n2, mention(m3, "Josiah Carberry", "SINGLETON")))
    assertRejected(e, e.load(), Vector("IDENTITY_STATUS_MISMATCH"))
    val e2 = new Env(researchers =
      Vector(rA, rB.copy(properties = rB.properties + ("identityStatus" -> "MAYBE")))
    )
    assertRejected(e2, e2.load(), Vector("INVALID_IDENTITY_STATUS"))
  }

  test("a RESOLVES_TO edge whose identityStatus disagrees with its researcher is rejected") {
    // The edge ID does not cover properties, so the edited edge is still valid for core.
    val e3Bad = e3.copy(properties = e3.properties + ("identityStatus" -> "SINGLETON"))
    val e = new Env(edges = Vector(e1, e2, e3Bad))
    val r = e.load()
    assertRejected(e, r, Vector("IDENTITY_STATUS_MISMATCH"))
    assertEquals(r.rejected.map(_.recordId), Vector(e3.edgeId))
    assert(r.rejected.head.detail.startsWith("edge SINGLETON"), r.rejected.head.detail)
  }

  // ORCID (review R-P7-3 MINOR-1, MINOR-3).

  test("a blank orcid is BLANK_ORCID before any write") {
    val e =
      new Env(researchers = Vector(rA.copy(properties = rA.properties + ("orcid" -> "  ")), rB))
    val r = e.load()
    assertRejected(e, r, Vector("BLANK_ORCID"))
    assertEquals(r.rejected.map(_.recordId), Vector(researcherA))
  }

  test("an orcid not in the core-normalized hyphenated form is ORCID_NOT_NORMALIZED") {
    val forms = Vector(
      s"https://orcid.org/$Orcid",
      Orcid.replace("-", ""),
      s" $Orcid",
      "0000-0002-1825-0098" // wrong check character
    )
    forms.foreach { o =>
      assertNotEquals(scholarchain.core.ids.ExternalIds.normalizeOrcid(o), Right(o), o)
      val e =
        new Env(researchers = Vector(rA.copy(properties = rA.properties + ("orcid" -> o)), rB))
      val r = e.load()
      assertRejected(e, r, Vector("ORCID_NOT_NORMALIZED"))
      assertEquals(r.rejected.map(_.recordId), Vector(researcherA))
      assert(!r.rejected.head.detail.contains(o.strip()), r.rejected.head.detail)
    }
    // The normalized form is accepted and is the stored key.
    assertEquals(scholarchain.core.ids.ExternalIds.normalizeOrcid(Orcid), Right(Orcid))
    val ok = new Env
    assertEquals(ok.load().outcome, LoadOutcome.Succeeded)
    assertEquals(ok.links(s"orcid:$Orcid").map(_.researcherId), Vector(researcherA))
    assertEquals(ok.links(s"orcid:https://orcid.org/$Orcid"), Vector())
  }

  test("a built item that fails EntityLink validation is INVALID_ENTITY_LINK before any write") {
    // Core accepts a DBLP-sourced provenance citing a DBLP record key; the link's evidence must be
    // stable IDs, so the researcher's name: item is invalid.
    val dblpProv = rB.provenance.copy(
      sourceType = scholarchain.core.model.SourceType.Dblp,
      sourceRecordIds = Vector("journals/x/Other23")
    )
    val e = new Env(researchers = Vector(rA, rB.copy(provenance = dblpProv)))
    val r = e.load()
    assertRejected(e, r, Vector("INVALID_ENTITY_LINK"))
    assertEquals(
      r.rejected.map(_.recordId),
      Vector(EntityLinkLoader.recordId(nameKey, researcherB))
    )
    assert(r.rejected.head.recordId.startsWith("name:sha256="), r.rejected.head.recordId)
    assert(r.rejected.head.detail.contains("is not a stable ID"), r.rejected.head.detail)
    // R-P7-4 NIT-A (S8-1): the off-contract ID is named by a hash prefix, never echoed.
    val h = scholarchain.core.ids.IdEncoding.sha256Hex("journals/x/Other23".getBytes("UTF-8"))
    assert(!r.rejected.head.detail.contains("Other23"), r.rejected.head.detail)
    assert(r.rejected.head.detail.contains(s"sha256=${h.take(16)}"), r.rejected.head.detail)
  }

  // Failures: each one writes a valid report.

  test("undecodable rows and a row count that differs from the manifest are rejected") {
    val e = new Env(files = Map(EdgeKey -> 4L))
    e.edgeRows = edgeSource(Vector(Right(e1), Right(e2), Right(e3)))
    e.nodes = nodeSource(
      Vector(Right(rA), Right(rB)),
      Vector(Right(n1), Right(n2), Left(RowError(m3, "ROW_DECODE_FAILED", "bad row")))
    )
    assertRejected(e, e.load(), Vector("ROW_COUNT_MISMATCH", "ROW_DECODE_FAILED"))
  }

  test("NIT-4 (S8-1): an undecodable edge is one reason; its mention is not also rejected") {
    val e = new Env
    e.edgeRows =
      edgeSource(Vector(Right(e1), Right(e2), Left(RowError(e3.edgeId, "ROW_DECODE_FAILED", "x"))))
    val r = e.load()
    assertRejected(e, r, Vector("ROW_DECODE_FAILED"))
    assertEquals(r.rejected.map(_.recordId), Vector(e3.edgeId))
    assertEquals(r.counter("mentionEdgeCheckDeferred"), 1L)
  }

  test("a missing file, a hash mismatch and a size mismatch fail verification with a report") {
    val cases = Vector(
      new Env(omit = Set(MentionKey)) -> "FILE_MISSING",
      new Env(tamper = Map(EdgeKey -> "parquet resolves-to edgez")) -> "HASH_MISMATCH",
      new Env(tamper = Map(EdgeKey -> "short")) -> "SIZE_MISMATCH"
    )
    cases.foreach { (e, reason) =>
      val r = e.load()
      assertEquals(r.code, Some("VERIFICATION_FAILED"), reason)
      assertEquals(r.rejected.map(_.reason), Vector(reason))
      assertEquals(e.table.snapshot, Vector())
      assertEquals(e.ledgerState(), Some(AttrValue.S("FAILED")))
      assertReportClean(e, r)
    }
  }

  test("a source table absent from the manifest, or an unreadable file, fails with a report") {
    val e = new Env(files = Map(EdgeKey -> -1L))
    val r = e.load()
    assertEquals(r.code, Some("SOURCE_TABLE_MISSING"))
    assert(r.detail.contains("edges/type=resolves-to"), r.detail)
    assertReportClean(e, r)
    val e2 = new Env
    e2.edgeRows = scholarchain.storage.load.RecordSource.fromMap(Map.empty)
    val r2 = e2.load()
    assertEquals(r2.code, Some("SOURCE_FILE_UNREADABLE"))
    assertEquals(e2.table.snapshot, Vector())
    assertReportClean(e2, r2)
  }

  test("other content under a key is CONTENT_CONFLICT, never overwritten; the rest is written") {
    val e = new Env
    val stale = EntityLink(
      s"orcid:$Orcid",
      GraphRunId,
      researcherA,
      "CLUSTERED",
      "Josiah S. Carberry",
      LinkKind.Orcid,
      Vector(researcherA)
    )
    e.cache.put(stale)
    val r = e.load()
    assertEquals(r.code, Some("CONTENT_CONFLICT"))
    assertEquals((r.counter("created"), r.counter("conflict")), (6L, 1L))
    assertEquals(e.links(s"orcid:$Orcid"), Vector(stale))
    assertEquals(
      r.rejected.map(x => (x.reason, x.recordId)),
      Vector(("CONTENT_CONFLICT", s"orcid:$Orcid#$researcherA"))
    )
    assertEquals(e.run.map(_.state), Some("FAILED"))
    assertEquals(e.ledgerState(), Some(AttrValue.S("FAILED")))
    assertReportClean(e, r)
  }

  test("a store failure part way through writing: report written, RUN# and ledger FAILED") {
    val e = new Env
    var puts = 0
    e.cacheTable.beforeOp =
      op => if (op == "put") { puts += 1; if (puts == 4) e.cacheTable.failing = true }
    val r = e.load()
    assertEquals(r.code, Some("ACCESS_DENIED"))
    assertEquals(r.counter("created"), 3L)
    assertEquals(e.table.snapshot.size, 3)
    assertEquals(e.run.map(_.state), Some("FAILED"))
    assertEquals(e.ledgerState(), Some(AttrValue.S("FAILED")))
    assertReportClean(e, r)
    // A same-run retry completes the load: 3 unchanged, 4 created.
    e.cacheTable.failing = false
    e.cacheTable.beforeOp = _ => ()
    val r2 = e.load(LoadRunB)
    assertEquals(r2.outcome, LoadOutcome.Succeeded, r2.detail)
    assertEquals((r2.counter("created"), r2.counter("unchanged")), (4L, 3L))
    assertEquals(e.run.map(_.state), Some("LOADED"))
  }

  test("repair-03 codes: AccessDeniedException, throttling past the bound, NoSuchBucket") {
    val a = new Env
    a.table.injector.inject(FakeKeyValueTable.Ops.Put, InjectedFailure(ServiceErrors.AccessDenied))
    ServiceErrors.assertWritten(
      a.objects,
      a.load(),
      "STORE_AUTHORIZATION",
      "serviceCode=AccessDeniedException"
    )
    assertEquals(a.run.map(_.state), Some("FAILED"))
    val t = new Env
    t.registryTable.error = ServiceErrors.Throttling
    t.registryTable.failing = true
    ServiceErrors.assertWritten(t.objects, t.load(), "RETRIES_EXHAUSTED", "ThrottlingException")
    assertEquals(t.table.snapshot, Vector())
    val p = new Env
    p.table.injector
      .inject(FakeKeyValueTable.Ops.Put, ServiceErrors.times(ServiceErrors.Provisioned, 5)*)
    ServiceErrors.assertWritten(
      p.objects,
      p.load(),
      "RETRIES_EXHAUSTED",
      "ProvisionedThroughputExceededException"
    )
    val b = new Env
    b.objects.injector
      .inject(FakeObjectStore.Ops.Digest, InjectedFailure(ServiceErrors.NoSuchBucket))
    ServiceErrors.assertWritten(
      b.objects,
      b.load(),
      "STORE_MISSING_RESOURCE",
      "serviceCode=NoSuchBucket"
    )
    assertEquals(b.table.snapshot, Vector())
  }

  test("a manifest absent from the store, or of another target, is refused; nothing is written") {
    val e = new Env
    val wrong = e.load(manifest = ManifestUri) // the NEPTUNE fixture manifest is not in this store
    assertEquals(wrong.code, Some("MANIFEST_NOT_FOUND"))
    // R-P7-4 NIT-B (S8-1): nothing written for MANIFEST_NOT_FOUND either.
    assertEquals(e.table.snapshot, Vector())
    assertEquals(e.ledgerState(), None)
    val n = new Env
    n.objects.seed(S3Location(Bucket, ManifestKey), utf8(manifestLine), Map.empty)
    assertEquals(n.load(manifest = ManifestUri).code, Some("TARGET_MISMATCH"))
    assertEquals(n.table.snapshot, Vector())
    assertEquals(n.ledgerState(), None)
  }
}
