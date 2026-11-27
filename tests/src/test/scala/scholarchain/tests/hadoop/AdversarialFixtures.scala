package scholarchain.tests.hadoop

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.time.Instant

import scholarchain.core.model.SourceType
import scholarchain.hadoop.pipeline.{HadoopPipeline, PipelineInput, PipelineResult}

/** What the documented policies must do with one synthetic input record. */
enum Outcome {
  case Accept
  case Reject(code: String)

  /** An identical extra copy of an accepted record in the same snapshot (merged). */
  case DupCopy
}

/** One synthetic input record: its key (empty when it has none), snapshot, and expected outcome. */
final case class Rec(key: String, snapshot: String, outcome: Outcome, text: String)

/**
 * Synthetic adversarial inputs (work order TE1) and the shared local-runner pipeline runs over
 * them. All inputs are built here as strings and written under a temporary directory; nothing is
 * added to `datasets/`. Every record and person name is synthetic.
 *
 * Runs (each one `HadoopPipeline.run`, the public entry point):
 *   - [[runA]]: every input, `refine-then-chunk-v1` (the default policy), max-block-size 10,
 *     oversize-team threshold 10, input splits capped at 1 KiB, record byte limit 4 KiB;
 *   - [[runA2]]: the same inputs, configuration and run ID into another root (determinism);
 *   - [[runC]], [[runC2]]: the common-name file alone under `chunk-sorted-v1`, run twice.
 */
object AdversarialFixtures {
  import Outcome.*

  val SnapA = "synthetic-te1-a"
  val SnapB = "synthetic-te1-b"
  val MaxBlock = 10
  val TeamThreshold = 10
  val SplitMax = 1024L
  val MaxRecordBytes = 4096
  val GiantSize = 40
  val CommonCount = 25
  val CommonName = "Common Placeholder"
  val SharedOrcid = "0000-0000-0001-1042"
  val StartedAt: Instant = Instant.parse("2026-11-15T00:00:00Z")

  private val K = "journals/te1/"

  def key(k: String): String = K + k

  /**
   * One DBLP record. `authors` are (name, optional orcid attribute); names and the title are
   * inserted as given, unescaped, so a fixture can carry entity references and markup on purpose.
   */
  def dblp(
      k: Option[String],
      authors: Seq[(String, Option[String])],
      title: Option[String],
      year: Option[String],
      kind: String = "article",
      extra: String = ""
  ): String = {
    val keyAttr = k.map(x => s""" key="$x"""").getOrElse("")
    val as = authors.map { (n, o) =>
      val oa = o.map(x => s""" orcid="$x"""").getOrElse("")
      s"<author$oa>$n</author>\n"
    }.mkString
    val t = title.map(x => s"<title>$x</title>\n").getOrElse("")
    val y = year.map(x => s"<year>$x</year>\n").getOrElse("")
    s"""<$kind mdate="2026-11-01"$keyAttr>
       |$as$t$y$extra</$kind>
       |""".stripMargin
  }

  private def a(n: String): (String, Option[String]) = n -> None

  /** Accepted filler records with names and title words unique to each record. */
  private def filler(i: Int): Rec = {
    val k = key(f"Filler$i%02d")
    Rec(
      k,
      SnapA,
      Accept,
      dblp(
        Some(k),
        Seq(a(f"Fillone Fq$i%02dalpha"), a(f"Filltwo Fq$i%02dbeta")),
        Some(f"Fqx$i%02dzz Fqy$i%02dww Record"),
        Some("2019")
      )
    )
  }

  val NfcName = "José Müller"
  val NfdName = "José Müller"
  val CombiningName = "Zöẹ́ Marks-Person"
  val SupplementaryName = "𝒜lice Supplementary-𠀀Han"
  // Invisible and bidirectional controls are written as escapes (AG-05; review R-P11-1A F1, F5),
  // so that the source reads as the compiler sees it; the runtime strings are unchanged
  // (pinned code point by code point in scholarchain.tests.phase11.P11SourceHygieneSuite).
  val ZeroWidthName = "Ali\u200Bce Zero\u200DWidth"
  val BidiName = "\u202EBidi\u202C Override-Name"
  val MixedName = "Алексей Smith-Ηλίας"

  /** Titles of the UniZero and UniBidi fixtures (escapes, AG-05). */
  val UniZeroTitle = "Zero\u200BWidth Title Words"
  val UniBidiTitle = "Bidi \u202Econtrol\u202C Title"

  /** The byte order mark that starts the BOM and CRLF fixture file (escape, R-P11-1A F5). */
  val Bom = "\uFEFF"

  def giantAuthors: Seq[(String, Option[String])] =
    (1 to GiantSize).map(i => a(f"Giant Member-G$i%02d"))

  /**
   * Records of the main DBLP file (snapshot A) other than the fillers and the common-name works.
   */
  def specials: Vector[Rec] = {
    def acc(
        k: String,
        authors: Seq[(String, Option[String])],
        title: String,
        year: Option[String]
    ): Rec = Rec(key(k), SnapA, Accept, dblp(Some(key(k)), authors, Some(title), year))
    def rej(code: String, k: String, text: String): Rec = Rec(k, SnapA, Reject(code), text)
    val dup1 =
      dblp(Some(key("Dup1")), Seq(a("Dupe Person-One")), Some("Duplicate Equal Copy"), Some("2020"))
    Vector(
      // structure
      acc(
        "Nested",
        Seq(a("Nested Person")),
        "Outer <i>Inner <sub>Deep</sub></i> Title",
        Some("2020")
      ).copy(text =
        dblp(
          Some(key("Nested")),
          Seq(a("Nested Person")),
          Some("Outer <i>Inner <sub>Deep</sub></i> Title"),
          Some("2020"),
          extra =
            "<te1unknown attr=\"x\"><inner>ignored <deeper>text</deeper></inner></te1unknown>\n"
        )
      ),
      acc("CdataTitle", Seq(a("Cdata Person")), "<![CDATA[Alpha & Beta]]> Gamma", Some("2020")),
      acc(
        "CommentTitle",
        Seq(a("Comment Person")),
        "Visible<!-- secret words --> Words<?te1pi hidden?> Here",
        Some("2020")
      ),
      acc("Entity", Seq(a("Ren&eacute; Entity-Person")), "Entity &amp; Title", Some("2020")),
      Rec(key("Dup1"), SnapA, Accept, dup1),
      // missing fields that keep the record
      acc("NoAuthors", Seq.empty, "Synthetic Work Without Authors", Some("2020")),
      acc("NoYear", Seq(a("Undated Person")), "Synthetic Undated Work", None),
      // teams of 1, 2, 3 and the giant team
      acc("Team1", Seq(a("Solo Tone-Person")), "Team Of One Paper", Some("2021")),
      acc(
        "Team2",
        Seq(a("Duo Tone-First"), a("Duo Tone-Second")),
        "Team Of Two Paper",
        Some("2021")
      ),
      acc(
        "Team3",
        Seq(a("Trio Tone-First"), a("Trio Tone-Second"), a("Trio Tone-Third")),
        "Team Of Three Paper",
        Some("2021")
      ),
      acc("Giant", giantAuthors, "A Giant Team Synthetic Paper", Some("2023")),
      // Unicode
      acc("UniNfc", Seq(a(NfcName)), "Unicode Composed Name Paper", Some("2022")),
      acc("UniNfd", Seq(a(NfdName)), "Unicode Decomposed Name Paper", Some("2022")),
      acc("UniCombining", Seq(a(CombiningName)), "Stacked Combining Marks Café", Some("2022")),
      acc("UniSupp", Seq(a(SupplementaryName)), "Supplementary 𝒜lpha Plane", Some("2022")),
      acc("UniZero", Seq(a(ZeroWidthName)), UniZeroTitle, Some("2022")),
      acc("UniBidi", Seq(a(BidiName)), UniBidiTitle, Some("2022")),
      acc("UniMixed", Seq(a(MixedName)), "Смешанные Scripts Ελληνικά Title", Some("2022")),
      // same ORCID iD across records, and twice in one record
      acc(
        "Orcid1",
        Seq(a("Orcid Holder-One") match { case (n, _) => n -> Some(SharedOrcid) }),
        "Orcid Shared One",
        Some("2020")
      ),
      acc("Orcid2", Seq("Orcid Holder-Two" -> Some(SharedOrcid)), "Orcid Shared Two", Some("2020")),
      acc(
        "Orcid3",
        Seq("Orcid Twice-First" -> Some(SharedOrcid), "Orcid Twice-Second" -> Some(SharedOrcid)),
        "Orcid Repeated In One Work",
        Some("2020")
      ),
      acc("SnapSame", Seq(a("Snapshot Same-Person")), "Snapshot Agreeing Copy", Some("2020")),
      // rejects
      rej(
        "MALFORMED_YEAR",
        key("FullWidthYear"),
        dblp(
          Some(key("FullWidthYear")),
          Seq(a("Wide Year-Person")),
          Some("Full Width Year"),
          Some("２０２０")
        )
      ),
      rej(
        "MALFORMED_KEY",
        "journals/te1/Ｆull１",
        dblp(
          Some("journals/te1/Ｆull１"),
          Seq(a("Wide Key-Person")),
          Some("Full Width Key"),
          Some("2020")
        )
      ),
      rej(
        "UNDEFINED_ENTITY",
        key("BogusEntity"),
        dblp(
          Some(key("BogusEntity")),
          Seq(a("Bogus &te1bogus; Person")),
          Some("Bogus Entity"),
          Some("2020")
        )
      ),
      rej(
        "MISSING_TITLE",
        key("NoTitle"),
        dblp(Some(key("NoTitle")), Seq(a("Untitled Person")), None, Some("2020"))
      ),
      rej(
        "MISSING_TITLE",
        key("EmptyTitleMarkup"),
        dblp(Some(key("EmptyTitleMarkup")), Seq(a("Markup Person")), Some("<i></i>"), Some("2020"))
      ),
      rej(
        "MISSING_KEY",
        "",
        dblp(None, Seq(a("Keyless Person")), Some("No Key Work"), Some("2020"))
      ),
      rej(
        "EMPTY_AUTHOR",
        key("EmptyAuthor"),
        dblp(Some(key("EmptyAuthor")), Seq(a("  ")), Some("Empty Author Work"), Some("2020"))
      ),
      rej(
        "XML_PARSE_ERROR",
        key("ParseErr"),
        dblp(
          Some(key("ParseErr")),
          Seq(a("Parse Person")),
          Some("Bad <b>nest</title></b><title>x"),
          Some("2020")
        )
      ),
      rej(
        "UNSUPPORTED_RECORD_TYPE",
        "homepages/te1/1",
        dblp(Some("homepages/te1/1"), Seq(a("Www Person")), Some("Home Page"), None, kind = "www")
      ),
      rej(
        "UNCLOSED_RECORD",
        key("Unclosed"),
        s"""<article mdate="2026-11-01" key="${key("Unclosed")}">
           |<author>Unclosed Person</author>
           |<title>Unclosed Title</title>
           |""".stripMargin
      ),
      rej(
        "OVERSIZE_RECORD",
        key("Oversize"),
        dblp(
          Some(key("Oversize")),
          Seq(a("Oversize Person")),
          Some("Oversize " + ("padding " * 700)),
          Some("2020")
        )
      ),
      rej(
        "DUPLICATE_KEY_CONFLICT",
        key("Dup2"),
        dblp(
          Some(key("Dup2")),
          Seq(a("Conflict Person")),
          Some("Conflict Version One"),
          Some("2020")
        )
      ),
      rej(
        "SNAPSHOT_CONFLICT",
        key("Snap1"),
        dblp(
          Some(key("Snap1")),
          Seq(a("Snapshot Conflict-Person")),
          Some("Snapshot Conflict"),
          Some("2020")
        )
      ),
      // late copies, far from the first ones (other splits)
      Rec(key("Dup1"), SnapA, DupCopy, dup1),
      rej(
        "DUPLICATE_KEY_CONFLICT",
        key("Dup2"),
        dblp(
          Some(key("Dup2")),
          Seq(a("Conflict Person")),
          Some("Conflict Version Two"),
          Some("2020")
        )
      )
    )
  }

  /** The common-name works: one author named [[CommonName]] plus a unique coauthor each. */
  def commons(snapshot: String): Vector[Rec] = (0 until CommonCount).toVector.map { i =>
    val k = key(f"Common$i%02d")
    Rec(
      k,
      snapshot,
      Accept,
      dblp(
        Some(k),
        Seq(a(CommonName), a(f"Coauthor Cq$i%02dmate")),
        Some(f"Common Placeholder Topic Cz$i%02dqq"),
        Some(s"${2000 + i % 5}")
      )
    )
  }

  private def interleave(xs: Vector[Rec], ys: Vector[Rec]): Vector[Rec] = {
    val n = math.max(xs.size, ys.size)
    (0 until n).toVector.flatMap(i => xs.lift(i).toVector ++ ys.lift(i).toVector)
  }

  val Header = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE dblp SYSTEM \"dblp.dtd\">\n" +
    "<!-- SYNTHETIC: test-engineer TE1 adversarial fixture; no real person, record or work. -->\n" +
    "<dblp>\n"

  /** Records of the main DBLP file in file order. */
  lazy val mainRecords: Vector[Rec] =
    interleave((0 until 30).toVector.map(filler), specials ++ commons(SnapA))

  /** The truncated DBLP file: one good record, then a record cut off at end of input. */
  lazy val truncatedRecords: Vector[Rec] = Vector(
    Rec(
      key("TruncOk"),
      SnapA,
      Accept,
      dblp(
        Some(key("TruncOk")),
        Seq(a("Before Truncation-Person")),
        Some("Before The Cut"),
        Some("2020")
      )
    ),
    Rec(
      key("Trunc"),
      SnapA,
      Reject("UNCLOSED_RECORD"),
      s"""<article mdate="2026-11-01" key="${key("Trunc")}">
         |<author>Cut Off-Person</author>
         |<title>Never fin""".stripMargin
    )
  )

  /** The BOM and CRLF DBLP file (snapshot B). */
  lazy val bomRecords: Vector[Rec] = Vector(
    Rec(
      key("BomCrlf"),
      SnapB,
      Accept,
      dblp(
        Some(key("BomCrlf")),
        Seq(a("Ünïcode Crlf-Person")),
        Some("Title Across\nTwo Lines"),
        Some("2020")
      )
    ),
    Rec(
      key("SnapSame"),
      SnapB,
      Accept,
      dblp(
        Some(key("SnapSame")),
        Seq(a("Snapshot Same-Person")),
        Some("Snapshot Agreeing Copy"),
        Some("2020")
      )
    ),
    Rec(
      key("Snap1"),
      SnapB,
      Reject("SNAPSHOT_CONFLICT"),
      dblp(
        Some(key("Snap1")),
        Seq(a("Snapshot Conflict-Person")),
        Some("Snapshot Conflict"),
        Some("2021")
      )
    )
  )

  def allDblp: Vector[Rec] = mainRecords ++ truncatedRecords ++ bomRecords

  // ---- OpenAlex and Crossref JSON Lines ----

  private def oaAuthor(name: String, aid: String, orcid: Option[String]): String = {
    val o = orcid.map(x => s"\"https://orcid.org/$x\"").getOrElse("null")
    s"""{"author":{"display_name":"$name","id":"https://openalex.org/$aid","orcid":$o},"institutions":[],"raw_author_name":"$name"}"""
  }

  def oa(
      id: Option[String],
      title: Option[String],
      year: String,
      authors: String,
      tpe: Option[String] = Some("\"article\"")
  ): String = {
    val fields = Vector(
      id.map(x => s""""id":"https://openalex.org/$x""""),
      title.map(t => s""""title":"$t""""),
      Some(s""""publication_year":$year"""),
      tpe.map(t => s""""type":$t"""),
      Some(s""""authorships":$authors""")
    ).flatten
    fields.mkString("{", ",", "}")
  }

  private def one(name: String, aid: String, orcid: Option[String] = None): String =
    s"[${oaAuthor(name, aid, orcid)}]"

  val OaW1 = "W77770000000001"
  val OaW2 = "W77770000000002"
  val OaW3 = "W77770000000003"
  val OaW4 = "W77770000000004"

  private val oaW2Line =
    oa(
      Some(OaW2),
      Some("OpenAlex Duplicate Equal"),
      "2020",
      one("Oa Dupe-Person", "A77770000000002")
    )

  /** OpenAlex file 1 (snapshot A). Keys are the bare W IDs. */
  lazy val oaFile1: Vector[Rec] = Vector(
    Rec(
      OaW1,
      SnapA,
      Accept,
      oa(
        Some(OaW1),
        Some("OpenAlex Orcid Holder Work"),
        "2020",
        one("Oa Orcid-Person", "A77770000000001", Some(SharedOrcid))
      )
    ),
    Rec(OaW2, SnapA, Accept, oaW2Line),
    Rec(
      "",
      SnapA,
      Reject("MISSING_KEY"),
      oa(None, Some("No Id"), "2020", one("Oa A", "A77770000000010"))
    ),
    Rec(
      "X12345",
      SnapA,
      Reject("MALFORMED_KEY"),
      oa(Some("X12345"), Some("Bad Id"), "2020", one("Oa B", "A77770000000011"))
    ),
    Rec(
      "W77770000000020",
      SnapA,
      Reject("MISSING_TITLE"),
      oa(Some("W77770000000020"), None, "2020", one("Oa C", "A77770000000012"))
    ),
    Rec(
      "W77770000000021",
      SnapA,
      Reject("MALFORMED_AUTHORS"),
      oa(Some("W77770000000021"), Some("Bad Authors"), "2020", "\"nope\"")
    ),
    Rec(
      "W77770000000022",
      SnapA,
      Reject("EMPTY_AUTHOR"),
      oa(
        Some("W77770000000022"),
        Some("Nameless Author"),
        "2020",
        """[{"author":{},"institutions":[]}]"""
      )
    ),
    Rec(
      "W77770000000023",
      SnapA,
      Reject("MALFORMED_YEAR"),
      oa(Some("W77770000000023"), Some("Wide Year"), "\"２０２０\"", one("Oa D", "A77770000000013"))
    ),
    Rec(
      "W77770000000024",
      SnapA,
      Reject("MISSING_RECORD_TYPE"),
      oa(
        Some("W77770000000024"),
        Some("No Type"),
        "2020",
        one("Oa E", "A77770000000014"),
        tpe = None
      )
    ),
    Rec(
      "",
      SnapA,
      Reject("MALFORMED_JSON"),
      """{"id":"https://openalex.org/W77770000000025","title":"Trunc"""
    ),
    Rec("", SnapA, Reject("NOT_AN_OBJECT"), "[1,2,3]"),
    Rec(
      OaW3,
      SnapA,
      Reject("SNAPSHOT_CONFLICT"),
      oa(Some(OaW3), Some("OpenAlex Snapshot Conflict"), "2020", one("Oa F", "A77770000000015"))
    ),
    Rec(
      OaW4,
      SnapA,
      Reject("DUPLICATE_KEY_CONFLICT"),
      oa(Some(OaW4), Some("OpenAlex Conflict One"), "2020", one("Oa G", "A77770000000016"))
    ),
    Rec(
      OaW4,
      SnapA,
      Reject("DUPLICATE_KEY_CONFLICT"),
      oa(Some(OaW4), Some("OpenAlex Conflict Two"), "2020", one("Oa G", "A77770000000016"))
    )
  )

  /** OpenAlex file 2 (snapshot A): an identical copy of W2 from another file. */
  lazy val oaFile2: Vector[Rec] = Vector(Rec(OaW2, SnapA, DupCopy, oaW2Line))

  /** OpenAlex file 3 (snapshot B): W3 with another year. */
  lazy val oaFile3: Vector[Rec] = Vector(
    Rec(
      OaW3,
      SnapB,
      Reject("SNAPSHOT_CONFLICT"),
      oa(Some(OaW3), Some("OpenAlex Snapshot Conflict"), "2021", one("Oa F", "A77770000000015"))
    )
  )

  private def cr(
      doi: Option[String],
      title: String,
      authors: String,
      tpe: Option[String] = Some("journal-article")
  ): String = {
    val fields = Vector(
      doi.map(d => s""""DOI":"$d""""),
      Some(s""""title":$title"""),
      Some(s""""author":$authors"""),
      Some(""""issued":{"date-parts":[[2020]]}"""),
      tpe.map(t => s""""type":"$t"""")
    ).flatten
    fields.mkString("{", ",", "}")
  }

  private val crAuthor = """[{"given":"Cr","family":"Person-One"}]"""

  lazy val crFile: Vector[Rec] = Vector(
    Rec(
      "10.5555/te1-cr-0001",
      SnapA,
      Accept,
      cr(Some("10.5555/te1-cr-0001"), "[\"Crossref Valid Work\"]", crAuthor)
    ),
    Rec("", SnapA, Reject("MISSING_KEY"), cr(None, "[\"No Doi\"]", crAuthor)),
    Rec(
      "not-a-doi",
      SnapA,
      Reject("MALFORMED_KEY"),
      cr(Some("not-a-doi"), "[\"Bad Doi\"]", crAuthor)
    ),
    Rec(
      "10.5555/te1-cr-0003",
      SnapA,
      Reject("MALFORMED_TITLE"),
      cr(Some("10.5555/te1-cr-0003"), "\"Not A List\"", crAuthor)
    ),
    Rec(
      "10.5555/te1-cr-0004",
      SnapA,
      Reject("MISSING_TITLE"),
      cr(Some("10.5555/te1-cr-0004"), "[]", crAuthor)
    ),
    Rec(
      "10.5555/te1-cr-0005",
      SnapA,
      Reject("EMPTY_AUTHOR"),
      cr(Some("10.5555/te1-cr-0005"), "[\"Given Only\"]", """[{"given":"Only"}]""")
    ),
    Rec(
      "10.5555/te1-cr-0006",
      SnapA,
      Reject("MISSING_RECORD_TYPE"),
      cr(Some("10.5555/te1-cr-0006"), "[\"No Type\"]", crAuthor, tpe = None)
    ),
    Rec(
      "10.5555/te1-cr-0002",
      SnapA,
      Reject("DUPLICATE_KEY_CONFLICT"),
      cr(Some("10.5555/TE1-CR-0002"), "[\"Case Variant Upper\"]", crAuthor)
    ),
    Rec(
      "10.5555/te1-cr-0002",
      SnapA,
      Reject("DUPLICATE_KEY_CONFLICT"),
      cr(Some("10.5555/te1-cr-0002"), "[\"Case Variant Lower\"]", crAuthor)
    )
  )

  // ---- files and runs ----

  final case class Inputs(
      dir: Path,
      inputs: Vector[PipelineInput],
      commonOnly: Vector[PipelineInput]
  )

  private def write(p: Path, s: String): Path = {
    Files.write(p, s.getBytes(StandardCharsets.UTF_8))
    p
  }

  lazy val inputs: Inputs = {
    val dir = AdversarialSupport.tempDir("scholarchain-te1-inputs")
    Runtime.getRuntime.addShutdownHook(new Thread(() => AdversarialSupport.deleteTree(dir)))
    val main =
      write(dir.resolve("te1-main.xml"), Header + mainRecords.map(_.text).mkString + "</dblp>\n")
    val trunc =
      write(dir.resolve("te1-truncated.xml"), Header + truncatedRecords.map(_.text).mkString)
    val bomText =
      Bom + (Header + bomRecords.map(_.text).mkString + "</dblp>\n").replace("\n", "\r\n")
    val bom = write(dir.resolve("te1-bom-crlf.xml"), bomText)
    val common = write(
      dir.resolve("te1-common.xml"),
      Header + commons(SnapA).map(_.text).mkString + "</dblp>\n"
    )
    def jl(name: String, rs: Vector[Rec]) =
      write(dir.resolve(name), rs.map(_.text).mkString("", "\n", "\n"))
    val oa1 = jl("te1-openalex-1.jsonl", oaFile1)
    val oa2 = jl("te1-openalex-2.jsonl", oaFile2)
    val oa3 = jl("te1-openalex-3.jsonl", oaFile3)
    val crf = jl("te1-crossref.jsonl", crFile)
    def in(s: SourceType, snap: String, p: Path) = PipelineInput(s, snap, p.toUri.toString)
    Inputs(
      dir,
      Vector(
        in(SourceType.Dblp, SnapA, main),
        in(SourceType.Dblp, SnapA, trunc),
        in(SourceType.Dblp, SnapB, bom),
        in(SourceType.OpenAlex, SnapA, oa1),
        in(SourceType.OpenAlex, SnapA, oa2),
        in(SourceType.OpenAlex, SnapB, oa3),
        in(SourceType.Crossref, SnapA, crf)
      ),
      Vector(in(SourceType.Dblp, SnapA, common))
    )
  }

  /** (result, output root) of one run. */
  final case class Run(result: PipelineResult, root: Path, runId: String)

  private def run(
      name: String,
      seed: Long,
      policy: String,
      ins: Vector[PipelineInput],
      small: Boolean
  ): Run = {
    val dir = AdversarialSupport.tempDir(s"scholarchain-te1-$name")
    Runtime.getRuntime.addShutdownHook(new Thread(() => AdversarialSupport.deleteTree(dir)))
    val out = dir.resolve("out")
    val id = AdversarialSupport.runId(seed)
    val hc = AdversarialSupport.hadoopConfig(
      AdversarialSupport.rootUri(out),
      TeamThreshold,
      MaxBlock,
      policy
    )
    val conf =
      if (small) AdversarialSupport.localConf(dir, Some(SplitMax), Some(MaxRecordBytes))
      else AdversarialSupport.localConf(dir, None, None)
    val r = HadoopPipeline
      .run(conf, hc, id, ins, StartedAt, "test-te1")
      .fold(m => throw new AssertionError(s"TE1 pipeline run $name failed: $m"), identity)
    Run(r, out, id)
  }

  val RefinePolicy = "refine-then-chunk-v1"
  val ChunkPolicy = "chunk-sorted-v1"

  lazy val runA: Run = run("a", 7101L, RefinePolicy, inputs.inputs, small = true)
  lazy val runA2: Run = run("a2", 7101L, RefinePolicy, inputs.inputs, small = true)
  lazy val runC: Run = run("c", 7103L, ChunkPolicy, inputs.commonOnly, small = false)
  lazy val runC2: Run = run("c2", 7103L, ChunkPolicy, inputs.commonOnly, small = false)
}
