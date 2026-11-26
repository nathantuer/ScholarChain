package scholarchain.rag.runtime

import java.nio.file.{Files, Path, Paths}

import scholarchain.core.model.*

/** A model transport that replays scripted replies and records every prompt (no network). */
final class ScriptedTransport(replies: Vector[Either[ModelFailure, ModelReply]])
    extends ModelTransport {
  val modelId: String = "scripted-test-model"
  private var n = 0
  val prompts: scala.collection.mutable.ArrayBuffer[String] = scala.collection.mutable.ArrayBuffer()

  def calls: Int = n

  def complete(r: ModelRequest): Either[ModelFailure, ModelReply] = {
    prompts += r.prompt
    val reply = replies(math.min(n, replies.size - 1))
    n += 1
    reply
  }
}

object RuntimeTestSupport {

  def ok(text: String): Either[ModelFailure, ModelReply] = Right(
    ModelReply(text, Some(100L), Some(20L))
  )

  /** The repository root (the directory holding `prompts/`). */
  def repoRoot: Path = {
    var d = Paths.get("").toAbsolutePath
    while (d != null && !Files.exists(d.resolve("prompts/runtime"))) d = d.getParent
    assert(d != null, "prompts/runtime not found above the working directory")
    d
  }

  private def str(o: Option[String]): ujson.Value = o.fold(ujson.Null)(ujson.Str(_))

  def assertionJson(a: ClaimAssertion): ujson.Obj = ujson.Obj(
    "subjectId" -> a.subjectId,
    "predicate" -> a.predicate.wire,
    "value" -> a.value,
    "objectId" -> str(a.objectId),
    "measure" -> str(a.measure),
    "windowLabel" -> str(a.windowLabel),
    "metricScope" -> str(a.metricScope.map(_.wire)),
    "eligibilityFilters" -> ujson.Arr.from(
      a.eligibilityFilters.map(f =>
        ujson.Obj("kind" -> f.kind.wire, "value" -> f.value, "resolvedId" -> str(f.resolvedId))
      )
    ),
    "evidenceIds" -> ujson.Arr.from(a.evidenceIds.map(ujson.Str(_)))
  )

  /** A draft (`answer-draft-v1`) of claims. */
  def draftJson(claims: Vector[(String, Vector[String], Vector[ClaimAssertion])]): String =
    ujson
      .Obj(
        "schemaId" -> "answer-draft-v1",
        "claims" -> ujson.Arr.from(claims.map { (t, ev, as) =>
          ujson.Obj(
            "text" -> t,
            "evidenceIds" -> ujson.Arr.from(ev.map(ujson.Str(_))),
            "assertions" -> ujson.Arr.from(as.map(assertionJson))
          )
        })
      )
      .render()

  /** The draft JSON that restates an answer's claims (texts and assertions unchanged). */
  def draftOf(a: AnswerResponse): Vector[(String, Vector[String], Vector[ClaimAssertion])] =
    a.claims.map(c => (c.text, c.evidenceIds, c.assertions))
}
