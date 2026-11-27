package scholarchain.core.ids

import java.util.UUID

/**
 * Run ID source (CONTRACTS.md section 3.7). A run ID is `run1:` followed by a random UUID version 4
 * in lowercase canonical form. It contains no timestamp. Generators are injected so that tests are
 * deterministic. Status: approved by the human 2026-11-07 (D1, CONTRACTS.md section 10 item 2).
 */
trait RunIdGenerator {
  def nextRunId(): String
}

object RunIdGenerator {

  /** Production generator: `java.util.UUID.randomUUID` (a cryptographically strong source). */
  val secureRandom: RunIdGenerator = () => RunIds.render(UUID.randomUUID())

  /**
   * Deterministic generator for tests: 128 bits from `java.util.Random(seed)`, with the UUID
   * version (4) and IETF variant bits set. Never use outside tests.
   */
  def seeded(seed: Long): RunIdGenerator = {
    val rnd = new java.util.Random(seed)
    () => {
      val msb = (rnd.nextLong() & ~0xf000L) | 0x4000L
      val lsb = (rnd.nextLong() & 0x3fffffffffffffffL) | 0x8000000000000000L
      RunIds.render(new UUID(msb, lsb))
    }
  }
}

object RunIds {
  val Prefix = "run1:"

  private val Pattern =
    "^run1:[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$".r

  /** Renders a version-4 UUID as a run ID. */
  def render(uuid: UUID): String = {
    require(uuid.version() == 4 && uuid.variant() == 2, "run IDs require a version-4 UUID")
    Prefix + uuid.toString
  }

  def isValid(s: String): Boolean = Pattern.matches(s)

  /** Snapshot-label prefix of records derived by a run (shared contract S3a, amendment A1). */
  val SnapshotPrefix = "run-"

  private val SnapshotLabelPattern =
    "^run-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$".r

  /**
   * Snapshot label of the records a run derives: `run-<uuid>`, where `<uuid>` is the UUID of the
   * run ID `run1:<uuid>`. The run ID itself is not a label because it contains `:`.
   */
  def snapshotLabel(runId: String): Either[String, String] =
    if (isValid(runId)) Right(SnapshotPrefix + runId.stripPrefix(Prefix))
    else Left(s"malformed Run ID '$runId'")

  /** True when `s` is a `run-<lowercase UUID v4>` snapshot label. */
  def isRunSnapshotLabel(s: String): Boolean = SnapshotLabelPattern.matches(s)
}
