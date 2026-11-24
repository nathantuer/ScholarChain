package scholarchain.storage.load

import scala.collection.mutable
import scala.util.boundary
import scala.util.boundary.break

import scholarchain.core.ids.{ExternalIds, IdEncoding}
import scholarchain.core.json.Json
import scholarchain.core.layout.GraphLayout
import scholarchain.core.model.{
  GraphEdge,
  GraphEdgeType,
  GraphNode,
  GraphNodeType,
  IdentityStatus,
  LoadFile,
  LoadTarget
}
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.storage.ports.StoreError
import scholarchain.storage.repo.*
import scholarchain.storage.retry.Retrier
import scholarchain.storage.uri.S3Uri

/**
 * Settings of [[EntityLinkLoader]] (STORAGE.md section 4.2).
 *
 * @param store
 *   the registry partition of the cache: `DYNAMODB#<table prefix>-entity-link-cache` (the table
 *   name), so the `RUN#` entry of this load never collides with the metric cache's `RUN#` entry of
 *   the same graph run (`DYNAMODB#<table prefix>`, another manifest).
 * @param resultBound
 *   the runtime's lookup bound (`dynamodb.entity-link-result-bound`); keys with more researchers
 *   are counted in `keysOverResultBound`.
 * @param maxEvidenceIds
 *   the per-item evidence bound, 1 to [[EntityLinkLoader.MaxEvidenceIdsLimit]].
 */
final case class EntityLinkLoaderConfig(
    storeRoot: String,
    graphRoot: String,
    store: StoreInstance,
    codeVersion: String,
    resultBound: Int,
    maxEvidenceIds: Int = EntityLinkLoader.DefaultMaxEvidenceIds
) {
  def parameters: Map[String, String] = Map(
    "dynamodb.store" -> store.pk,
    "dynamodb.table" -> "entity-link-cache",
    "dynamodb.write" -> "putIdempotent",
    "dynamodb.concurrency" -> "1",
    "entityLinks.sourceManifestTarget" -> LoadTarget.S3.wire,
    "entityLinks.sources" -> EntityLinkLoader.Families.map(_.label).mkString(","),
    "entityLinks.maxEvidenceIds" -> maxEvidenceIds.toString,
    "entityLinks.resultBound" -> resultBound.toString
  )

  /** Why the settings cannot be used (empty when valid). */
  def errors: Vector[String] =
    Vector(
      Option.when(store.target != LoadTarget.DynamoDb)("store must be a DYNAMODB store instance"),
      Option.when(resultBound < 1)(s"resultBound $resultBound is below 1"),
      Option.when(maxEvidenceIds < 1 || maxEvidenceIds > EntityLinkLoader.MaxEvidenceIdsLimit)(
        s"maxEvidenceIds $maxEvidenceIds is outside 1-${EntityLinkLoader.MaxEvidenceIdsLimit}"
      )
    ).flatten
}

/**
 * `EntityLinkLoader` (STORAGE.md section 4.2; work order S7-5, human decisions H7-1 option A and
 * H7-3): the Phase 6 researcher nodes, author-mention nodes and `RESOLVES_TO` edges listed in the
 * graph run's `S3` load manifest, into `EntityLinkCache`. Steps:
 *
 *   1. read the `S3` manifest and keep only the files of the three source tables (by folder:
 *      `nodes/type=researcher`, `nodes/type=author-mention`, `edges/type=resolves-to` of the
 *      manifest's run, window `all`); write the run manifest and start the ledger header; a missing
 *      table is `SOURCE_TABLE_MISSING`;
 *   1. verify the marker and every selected file (section 2.4);
 *   1. read and validate every row before any write, all or nothing (`VALIDATION_FAILED`):
 *      undecodable rows, row counts, graph run (`GRAPH_RUN_MISMATCH`), core validation
 *      (`INVALID_RECORD`, which includes every stable ID and the recomputed `ge1:` edge ID), the
 *      record type of the table (`WRONG_NODE_TYPE`, `WRONG_EDGE_TYPE`), in-run duplicates
 *      (identical: `duplicateSkipped`; differing: `DUPLICATE_KEY_CONFLICT`), required properties
 *      (`MISSING_PROPERTY`, `BLANK_NAME`, `INVALID_IDENTITY_STATUS`, `BLANK_ORCID`,
 *      `ORCID_NOT_NORMALIZED`: an `orcid` must equal `ExternalIds.normalizeOrcid` of itself),
 *      referential integrity (`EDGE_ENDPOINT_MISSING`, `MENTION_WITHOUT_RESOLVES_TO`,
 *      `MENTION_MULTIPLE_RESOLVES_TO`, `IDENTITY_STATUS_MISMATCH`), and every built item
 *      (`KEY_TOO_LONG`, `ITEM_TOO_LARGE`, `INVALID_ENTITY_LINK`); rejected records are sorted by
 *      (reason, recordId) in the report;
 *   1. register the run (`RUN#` of [[EntityLinkLoaderConfig.store]]), append the invocation,
 *      `LOADING`;
 *   1. `putIdempotent` per item in (key, researcher) order: `created`, `unchanged`, `conflict`
 *      (`CONTENT_CONFLICT`, never overwritten; the remaining items are still written and the load
 *      fails);
 *   1. `RUN#` `LOADED` (or `FAILED`), ledger header, load report.
 *
 * Links (section 4.2): `mention:<am1:…>` to the researcher of its one `RESOLVES_TO` edge (evidence:
 * the `ge1:` edge, its `sourceEvidenceIds` and its provenance `sourceRecordIds`, that is the `md1:`
 * decision when present and the `au1:` authorship); `name:<TextNormalization.name(rawName)>` per
 * mention, with the mention's evidence; `name:<…(displayName)>` and `orcid:<orcid>` per researcher,
 * with the researcher node's provenance `sourceRecordIds` (its own ID and its open decisions).
 * `identityStatus` and `displayName` always come from the researcher node. Contributions with the
 * same (key, researcher) collapse into one item whose evidence is the union, bounded by
 * [[EntityLinkLoaderConfig.maxEvidenceIds]] (see [[EntityLinkLoader.boundEvidence]]; the researcher
 * node's group is kept first). An `orcid:` key holds the core-normalized hyphenated ORCID; callers
 * normalize before a lookup. A key shared by several researchers keeps one item per researcher: the
 * loader never resolves ambiguity.
 *
 * `dblp-pid:` and `openalex:` keys are not built: the person IDs are on the curated-zone
 * `AuthorMention` records, not on any Phase 6 output (section 4.2). No occupant is claimed: the
 * graph run is in every `sk`, so runs coexist (section 4.5, as `MetricCacheLoader`). Reports carry
 * stable IDs and counts only: a `name:` key is reported as `name:sha256=<16 hex>`.
 */
final class EntityLinkLoader(
    objects: scholarchain.storage.ports.ObjectStore,
    cache: EntityLinkCache,
    registry: ArtifactRegistry,
    ledger: RunLedger,
    retrier: Retrier,
    now: () => String,
    config: EntityLinkLoaderConfig
) {

  import EntityLinkLoader.*

  def load(
      manifestUri: String,
      loadRunId: String,
      nodes: RecordSource[GraphNode],
      edges: RecordSource[GraphEdge]
  ): LoadResult = {
    val startedAt = now()
    if (config.errors.nonEmpty)
      LoadBook.unreadable(LoadError("INVALID_CONFIG", config.errors.mkString("; ")))
    else
      ManifestReader.read(objects, retrier, manifestUri, Some(LoadTarget.S3)) match {
        case Left(e) => LoadBook.unreadable(e)
        case Right(s3Read) =>
          val selection = select(s3Read)
          val selected = selection.fold(_ => Vector.empty, _.values.flatten.toVector)
          // The book files reports under the store written (DYNAMODB); manifestUri and
          // manifestSha256 still name the S3 manifest as read.
          val read = s3Read.copy(manifest =
            s3Read.manifest.copy(
              target = LoadTarget.DynamoDb,
              files = selected.sortWith((a, b) => IdEncoding.compareUtf8(a.path, b.path) < 0)
            )
          )
          val book = new LoadBook(
            objects,
            ledger,
            retrier,
            config.storeRoot,
            config.codeVersion,
            read,
            loadRunId,
            startedAt,
            config.parameters
          )
          var registered = false
          val result = boundary[Either[LoadStop, Unit]] {
            def ok[A](e: Either[LoadStop, A]): A = e.fold(s => break(Left(s)), identity)
            ok(book.begin())
            book.count("manifestFiles", s3Read.manifest.files.size.toLong)
            val byFamily = ok(selection)
            book.count("sourceFiles", selected.size.toLong)
            Families.filter(f => byFamily(f).isEmpty) match {
              case Vector() => ()
              case missing =>
                break(
                  Left(
                    LoadStop(
                      "SOURCE_TABLE_MISSING",
                      s"the S3 manifest lists no file of ${missing.map(_.label).mkString(", ")}"
                    )
                  )
                )
            }
            ok(book.verify(config.graphRoot))
            val links = ok(validated(book, byFamily, nodes, edges))
            val reg = RunRegistration(
              book.graphRunId,
              read.uri,
              read.sha256,
              selected.size.toLong,
              selected.map(_.records).sum,
              read.manifest.policyVersion
            )
            ok(book.store(registry.registerRun(config.store, reg)).map(book.tracked)) match {
              case IdempotentOutcome.Conflict(r, _) =>
                break(Left(LoadStop("REGISTRY_CONFLICT", r)))
              case _ => ()
            }
            book.tracked(
              ok(book.refusal(registry.appendLoadRun(config.store, book.graphRunId, loadRunId)))
            )
            registered = true
            ok(outcome(book, RegistryRunState.Loading))
            var conflicts = 0L
            links.foreach { b =>
              book.tracked(ok(book.store(cache.put(b.link)))) match {
                case IdempotentOutcome.Created => book.count("created")
                case IdempotentOutcome.Unchanged => book.count("unchanged")
                case IdempotentOutcome.Conflict(reason, existing) =>
                  book.count("conflict")
                  conflicts += 1
                  book.reject(
                    book.rejected(
                      b.file,
                      b.recordId,
                      "CONTENT_CONFLICT",
                      s"$reason; stored contentSha256 ${existing.getOrElse("unknown")}"
                    )
                  )
              }
            }
            if (conflicts > 0) break(Left(LoadStop("CONTENT_CONFLICT", s"$conflicts item(s)")))
            ok(outcome(book, RegistryRunState.Loaded))
            Right(())
          }
          if (result.isLeft && registered)
            outcome(book, RegistryRunState.Failed).left.foreach(stop =>
              book.cleanupIssue(
                true,
                "RUN_OUTCOME_NOT_RECORDED",
                LoadBook.runOutcomeDetail(
                  config.store,
                  book.graphRunId,
                  RegistryRunState.Failed,
                  s"${stop.code}: ${stop.detail}",
                  LoadBook.RetryStep
                )
              )
            )
          book.finish(result, now(), sortRejected = true)
      }
  }

  private def outcome(book: LoadBook, state: RegistryRunState): Either[LoadStop, Unit] =
    book.store(registry.registryRun(config.store, book.graphRunId)).flatMap {
      case None => Left(LoadStop("NOT_REGISTERED", s"no RUN#${book.graphRunId}"))
      case Some(r) =>
        book
          .refusal(registry.recordRunOutcome(config.store, book.graphRunId, state, r.version))
          .map(book.tracked)
    }

  /** The manifest files of each source table, by folder (bucket and key prefix). */
  private def select(read: ManifestRead): Either[LoadStop, Map[Family, Vector[LoadFile]]] = {
    val prefixes = Families.map { f =>
      GraphLayout
        .dir(config.graphRoot, f.family, f.tpe, "all", read.manifest.runId)
        .flatMap(d => S3Uri.parse(d + "x").left.map(_.message))
        .map(l => f -> l.copy(key = l.key.dropRight(1)))
    }
    prefixes.collectFirst { case Left(m) => m } match {
      case Some(m) => Left(LoadStop("INVALID_GRAPH_ROOT", m))
      case None =>
        val ps = prefixes.collect { case Right(p) => p }
        Right(ps.map { (f, base) =>
          f -> read.manifest.files.filter(file =>
            S3Uri
              .parse(file.path)
              .toOption
              .exists(l => l.bucket == base.bucket && l.key.startsWith(base.key))
          )
        }.toMap)
    }
  }

  /** Every row read, validated and turned into links; sorted by (key, researcher), byte-wise. */
  private def validated(
      book: LoadBook,
      byFamily: Map[Family, Vector[LoadFile]],
      nodes: RecordSource[GraphNode],
      edges: RecordSource[GraphEdge]
  ): Either[LoadStop, Vector[Built]] = boundary {

    // Rows as read; `errIds` collects the IDs of undecodable rows, so that a record rejected
    // for itself does not also reject the records that refer to it (one reason per root cause).
    def rows[A](
        f: Family,
        src: RecordSource[A],
        errIds: mutable.Set[String]
    ): Vector[(LoadFile, A)] = {
      val out = Vector.newBuilder[(LoadFile, A)]
      byFamily(f).foreach { file =>
        val rs = src.read(file) match {
          case Left(e) => break(Left(LoadStop(e.code, e.detail)))
          case Right(x) => x
        }
        book.count("rowsRead", rs.size.toLong)
        book.count(f.counter, rs.size.toLong)
        if (rs.size.toLong != file.records)
          book.reject(
            book.rejected(
              file,
              "",
              "ROW_COUNT_MISMATCH",
              s"read ${rs.size}, manifest ${file.records}"
            )
          )
        rs.foreach {
          case Left(e) =>
            errIds += e.recordId
            book.reject(book.rejected(file, e.recordId, e.reason, e.detail))
          case Right(a) => out += file -> a
        }
      }
      out.result()
    }

    def invalid(errs: Vector[scholarchain.core.validation.ValidationError]): String =
      errs.map(e => s"${e.path}: ${e.message}").mkString("; ")

    // Nodes: graph run, core validation, table type.
    def checkedNodes(
        f: Family,
        read: Vector[(LoadFile, GraphNode)],
        want: GraphNodeType
    ): Vector[(LoadFile, GraphNode)] =
      read.filter { (file, n) =>
        val reason =
          if (n.provenance.runId != book.graphRunId)
            Some("GRAPH_RUN_MISMATCH" -> s"record run ${n.provenance.runId}")
          else if (n.nodeType != want)
            Some("WRONG_NODE_TYPE" -> s"${n.nodeType.wire} in the ${f.label} table")
          else
            Validation.validate(n).left.toOption.map(es => "INVALID_RECORD" -> invalid(es))
        reason.foreach((c, d) => book.reject(book.rejected(file, n.nodeId, c, d)))
        reason.isEmpty
      }

    val researcherErr = mutable.Set.empty[String]
    val mentionErr = mutable.Set.empty[String]
    val researcherRows = rows(ResearcherNodes, nodes, researcherErr)
    val mentionRows = rows(MentionNodes, nodes, mentionErr)
    // R-P7-3 NIT-4 (S8-1): edge decode errors are kept. An undecodable edge has no readable
    // `fromId`, so while any edge failed to decode, a mention without a decoded edge is not also
    // rejected `MENTION_WITHOUT_RESOLVES_TO` (its edge may be the undecodable one: one reason per
    // root cause); it is counted in `mentionEdgeCheckDeferred`, and the load already fails.
    val edgeErr = mutable.Set.empty[String]
    val edgeRows = rows(ResolvesToEdges, edges, edgeErr)
    val researchersRaw = checkedNodes(ResearcherNodes, researcherRows, GraphNodeType.Researcher)
    val mentionsRaw = checkedNodes(MentionNodes, mentionRows, GraphNodeType.AuthorMention)
    val edgesRaw = edgeRows.filter { (file, e) =>
      val reason =
        if (e.provenance.runId != book.graphRunId)
          Some("GRAPH_RUN_MISMATCH" -> s"record run ${e.provenance.runId}")
        else if (e.edgeType != GraphEdgeType.ResolvesTo)
          Some("WRONG_EDGE_TYPE" -> s"${e.edgeType.wire} in the ${ResolvesToEdges.label} table")
        else Validation.validate(e).left.toOption.map(es => "INVALID_RECORD" -> invalid(es))
      reason.foreach((c, d) => book.reject(book.rejected(file, e.edgeId, c, d)))
      reason.isEmpty
    }

    // In-run duplicates: identical repeats once, differing content rejects every copy.
    def distinct[A: upickle.default.ReadWriter](
        xs: Vector[(LoadFile, A)],
        id: A => String
    ): Map[String, (LoadFile, A)] = {
      val groups = xs.groupBy((_, a) => id(a))
      groups.flatMap { (k, copies) =>
        if (copies.map((_, a) => Json.canonical(a)).distinct.size > 1) {
          copies.foreach((file, _) =>
            book.reject(
              book.rejected(
                file,
                k,
                "DUPLICATE_KEY_CONFLICT",
                "the ID appears with different content in this run"
              )
            )
          )
          None
        } else {
          if (copies.size > 1) book.count("duplicateSkipped", (copies.size - 1).toLong)
          Some(k -> copies.head)
        }
      }
    }

    val researchers = distinct(researchersRaw, _.nodeId)
    val mentions = distinct(mentionsRaw, _.nodeId)
    val resolves = distinct(edgesRaw, _.edgeId)

    // Researcher properties.
    val rs: Map[String, Researcher] = researchers.flatMap { (id, fr) =>
      val (file, n) = fr
      val status = n.properties.get("identityStatus")
      val name = n.properties.get("displayName")
      val reason =
        if (name.isEmpty) Some("MISSING_PROPERTY" -> "displayName is absent")
        else if (EntityLink.nameKey(name.get).isLeft)
          Some("BLANK_NAME" -> "displayName normalizes to the empty string")
        else if (status.flatMap(IdentityStatus.fromWire).isEmpty)
          Some("INVALID_IDENTITY_STATUS" -> s"identityStatus ${status
              .fold("is absent")(s => s"'$s' is unknown")}")
        else
          n.properties.get("orcid") match {
            case Some(o) if o.strip().isEmpty =>
              Some("BLANK_ORCID" -> "orcid is present but blank")
            case Some(o) if ExternalIds.normalizeOrcid(o) != Right(o) =>
              Some(
                "ORCID_NOT_NORMALIZED" ->
                  "orcid is not the core-normalized hyphenated form (ExternalIds.normalizeOrcid)"
              )
            case _ => None
          }
      reason match {
        case Some((c, d)) => book.reject(book.rejected(file, id, c, d)); None
        case None => Some(id -> Researcher(file, n, status.get, name.get))
      }
    }
    val researcherIdsRead = researcherRows.map(_._2.nodeId).toSet ++ researcherErr

    // Mention properties.
    val ms: Map[String, (LoadFile, GraphNode, String)] = mentions.flatMap { (id, fm) =>
      val (file, n) = fm
      n.properties.get("rawName") match {
        case None =>
          book.reject(book.rejected(file, id, "MISSING_PROPERTY", "rawName is absent")); None
        case Some(raw) =>
          EntityLink.nameKey(raw) match {
            case Left(_) =>
              book.reject(
                book.rejected(file, id, "BLANK_NAME", "rawName normalizes to the empty string")
              )
              None
            case Right(k) => Some(id -> (file, n, k))
          }
      }
    }
    val mentionIdsRead = mentionRows.map(_._2.nodeId).toSet ++ mentionErr

    // Edges: both endpoints in the run, status consistent with the researcher.
    val es: Vector[(LoadFile, GraphEdge)] = resolves.values.toVector.filter { (file, e) =>
      val reason =
        if (!mentionIdsRead.contains(e.fromId))
          Some(
            "EDGE_ENDPOINT_MISSING" -> s"mention ${e.fromId} is not an author-mention node of the run"
          )
        else if (!researcherIdsRead.contains(e.toId))
          Some(
            "EDGE_ENDPOINT_MISSING" -> s"researcher ${e.toId} is not a researcher node of the run"
          )
        else
          (e.properties.get("identityStatus"), rs.get(e.toId)) match {
            case (Some(s), Some(r)) if s != r.status =>
              Some("IDENTITY_STATUS_MISMATCH" -> s"edge $s, researcher ${r.status}")
            case _ => None
          }
      reason.foreach((c, d) => book.reject(book.rejected(file, e.edgeId, c, d)))
      reason.isEmpty
    }
    // Every decoded edge counts here, valid or not (a rejected edge is reported once, above).
    val edgesByMention =
      edgeRows.map(_._2).groupBy(_.fromId).view.mapValues(_.distinctBy(_.edgeId)).toMap

    // Mentions: exactly one RESOLVES_TO edge, status consistent with the researcher.
    val contributions = Vector.newBuilder[Contribution]
    mentions.foreach { (id, fm) =>
      val (file, n) = fm
      val count = edgesByMention.get(id).fold(0)(_.size)
      val reason =
        if (count == 0 && edgeErr.nonEmpty) {
          book.count("mentionEdgeCheckDeferred")
          None
        } else if (count == 0)
          Some("MENTION_WITHOUT_RESOLVES_TO" -> "no RESOLVES_TO edge starts at the mention")
        else if (count > 1)
          Some(
            "MENTION_MULTIPLE_RESOLVES_TO" -> s"$count RESOLVES_TO edges start at the mention"
          )
        else {
          val to = edgesByMention(id).head.toId
          (n.properties.get("identityStatus"), rs.get(to)) match {
            case (Some(s), Some(r)) if s != r.status =>
              Some("IDENTITY_STATUS_MISMATCH" -> s"mention $s, researcher ${r.status}")
            case _ => None
          }
        }
      reason.foreach { (c, d) =>
        book.reject(book.rejected(file, id, c, d))
      }
    }

    if (book.rejectedSoFar > 0)
      break(Left(LoadStop("VALIDATION_FAILED", s"${book.rejectedSoFar} record(s) rejected")))

    // Contributions.
    es.foreach { (file, e) =>
      (ms.get(e.fromId), rs.get(e.toId)) match {
        case (Some((_, _, nameKey)), Some(r)) =>
          val ev = (e.edgeId +: (e.sourceEvidenceIds ++ e.provenance.sourceRecordIds)).distinct
          contributions += Contribution(
            LinkKind.Mention.keyPrefix + e.fromId,
            LinkKind.Mention,
            r,
            e.fromId,
            ev,
            file
          )
          contributions += Contribution(nameKey, LinkKind.Name, r, e.fromId, ev, file)
        case _ => () // unreachable after validation
      }
    }
    rs.values.foreach { r =>
      val ev = r.node.provenance.sourceRecordIds.distinct
      contributions += Contribution(
        EntityLink.nameKey(r.displayName).toOption.get,
        LinkKind.Name,
        r,
        r.node.nodeId,
        ev,
        r.file
      )
      r.node.properties.get("orcid").foreach { o =>
        contributions += Contribution(
          LinkKind.Orcid.keyPrefix + o,
          LinkKind.Orcid,
          r,
          r.node.nodeId,
          ev,
          r.file
        )
      }
    }
    val all = contributions.result()
    book.count("contributions", all.size.toLong)

    // Collapse (key, researcher); bound the evidence; check every item. Within one group the
    // kind follows from the key prefix, and status and display name from the one researcher
    // node, so the contributions of a group cannot disagree (no item-level conflict exists).
    val grouped = all.groupBy(c => (c.lookupKey, c.r.node.nodeId))
    val built = Vector.newBuilder[Built]
    grouped.foreach { (k, cs) =>
      val (lookupKey, researcherId) = k
      val first =
        cs.minBy(_.groupKey)(using Ordering.fromLessThan(IdEncoding.compareUtf8(_, _) < 0))
      val rid = recordId(lookupKey, researcherId)
      val (kept, omitted) = boundEvidence(
        cs.map(c => c.groupKey -> c.evidence),
        config.maxEvidenceIds,
        lead = Some(researcherId)
      )
      if (omitted > 0) {
        book.count("evidenceBoundReached")
        book.count("evidenceIdsOmitted", omitted)
      }
      val link = EntityLink(
        lookupKey,
        book.graphRunId,
        researcherId,
        first.r.status,
        first.r.displayName,
        first.kind,
        kept,
        omitted
      )
      cache.item(link) match {
        case Left(e) =>
          book.reject(book.rejected(first.file, rid, IssueCodes.code(e), safeDetail(e)))
        case Right(_) =>
          book.count(s"${first.kind.wire.toLowerCase.replace("_", "")}Links")
          built += Built(link, first.file, rid)
      }
    }
    if (book.rejectedSoFar > 0)
      break(Left(LoadStop("VALIDATION_FAILED", s"${book.rejectedSoFar} record(s) rejected")))

    val links = built.result().sortWith { (a, b) =>
      val c = IdEncoding.compareUtf8(a.link.lookupKey, b.link.lookupKey)
      if (c != 0) c < 0 else IdEncoding.compareUtf8(a.link.researcherId, b.link.researcherId) < 0
    }
    book.count("linksBuilt", links.size.toLong)
    book.count("collapsedContributions", (all.size - links.size).toLong)
    val perKey = links.groupBy(_.link.lookupKey).view.mapValues(_.size).toMap
    val ambiguous = perKey.count(_._2 > 1).toLong
    val overBound = perKey.count(_._2 > config.resultBound).toLong
    book.count("ambiguousKeys", ambiguous)
    book.count("keysOverResultBound", overBound)
    if (overBound > 0)
      book.warn(
        "KEYS_OVER_RESULT_BOUND",
        s"$overBound key(s) link more than ${config.resultBound} researchers; a runtime lookup " +
          "of such a key is RESULT_BOUND_EXCEEDED"
      )
    val reached = book.counters.getOrElse("evidenceBoundReached", 0L)
    if (reached > 0)
      book.warn(
        "EVIDENCE_BOUND_REACHED",
        s"$reached item(s) hold the first ${config.maxEvidenceIds} evidence IDs; " +
          s"${book.counters.getOrElse("evidenceIdsOmitted", 0L)} ID(s) omitted in all, counted " +
          "per item in evidenceIdsOmitted; the full set is in the S3 Parquet sources"
      )
    Right(links)
  }
}

object EntityLinkLoader {

  /**
   * Default per-item evidence bound. Measured by `EntityLinkLoaderSuite`: an item with 1,000
   * evidence IDs of 68 characters (`ge1:`, `md1:`, `au1:` plus 64 hex), a 2,048-byte `name:` key
   * and a 1,024-byte display name stays under the default 300,000-byte item threshold (section 4).
   */
  val DefaultMaxEvidenceIds: Int = 1000

  /** The largest accepted bound (the default: larger bounds could pass the default threshold). */
  val MaxEvidenceIdsLimit: Int = 1000

  /** One source table of the `S3` manifest. */
  final case class Family(family: String, tpe: String, counter: String) {
    def label: String = s"$family/type=$tpe"
  }

  val ResearcherNodes: Family =
    Family(GraphLayout.Families.Nodes, GraphLayout.Types.Researcher, "researcherRows")
  val MentionNodes: Family =
    Family(GraphLayout.Families.Nodes, GraphLayout.Types.AuthorMention, "mentionRows")
  val ResolvesToEdges: Family =
    Family(GraphLayout.Families.Edges, GraphLayout.Types.ResolvesTo, "resolvesToRows")
  val Families: Vector[Family] = Vector(ResearcherNodes, MentionNodes, ResolvesToEdges)

  private final case class Contribution(
      lookupKey: String,
      kind: LinkKind,
      r: Researcher,
      groupKey: String,
      evidence: Vector[String],
      file: LoadFile
  )

  private final case class Researcher(
      file: LoadFile,
      node: GraphNode,
      status: String,
      displayName: String
  )

  private final case class Built(link: EntityLink, file: LoadFile, recordId: String)

  /**
   * The evidence of one item from its contributions (`groupKey`, IDs), each group being one
   * mention's (or the researcher node's) evidence. Groups are taken whole while the union stays
   * within `bound`: first the groups whose key is `lead` (the loader passes the researcher ID, so
   * the researcher node's own provenance is kept first, review R-P7-3 NIT-1), then the others in
   * byte-wise `groupKey` order; the first group that would pass the bound, and every later group,
   * is left out (a first group larger than the bound keeps its first `bound` IDs in byte-wise
   * order). Returns the kept IDs, sorted and distinct, and the number of distinct IDs left out.
   * Deterministic; nothing is dropped without being counted.
   */
  def boundEvidence(
      groups: Vector[(String, Vector[String])],
      bound: Int,
      lead: Option[String] = None
  ): (Vector[String], Long) = {
    val (leading, rest) = groups.partition(g => lead.contains(g._1))
    val ordered = leading ++ rest.sortWith((a, b) => IdEncoding.compareUtf8(a._1, b._1) < 0)
    val all = IdEncoding.sortedDistinct(ordered.flatMap(_._2))
    val kept = mutable.LinkedHashSet.empty[String]
    var full = false
    ordered.foreach { (_, ids) =>
      if (!full) {
        val added = ids.filterNot(kept.contains).distinct
        if (kept.size + added.size <= bound) kept ++= added
        else {
          if (kept.isEmpty) kept ++= IdEncoding.sortedDistinct(added).take(bound)
          full = true
        }
      }
    }
    val k = IdEncoding.sortedDistinct(kept.toVector)
    (k, (all.size - k.size).toLong)
  }

  /** The report form of a link: stable IDs as they are; a `name:` key as a short hash. */
  def recordId(lookupKey: String, researcherId: String): String = {
    val key =
      if (lookupKey.startsWith(LinkKind.Name.keyPrefix))
        s"${LinkKind.Name.keyPrefix}sha256=${IdEncoding.sha256Hex(lookupKey.getBytes("UTF-8")).take(16)}"
      else lookupKey
    s"$key#$researcherId"
  }

  /** A store error detail without record text (an `ITEM_TOO_LARGE` message names the key). */
  private def safeDetail(e: StoreError): String =
    if (e.code == "ITEM_TOO_LARGE") s"${e.errorClass.wire}: the item passes the size threshold"
    else IssueCodes.detail(e)
}
