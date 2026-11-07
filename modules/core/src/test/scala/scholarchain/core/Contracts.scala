package scholarchain.core

import java.nio.charset.StandardCharsets

import scholarchain.core.model.*
import scholarchain.core.validation.{Validator, Validators}
import upickle.default.ReadWriter

/** One frozen wire example: its resource file and the sample value it must equal. */
final case class Contract[A](file: String, sample: A)(using
    val rw: ReadWriter[A],
    val validator: Validator[A]
)

object Contracts {
  import Validators.given

  val Dir = "/contracts/v1/"

  val all: Vector[Contract[?]] = Vector(
    Contract("provenance.json", Samples.dblpProvenance),
    Contract("author-mention.json", Samples.linkedAuthorMention2),
    Contract("work-record.json", Samples.workRecord),
    Contract("canonical-researcher.json", Samples.canonicalResearcher),
    Contract("authorship-record.json", Samples.authorship),
    Contract("publication-team.json", Samples.publicationTeam),
    Contract("coauthor-pair-candidate.json", Samples.pairCandidate),
    Contract("coauthor-edge.json", Samples.coauthorEdge),
    Contract("researcher-metrics.json", Samples.researcherMetrics),
    Contract("venue.json", Samples.venue),
    Contract("institution.json", Samples.institution),
    Contract("topic.json", Samples.topic),
    Contract("match-decision.json", Samples.matchDecision),
    Contract("graph-node.json", Samples.graphNode),
    Contract("graph-edge.json", Samples.graphEdge),
    Contract("evidence-item.json", Samples.chunkEvidence),
    Contract("evidence-bundle.json", Samples.evidenceBundle),
    Contract("query-plan.json", Samples.queryPlan),
    Contract("answer-claim.json", Samples.answerClaim),
    Contract("answer-response.json", Samples.answerResponse),
    Contract("run-manifest.json", Samples.runManifest)
  )

  /** Reads a test resource as UTF-8 text, exactly as stored. */
  def resource(path: String): String = {
    val in = getClass.getResourceAsStream(path)
    assert(in != null, s"missing test resource $path")
    try new String(in.readAllBytes(), StandardCharsets.UTF_8)
    finally in.close()
  }
}
