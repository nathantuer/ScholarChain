package scholarchain.er.eval.synthetic

import java.nio.file.{Files, Path}

import scala.util.Using

import scholarchain.core.model.*
import scholarchain.er.eval.*
import scholarchain.er.review.*
import scholarchain.er.review.synthetic.SyntheticQueueFixtures
import scholarchain.er.review.synthetic.SyntheticQueueFixtures.*

/**
 * Work order ER-E2aR2 item 1 (H20 Q1, Q2): the estimator against a known population, through the
 * real generator. SYNTHETIC population and SYNTHETIC labels only, written into temporary
 * directories; the labels follow a fixed rule of the synthetic cell and are never gold labels and
 * never results.
 *
 * Population (researcher pairs, no hard case):
 *   - `researcher|probabilistic-accepted`: a dense band b3 (400, rule MATCH) and a sparse band b0
 *     (10, rule NON_MATCH);
 *   - `researcher|probabilistic-rejected`: band b0 (200, rule NON_MATCH) and band b2 (10, rule
 *     MATCH);
 *   - `researcher|exact`: band b3 (150, rule MATCH);
 *   - `researcher|undecided`: 100 candidates without a decision. The undecided groups are the only
 *     groups without a quota in the current design (every path outcome and hard case has one).
 *
 * The true match rate is constant inside each cell (0 or 1) and differs across cells, so a
 * design-weighted estimate over the covered, evaluable cells must reproduce the population value.
 */
class KnownPopulationSuite extends munit.FunSuite {

  private val tmp = FunFixture[Path](
    setup = _ => Files.createTempDirectory("er-e2ar2-synthetic-known-"),
    teardown = dir =>
      Using.resource(Files.walk(dir))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(p => Files.deleteIfExists(p))
      )
  )

  private val Eps = 1e-9

  /** (count, path rule, outcome, score, SYNTHETIC rule label); None = no decision. */
  private val Groups: Vector[(Int, Option[(String, MatchOutcome, Double)], Boolean)] = Vector(
    (400, Some(("path:probabilistic", MatchOutcome.Accepted, 0.9)), true),
    (10, Some(("path:probabilistic", MatchOutcome.Accepted, 0.1)), false),
    (200, Some(("path:probabilistic", MatchOutcome.Rejected, 0.1)), false),
    (10, Some(("path:probabilistic", MatchOutcome.Rejected, 0.6)), true),
    (150, Some(("path:exact-id", MatchOutcome.Accepted, 0.95)), true),
    (100, None, false)
  )

  private final case class Pop(
      world: SyntheticQueueFixtures.World,
      truth: Map[String, Boolean],
      outcome: Map[String, MatchOutcome],
      cell: Map[String, (String, String)]
  )

  private lazy val P: Pop = {
    val ms = Vector.newBuilder[AuthorMention]
    val cs = Vector.newBuilder[MatchCandidate]
    val ds = Vector.newBuilder[MatchDecision]
    val truth = Map.newBuilder[String, Boolean]
    val outcome = Map.newBuilder[String, MatchOutcome]
    val cell = Map.newBuilder[String, (String, String)]
    var n = 0
    Groups.foreach { (count, d, rule) =>
      (0 until count).foreach { _ =>
        val id = f"mc1:k$n%05d"
        val (l, r) =
          (mention(s"am-k$n-a", s"Given$n Family$n"), mention(s"am-k$n-b", s"Given$n Family$n"))
        ms += l; ms += r
        cs += cand(id, MatchCandidateKind.MentionMention, l.mentionId, r.mentionId)
        val dec = d.map((p, o, s) => decision(l.mentionId, r.mentionId, p, o, s))
        dec.foreach { x => ds += x; outcome += id -> x.decision }
        cell += id -> dec.fold(("researcher|undecided", ReviewQueue.NoBand))(x =>
          (s"researcher|${ReviewQueue.pathOutcome(x)}", ReviewQueue.bandOf(x))
        )
        truth += id -> rule
        n += 1
      }
    }
    Pop(
      World(cs.result(), ms.result(), Vector.empty, ds.result()),
      truth.result(),
      outcome.result(),
      cell.result()
    )
  }

  test("H20 Q1: cells partition the candidates; undecided candidates are band-none cells only") {
    val q = ReviewQueue.build(P.world.index, P.world.decisions)
    assertEquals(q.cells.map(_.available).sum, q.candidates)
    assertEquals(q.cells.map(c => (c.stratum, c.band)).distinct.size, q.cells.size, "no overlap")
    assertEquals(q.cells.map(_.sampled).sum, q.items.size)
    q.cells.foreach(c => assertEquals(c.members, c.available, c.toString))
    assert(!q.cells.exists(_.stratum == ReviewQueue.Fill), "no single fill cell")
    val none = q.cells.filter(_.band == ReviewQueue.NoBand)
    assertEquals(none.map(_.stratum), Vector("researcher|undecided"))
    assertEquals(none.map(_.available).sum, 100)
    // Fill items carry their primary stratum and real band; their cell is a (primary, band) cell.
    val fill = q.items.filter(_.stratum == ReviewQueue.Fill)
    assert(fill.nonEmpty)
    assert(fill.forall(i => q.cells.exists(c => c.stratum == i.primary && c.band == i.band)))
    // Every item's recorded cell is its candidate's (primary, band) cell.
    q.items.foreach(i => assertEquals((i.primary, i.band), P.cell(i.candidateId), i.toString))
    // Within each cell the sampled members are the cell's lowest sampling-hash prefix (the fact
    // that justifies equal selection chances inside a cell, ER.md section 15.2).
    val byCell = q.items.groupBy(i => (i.primary, i.band))
    val members = P.cell.toVector.groupBy(_._2).map((k, v) => k -> v.map(_._1))
    q.cells.foreach { c =>
      val got = byCell.getOrElse((c.stratum, c.band), Vector.empty).map(_.candidateId).toSet
      assertEquals(got.size, c.sampled)
      val ms = members((c.stratum, c.band))
      assertEquals(ms.size, c.available)
      val prefix = ms.sortBy(ReviewQueue.sampleHash).take(got.size).toSet
      assertEquals(got, prefix, c.toString)
    }
  }

  tmp.test("H20 Q1: the weighted estimate equals the known population value; unweighted differs") {
    root =>
      val run = SyntheticEvalFixtures.resolutionRun(root.resolve("run"), P.world.decisions)
      val res = QueueRun
        .readResolution(run, SyntheticEvalFixtures.HadoopRun)
        .fold(e => fail(e), identity)
      val q = ReviewQueue.build(P.world.index, P.world.decisions)
      val inputs = ujson.Obj(
        "hadoopRun" -> SyntheticEvalFixtures.HadoopRun,
        "resolutionRunId" -> res.runId,
        "resolvedDecisionsSha256" -> ujson.Obj.from(
          res.partSha256.map((k, v) => k -> ujson.Str(v))
        )
      )
      QueueRun.write(q, root.resolve("queue"), inputs).fold(e => fail(e.toString), identity)
      val sealedDir = root.resolve("queue").resolve(QueueRun.SealedDir)
      val sealedQ =
        SyntheticEvalFixtures.readSealedTrusting(sealedDir).fold(e => fail(e), identity)
      // SYNTHETIC labels by the cell rule, for every sampled item, in a temporary directory.
      val labDir = Files.createDirectories(root.resolve("synthetic-lab"))
      SyntheticEvalFixtures.writeText(
        labDir.resolve("a.csv"),
        SyntheticEvalFixtures.csv(
          q.items.map(i =>
            SyntheticEvalFixtures.row(
              i.itemId,
              if (P.truth(i.candidateId)) "MATCH" else "NON_MATCH"
            )
          )
        )
      )
      SyntheticEvalFixtures.labelManifest(labDir)
      val ls = Labels.read(labDir).fold(e => fail(e), identity)
      assert(ls.manifestChecked)
      val labeled = Evaluation.joinLabels(ls, sealedQ).fold(e => fail(e), identity)
      val rep = Evaluation.report(sealedQ, ls, labeled, res, "FULL").fold(e => fail(e), identity)

      // Precondition: every evaluable cell is covered, so the covered population is all decided.
      val cells = rep("cells").arr.toVector
      val evaluable = cells.filter(_("band").str != ReviewQueue.NoBand)
      assert(evaluable.forall(_("rowsUsed").num > 0), evaluable.toString)
      assertEquals(rep("uncoveredCells")("cells").arr.size, 0)

      // H20 Q2: the undecided candidates are only NOT EVALUABLE, and absent from W.
      val ne = rep("notEvaluableCells")
      assertEquals(ne("population").num, 100.0)
      assertEquals(ne("cells").arr.map(_("stratum").str).toVector, Vector("researcher|undecided"))
      assert(ne("cells").arr.forall(_("weight") == ujson.Null))
      val decided = P.outcome.size
      assertEquals(rep("uncoveredCells")("coveredPopulation").num, decided.toDouble)
      // W: the weights of all rows sum to the covered, evaluable population (coverage denominator).
      assertEqualsDouble(
        rep("pooled")("weighted")("coverage")("denominator").num,
        decided.toDouble,
        1e-6
      )

      // The known population values over the covered, evaluable cells.
      val accepted = P.outcome.collect { case (id, MatchOutcome.Accepted) => id }.toVector
      val popPrecision = accepted.count(P.truth).toDouble / accepted.size
      val matches = P.outcome.keys.toVector.filter(P.truth)
      val popRecall =
        matches.count(id => P.outcome(id) == MatchOutcome.Accepted).toDouble / matches.size
      val w = rep("pooled")("weighted")
      val s = rep("pooled")("sample")
      assertEqualsDouble(w("precision")("value").num, popPrecision, Eps)
      assertEqualsDouble(w("recall")("value").num, popRecall, Eps)
      // Sensitivity: the unweighted pooled figures differ (the sparse band is over-sampled).
      assert(
        math.abs(s("precision")("value").num - popPrecision) > 0.01,
        s"unweighted ${s("precision")("value").num} vs population $popPrecision"
      )
      assert(
        math.abs(s("recall")("value").num - popRecall) > 0.01,
        s"unweighted ${s("recall")("value").num} vs population $popRecall"
      )
  }
}
