package scholarchain.core.model

/**
 * The year of one member source work of a resolved work: its `recordWorkId` (the work ID of its own
 * source record) and its year, if dated (`MentionTeam.year` or `WorkRecord.year` of that source
 * work).
 */
final case class MemberWorkYear(recordWorkId: String, year: Option[Int])

/**
 * The year of a resolved work and whether its dated members disagree (CONTRACTS.md section 5.12.1).
 * `disagreement` is true when two or more members carry different dated years; it is a counted
 * diagnostic (`IntegrityViolation` code `RESOLVED_WORK_YEAR_DISAGREEMENT`), never a failure.
 * `invalidYearIgnored` is true when at least one considered member carried a year outside
 * 1000..9999 (`ResolvedWorkYear.MinYear`..`MaxYear`); such a year is ignored (the member counts as
 * undated). It is a counted diagnostic like `disagreement` and never a failure. It defaults to
 * false, so existing two-argument constructions are unchanged (work order C1C2R2 item 4).
 */
final case class ResolvedYear(
    year: Option[Int],
    disagreement: Boolean,
    invalidYearIgnored: Boolean = false
)

/**
 * The one rule for the year of a multi-source resolved work (CONTRACTS.md section 5.12.1;
 * orchestrator ruling O3 F4, 2026-11-21). Every Phase 6 job uses it, so every job places a resolved
 * work in the same windows. Pure and deterministic.
 */
object ResolvedWorkYear {

  /** The smallest year accepted as a member year (four-digit years, CONTRACTS.md section 7). */
  val MinYear: Int = 1000

  /** The largest year accepted as a member year. */
  val MaxYear: Int = 9999

  /** True for a four-digit year (1000..9999). */
  def isValidYear(y: Int): Boolean = y >= MinYear && y <= MaxYear

  /**
   * The year of the resolved work `w`, given `members`: source work ID (`sw1:`) to that source
   * work's [[MemberWorkYear]]. The members considered are `w.clusterSourceWorkIds` found in
   * `members` (a member missing from the map counts as undated). The year is:
   *   1. among the members whose `recordWorkId` equals `w.resolvedWorkId` (the representatives),
   *      the smallest dated year;
   *   2. if no representative is dated, the smallest dated year among all members;
   *   3. otherwise undated (None).
   *
   * `disagreement` is true when the members' dated years are not all equal.
   *
   * Upstream records are validated to four-digit years; this rule relies on that. As a guard, a
   * member year outside 1000..9999 is ignored (the member counts as undated) and
   * `invalidYearIgnored` is set.
   */
  def of(w: ResolvedWork, members: Map[String, MemberWorkYear]): ResolvedYear = {
    val found = w.clusterSourceWorkIds.flatMap(members.get)
    val invalid = found.exists(_.year.exists(y => !isValidYear(y)))
    val dated = found.flatMap(_.year.filter(isValidYear))
    val representative =
      found.filter(_.recordWorkId == w.resolvedWorkId).flatMap(_.year.filter(isValidYear))
    val year =
      if (representative.nonEmpty) Some(representative.min)
      else if (dated.nonEmpty) Some(dated.min)
      else None
    ResolvedYear(year, dated.distinct.size > 1, invalid)
  }
}
