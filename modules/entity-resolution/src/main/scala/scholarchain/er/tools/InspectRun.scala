package scholarchain.er.tools

import java.nio.file.Paths

import scholarchain.core.ids.{Namespace, RunIdGenerator}
import scholarchain.core.model.{SourceType, WorkRecord}
import scholarchain.er.decision.{DecisionContext, Pipeline}
import scholarchain.er.exact.{ConflictGroups, ExactNamespace}
import scholarchain.er.input.{Bibliography, CuratedIndex}
import scholarchain.er.scoring.ScoringPolicy

/**
 * A read-only inspection of one Hadoop run of a local curated root (ER.md section 10.6). It prints
 * counts to standard output and writes nothing:
 *   - index counts and record coverage;
 *   - the NIT-R3 check: how many `WorkRecord` and `AuthorMention` identifier field values have a
 *     matching `ExactIdentifierOccurrence` of the same entity (by normalized value);
 *   - a smoke run of [[Pipeline.decideAll]] under `er-v1`: decisions per outcome and path.
 *
 * Usage: `sbt "entityResolution/runMain scholarchain.er.tools.InspectRun <root> <hadoop run>"`. The
 * decision run ID is a fixed seeded ID and the decision time a fixed instant; no decision is
 * stored.
 */
object InspectRun {

  /** One identifier field value of an entity: (entity ID, namespace, normalized value). */
  type FieldValue = (String, ExactNamespace, String)

  private def norm(ns: ExactNamespace, v: String): String = ns.normalize(v).getOrElse(v)

  /** Identifier field values carried by works and mentions (the NIT-R3 population). */
  def fieldValues(b: Bibliography): Vector[FieldValue] = {
    val works = b.works.toVector.flatMap { (sw, w: WorkRecord) =>
      w.doi.map(d => (sw, ExactNamespace.Doi, norm(ExactNamespace.Doi, d))).toVector ++
        w.arxivId.map(a => (sw, ExactNamespace.Arxiv, norm(ExactNamespace.Arxiv, a))).toVector ++
        (if (w.source == SourceType.OpenAlex && w.sourceRecordId.startsWith("W"))
           Vector(
             (sw, ExactNamespace.OpenAlexWork, norm(ExactNamespace.OpenAlexWork, w.sourceRecordId))
           )
         else Vector.empty)
    }
    val mentions = b.mentions.toVector.flatMap { (am, m) =>
      m.orcid.map(o => (am, ExactNamespace.Orcid, norm(ExactNamespace.Orcid, o))).toVector ++
        m.sourceAuthorIds.collect {
          case e if e.namespace == Namespace.Orcid.key =>
            (am, ExactNamespace.Orcid, norm(ExactNamespace.Orcid, e.id))
          case e if e.namespace == Namespace.OpenAlex.key && e.id.startsWith("A") =>
            (am, ExactNamespace.OpenAlexAuthor, norm(ExactNamespace.OpenAlexAuthor, e.id))
        }
    }
    (works ++ mentions).distinct
  }

  /** Per namespace: (field values, values with a matching occurrence). */
  def nitR3(index: CuratedIndex): Vector[(ExactNamespace, Int, Int)] = {
    val occ: Set[FieldValue] = index.occurrences.flatMap { o =>
      ConflictGroups.classify(o).map((ns, id) => (id, ns, norm(ns, o.value)))
    }.toSet
    val fields = fieldValues(index.bibliography)
    ExactNamespace.values.toVector.map { ns =>
      val xs = fields.filter(_._2 == ns)
      (ns, xs.size, xs.count(occ.contains))
    }
  }

  /** Reason codes counted by the smoke run (besides every `AUTHORITATIVE*` code). */
  val ReportedReasons: Set[String] = Set(
    "LLM_ELIGIBLE",
    Pipeline.Reasons.InsufficientEvidence,
    Pipeline.Reasons.NameOnlyEvidence,
    Pipeline.Reasons.ScoreAcceptCapped,
    Pipeline.Reasons.LlmBandCapped,
    Pipeline.Reasons.WorkGuardTitle,
    Pipeline.Reasons.WorkGuardAuthors,
    Pipeline.Reasons.GenericWorkEvidence,
    Pipeline.Reasons.WorkBibliographicEqual,
    Pipeline.Reasons.MentionLinkedWork,
    scholarchain.er.features.Features.MultiValuedCode
  )

  def main(args: Array[String]): Unit = {
    require(args.length == 2, "usage: InspectRun <curated root> <hadoop run ID or label>")
    val index = CuratedIndex.load(Paths.get(args(0)), args(1)).fold(e => sys.error(e), identity)
    println(s"run=${index.run.getOrElse("")}")
    println(s"candidates=${index.candidates.size} errors=${index.errors.size}")
    println(s"skippedDirectories=${index.skippedDirectories.size} unreadRuns=${index.unreadRuns}")
    index.recordCoverage.foreach(c =>
      println(s"coverage ${c.recordType} ${c.recordCount} ${c.status}")
    )
    nitR3(index).foreach((ns, n, m) =>
      println(s"nit-r3 ${ns.key} fieldValues=$n withOccurrence=$m")
    )
    index.bibliography.differingDuplicates.foreach((t, n) =>
      println(s"differing-duplicates $t keys=$n")
    )
    val conflicts = ConflictGroups.detect(index.occurrences)
    println(s"conflictGroups=${conflicts.conflictGroups.size}")
    val ctx = DecisionContext(RunIdGenerator.seeded(1L).nextRunId(), "2026-01-01T00:00:00Z")
    Pipeline.decideAll(index, conflicts, ScoringPolicy.V1, ctx) match {
      case Left(e) => println(s"pipeline error: $e")
      case Right(ds) =>
        println(s"decisions=${ds.size}")
        ds.groupBy(d => (d.rulesFired.head, d.decision.toString))
          .toVector
          .sortBy(_._1)
          .foreach { case ((p, o), xs) => println(s"smoke $p $o ${xs.size}") }
        ds.flatMap(_.reasonCodes)
          .filter(r => ReportedReasons.contains(r) || r.startsWith("AUTHORITATIVE"))
          .groupBy(identity)
          .toVector
          .sortBy(_._1)
          .foreach((r, xs) => println(s"reason $r ${xs.size}"))
    }
  }
}
