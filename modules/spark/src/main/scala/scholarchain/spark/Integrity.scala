package scholarchain.spark

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.DataFrame
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.IdEncoding
import scholarchain.core.model.{IntegrityViolation, SchemaVersions, TimeWindow}

/** Edges whose endpoints both have a node, and a violation for every other edge. */
final case class EndpointCheck(kept: DataFrame, violations: RDD[IntegrityViolation], missing: Long)

/**
 * Edge integrity (work order S1 item 5): every edge endpoint is anti-joined against the node IDs. A
 * missing endpoint gives one `EDGE_ENDPOINT_MISSING` violation per edge, and the edge is not
 * written. The violation's provenance cites the edge's `sourceEvidenceIds`.
 */
object Integrity {

  /**
   * Splits `edges` (rows of `OutputRows.GraphEdgeSchema`) by whether `fromId` and `toId` are in
   * `nodeIds` (one column `id`). Shuffles: two left joins on the endpoint keys (the node ID table
   * is hashed or sort-merged by Spark's planner; it is not assumed small). `count` returns a
   * scalar.
   */
  def endpoints(
      ctx: RunContext,
      edges: DataFrame,
      nodeIds: DataFrame
  ): EndpointCheck = {
    val from = nodeIds.select(col("id").as("fromNode"))
    val to = nodeIds.select(col("id").as("toNode"))
    val flagged = edges
      .join(from, edges("fromId") === from("fromNode"), "left")
      .join(to, edges("toId") === to("toNode"), "left")
      .persist(StorageLevel.MEMORY_AND_DISK)
    val ok = col("fromNode").isNotNull && col("toNode").isNotNull
    val kept = flagged.filter(ok).select(edges.columns.map(col)*)
    val bad = flagged.filter(!ok)
    // Bounded: a scalar.
    val missing = bad.count()
    val violations = bad.rdd.map { r =>
      val edgeId = r.getAs[String]("edgeId")
      val fromId = r.getAs[String]("fromId")
      val toId = r.getAs[String]("toId")
      val tpe = r.getAs[String]("edgeType")
      val absent = Seq(
        Option.when(r.getAs[String]("fromNode") == null)(s"from $fromId"),
        Option.when(r.getAs[String]("toNode") == null)(s"to $toId")
      ).flatten.mkString(" and ")
      val evidence =
        Option(r.getAs[scala.collection.Seq[String]]("sourceEvidenceIds"))
          .map(_.toVector)
          .getOrElse(Vector.empty)
      val prov = r.getAs[org.apache.spark.sql.Row]("provenance")
      val ups =
        Option(prov.getAs[scala.collection.Seq[org.apache.spark.sql.Row]]("upstreamSnapshots"))
          .map(_.toVector.map(OutputRows.snapshotRef))
          .getOrElse(Vector.empty)
      IntegrityViolation(
        code = IntegrityViolation.EdgeEndpointMissing,
        schemaVersion = SchemaVersions.Current,
        windowLabel = TimeWindow.AllLabel,
        entityIds = IdEncoding.sortedDistinct(Seq(edgeId, fromId, toId)),
        detail = s"$tpe edge $edgeId has no node for its endpoint $absent; the edge is not written",
        policyVersion = ctx.policyVersion,
        // The dropped edge is never written, so its own ge1: ID would not resolve; the provenance
        // cites the records the edge was derived from (its sourceEvidenceIds; review R-S1 F3).
        provenance = ctx.provenance(evidence, ups :+ ctx.erSnapshot)
      )
    }
    EndpointCheck(kept, violations, missing)
  }
}
