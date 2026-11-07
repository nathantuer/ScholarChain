package scholarchain.tests

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.model.SourceType

/**
 * NEW-L8 (1): every snapshot label in the committed real-sample sidecars passes core's S3a check
 * (`StableIds.isSnapshotLabel`), follows the S3a mapping for its declared label kind, and yields a
 * dataset-snapshot ID (`ds1:`) that core validates.
 *
 * Inputs: `datasets/samples/` real-sample provenance sidecars (committed artefacts, read-only).
 */
class DatasetSnapshotLabelContractSuite extends munit.FunSuite {

  import DatasetArtefacts.*

  private val IsoDate = "^[0-9]{4}-[0-9]{2}-[0-9]{2}$".r
  private val Slug = "^[a-z0-9]+(?:-[a-z0-9]+)*$".r

  test("real-sample sidecars are present for the selected real sources") {
    val keys = sidecars.map(_.sourceKey).toSet
    assert(sidecars.nonEmpty, s"no real-sample sidecars found under ${path("datasets/samples")}")
    for (k <- Seq("dblp", "openalex", "crossref"))
      assert(keys.contains(k), s"no real-sample sidecar for '$k'; found ${sidecars.map(_.name)}")
  }

  test("every sidecar source_key is a core manifest key") {
    for (s <- sidecars)
      assert(
        SourceType.fromManifestKey(s.sourceKey).isDefined,
        s"${s.name}: source_key '${s.sourceKey}' is not a core SourceType manifest key"
      )
  }

  test("every real-sample snapshot label passes StableIds.isSnapshotLabel (S3a)") {
    val bad = sidecars.filterNot(s => StableIds.isSnapshotLabel(s.label))
    assert(
      bad.isEmpty,
      bad.map(s => s"${s.name}: '${s.label}'").mkString("rejected labels: ", "; ", "")
    )
  }

  test("every real-sample snapshot label follows the S3a mapping for its label_kind") {
    for (s <- sidecars) {
      val ok = s.labelKind match {
        case "rolling" => s.label == s"rolling-${s.retrievalDate}"
        case "api" => s.label == s"api-${s.retrievalDate}"
        case "release-date" => IsoDate.matches(s.label)
        case "release-name" => Slug.matches(s.label)
        case _ => false
      }
      assert(
        ok,
        s"${s.name}: label '${s.label}' does not follow S3a for kind '${s.labelKind}' " +
          s"(retrieval_date ${s.retrievalDate})"
      )
      assert(IsoDate.matches(s.retrievalDate), s"${s.name}: retrieval_date '${s.retrievalDate}'")
    }
  }

  test("every real-sample snapshot yields a ds1 dataset-snapshot ID that core validates") {
    for (s <- sidecars) {
      val source = SourceType.fromManifestKey(s.sourceKey).getOrElse(fail(s"${s.name}: source"))
      val id = StableIds.datasetSnapshot(source, s.label)
      assertEquals(id, Right(s"ds1:${s.sourceKey}:${s.label}"), s.name)
      id.foreach(v => assertEquals(StableIds.validate(IdKind.DatasetSnapshot, v), Right(()), v))
    }
  }

  test("each sidecar describes an existing sample file whose name it records") {
    for (s <- sidecars) {
      assert(java.nio.file.Files.isRegularFile(s.sampleFile), s"${s.name}: missing ${s.sampleFile}")
      assertEquals(s.json("sample_file").str, s.sampleFile.getFileName.toString, s.name)
      assertEquals(s.json("kind").str, "real", s.name)
    }
  }
}
