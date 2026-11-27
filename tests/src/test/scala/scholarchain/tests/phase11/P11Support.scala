package scholarchain.tests.phase11

import java.io.ByteArrayOutputStream
import java.net.{InetSocketAddress, Socket}
import java.nio.charset.StandardCharsets

import scholarchain.core.ids.{IdEncoding, Namespace, Pairs, RunIdGenerator, RunIds, StableIds}
import scholarchain.core.model.*
import scholarchain.er.decision.{DecisionContext, ExactDecisions}
import scholarchain.er.input.{Bibliography, CuratedIndex}
import scholarchain.er.scoring.ScoringPolicy
import scholarchain.tests.services.ApiHarness

/**
 * Work order T11-1 (Phase 11): shared helpers of the `scholarchain.tests.phase11` suites. Every
 * record here is synthetic; no real person or work is named. Nothing here touches AWS or the
 * network beyond 127.0.0.1.
 */
object P11 {

  def right[A](e: Either[String, A]): A = e.fold(m => throw new AssertionError(m), identity)

  /** Line feed and carriage return, built from code points (no escape sequence in the source). */
  val LF: String = 10.toChar.toString
  val CR: String = 13.toChar.toString
  val CRLF: String = CR + LF

  /** A string from code points (an independent spelling of a fixture value). */
  def fromCodePoints(cps: Int*): String = {
    val b = new java.lang.StringBuilder
    cps.foreach(b.appendCodePoint)
    b.toString
  }

  /** True for a C0 or C1 control, a format character (bidi, zero-width, BOM) or U+2028/2029. */
  def isControlLike(cp: Int): Boolean =
    Character.isISOControl(cp) || {
      val t = Character.getType(cp)
      t == Character.FORMAT || t == Character.LINE_SEPARATOR || t == Character.PARAGRAPH_SEPARATOR
    }

  def controlCodePoints(s: String): Vector[String] =
    s.codePoints().toArray.toVector.filter(isControlLike).map(cp => f"U+$cp%04X")
}

/**
 * Synthetic entity-resolution inputs, built only from public `core` and `entity-resolution` APIs
 * (the module-local fixtures are not on this project's classpath). Three DBLP papers, each with one
 * author named "Wei Wang" and no identifier (review R-P11-1C MAJOR-1).
 */
object P11Er {
  import P11.right

  val HadoopRun: String = RunIdGenerator.seeded(7L).nextRunId()
  val ErRun: String = RunIdGenerator.seeded(11L).nextRunId()
  val DecidedAt: String = "2026-11-15T12:00:00Z"
  val DblpSnapshot: String = "2026-10-01"
  val FeatureSet: String = "hadoop-preliminary-features-v1"
  val Ctx: DecisionContext = DecisionContext(ErRun, DecidedAt)
  val Policy: String = ScoringPolicy.V1.version

  final case class Paper(work: WorkRecord, team: MentionTeam) {
    def sw: String = team.sourceWorkId
    def mention(position: Int): String = work.authors(position - 1).mentionId
  }

  private def sourceProvenance(key: String): Provenance =
    Provenance(
      sourceType = SourceType.Dblp,
      snapshot = DblpSnapshot,
      sourceRecordIds = Vector(key),
      runId = HadoopRun,
      schemaVersion = 1,
      upstreamSnapshots = Vector.empty,
      policyVersion = None
    )

  private def derivedProvenance(sw: String): Provenance =
    Provenance(
      sourceType = SourceType.ScholarChain,
      snapshot = right(RunIds.snapshotLabel(HadoopRun)),
      sourceRecordIds = Vector(sw),
      runId = HadoopRun,
      schemaVersion = 1,
      upstreamSnapshots = Vector(SnapshotRef(SourceType.Dblp, DblpSnapshot)),
      policyVersion = None
    )

  def paper(key: String, names: Vector[String], title: String, year: Int): Paper = {
    val workId = right(StableIds.work(Namespace.Dblp, key))
    val sw = right(StableIds.sourceWork(SourceType.Dblp, key))
    val mentions = names.zipWithIndex.map { (n, i) =>
      AuthorMention(
        mentionId = right(StableIds.authorMention(SourceType.Dblp, key, i + 1)),
        schemaVersion = 1,
        workId = workId,
        position = i + 1,
        rawName = n,
        normalizedName = n.toLowerCase(java.util.Locale.ROOT),
        orcid = None,
        sourceAuthorIds = Vector.empty,
        institutionIds = Vector.empty,
        provenance = sourceProvenance(key)
      )
    }
    val work = WorkRecord(
      workId = workId,
      schemaVersion = 1,
      source = SourceType.Dblp,
      sourceRecordId = key,
      title = title,
      normalizedTitle = title.toLowerCase(java.util.Locale.ROOT),
      year = Some(year),
      venueId = None,
      doi = None,
      arxivId = None,
      authors = mentions,
      abstractTextRef = None,
      provenance = sourceProvenance(key)
    )
    val team = MentionTeam(
      sourceWorkId = sw,
      schemaVersion = 1,
      source = SourceType.Dblp,
      sourceRecordId = key,
      workId = workId,
      year = Some(year),
      mentionIds = mentions.map(_.mentionId),
      authorCount = mentions.size,
      provenance = derivedProvenance(sw)
    )
    Paper(work, team)
  }

  def candidate(x: String, y: String): MatchCandidate = {
    val kind = MatchCandidateKind.MentionMention
    val (l, r) = right(Pairs.canonical(x, y))
    MatchCandidate(
      candidateId = right(StableIds.matchCandidate(kind, l, r, FeatureSet)),
      schemaVersion = 1,
      candidateKind = kind,
      leftId = l,
      rightId = r,
      blockKeys = Vector("name-surname-initial-v1:wang w"),
      features = Map("sameSource" -> 1.0, "blockKeyCount" -> 1.0),
      featureSetVersion = FeatureSet,
      provenance = Provenance(
        sourceType = SourceType.ScholarChain,
        snapshot = right(RunIds.snapshotLabel(HadoopRun)),
        sourceRecordIds = IdEncoding.sortedDistinct(Vector(l, r)),
        runId = HadoopRun,
        schemaVersion = 1,
        upstreamSnapshots = Vector(SnapshotRef(SourceType.Dblp, DblpSnapshot)),
        policyVersion = None
      )
    )
  }

  def index(papers: Seq[Paper], candidates: Seq[MatchCandidate]): CuratedIndex = {
    val works = papers.map(_.work).toVector
    CuratedIndex.build(
      candidates.toVector,
      works.flatMap(_.authors),
      works,
      Vector.empty,
      Vector.empty,
      bibliography = Bibliography.build(
        Vector.empty,
        works,
        papers.map(_.team).toVector,
        Vector.empty,
        Vector.empty,
        Vector.empty,
        Vector.empty,
        Vector.empty
      )
    )
  }

  /** A validated decision on the probabilistic path (built by the module's shared builder). */
  def decision(
      c: MatchCandidate,
      outcome: MatchOutcome,
      codes: Vector[String],
      confidence: Double
  ): MatchDecision =
    right(
      ExactDecisions.buildRecord(
        c,
        ExactDecisions.DecisionSpec(
          outcome,
          Map.empty,
          Vector("path:probabilistic"),
          codes,
          confidence,
          Policy,
          Vector.empty
        ),
        Ctx
      )
    )
}

/**
 * A raw HTTP/1.1 client over a plain socket to 127.0.0.1 (local only). Unlike the JDK client it
 * sends header values exactly as given, including an empty or blank value (review R-P11-1B
 * MINOR-1). One request per connection (`Connection: close`).
 */
object RawHttp {
  import P11.CRLF

  final case class Reply(status: Int, headers: Map[String, String], body: String) {
    def json: ujson.Value = scala.util.Try(ujson.read(body)).getOrElse(ujson.Null)
    def code: String = json.objOpt.flatMap(_.get("error")).flatMap(_.strOpt).getOrElse("")
  }

  def send(
      port: Int,
      method: String,
      path: String,
      headerLines: Vector[String],
      body: String
  ): Reply = {
    val payload = body.getBytes(StandardCharsets.UTF_8)
    val head = (Vector(s"$method $path HTTP/1.1", "Host: 127.0.0.1") ++ headerLines ++ Vector(
      s"Content-Length: ${payload.length}",
      "Connection: close"
    )).mkString(CRLF) + CRLF + CRLF
    val s = new Socket()
    try {
      s.connect(new InetSocketAddress("127.0.0.1", port), 10000)
      s.setSoTimeout(60000)
      val out = s.getOutputStream
      // Header bytes as ISO-8859-1 (one byte per char), so a test controls every octet.
      out.write(head.getBytes(StandardCharsets.ISO_8859_1))
      out.write(payload)
      out.flush()
      val in = s.getInputStream
      val buf = new ByteArrayOutputStream
      val chunk = new Array[Byte](8192)
      var n = in.read(chunk)
      while (n >= 0) { buf.write(chunk, 0, n); n = in.read(chunk) }
      parse(buf.toByteArray)
    } finally s.close()
  }

  private def parse(bytes: Array[Byte]): Reply = {
    val text = new String(bytes, StandardCharsets.ISO_8859_1)
    val sep = text.indexOf(CRLF + CRLF)
    require(sep > 0, s"no header terminator in a reply of ${bytes.length} bytes")
    val lines = text.substring(0, sep).split(CRLF).toVector
    val status = lines.head.split(" ")(1).toInt
    val headers = lines.tail.flatMap { l =>
      val i = l.indexOf(':')
      Option.when(i > 0)(
        l.substring(0, i).trim.toLowerCase(java.util.Locale.ROOT) -> l.substring(i + 1).trim
      )
    }.toMap
    val rawBody = bytes.drop(sep + 4)
    val body =
      if (headers.get("transfer-encoding").exists(_.equalsIgnoreCase("chunked"))) dechunk(rawBody)
      else rawBody
    Reply(status, headers, new String(body, StandardCharsets.UTF_8))
  }

  private def dechunk(b: Array[Byte]): Array[Byte] = {
    val out = new ByteArrayOutputStream
    val s = new String(b, StandardCharsets.ISO_8859_1)
    var i = 0
    var done = false
    while (!done) {
      val e = s.indexOf(CRLF, i)
      val size = Integer.parseInt(s.substring(i, e).split(";")(0).trim, 16)
      if (size == 0) done = true
      else {
        out.write(b, e + 2, size)
        i = e + 2 + size + 2
      }
    }
    out.toByteArray
  }

  /** `POST /v1/query` with the harness's all-scopes key and the given extra header lines. */
  def query(h: ApiHarness, json: String, extra: Vector[String]): Reply =
    send(
      h.server.port,
      "POST",
      "/v1/query",
      Vector(s"Authorization: Bearer ${h.keys.all}", "Content-Type: application/json") ++ extra,
      json
    )
}
