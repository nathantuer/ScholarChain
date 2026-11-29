package scholarchain.storage.parquet

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.security.MessageDigest

import scala.util.Using

import munit.FunSuite
import scholarchain.core.json.Json
import scholarchain.core.model.{LoadFile, LoadTarget}
import scholarchain.storage.fixtures.StorageFixtures.{fakeTable, ops, retrier}
import scholarchain.storage.load.*
import scholarchain.storage.ports.*
import scholarchain.storage.repo.*
import scholarchain.storage.testkit.FakeObjectStore
import scholarchain.storage.uri.{S3Location, S3Uri}

/**
 * A read-only [[ObjectStore]] over a local copy of a Phase 6 graph root (work order St14-2, part
 * 2): the object `s3a://<bucket>/<prefix>/<rest>` is the local file `<root>/<rest>`. Reads open the
 * local files in place (nothing is copied); every write to the graph bucket is refused. Any other
 * bucket (the store root, where the loaders file their reports) is an in-memory
 * [[FakeObjectStore]].
 */
final class LocalGraphRootStore(bucket: String, prefix: String, root: Path) extends ObjectStore {

  val other = new FakeObjectStore

  private def local(loc: S3Location): Option[Path] =
    Option
      .when(loc.bucket == bucket && loc.key.startsWith(prefix + "/")) {
        root.resolve(loc.key.stripPrefix(prefix + "/")).normalize()
      }
      .filter(p => p.startsWith(root) && Files.isRegularFile(p))

  private def isGraph(loc: S3Location) = loc.bucket == bucket

  private def sha256(p: Path): String = {
    val md = MessageDigest.getInstance("SHA-256")
    Using.resource(Files.newInputStream(p)) { in =>
      val buf = new Array[Byte](1 << 16)
      var n = in.read(buf)
      while (n >= 0) { md.update(buf, 0, n); n = in.read(buf) }
    }
    md.digest().map(b => f"${b & 0xff}%02x").mkString
  }

  def putIfAbsent(
      loc: S3Location,
      bytes: Array[Byte],
      sha256: String,
      runId: String
  ): Either[StoreError, PutOutcome] =
    if (isGraph(loc)) Left(StoreError.validation("READ_ONLY", s"the local graph root is read-only"))
    else other.putIfAbsent(loc, bytes, sha256, runId)

  def head(loc: S3Location): Either[StoreError, Option[ObjectHead]] =
    if (isGraph(loc)) Right(local(loc).map(p => ObjectHead(Files.size(p), Map.empty)))
    else other.head(loc)

  def get(loc: S3Location): Either[StoreError, Option[StoredObject]] =
    if (isGraph(loc))
      Right(
        local(loc)
          .map(p => StoredObject(ObjectHead(Files.size(p), Map.empty), Files.readAllBytes(p)))
      )
    else other.get(loc)

  def digest(loc: S3Location): Either[StoreError, Option[ObjectDigest]] =
    if (isGraph(loc)) Right(local(loc).map(p => ObjectDigest(Files.size(p), sha256(p))))
    else other.digest(loc)

  def listKeys(b: String, p: String, maxKeys: Int): Either[StoreError, KeyListing] =
    if (b != bucket) other.listKeys(b, p, maxKeys)
    else {
      val keys = Using
        .resource(Files.walk(root)) { s =>
          s.filter(Files.isRegularFile(_)).toArray.toVector.map(_.asInstanceOf[Path])
        }
        .map(f => s"$prefix/${root.relativize(f).toString}")
        .filter(_.startsWith(p))
        .sorted
      Right(KeyListing(keys.take(maxKeys), keys.size > maxKeys))
    }

  /** The local file of a manifest entry, opened in place (the `fetch` of [[ParquetRows]]). */
  def fetch: LoadFile => Either[LoadError, Path] = f =>
    S3Uri.parse(f.path).toOption.flatMap(local).toRight(LoadError("FILE_MISSING", f.path))
}

/**
 * St14-2 part 2: decodes the verified Phase 6 artifacts of a local graph root with the production
 * [[ParquetRows]] codecs and runs the production validators (`S3ManifestVerifier`,
 * `MetricCacheLoader`, `EntityLinkLoader`) over them, with the DynamoDB tables and the report
 * bucket on the in-memory fakes. No AWS call. The artifacts are read in place and never changed.
 *
 * **Gated**: runs only when `SCHOLARCHAIN_ST14_GRAPH_ROOT` names the local graph root (the
 * directory that holds `graph/`) and `SCHOLARCHAIN_ST14_OUT` names an output directory; otherwise
 * every test is skipped with a declared reason. No committed test depends on private data. Results
 * are written as JSON lines to the output directory and printed.
 */
class LocalPhase6ParquetSuite extends FunSuite {

  private val RootVar = "SCHOLARCHAIN_ST14_GRAPH_ROOT"
  private val OutVar = "SCHOLARCHAIN_ST14_OUT"
  private val root: Option[Path] =
    sys.props.get(RootVar).orElse(sys.env.get(RootVar)).filter(_.nonEmpty).map(Paths.get(_))
  private val out: Option[Path] =
    sys.props.get(OutVar).orElse(sys.env.get(OutVar)).filter(_.nonEmpty).map(Paths.get(_))

  private def gate(): (Path, Path) = {
    assume(
      root.isDefined && out.isDefined,
      s"SKIPPED (declared): $RootVar and $OutVar are not both set; no private data is read"
    )
    val r = root.get.toRealPath()
    val o = out.get.toAbsolutePath.normalize()
    assert(!o.startsWith(r), "the output directory must not be inside the artifacts")
    Files.createDirectories(o)
    (r, o)
  }

  private val RunLabel = "run-5a1e3c00-0000-4000-8000-00000000e301"

  private def manifestPath(r: Path, folder: String) =
    r.resolve(s"graph/load-manifests/type=$folder/window=all/run=$RunLabel/load-manifest.json")

  /** The graph bucket and key prefix of a manifest's files (`s3a://<bucket>/<prefix>/graph/…`). */
  private def storeFor(r: Path): (LocalGraphRootStore, String) = {
    val m = Json
      .parse[scholarchain.core.model.LoadManifest](
        Files.readString(manifestPath(r, "s3"), StandardCharsets.UTF_8)
      )
      .fold(e => fail(e), identity)
    val loc = S3Uri.parse(m.files.head.path).fold(e => fail(e.toString), identity)
    // The graph root is `<prefix>` in `s3a://<bucket>/<prefix>/graph/<family>/…` (e301:
    // `output/graph`), which the local directory `r` holds.
    val prefix = loc.key.substring(0, loc.key.indexOf("/graph/graph/") + "/graph".length)
    (new LocalGraphRootStore(loc.bucket, prefix, r), s"s3a://${loc.bucket}/$prefix")
  }

  private def uriOf(graphRoot: String, folder: String) =
    s"$graphRoot/graph/load-manifests/type=$folder/window=all/run=$RunLabel/load-manifest.json"

  private def write(o: Path, name: String, lines: Seq[String], show: Boolean = true): Unit = {
    Files.write(o.resolve(name), (lines.mkString("\n") + "\n").getBytes(StandardCharsets.UTF_8))
    if (show) lines.foreach(println)
  }

  private def familyOf(path: String): String = {
    val segs = path.split('/').toVector
    val i = segs.indexOf("graph", segs.indexOf("output") + 2)
    segs.slice(i + 1, i + 3).mkString("/")
  }

  private def decodeAll[A](
      files: Vector[LoadFile],
      src: RecordSource[A]
  ): (Long, Long, Long, Vector[String]) = {
    var rows = 0L; var bad = 0L; var unreadable = 0L
    var samples = Vector.empty[String]
    files.foreach { f =>
      src.read(f) match {
        case Left(e) => unreadable += 1; samples = (samples :+ s"${e.code} ${f.path}").take(5)
        case Right(rs) =>
          rows += rs.size
          rs.collect { case Left(e) => e }.foreach { e =>
            bad += 1; samples = (samples :+ s"${e.reason} ${e.recordId}: ${e.detail}").take(5)
          }
      }
    }
    (rows, bad, unreadable, samples)
  }

  test("St14-2: every Parquet family of the local Phase 6 run decodes with ParquetRows") {
    val (r, o) = gate()
    val (store, graphRoot) = storeFor(r)
    val reads = Vector("s3", "dynamodb").map { t =>
      val target = if (t == "s3") LoadTarget.S3 else LoadTarget.DynamoDb
      t -> ManifestReader
        .read(store, retrier, uriOf(graphRoot, t), Some(target))
        .fold(
          e => fail(s"${e.code} ${e.detail}"),
          identity
        )
    }.toMap
    val tables = ParquetGraphTables.sources(store.fetch)
    val decoders: Map[String, RecordSource[?]] = Map(
      "metrics/type=researcher-collaboration" -> tables.metrics,
      "metrics/type=components" -> tables.components,
      "metrics/type=communities" -> tables.communities,
      "metrics/type=cross-community-edges" -> tables.crossCommunityEdges,
      "metrics/type=bridges" -> tables.bridges,
      "metrics/type=kcore" -> tables.kcore,
      "path-evidence/type=path-evidence" -> tables.pathEvidence,
      "nodes/type=researcher" -> ParquetRows.graphNodes(store.fetch),
      "nodes/type=author-mention" -> ParquetRows.graphNodes(store.fetch),
      "edges/type=resolves-to" -> ParquetRows.graphEdges(store.fetch)
    )
    val lines = Vector("s3", "dynamodb").flatMap { t =>
      val m = reads(t).manifest
      val parquet = m.files.filter(_.path.endsWith(".parquet"))
      parquet.groupBy(f => familyOf(f.path)).toVector.sortBy(_._1).flatMap { (fam, fs) =>
        decoders.get(fam).map { src =>
          val (rows, bad, unreadable, samples) = decodeAll(fs, src)
          val expected = fs.map(_.records).sum
          Json.canonicalLine(
            ujson.Obj(
              "manifest" -> t,
              "family" -> fam,
              "files" -> fs.size,
              "rowsDecoded" -> rows,
              "rowsInManifest" -> expected,
              "rowDecodeFailures" -> bad,
              "unreadableFiles" -> unreadable,
              "samples" -> samples
            )
          )
        }
      }
    }
    write(o, "decode-by-family.jsonl", lines)
    assert(lines.nonEmpty)
  }

  test("St14-2: manifest verification, metric-cache and entity-link validation on the fakes") {
    val (r, o) = gate()
    val (store, graphRoot) = storeFor(r)
    val storeRoot = "s3://local-st14-2-report-bucket/scholarchain"
    val prefix = "st14-2-local"
    val registry = new ArtifactRegistry(ops(fakeTable()), () => "2026-11-28T00:00:00Z")
    val ledger = new RunLedger(ops(fakeTable()), 307200L)
    val loadRun = "run1:00000000-0000-4000-8000-0000000014a2"
    val linkRun = "run1:00000000-0000-4000-8000-0000000014a3"

    val verifyLines = Vector("s3", "dynamodb", "neptune").map { t =>
      val target = t match {
        case "s3" => LoadTarget.S3
        case "dynamodb" => LoadTarget.DynamoDb
        case _ => LoadTarget.Neptune
      }
      ManifestReader
        .read(store, retrier, uriOf(graphRoot, t), Some(target))
        .flatMap(read =>
          S3ManifestVerifier.verify(store, retrier, read, graphRoot, loadRun)
        ) match {
        case Left(e) =>
          Json.canonicalLine(ujson.Obj("verify" -> t, "error" -> s"${e.code} ${e.detail}"))
        case Right(v) =>
          Json.canonicalLine(
            ujson.Obj(
              "verify" -> t,
              "ok" -> v.ok,
              "counters" -> ujson.Obj.from(
                v.counters.toVector.sorted.map((k, n) => k -> ujson.Num(n.toDouble))
              ),
              "rejected" -> v.rejected.size,
              "reasons" -> v.rejected.map(_.reason).distinct,
              "samples" -> v.rejected.take(5).map(x => s"${x.reason} ${x.recordId}")
            )
          )
      }
    }

    val metricCache = new ResearcherMetricCache(ops(fakeTable()), 307200L)
    val metrics = new MetricCacheLoader(
      store,
      metricCache,
      registry,
      ledger,
      retrier,
      () => "2026-11-28T00:00:00Z",
      MetricCacheLoaderConfig(
        storeRoot,
        graphRoot,
        StoreInstance(LoadTarget.DynamoDb, prefix),
        "st14-2-local"
      )
    ).load(uriOf(graphRoot, "dynamodb"), loadRun, ParquetRows.metrics(store.fetch))

    val links = new EntityLinkLoader(
      store,
      new EntityLinkCache(ops(fakeTable()), 307200L, 20),
      registry,
      ledger,
      retrier,
      () => "2026-11-28T00:00:00Z",
      EntityLinkLoaderConfig(
        storeRoot,
        graphRoot,
        StoreInstance(LoadTarget.DynamoDb, s"$prefix-entity-link-cache"),
        "st14-2-local",
        20
      )
    ).load(
      uriOf(graphRoot, "s3"),
      linkRun,
      ParquetRows.graphNodes(store.fetch),
      ParquetRows.graphEdges(store.fetch)
    )

    def summary(name: String, res: LoadResult) =
      Json.canonicalLine(
        ujson.Obj(
          "loader" -> name,
          "outcome" -> res.outcome.toString,
          "code" -> res.code.getOrElse(""),
          "detail" -> res.detail.take(600),
          "counters" -> ujson.Obj.from(
            res.report.toVector
              .flatMap(_.counters.toVector.sorted)
              .map((k, n) => k -> ujson.Num(n.toDouble))
          ),
          "issues" -> res.report.toVector
            .flatMap(_.issues)
            .map(i => Json.canonicalLine(i))
            .take(10),
          "rejected" -> res.rejected.size,
          "rejectedByReason" -> ujson.Obj.from(
            res.rejected
              .groupBy(_.reason)
              .toVector
              .sortBy(_._1)
              .map((k, v) => k -> ujson.Num(v.size.toDouble))
          ),
          "samples" -> res.rejected
            .groupBy(_.reason)
            .toVector
            .sortBy(_._1)
            .flatMap((_, v) => v.take(3).map(x => s"${x.reason} ${x.recordId}"))
        )
      )
    // Activation of the run the two loaders just registered (in memory), then the runtime open.
    val runStores = scholarchain.storage.runtime.LiveGraphRunStores(
      StoreInstance(LoadTarget.DynamoDb, prefix),
      StoreInstance(LoadTarget.DynamoDb, s"$prefix-entity-link-cache")
    )
    val graphRunId = metrics.report.map(_.graphRunId).getOrElse("")
    val activation = scholarchain.storage.runtime.GraphRunActivation
      .activate(registry, store, retrier, graphRoot, runStores, graphRunId, loadRun) match {
      case Right(a) =>
        ujson.Obj(
          "activate" -> "Succeeded",
          "written" -> a.written.map(_._1.pk),
          "manifestSha256" -> a.manifestSha256,
          "windows" -> a.windowLabels.size
        )
      case Left(e) => ujson.Obj("activate" -> "Refused", "error" -> e.toString)
    }
    val opened = Files.createTempDirectory(o, "open-")
    val openLine =
      try
        scholarchain.storage.runtime.LiveGraphRun
          .open(registry, store, retrier, graphRoot, runStores, loadRun, downloadParent = opened)
          .fold(
            e => ujson.Obj("open" -> s"${e.code} ${e.message}"),
            run =>
              try ujson.Obj("open" -> "Succeeded", "graphRunId" -> run.graphRunId)
              finally run.close()
          )
      finally scholarchain.storage.cli.StorageLoadMain.deleteTree(opened)
    val lines = verifyLines ++ Vector(
      summary("MetricCacheLoader", metrics),
      summary("EntityLinkLoader", links),
      Json.canonicalLine(activation),
      Json.canonicalLine(openLine)
    )
    write(o, "validation.jsonl", lines)
    write(
      o,
      "metric-cache-rejected.jsonl",
      metrics.rejected.map(RejectedRecord.toLine),
      show = false
    )
    write(
      o,
      "entity-link-rejected.jsonl",
      links.rejected.take(1000).map(RejectedRecord.toLine),
      show = false
    )
    assert(lines.nonEmpty)
  }
}
