package scholarchain.rag.templates

import munit.FunSuite
import scholarchain.core.model.TimeWindow
import scholarchain.rag.templates.RagTemplates.*
import scholarchain.rag.templates.TextFormat.*

/** RAG.md section 10: number formatting and the four templates, exact text for fixtures. */
class TemplatesSuite extends FunSuite {

  private val W2 = TimeWindow("w2016-2020", 2016, 2020)
  private val H = TimeWindow("w1985-2026", 1985, 2026)

  test("TextFormat: the Phase 6 SummariesSuite literal vectors") {
    assertEquals(counted(1L, "publication", "publications"), "1 publication")
    assertEquals(counted(0L, "publication", "publications"), "0 publications")
    assertEquals(counted(2L, "joint publication", "joint publications"), "2 joint publications")
    assertEquals(
      countedNum(1.0, "community connected", "communities connected"),
      "1 community connected"
    )
    assertEquals(
      countedNum(1.5, "community connected", "communities connected"),
      "1.5 communities connected"
    )
    assertEquals(num(3.0), "3")
    assertEquals(num(4.0 / 3.0), "1.3333")
    assertEquals(num(0.375), "0.375")
    assertEquals(num(0.00005), "0.0001") // HALF_UP at 4 places
    assertEquals(num(2.50000), "2.5")
    assertEquals(years(Some(2017), Some(2019)), ", 2017 to 2019")
    assertEquals(years(Some(2017), None), "")
    assertEquals(titled("wf1:w", None, None), "\"wf1:w\" (wf1:w)")
  }

  private val ann = ResearcherWindowFacts(
    id = "sr1:a",
    name = "Ann",
    window = W2,
    publications = 2,
    coauthors = 1,
    occurrences = 1,
    average = 0.5,
    maxTeam = 1,
    weightedDegree = 1.5,
    identityStatus = "CLUSTERED",
    ambiguousLinks = 0,
    componentId = "sr1:a",
    componentSize = Some(2),
    communityId = None,
    communitySize = None,
    participation = None,
    communitiesConnected = None,
    crossDegree = None,
    coreness = Some(1),
    topCoauthors =
      Vector(Coauthor("sr1:b", "Bo", 1, Some(2017), Some(2017), "ge1:e", Some("ce1:c"))),
    works = Vector(WorkRef("wf1:w", Some("Paper One"), Some(2017), Vector("au1:x"))),
    topics = Vector(TopicRef("tpf1:t", "Graphs")),
    topicEdgeIds = Vector("ge1:h"),
    worksByYear = Vector(YearCount(2017, 1), YearCount(2019, 1)),
    worksByYearAuthorships = Vector("au1:x", "au1:y")
  )

  test("researcher window profile: exact text, evidence and metrics") {
    val r = researcher(ann)
    assertEquals(
      r.text,
      "Researcher Ann (sr1:a) in window w2016-2020: 2 publications, 1 distinct coauthor, " +
        "1 coauthor occurrence, on average 0.5 coauthors per paper, at most 1 coauthor on one " +
        "paper, weighted degree 1.5. Identity status CLUSTERED; 0 ambiguous coauthor links. " +
        "Component sr1:a with 2 researchers. Coreness 1. Top coauthors by joint publications: " +
        "Bo (sr1:b), 1 joint publication, 2017 to 2017. Representative works (attaining the " +
        "maximum team size): \"Paper One\" (wf1:w, 2017). Topics: Graphs (tpf1:t). Publications " +
        "by year: 2017: 1; 2019: 1."
    )
    assertEquals(
      r.evidence.toSet,
      Set("sr1:a", "sr1:b", "ge1:e", "ce1:c", "wf1:w", "au1:x", "tpf1:t", "ge1:h", "au1:y")
    )
    assertEquals(r.metrics("worksByYear.2017"), "1")
    assertEquals(r.metrics("worksByYear.total"), "2")
    assertEquals(r.metrics("jointPublicationCount.sr1:b"), "1")
    assertEquals(r.metrics("worksByYear.evidence"), "every counted authorship ID listed")
    // No unsupported facts: absent options give no clause and no key.
    Seq(
      "communityId",
      "communitySize",
      "participationCoefficient",
      "communitiesConnected",
      "crossCommunityDegree"
    ).foreach(k => assert(!r.metrics.contains(k), k))
    assert(!r.text.contains("Community"))
    assert(!r.text.contains("Bridge"))
  }

  test("researcher: every optional field absent emits no clause and no metric key (table)") {
    val cases: Seq[(String, ResearcherWindowFacts, String, String)] = Seq(
      ("componentSize", ann.copy(componentSize = None), "with 2 researchers", "componentSize"),
      ("coreness", ann.copy(coreness = None), "Coreness", "coreness"),
      (
        "coauthors",
        ann.copy(topCoauthors = Vector()),
        "Top coauthors",
        "jointPublicationCount.sr1:b"
      ),
      (
        "worksByYear",
        ann.copy(worksByYear = Vector(), worksByYearAuthorships = Vector()),
        "Publications by year",
        "worksByYear.source"
      )
    )
    cases.foreach { (n, f, clause, key) =>
      val r = researcher(f)
      assert(!r.text.contains(clause), n)
      assert(!r.metrics.contains(key), n)
    }
    val c = researcher(ann.copy(communityId = Some("sr1:c"), participation = Some(0.25)))
    assert(c.text.contains("Community sr1:c. Bridge measures: participation coefficient 0.25. "))
    assertEquals(c.metrics.get("communitySize"), None)
  }

  test("researcher: more than 20 aggregate authorships are recorded by rule, not listed") {
    val many = (1 to 21).map(i => f"au1:$i%02d").toVector
    val r = researcher(ann.copy(worksByYearAuthorships = many))
    assert(!r.evidence.contains("au1:21"))
    assertEquals(
      r.metrics("worksByYear.evidence"),
      "more than 20 rows; the source rule's table key"
    )
  }

  test("community (non-headline): Phase 6 wording, exact text") {
    val f = CommunityFacts(
      "sr1:a",
      W2,
      5,
      Vector(Member("sr1:a", "Ann", Some(2.0)), Member("sr1:b", "Bo", None)),
      0,
      0,
      Vector()
    )
    val r = community(f)
    assertEquals(
      r.text,
      "Community sr1:a in window w2016-2020 has 5 researchers. Members with the highest weighted " +
        "degree: Ann (sr1:a), weighted degree 2; Bo (sr1:b). It shares cross-community edges " +
        "with 0 other communities, carrying 0 joint publications in all. Community IDs are not " +
        "comparable across windows."
    )
    assertEquals(r.metrics("weightedDegree.sr1:a"), "2.0")
    assert(!r.metrics.contains("weightedDegree.sr1:b"))
  }

  private val paperOne = PaperFacts(
    id = "wf1:w",
    window = H,
    title = Some("Paper One"),
    year = 2017,
    teamSize = Some(3),
    sourceWorkCount = Some(2),
    venue = Some(VenueRef("vnf1:v", "Journal", Some("journal"), "ge1:p")),
    topics = Vector(TopicRef("tpf1:t", "Graphs")),
    topicEdgeIds = Vector("ge1:h"),
    authors = Vector(Author("sr1:a", "Ann", Vector("au1:x"))),
    authorCount = 1
  )

  test("paper: exact text with every fact, and with every optional fact absent") {
    assertEquals(
      paper(paperOne).text,
      "Work \"Paper One\" (wf1:w, 2017) in window w1985-2026: team size 3, 2 source records. " +
        "Venue: Journal (vnf1:v, journal). Authors: Ann (sr1:a). Topics: Graphs (tpf1:t)."
    )
    val bare = paper(
      paperOne.copy(
        teamSize = None,
        sourceWorkCount = None,
        venue = None,
        topics = Vector(),
        topicEdgeIds = Vector(),
        authors = Vector(),
        authorCount = 0
      )
    )
    assertEquals(bare.text, "Work \"Paper One\" (wf1:w, 2017) in window w1985-2026.")
    assertEquals(bare.metrics, Map("year" -> "2017"))
    assertEquals(bare.evidence, Vector("wf1:w"))
    val few = paper(paperOne.copy(authorCount = 25))
    assert(few.text.contains("Authors: Ann (sr1:a) (1 of 25 authors listed)."), few.text)
    assertEquals(few.metrics("authorCount"), "25")
    assert(
      !paper(paperOne.copy(venue = Some(VenueRef("vnf1:v", "J", None, "ge1:p")))).text
        .contains(", journal")
    )
  }

  private val inst = InstitutionFacts(
    id = "inf1:i",
    window = H,
    name = "Northfield University",
    countryCode = Some("US"),
    researcherCount = 2,
    researchers = Vector(
      AffiliatedResearcher("sr1:a", "Ann", 1, "ge1:a1"),
      AffiliatedResearcher("sr1:b", "Bo", 1, "ge1:a2")
    ),
    allEdgeIds = Vector("ge1:a1", "ge1:a2"),
    workCount = 1,
    works = Vector(WorkRef("wf1:w", Some("Paper One"), Some(2017), Vector("au1:x"))),
    allWorkEvidence = Vector("wf1:w", "au1:x"),
    topics = Vector(TopicCount("tpf1:t", "Graphs", 1)),
    topicEdgeIds = Vector("ge1:h")
  )

  test("institution: exact text, no window wording; edge-only fallback without works") {
    val r = institution(inst)
    assertEquals(
      r.text,
      "Institution Northfield University (inf1:i), country US: recorded affiliation for 2 " +
        "researchers on 1 work. Researchers: Ann (sr1:a); Bo (sr1:b). Works: \"Paper One\" " +
        "(wf1:w, 2017). Topics of these works: Graphs (tpf1:t), 1 work."
    )
    assert(!r.text.contains("window"))
    assertEquals(r.metrics("affiliatedResearchers"), "2")
    assertEquals(r.metrics("topicWorks.tpf1:t"), "1")
    val edgeOnly = institution(
      inst.copy(
        countryCode = None,
        workCount = 0,
        works = Vector(),
        allWorkEvidence = Vector(),
        topics = Vector(),
        topicEdgeIds = Vector()
      )
    )
    assertEquals(
      edgeOnly.text,
      "Institution Northfield University (inf1:i): recorded affiliation for 2 researchers. " +
        "Researchers: Ann (sr1:a); Bo (sr1:b)."
    )
    assert(!edgeOnly.metrics.contains("affiliatedWorks"))
  }

  test("every printed number is a metricsUsed value or a listed year (parse-back)") {
    val rendered = Seq(researcher(ann), paper(paperOne), institution(inst))
    rendered.foreach { r =>
      val withoutIds = r.text.replaceAll("[a-z]+1:[A-Za-z0-9:./-]+", "ID")
      val numbers = "\\d+(\\.\\d+)?".r.findAllIn(withoutIds).toSet
      val allowed = r.metrics.values.toSet ++ r.metrics.values.flatMap(v =>
        scala.util.Try(TextFormat.num(v.toDouble)).toOption
      ) ++ Set("2017", "2019", "1985", "2026", "2016", "2020")
      numbers.foreach(n => assert(allowed.contains(n), s"$n in: ${r.text}"))
    }
  }
}
