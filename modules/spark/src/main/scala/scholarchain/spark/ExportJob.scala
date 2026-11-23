package scholarchain.spark

import java.io.InputStream

import org.apache.hadoop.conf.Configuration
import org.apache.spark.sql.functions.{col, input_file_name}
import org.apache.spark.sql.{Row, SparkSession}

import scholarchain.core.json.Json
import scholarchain.core.layout.GraphLayout
import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.Validation

/**
 * One written Parquet table of the run: its layout place, the published and staged folder URIs, and
 * the core record type and schema version of its rows.
 */
final case class WrittenTable(
    family: String,
    tpe: String,
    window: String,
    publishedDir: String,
    stagedDir: String,
    recordType: String,
    schemaVersion: Int
)

/**
 * Job 11: export (README :1324-1326; CONTRACTS.md §6.6 to §6.8, §5.15 `LoadManifest`; work order
 * S5). Reads the run's **staged Parquet** (never the cached frames of jobs 4 to 8, which are
 * released by then), writes the Neptune Gremlin bulk-load CSV and one core `LoadManifest` per
 * target (`NEPTUNE`, `DYNAMODB`, `S3_VECTORS`, `S3`). SPARK.md, "Job 11".
 */
object ExportJob {

  /** One Neptune CSV file set: its folder name, the source table, the header and the label. */
  final case class CsvSpec(
      name: String,
      family: String,
      tpe: String,
      vertex: Boolean,
      header: Vector[String]
  )

  private def vertexHeader(keys: Seq[(String, String)]): Vector[String] =
    Vector("~id", "~label") ++ keys.map((k, t) => s"$k:$t(single)") ++
      Vector("policyVersion:String(single)", "runId:String(single)")

  private def edgeHeader(keys: Seq[(String, String)]): Vector[String] =
    Vector("~id", "~from", "~to", "~label") ++ keys.map((k, t) => s"$k:$t") ++
      Vector("policyVersion:String", "runId:String")

  /**
   * The files of the export (§6.8): vertices of Researcher, Work, Topic, Venue and Institution;
   * edges `AUTHORED`, `COAUTHORED_WITH` (every window: each window's edge is its own `ge1:`),
   * `HAS_TOPIC`, `PUBLISHED_IN`, `AFFILIATED_WITH`. The Researcher, Work, `COAUTHORED_WITH` and
   * `AUTHORED` headers are core's (`NeptuneCsv`); the others follow the same rule with the §5.16
   * keys. Author-mention vertices and `RESOLVES_TO` edges are not exported (work order S5), nor the
   * internal `coauthor-edge` and `coauthor-candidates` tables (SPARK.md §8a.8).
   */
  val Specs: Vector[CsvSpec] = Vector(
    CsvSpec("vertices-researcher", "nodes", "researcher", true, NeptuneCsv.ResearcherVertexHeader),
    CsvSpec("vertices-work", "nodes", "work", true, NeptuneCsv.WorkVertexHeader),
    CsvSpec("vertices-topic", "nodes", "topic", true, vertexHeader(Seq("name" -> "String"))),
    CsvSpec(
      "vertices-venue",
      "nodes",
      "venue",
      true,
      vertexHeader(Seq("name" -> "String", "venueType" -> "String"))
    ),
    CsvSpec(
      "vertices-institution",
      "nodes",
      "institution",
      true,
      vertexHeader(Seq("name" -> "String", "countryCode" -> "String"))
    ),
    CsvSpec("edges-authored", "edges", "authored", false, NeptuneCsv.AuthoredEdgeHeader),
    CsvSpec(
      "edges-coauthored-with",
      "edges",
      "coauthored-with",
      false,
      NeptuneCsv.CoauthoredWithEdgeHeader
    ),
    CsvSpec("edges-has-topic", "edges", "has-topic", false, edgeHeader(Seq("score" -> "Double"))),
    CsvSpec("edges-published-in", "edges", "published-in", false, edgeHeader(Seq.empty)),
    CsvSpec(
      "edges-affiliated-with",
      "edges",
      "affiliated-with",
      false,
      edgeHeader(Seq("year" -> "Int"))
    )
  )

  private def keyOf(column: String): String = column.takeWhile(_ != ':')

  private def strings(r: Row, name: String): Vector[String] =
    Option(r.getAs[scala.collection.Seq[String]](name)).map(_.toVector).getOrElse(Vector.empty)

  /**
   * The cells of one row (`GraphNode` or `GraphEdge` Parquet row) for `header`: an absent property
   * is an empty cell (§6.8).
   */
  def cells(r: Row, header: Vector[String], vertex: Boolean): Vector[String] = {
    val props = r.getAs[scala.collection.Map[String, String]]("properties")
    val prov = r.getAs[Row]("provenance")
    header.map(keyOf).map {
      case "~id" => if (vertex) r.getAs[String]("nodeId") else r.getAs[String]("edgeId")
      case "~label" => if (vertex) r.getAs[String]("nodeType") else r.getAs[String]("edgeType")
      case "~from" => r.getAs[String]("fromId")
      case "~to" => r.getAs[String]("toId")
      case "policyVersion" =>
        if (vertex) Option(prov.getAs[String]("policyVersion")).getOrElse("")
        else r.getAs[String]("policyVersion")
      case "runId" => prov.getAs[String]("runId")
      case "coauthorEdgeId" => strings(r, "sourceEvidenceIds").headOption.getOrElse("")
      case k => props.getOrElse(k, "")
    }
  }

  /** One CSV line as written through `saveAsTextFile` (which adds the final `\n` of CRLF). */
  private def line(fields: Seq[String]): String = NeptuneCsv.row(fields).stripSuffix("\n")

  /**
   * Writes one CSV file set: the table repartitioned by its key and sorted within partitions; one
   * header row at the top of every file (each file is loadable alone); rows rendered inside
   * executors; `part-NNNNN` renamed to `part-NNNNN.csv` (a listing of one folder, bounded by the
   * partition count).
   */
  def writeCsv(
      spark: SparkSession,
      spec: CsvSpec,
      parquetDirs: Seq[String],
      partitions: Int,
      dirUri: String,
      conf: Configuration
  ): Unit = {
    val key = if (spec.vertex) "nodeId" else "edgeId"
    val header = spec.header
    val vertex = spec.vertex
    spark.read
      .parquet(parquetDirs*)
      .repartition(partitions, col(key))
      .sortWithinPartitions(key)
      .rdd
      .mapPartitions(it => Iterator(line(header)) ++ it.map(r => line(cells(r, header, vertex))))
      .saveAsTextFile(dirUri)
    val f = Files.fs(dirUri, conf)
    Files
      .fileNames(dirUri, conf)
      .filter(n => n.startsWith("part-") && !n.endsWith(".csv"))
      .foreach { n =>
        val dir = Files.path(dirUri)
        if (
          !f.rename(
            new org.apache.hadoop.fs.Path(dir, n),
            new org.apache.hadoop.fs.Path(dir, n + ".csv")
          )
        )
          throw new IllegalStateException(s"could not rename $dirUri$n")
      }
  }

  /**
   * Data rows of an RFC 4180 CSV stream with one header row: line feeds outside quoted fields, plus
   * one for a last row without a line end, minus the header.
   */
  def csvRecords(in: InputStream): Long = csvMeasure(in)._3

  /**
   * One pass over a CSV stream (review R-S5 finding 9): the hex SHA-256, the byte count and the
   * data rows (as [[csvRecords]]). Read in 64 KiB chunks; only the digest and three scalars are
   * kept.
   */
  def csvMeasure(in: InputStream): (String, Long, Long) = {
    val md = java.security.MessageDigest.getInstance("SHA-256")
    val buf = new Array[Byte](65536)
    var bytes = 0L
    var lines = 0L
    var quoted = false
    var last = -1
    var n = in.read(buf)
    while (n >= 0) {
      if (n > 0) {
        md.update(buf, 0, n)
        bytes += n
        var i = 0
        while (i < n) {
          val b = buf(i) & 0xff
          if (b == '"') quoted = !quoted
          else if (b == '\n' && !quoted) lines += 1
          last = b
          i += 1
        }
      }
      n = in.read(buf)
    }
    val total = if (last >= 0 && last != '\n') lines + 1 else lines
    (md.digest().map(b => f"${b & 0xff}%02x").mkString, bytes, math.max(0L, total - 1))
  }

  /** Rows per Parquet file of one folder (file name -> rows; bounded by the folder's files). */
  def parquetRecords(spark: SparkSession, dirUri: String): Map[String, Long] =
    spark.read
      .parquet(dirUri)
      .groupBy(input_file_name().as("f"))
      .count()
      .collect()
      .map(r => r.getString(0).split('/').last -> r.getLong(1))
      .toMap

  /**
   * A listed file: published URI, staged URI, records, and (for CSV files, measured in the same
   * pass as the records) its SHA-256 and size.
   */
  final case class Listed(
      published: String,
      staged: String,
      records: Long,
      measured: Option[(String, Long)] = None
  )

  /** The data files of one staged folder whose names end in `suffix`, with their records. */
  def listed(
      publishedDir: String,
      stagedDir: String,
      suffix: String,
      records: String => Long,
      conf: Configuration
  ): Vector[Listed] =
    Files
      .listRecursive(stagedDir, conf)
      .filter(p => p.endsWith(suffix) && !p.split('/').last.startsWith("."))
      .map(p => Listed(publishedDir + p, stagedDir + p, records(p)))

  /** A core `LoadManifest` over `files` (measured on their staged copies). */
  def manifest(
      ctx: RunContext,
      target: LoadTarget,
      format: String,
      files: Vector[Listed],
      schemaVersions: Map[String, Int],
      sourceIds: Vector[String],
      conf: Configuration
  ): LoadManifest = {
    val measured = files.sortBy(_.published).map { l =>
      l.measured match {
        case Some((sha, bytes)) => LoadFile(l.published, sha, bytes, l.records)
        case None =>
          val i = l.staged.lastIndexOf('/')
          val m = Files.measure(l.staged.take(i + 1), l.staged.drop(i + 1), conf)
          LoadFile(l.published, m.sha256, m.bytes, l.records)
      }
    }
    LoadManifest(
      target = target,
      schemaVersion = SchemaVersions.Current,
      format = format,
      runId = ctx.runId,
      files = measured,
      schemaVersions = schemaVersions,
      policyVersion = ctx.policyVersion,
      provenance = ctx.provenance(sourceIds, Vector(ctx.erSnapshot, ctx.hadoopSnapshot))
    )
  }

  /** The graph type of a target's manifest folder. */
  def manifestType(t: LoadTarget): String =
    t.wire.toLowerCase(java.util.Locale.ROOT).replace('_', '-')

  val ManifestFile: String = "load-manifest.json"

  /**
   * The `schemaVersions` key of the max-team-works table in the `S3` manifest: a spark-owned schema
   * (`CollaborationMetricsJob.MaxTeamWorksSchema`), not a core record type, so it carries the
   * `spark:` prefix.
   */
  val MaxTeamWorksSchemaName: String = "spark:MaxTeamWorks"

  /** The family given to tables inside the run folder (never a `GraphLayout` family). */
  val RunFamily: String = "run"

  /** Manifest formats (spark-owned tokens). */
  val NeptuneFormat: String = "neptune-gremlin-csv"
  val ParquetFormat: String = "parquet"

  /**
   * The result of job 11: the published folders it created (relative to the graph base, for
   * publication) and its counters.
   */
  final case class ExportOutput(
      dirs: Vector[String],
      manifests: Vector[LoadManifest],
      counters: Map[String, Long]
  )

  /**
   * Runs job 11 over the staged tables. `dirOf(family, type, window)` renders a published folder;
   * `stage` maps a published URI to its staged URI; `textDirs` are the published `summary-text`
   * folders (the text copies of job 10). `runTables` are the permanent spark-owned Parquet tables
   * inside the run folder (`intermediate/max-team-works`, the target of `maxTeamWorksRef`, ruling
   * O8; review R-S5 finding 4): listed in the `S3` manifest only, under their spark-owned schema
   * name ([[MaxTeamWorksSchemaName]]).
   */
  def run(
      spark: SparkSession,
      ctx: RunContext,
      tables: Vector[WrittenTable],
      textDirs: Vector[String],
      dirOf: (String, String, String) => String,
      stage: String => String,
      partitions: Int,
      sourceIds: Vector[String],
      conf: Configuration,
      runTables: Vector[WrittenTable] = Vector.empty
  ): Either[Vector[String], ExportOutput] = {
    val c = scala.collection.mutable.LinkedHashMap.empty[String, Long]
    // ---- Neptune CSV.
    val exportDir =
      dirOf(GraphLayout.Families.Exports, GraphLayout.Types.NeptuneCsv, TimeWindow.AllLabel)
    val csvFiles = Specs.flatMap { s =>
      val sources = tables.filter(t => t.family == s.family && t.tpe == s.tpe).map(_.stagedDir)
      if (sources.isEmpty) Vector.empty
      else {
        val pub = s"$exportDir${s.name}/"
        writeCsv(spark, s, sources, partitions, stage(pub), conf)
        // One streamed read per CSV file: hash, size and rows together (R-S5 finding 9).
        val files = listed(pub, stage(pub), ".csv", _ => 0L, conf).map { l =>
          val in = Files.fs(l.staged, conf).open(Files.path(l.staged))
          try {
            val (sha, bytes, records) = csvMeasure(in)
            l.copy(records = records, measured = Some(sha -> bytes))
          } finally in.close()
        }
        c(s"export.neptune.${s.name}.records") = files.map(_.records).sum
        files
      }
    }
    // ---- Parquet record counts (one Spark job per table, bounded by its files).
    val parquet: Vector[(WrittenTable, Vector[Listed])] = (tables ++ runTables).map { t =>
      val counts = parquetRecords(spark, t.stagedDir)
      t -> listed(
        t.publishedDir,
        t.stagedDir,
        ".parquet",
        p => counts.getOrElse(p.split('/').last, 0L),
        conf
      )
    }
    def versions(ts: Seq[WrittenTable]): Map[String, Int] =
      ts.map(t => t.recordType -> t.schemaVersion).toMap
    val texts = textDirs.flatMap(d => listed(d, stage(d), ".txt", _ => 1L, conf))
    val summaries = parquet.filter(_._1.family == GraphLayout.Families.SemanticSummaries)
    val metrics = parquet.filter(x =>
      x._1.family == GraphLayout.Families.Metrics && x._1.tpe == GraphLayout.Types.ResearcherCollaboration
    )
    val graphTables =
      tables.filter(t => Specs.exists(s => s.family == t.family && s.tpe == t.tpe))
    val manifests = Vector(
      manifest(
        ctx,
        LoadTarget.Neptune,
        NeptuneFormat,
        csvFiles,
        versions(graphTables),
        sourceIds,
        conf
      ),
      manifest(
        ctx,
        LoadTarget.DynamoDb,
        ParquetFormat,
        metrics.flatMap(_._2),
        versions(metrics.map(_._1)),
        sourceIds,
        conf
      ),
      manifest(
        ctx,
        LoadTarget.S3Vectors,
        ParquetFormat,
        summaries.flatMap(_._2) ++ texts,
        versions(summaries.map(_._1)),
        sourceIds,
        conf
      ),
      manifest(
        ctx,
        LoadTarget.S3,
        ParquetFormat,
        parquet.flatMap(_._2),
        versions(tables ++ runTables),
        sourceIds,
        conf
      )
    )
    val errors = manifests.flatMap(m =>
      Validation.errors(m).map(e => s"load manifest ${m.target.wire} is invalid: $e")
    )
    if (errors.nonEmpty) return Left(errors)
    val manifestDirs = manifests.map { m =>
      val d = dirOf(GraphLayout.Families.LoadManifests, manifestType(m.target), TimeWindow.AllLabel)
      Files.writeText(stage(d) + ManifestFile, Json.canonicalLine(m) + "\n", conf)
      c(s"export.manifest.${m.target.wire}.files") = m.files.size.toLong
      c(s"export.manifest.${m.target.wire}.records") = m.files.map(_.records).sum
      d
    }
    Right(ExportOutput(exportDir +: manifestDirs, manifests, c.toMap))
  }

  /** The core record type and schema version of a table of the graph layout. */
  def recordTypeOf(family: String, tpe: String): (String, Int) =
    (family, tpe) match {
      case ("nodes", _) => ("GraphNode", 1)
      case ("edges", CoauthorshipJob.CoauthorEdgeType) => ("CoauthorEdge", 1)
      case ("edges", CoauthorshipJob.CandidatesType) => ("CoauthorPairCandidate", 1)
      case ("edges", _) => ("GraphEdge", 1)
      case ("metrics", GraphLayout.Types.ResearcherCollaboration) => ("ResearcherMetricsV2", 2)
      case ("metrics", GraphLayout.Types.Components) => ("ComponentMembership", 1)
      case ("metrics", GraphLayout.Types.ComponentSummary) => ("ComponentSummary", 1)
      case ("metrics", GraphLayout.Types.Communities) => ("CommunityMembership", 1)
      case ("metrics", GraphLayout.Types.CrossCommunityEdges) => ("CrossCommunityEdge", 1)
      case ("metrics", GraphLayout.Types.Bridges) => ("BridgeMetric", 1)
      case ("metrics", GraphLayout.Types.Kcore) => ("Coreness", 1)
      case ("metrics", GraphLayout.Types.PathLength) => ("PathLengthEstimate", 1)
      case ("metrics", GraphLayout.Types.Temporal) => ("TemporalChange", 1)
      case ("metrics", GraphLayout.Types.TemporalMembership) => ("TemporalMembershipChange", 1)
      case ("path-evidence", _) => ("PathEvidence", 1)
      case ("semantic-summaries", _) => ("SemanticSummary", 1)
      case ("integrity-violations", _) => ("IntegrityViolation", 1)
      case _ => throw new IllegalArgumentException(s"no record type for $family/$tpe")
    }
}
