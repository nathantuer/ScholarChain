package scholarchain.rag.runtime

import java.nio.charset.StandardCharsets

/**
 * The versioned prompts and JSON schemas of the runtime (RAG.md section 13.6). The sources of
 * record are `prompts/runtime` and `prompts/schemas`; byte-identical copies are packaged as rag
 * resources (`scholarchain/rag/runtime`) so the runtime reads them from its classpath, and a test
 * checks that the copies equal the sources.
 */
object RuntimeArtifacts {

  val AnswerDraftSchemaId: String = "answer-draft-v1"
  val QueryPlanSchemaId: String = "query-plan-v1"
  val AnswerPromptId: String = "answer-synthesis"
  val PlannerPromptId: String = "query-planner"
  val PromptVersion: String = "v1"

  /** Fixed answer templates of the deterministic renderer (RAG.md section 13.8). */
  val TemplatesId: String = "answer-templates"
  val TemplatesVersion: String = "rag-answer-templates-v1"

  /** `modelVersion` and audit `modelVersion` of the offline deterministic synthesizer. */
  val DeterministicVersion: String = "rag-deterministic-synthesizer-v1"

  val GrammarPlannerVersion: String = "rag-grammar-planner-v1"
  val LlmPlannerVersion: String = "rag-llm-planner-v1"

  /** Resource names (also the file names under `prompts`). */
  val Files: Vector[(String, String)] = Vector(
    "prompts/schemas/answer-draft-v1.json" -> "answer-draft-v1.json",
    "prompts/schemas/query-plan-v1.json" -> "query-plan-v1.json",
    "prompts/runtime/answer-synthesis-v1.md" -> "answer-synthesis-v1.md",
    "prompts/runtime/query-planner-v1.md" -> "query-planner-v1.md"
  )

  /** The text of a packaged artifact. */
  def resource(name: String): Either[String, String] =
    Option(getClass.getResourceAsStream(s"/scholarchain/rag/runtime/$name")) match {
      case None => Left(s"missing runtime resource $name")
      case Some(in) =>
        try Right(new String(in.readAllBytes(), StandardCharsets.UTF_8))
        finally in.close()
    }

  lazy val answerDraftSchema: Either[String, JsonSchemaLite] =
    resource("answer-draft-v1.json").flatMap(JsonSchemaLite(_))

  lazy val queryPlanSchema: Either[String, JsonSchemaLite] =
    resource("query-plan-v1.json").flatMap(JsonSchemaLite(_))

  /** A prompt with its header (`prompt-id`, `version`, `output-schema`) and template body. */
  final case class Prompt(id: String, version: String, outputSchema: String, body: String) {

    /**
     * The body with each `{{KEY}}` replaced by its value, in one pass over the body (review R-P9
     * n2): inserted text is never scanned again, so a `{{FACTS}}` inside the question stays text.
     * Values are inserted as data between the prompt's delimiters; delimiter tags and `{{`/`}}`
     * inside a value are neutralized first.
     */
    def render(values: Map[String, String]): String =
      Prompt.Placeholder.replaceAllIn(
        body,
        m =>
          scala.util.matching.Regex.quoteReplacement(
            values.get(m.group(1)).fold(m.matched)(Prompt.neutralize)
          )
      )
  }

  object Prompt {

    private val Tags = Vector("question", "facts", "context")

    private[runtime] val Placeholder = "\\{\\{([A-Z][A-Z0-9_]*)\\}\\}".r

    /**
     * Replaces any delimiter tag (`<question>`, `</facts>` and so on, any case) inside untrusted
     * text, so retrieved or user text can never close its data block, and splits every `{{` and
     * `}}` (`{ {`, `} }`) so untrusted text never holds a placeholder (review R-P9 n2).
     */
    def neutralize(s: String): String =
      Tags
        .foldLeft(s)((acc, t) =>
          acc.replaceAll(s"(?i)<\\s*/?\\s*$t\\s*>", s"[${t.toUpperCase}-TAG]")
        )
        .replaceAll("\\{(?=\\{)", "{ ")
        .replaceAll("\\}(?=\\})", "} ")

    def parse(text: String): Either[String, Prompt] = {
      val lines = text.split("\n", -1).toVector
      val header = lines.takeWhile(_.strip().nonEmpty)
      val kv = header.flatMap { l =>
        l.split(":", 2) match {
          case Array(k, v) => Some(k.strip() -> v.strip())
          case _ => None
        }
      }.toMap
      for {
        id <- kv.get("prompt-id").toRight("prompt header lacks prompt-id")
        v <- kv.get("version").toRight("prompt header lacks version")
        s <- kv.get("output-schema").toRight("prompt header lacks output-schema")
      } yield Prompt(id, v, s, lines.drop(header.size + 1).mkString("\n"))
    }
  }

  lazy val answerPrompt: Either[String, Prompt] =
    resource("answer-synthesis-v1.md").flatMap(Prompt.parse)

  lazy val plannerPrompt: Either[String, Prompt] =
    resource("query-planner-v1.md").flatMap(Prompt.parse)
}
