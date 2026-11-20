package scholarchain.er

import scholarchain.er.exact.*
import scholarchain.er.exact.ExactNamespace as NS

/** `er-exact-id-v1`: every namespace, valid and invalid forms, and the four comparison states. */
class ExactIdSuite extends munit.FunSuite {

  private def ok(ns: NS, raw: String): String = Fixtures.right(ns.normalize(raw))
  private def bad(ns: NS, raw: String): Unit =
    assert(ns.normalize(raw).isLeft, s"expected '$raw' to be invalid in ${ns.key}")

  private val Hex40 = "0123456789abcdef0123456789abcdef01234567"

  test("version label is er-exact-id-v1") {
    assertEquals(ExactIdRules.Version, "er-exact-id-v1")
  }

  test("DOI: URL and doi: prefixes, case and whitespace normalize to one form") {
    val n = "10.1145/3292500.3330701"
    assertEquals(ok(NS.Doi, " https://doi.org/10.1145/3292500.3330701 "), n)
    assertEquals(ok(NS.Doi, "DOI:10.1145/3292500.3330701"), n)
    assertEquals(ok(NS.Doi, "http://dx.doi.org/10.1145/3292500.3330701".toUpperCase), n)
    bad(NS.Doi, "10.1145/with space")
    bad(NS.Doi, "not-a-doi")
  }

  test("arXiv: prefixes and version suffix; old and new forms; invalid forms") {
    assertEquals(ok(NS.Arxiv, "arXiv:2101.00001v3"), "2101.00001")
    assertEquals(ok(NS.Arxiv, "https://arxiv.org/abs/2101.00001"), "2101.00001")
    assertEquals(ok(NS.Arxiv, "hep-th/9901001v2"), "hep-th/9901001")
    bad(NS.Arxiv, "2101.001")
    bad(NS.Arxiv, "arxiv")
  }

  test("ORCID: URL form, compact form and lower-case x normalize; bad checksum is invalid") {
    assertEquals(ok(NS.Orcid, "https://orcid.org/0000-0002-1825-0097"), Fixtures.OrcidA)
    assertEquals(ok(NS.Orcid, "0000000218250097"), Fixtures.OrcidA)
    assertEquals(ok(NS.Orcid, Fixtures.OrcidB), Fixtures.OrcidB)
    bad(NS.Orcid, "0000-0002-1825-0098") // wrong check character
    bad(NS.Orcid, "0000-0002-1825")
  }

  test("OpenAlex: work and author namespaces require their entity letter") {
    assertEquals(ok(NS.OpenAlexWork, "https://openalex.org/W2741809807"), "W2741809807")
    assertEquals(ok(NS.OpenAlexWork, "w2741809807"), "W2741809807")
    assertEquals(ok(NS.OpenAlexAuthor, "A5023888391"), "A5023888391")
    bad(NS.OpenAlexWork, "A5023888391")
    bad(NS.OpenAlexAuthor, "W2741809807")
    bad(NS.OpenAlexWork, "W0123")
  }

  test("Semantic Scholar paper ID: 40 hex, case-folded, URL forms") {
    assertEquals(ok(NS.S2Paper, Hex40.toUpperCase), Hex40)
    assertEquals(
      ok(NS.S2Paper, s"https://www.semanticscholar.org/paper/A-Synthetic-Title/$Hex40"),
      Hex40
    )
    assertEquals(ok(NS.S2Paper, s"semanticscholar.org/paper/$Hex40/?utm=x#frag"), Hex40)
  }

  test("Semantic Scholar paper ID: 39 and 41 hex characters and non-hex are invalid") {
    bad(NS.S2Paper, Hex40.dropRight(1))
    bad(NS.S2Paper, Hex40 + "8")
    bad(NS.S2Paper, Hex40.dropRight(1) + "g")
    bad(NS.S2Paper, s"https://www.semanticscholar.org/author/X/$Hex40")
  }

  test("Semantic Scholar corpus ID: CorpusId prefix in any case, leading zeros removed") {
    assertEquals(ok(NS.S2Corpus, "CorpusId:215416146"), "215416146")
    assertEquals(ok(NS.S2Corpus, "CORPUSID: 00042"), "42")
    assertEquals(ok(NS.S2Corpus, "42"), "42")
    bad(NS.S2Corpus, "CorpusId:")
    bad(NS.S2Corpus, "CorpusId:0")
    bad(NS.S2Corpus, "CorpusId:12a")
  }

  test("Semantic Scholar author ID: digits and /author/ URL forms") {
    assertEquals(ok(NS.S2Author, "1741101"), "1741101")
    assertEquals(ok(NS.S2Author, "https://www.semanticscholar.org/author/J-Doe/1741101"), "1741101")
    assertEquals(ok(NS.S2Author, "http://semanticscholar.org/author/1741101/"), "1741101")
    bad(NS.S2Author, "J-Doe")
    bad(NS.S2Author, s"https://www.semanticscholar.org/paper/$Hex40")
  }

  test("repository URL: with and without .git, scheme, www, trailing slash, case on forges") {
    val n = "https://github.com/owner/repo"
    assertEquals(ok(NS.RepositoryUrl, "https://github.com/owner/repo"), n)
    assertEquals(ok(NS.RepositoryUrl, "https://github.com/owner/repo.git"), n)
    assertEquals(ok(NS.RepositoryUrl, "HTTP://WWW.GitHub.com/Owner/Repo.git/"), n)
    assertEquals(ok(NS.RepositoryUrl, "github.com/owner/repo/tree/main?x=1#readme"), n)
    assertEquals(
      ok(NS.RepositoryUrl, "https://bitbucket.org/Team/Tool/"),
      "https://bitbucket.org/team/tool"
    )
  }

  test("repository URL: GitLab keeps subgroups; other hosts keep path case and ports") {
    assertEquals(
      ok(NS.RepositoryUrl, "https://gitlab.com/Group/Sub/Repo/-/tree/main"),
      "https://gitlab.com/group/sub/repo"
    )
    assertEquals(
      ok(NS.RepositoryUrl, "http://code.example.org:8443/Lab/ToolKit.git"),
      "https://code.example.org:8443/Lab/ToolKit"
    )
    assertEquals(
      ok(NS.RepositoryUrl, "https://code.example.org:443/Lab/ToolKit"),
      "https://code.example.org/Lab/ToolKit"
    )
  }

  test("repository URL: invalid forms") {
    bad(NS.RepositoryUrl, "ftp://github.com/owner/repo")
    bad(NS.RepositoryUrl, "https://github.com/owner")
    bad(NS.RepositoryUrl, "https://github.com/owner repo")
    bad(NS.RepositoryUrl, "")
  }

  test("authority classes and levels match ER.md section 4.2") {
    val workAuth = Set(NS.Doi, NS.Arxiv, NS.OpenAlexWork, NS.S2Paper, NS.S2Corpus)
    val researcherAuth = Set(NS.Orcid, NS.OpenAlexAuthor, NS.S2Author)
    assertEquals(
      NS.values.filter(n => n.isAuthoritative && n.level == EntityLevel.Work).toSet,
      workAuth
    )
    assertEquals(
      NS.values.filter(n => n.isAuthoritative && n.level == EntityLevel.Researcher).toSet,
      researcherAuth
    )
    assertEquals(NS.RepositoryUrl.authority, Authority.Supporting)
  }

  test("comparison state SAME: shared normalized value, raw forms differ") {
    val c = ExactIdRules.compare(NS.Doi, Vector("doi:10.1000/ABC"), Vector("10.1000/abc"))
    assertEquals(c.state, ComparisonState.Same)
    assertEquals(c.sharedValues, Vector("10.1000/abc"))
  }

  test("comparison state DIFFERENT: both present, disjoint sets") {
    val c = ExactIdRules.compare(NS.Doi, Vector("10.1000/a"), Vector("10.1000/b", "10.1000/c"))
    assertEquals(c.state, ComparisonState.Different)
    assertEquals(c.rightValues, Vector("10.1000/b", "10.1000/c"))
  }

  test("comparison state SAME when value sets overlap partially") {
    val c =
      ExactIdRules.compare(
        NS.Doi,
        Vector("10.1000/a", "10.1000/x"),
        Vector("10.1000/a", "10.1000/b")
      )
    assertEquals(c.state, ComparisonState.Same)
  }

  test("comparison state MISSING: absent on one side or both, never negative") {
    assertEquals(
      ExactIdRules.compare(NS.Orcid, Vector(Fixtures.OrcidA), Nil).state,
      ComparisonState.Missing
    )
    assertEquals(ExactIdRules.compare(NS.Orcid, Nil, Nil).state, ComparisonState.Missing)
    assertEquals(ComparisonState.Missing.featureCode, Some(0.0))
  }

  test("comparison state INVALID: a failing value is reported and never matches") {
    val bad = "0000-0002-1825-0098"
    val c = ExactIdRules.compare(NS.Orcid, Vector(bad), Vector(bad))
    assertEquals(c.state, ComparisonState.Invalid)
    assertEquals(c.sharedValues, Vector.empty[String])
    assertEquals(c.invalidLeft, Vector(bad))
    // A valid DIFFERENT is still established; the invalid extra stays reported.
    val d = ExactIdRules.compare(NS.Orcid, Vector(Fixtures.OrcidA, bad), Vector(Fixtures.OrcidB))
    assertEquals(d.state, ComparisonState.Different)
    assertEquals(d.invalidLeft, Vector(bad))
  }

  test("compareLevel covers exactly the namespaces of the level, in declaration order") {
    val cs =
      ExactIdRules.compareLevel(EntityLevel.Researcher, IdentifierSet.empty, IdentifierSet.empty)
    assertEquals(cs.map(_.namespace), Vector(NS.Orcid, NS.OpenAlexAuthor, NS.S2Author))
    assert(cs.forall(_.state == ComparisonState.Missing))
  }
}
