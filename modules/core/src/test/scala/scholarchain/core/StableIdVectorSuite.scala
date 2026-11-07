package scholarchain.core

import scholarchain.core.ids.*
import scholarchain.core.model.*

/**
 * Checks the Scala stable-ID functions against test vectors recomputed independently by
 * `modules/core/src/test/python/stable_id_vectors.py` (Python hashlib and unicodedata only; no
 * ScholarChain code), stored in `src/test/resources/stable-ids/vectors-v1.json`.
 */
class StableIdVectorSuite extends munit.FunSuite {

  private val doc = ujson.read(Contracts.resource("/stable-ids/vectors-v1.json"))
  private val vectors = doc("vectors").arr.toVector

  private def str(v: ujson.Value): String = v.str
  private def int(v: ujson.Value): Int = v.num.toInt
  private def optStr(v: ujson.Value): Option[String] = if (v.isNull) None else Some(v.str)
  private def list(v: ujson.Value): Vector[String] = v.arr.toVector.map(_.str)
  private def source(v: ujson.Value): SourceType =
    SourceType.fromWire(v.str).getOrElse(fail(s"unknown source ${v.str}"))

  private def compute(kind: String, in: Vector[ujson.Value]): Either[String, String] =
    kind match {
      case "sr1" =>
        IdentityAnchor.parse(str(in(0)), str(in(1))).flatMap(StableIds.scholarChainResearcher)
      case "ce1" =>
        StableIds.coauthorEdge(str(in(0)), str(in(1)), int(in(2)), int(in(3)), str(in(4)))
      case "am1" => StableIds.authorMention(source(in(0)), str(in(1)), int(in(2)))
      case "wf1" => StableIds.workFallback(source(in(0)), str(in(1)))
      case "vnf1" => StableIds.venueFallback(source(in(0)), str(in(1)))
      case "inf1" => StableIds.institutionFallback(source(in(0)), str(in(1)))
      case "tpf1" => StableIds.topicFallback(source(in(0)), str(in(1)))
      case "text" => Right(IdEncoding.textHash(str(in(0))))
      case "ch1" =>
        StableIds.textUnit(
          str(in(0)),
          str(in(1)),
          DocumentType.fromWire(str(in(2))).get,
          if (in(3).isNull) None else Some(int(in(3))),
          str(in(4))
        )
      case "ge1" =>
        StableIds.graphEdge(
          GraphEdgeType.fromWire(str(in(0))).get,
          str(in(1)),
          str(in(2)),
          str(in(3)),
          list(in(4))
        )
      case "ev1" =>
        StableIds.evidence(
          EvidenceType.fromWire(str(in(0))).get,
          str(in(1)),
          optStr(in(2)),
          optStr(in(3)),
          if (in(4).isNull) None else Some(list(in(4)))
        )
      case "md1" => StableIds.matchDecision(str(in(0)), str(in(1)), str(in(2)), str(in(3)))
      case "au1" => StableIds.authorship(str(in(0)), str(in(1)), str(in(2)))
      case "qp1" => StableIds.queryPlan(str(in(0)), str(in(1)))
      case "eb1" => StableIds.evidenceBundle(str(in(0)), list(in(1)))
      case "cl1" => StableIds.claim(str(in(0)), int(in(1)), str(in(2)))
      case "an1" => StableIds.answer(str(in(0)), str(in(1)), str(in(2)))
      case other => Left(s"no dispatcher for vector kind '$other'")
    }

  test("the vector file is the hash-v1 family and covers every hashed kind") {
    assertEquals(doc("formulaFamily").str, "hash-v1")
    val kinds = vectors.map(_("kind").str).toSet
    val hashedKinds = IdKind.values.filter(_.shape == IdShape.Hashed).map(_.prefix.dropRight(1))
    assertEquals(hashedKinds.toSet -- kinds, Set.empty[String], "hashed kinds without a vector")
    assert(vectors.size >= 24, vectors.size)
  }

  vectors.zipWithIndex.foreach { (v, i) =>
    val kind = v("kind").str
    test(s"independent vector $i ($kind) equals the Scala result") {
      assertEquals(compute(kind, v("inputs").arr.toVector), Right(v("expected").str))
    }
  }

  test("frozen sample IDs agree with the independent vectors") {
    val expected = vectors.map(_("expected").str).toSet
    Vector(
      Samples.researcherB,
      Samples.coauthorEdgeId,
      Samples.mention1,
      Samples.mention2,
      Samples.chunkId,
      Samples.matchDecisionId,
      Samples.authorship.authorshipId,
      Samples.queryId,
      Samples.graphEdge.edgeId,
      Samples.edgeEvidence.evidenceId,
      Samples.answerClaim.claimId
    ).foreach(id => assert(expected.contains(id), s"sample ID $id has no independent vector"))
  }
}
