package scholarchain.er.review.synthetic

import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.er.input.{Bibliography, CuratedIndex}

/**
 * Synthetic queue fixtures (work order ER-E1). Invented names and identifiers only; no real
 * researcher, no gold label, no label of any kind. Used only to test the generator.
 */
object SyntheticQueueFixtures {

  /** A string of one Unicode code point, spelled in hex (no escape in the source text). */
  def cp(codePoint: Int): String = new String(Character.toChars(codePoint))

  def prov(src: SourceType, recs: Vector[String] = Vector("synthetic")): Provenance =
    Provenance(src, "synthetic", recs, "synthetic-run", 1, Vector.empty, None)

  def mention(
      id: String,
      name: String,
      src: SourceType = SourceType.Dblp,
      orcid: Option[String] = None
  ): AuthorMention =
    AuthorMention(
      id,
      1,
      s"work-$id",
      0,
      name,
      name.toLowerCase(java.util.Locale.ROOT),
      orcid,
      Vector.empty,
      Vector.empty,
      prov(src, Vector(s"rec-$id"))
    )

  def work(
      key: String,
      title: String,
      doi: Option[String],
      src: SourceType = SourceType.Dblp,
      authors: Vector[AuthorMention] = Vector.empty
  ): WorkRecord =
    WorkRecord(
      s"work:$key",
      1,
      src,
      key,
      title,
      title.toLowerCase(java.util.Locale.ROOT),
      Some(2024),
      None,
      doi,
      None,
      authors,
      None,
      prov(src, Vector(key))
    )

  def sw(w: WorkRecord): String =
    StableIds
      .sourceWork(w.source, w.sourceRecordId)
      .fold(e => throw new AssertionError(e), identity)

  def cand(id: String, kind: MatchCandidateKind, l: String, r: String): MatchCandidate =
    MatchCandidate(
      id,
      1,
      kind,
      l,
      r,
      Vector("synthetic-block"),
      Map("synthetic" -> 1.0),
      "synthetic-features",
      prov(SourceType.ScholarChain, Vector(l, r))
    )

  def decision(
      l: String,
      r: String,
      path: String,
      outcome: MatchOutcome,
      score: Double,
      reasons: Vector[String] = Vector.empty
  ): MatchDecision =
    MatchDecision(
      s"md-synthetic:$l|$r",
      1,
      l,
      r,
      Map("score" -> score),
      Vector(path),
      None,
      outcome,
      score,
      reasons,
      "synthetic-policy",
      "2026-11-17T00:00:00Z",
      "synthetic-run",
      prov(SourceType.ScholarChain)
    )

  final case class World(
      candidates: Vector[MatchCandidate],
      mentions: Vector[AuthorMention],
      works: Vector[WorkRecord],
      decisions: Vector[MatchDecision],
      authorships: Vector[MentionAuthorship] = Vector.empty,
      attributes: Vector[SourceMentionAttributes] = Vector.empty
  ) {
    def index: CuratedIndex =
      CuratedIndex.build(
        candidates,
        mentions,
        works,
        Vector.empty,
        Vector.empty,
        bibliography = Bibliography.build(
          mentions,
          works,
          Vector.empty,
          authorships,
          attributes,
          Vector.empty,
          Vector.empty,
          Vector.empty
        )
      )
  }

  /** Each path and outcome in turn: (path rule, outcome, extra reason codes). */
  val Shapes: Vector[(String, MatchOutcome, Vector[String])] = Vector(
    ("path:exact-id", MatchOutcome.Accepted, Vector.empty),
    ("path:deterministic-bibliographic", MatchOutcome.Accepted, Vector.empty),
    ("path:probabilistic", MatchOutcome.Accepted, Vector.empty),
    ("path:probabilistic", MatchOutcome.Rejected, Vector.empty),
    ("path:probabilistic", MatchOutcome.Unresolved, Vector.empty),
    ("path:probabilistic", MatchOutcome.Unresolved, Vector("LLM_ELIGIBLE")),
    ("path:probabilistic", MatchOutcome.Conflict, Vector.empty)
  )

  /**
   * A synthetic world: `plain` ordinary researcher pairs and `plainWorks` ordinary work pairs over
   * every shape and score band, plus `hard` pairs of each hard-case stratum.
   */
  def world(plain: Int = 420, plainWorks: Int = 210, hard: Int = 40): World = {
    val ms = Vector.newBuilder[AuthorMention]
    val ws = Vector.newBuilder[WorkRecord]
    val cs = Vector.newBuilder[MatchCandidate]
    val ds = Vector.newBuilder[MatchDecision]
    def pair(id: String, l: AuthorMention, r: AuthorMention, i: Int): Unit = {
      ms += l; ms += r
      cs += cand(id, MatchCandidateKind.MentionMention, l.mentionId, r.mentionId)
      val (p, o, rc) = Shapes(i % Shapes.size)
      ds += decision(l.mentionId, r.mentionId, p, o, (i % 20) / 20.0, rc)
    }
    (0 until plain).foreach { i =>
      pair(
        f"mc1:p$i%05d",
        mention(s"am-p$i-a", s"Given$i Family$i"),
        mention(s"am-p$i-b", s"Given$i Family$i"),
        i
      )
    }
    (0 until hard).foreach { i =>
      pair(
        f"mc1:hs$i%05d",
        mention(s"am-hs$i-a", s"Wei Wang$i 0001"),
        mention(s"am-hs$i-b", s"Wei Wang$i 0002"),
        i
      )
      pair(
        f"mc1:hi$i%05d",
        mention(s"am-hi$i-a", s"Wei Li$i"),
        mention(s"am-hi$i-b", s"Wen Li$i"),
        i
      )
      pair(
        f"mc1:hx$i%05d",
        mention(s"am-hx$i-a", s"Maria Garcia$i"),
        mention(s"am-hx$i-b", s"Maria Garcia$i", SourceType.OpenAlex),
        i
      )
    }
    def workPair(id: String, l: WorkRecord, r: WorkRecord, i: Int): Unit = {
      ws += l; ws += r
      cs += cand(id, MatchCandidateKind.WorkWork, sw(l), sw(r))
      val (p, o, rc) = Shapes(i % Shapes.size)
      ds += decision(sw(l), sw(r), p, o, (i % 20) / 20.0, rc)
    }
    (0 until plainWorks).foreach { i =>
      workPair(
        f"mc1:w$i%05d",
        work(s"conf/syn/A$i", s"Plain Study Number $i", Some(s"10.9999/a$i")),
        work(s"W9$i", s"Plain Study Number $i", Some(s"10.9999/a$i"), SourceType.OpenAlex),
        i
      )
    }
    (0 until hard).foreach { i =>
      workPair(
        f"mc1:hw$i%05d",
        work(s"conf/syn/H$i", s"Graph Networks for Molecules Study $i", Some(s"10.9999/pre$i")),
        work(s"conf/syn/J$i", s"Graph Networks for Molecules Study $i", Some(s"10.9999/pub$i")),
        i
      )
    }
    World(cs.result(), ms.result(), ws.result(), ds.result())
  }
}
