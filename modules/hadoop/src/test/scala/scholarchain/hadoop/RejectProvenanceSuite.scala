package scholarchain.hadoop

import scholarchain.hadoop.common.{PathInfo, RejectReasons, Values}
import scholarchain.hadoop.jobs.JobSupport

/**
 * Review R1 MINOR-2: rejects of jobs 2 and 3 name their real input file, line offset, source and
 * snapshot (from the input path's `source=` and `snapshot=` segments), never an empty URI, an empty
 * snapshot or a hard-coded DBLP.
 */
class RejectProvenanceSuite extends munit.FunSuite {

  private val works =
    "file:/tmp/out/curated/works/source=dblp/snapshot=synthetic-phase4/run=run-0000/part-r-00001.jsonl.gz"
  private val teams =
    "file:/tmp/out/curated/mention-teams/source=scholarchain/snapshot=run-0000/run=run-0000/part-r-00000.jsonl.gz"
  private val openalex =
    "file:/tmp/out/curated/works/source=openalex/snapshot=2026-11-01/run=run-0000/part-r-00000.jsonl.gz"

  test("PathInfo reads the source wire value and the snapshot label from the path") {
    assertEquals((PathInfo.source(works), PathInfo.snapshot(works)), ("DBLP", "synthetic-phase4"))
    assertEquals((PathInfo.source(teams), PathInfo.snapshot(teams)), ("SCHOLARCHAIN", "run-0000"))
    assertEquals(PathInfo.source(openalex), "OPENALEX")
    assertEquals((PathInfo.source("file:/tmp/x.jsonl"), PathInfo.snapshot("file:/tmp/x")), ("", ""))
  }

  test("a map-side line reject carries the input URI, line offset, source and snapshot") {
    val e = JobSupport.lineReject(teams, 42L, "{not json", RejectReasons.SchemaFailure, "bad")
    assertEquals(
      (e.inputUri, e.locator, e.sortOffset, e.source, e.snapshot),
      (teams, "line-offset=42", 42L, "SCHOLARCHAIN", "run-0000")
    )
    val o = JobSupport.lineReject(openalex, 0L, "x", RejectReasons.SchemaFailure, "bad")
    assertEquals(o.source, "OPENALEX")
  }

  test("a reduce-side conflict reject carries the URI and offset where the line was read") {
    val v = Values.located(works, 1234L, """{"a":1}""").toString
    val loc = Values.parseLocated(v)
    assertEquals(loc, Values.Loc(works, 1234L, """{"a":1}"""))
    val e = JobSupport.conflictReject(loc, "sw1:abc")
    assertEquals(
      (e.inputUri, e.locator, e.source, e.snapshot, e.recordId, e.excerpt),
      (works, "line-offset=1234", "DBLP", "synthetic-phase4", Some("sw1:abc"), """{"a":1}""")
    )
    // sorting located values orders them by input URI, then numeric offset
    val sorted = Vector(
      Values.located(works, 10L, "b"),
      Values.located(works, 9L, "a"),
      Values.located(teams, 1L, "c")
    ).map(_.toString).sorted.map(Values.parseLocated).map(l => (l.uri, l.offset))
    assertEquals(sorted, Vector((teams, 1L), (works, 9L), (works, 10L)))
  }
}
