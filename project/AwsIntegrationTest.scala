import sbt._
import sbt.Keys._

/**
 * The only run path for `RequiresAws` tests (human decision H8-6): the command
 * `awsIntegrationTest`. Each live run needs a recorded human approval; the build cannot check that
 * approval, only the explicit opt-in below.
 *
 * Usage (from a shell, after the approval is recorded):
 * {{{
 *   SCHOLARCHAIN_AWS_IT=1 SCHOLARCHAIN_AWS_IT_PROFILE=<approved profile> \
 *   SCHOLARCHAIN_AWS_IT_REGION=<region> sbt -batch "awsIntegrationTest [storage|rag] [Suite ...]"
 *   sbt -batch "awsIntegrationTest --dry-run [storage|rag] [Suite ...]"
 * }}}
 *
 * Default behaviour is unchanged: `check`, `test`, `<project>/test`, `testOnly` and every other
 * task keep `--exclude-tags=RequiresAws` and the full AWS isolation environment, and
 * verifyBuildPolicy asserts both. This command never changes the session: it evaluates its tests in
 * a transient state (appendWithoutSession) and returns the original state, so nothing persists
 * after it ends. It never runs markTestRun and never writes `.claude/.last-test-run`.
 *
 * Refusal: without `SCHOLARCHAIN_AWS_IT=1`, a named profile (`SCHOLARCHAIN_AWS_IT_PROFILE`, not
 * `default`) and a Region (`SCHOLARCHAIN_AWS_IT_REGION`), the command fails before it compiles or
 * runs anything. `--dry-run` only prints the selection and the warning; it evaluates no task, forks
 * no JVM, and needs no opt-in, so it cannot reach AWS.
 *
 * Forked JVM environment: the project's normal `Test / envVars` (the full isolation map), minus the
 * two `/dev/null` file overrides (AWS_CONFIG_FILE, AWS_SHARED_CREDENTIALS_FILE) so that the SDK can
 * resolve the named profile from the caller's AWS configuration, plus the profile name and Region
 * (see [[forkEnv]]). Instance metadata stays disabled and every static, container, web-identity,
 * bearer-token and Anthropic credential variable stays blank, so the named profile is the only
 * credential source. VOYAGE_API_KEY stays blank in rag; put the Voyage key in a variable with
 * another name and pass that name in SCHOLARCHAIN_LIVE_VOYAGE_KEY_ENV. The command reads no
 * credential; every suite-specific variable (SCHOLARCHAIN_STORAGE_IT_CONFIRM,
 * SCHOLARCHAIN_STORAGE_IT_CONFIG, SCHOLARCHAIN_LIVE_*) reaches the forked JVM by inheritance from
 * the caller's environment, by name, unchanged.
 */
object AwsIntegrationTest {

  final val CommandName = "awsIntegrationTest"
  final val OptInVar = "SCHOLARCHAIN_AWS_IT"
  final val OptInValue = "1"
  final val ProfileVar = "SCHOLARCHAIN_AWS_IT_PROFILE"
  final val RegionVar = "SCHOLARCHAIN_AWS_IT_REGION"
  final val DryRunFlag = "--dry-run"

  /** Every RequiresAws suite, by sbt project id, in run order. */
  val suites: Seq[(String, Seq[String])] = Seq(
    "storage" -> Seq(
      "scholarchain.storage.aws.S3ObjectStoreIT",
      "scholarchain.storage.aws.DynamoDbTableIT",
      "scholarchain.storage.aws.NeptuneIT",
      "scholarchain.storage.aws.S3VectorsIT"
    ),
    "rag" -> Seq(
      "scholarchain.rag.live.TitanLiveIT",
      "scholarchain.rag.live.VoyageLiveIT",
      "scholarchain.rag.live.RetrievalLiveIT"
    )
  )

  /** The isolation entries the opt-in path removes; every other isolation entry is kept. */
  val releasedIsolationKeys: Set[String] = Set("AWS_CONFIG_FILE", "AWS_SHARED_CREDENTIALS_FILE")

  private val profilePattern = """^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$""".r
  private val regionPattern = """^[a-z]{2}(-[a-z]+)+-[0-9]+$""".r
  private val refusedProfiles = Set("default", "scholarchain-no-aws")

  final case class Selection(dryRun: Boolean, plan: Seq[(String, Seq[String])])

  /** Parses `[--dry-run] [project] [Suite ...]`; suites by simple or fully qualified name. */
  def parse(args: Seq[String]): Either[String, Selection] = {
    val dryRun = args.contains(DryRunFlag)
    val rest = args.filterNot(_ == DryRunFlag)
    rest.find(_.startsWith("-")) match {
      case Some(opt) => Left(s"unknown option '$opt' (only $DryRunFlag is accepted)")
      case None =>
        val projects = suites.map(_._1).toSet
        val (scope, names) = rest.headOption match {
          case Some(p) if projects(p) => (suites.filter(_._1 == p), rest.tail)
          case _ => (suites, rest)
        }
        def matches(fqcn: String, n: String) = fqcn == n || fqcn.endsWith("." + n)
        val unknown = names.filterNot(n => scope.exists(_._2.exists(matches(_, n))))
        if (unknown.nonEmpty)
          Left(
            s"unknown RequiresAws suite(s) ${unknown.mkString(", ")}; known: " +
              scope.flatMap(_._2).mkString(", ")
          )
        else {
          val plan =
            if (names.isEmpty) scope
            else
              scope
                .map { case (p, ss) => p -> ss.filter(s => names.exists(matches(s, _))) }
                .filter(_._2.nonEmpty)
          Right(Selection(dryRun, plan))
        }
    }
  }

  /**
   * The explicit opt-in. Right((profile, region)) only when OptInVar is exactly "1", ProfileVar
   * names a profile other than `default`, and RegionVar is a Region name. Reads no credential.
   */
  def gate(env: Map[String, String]): Either[String, (String, String)] = {
    val optIn = env.get(OptInVar)
    val profile = env.get(ProfileVar).map(_.trim).getOrElse("")
    val region = env.get(RegionVar).map(_.trim).getOrElse("")
    if (!optIn.contains(OptInValue))
      Left(s"$OptInVar is not set to $OptInValue (explicit opt-in required)")
    else if (profile.isEmpty) Left(s"$ProfileVar is not set (a named AWS profile is required)")
    else if (refusedProfiles(profile) || profilePattern.findFirstIn(profile).isEmpty)
      Left(s"$ProfileVar must name an approved profile (not '${refusedProfiles.mkString("', '")}')")
    else if (regionPattern.findFirstIn(region).isEmpty)
      Left(s"$RegionVar is not set to an AWS Region name (for example eu-west-1)")
    else Right((profile, region))
  }

  /** The forked test JVM environment of the opt-in path; `base` is the project's Test / envVars. */
  def forkEnv(base: Map[String, String], profile: String, region: String): Map[String, String] =
    (base -- releasedIsolationKeys) ++ Map(
      "AWS_PROFILE" -> profile,
      "AWS_DEFAULT_PROFILE" -> profile,
      "AWS_REGION" -> region,
      "AWS_DEFAULT_REGION" -> region,
      "SCHOLARCHAIN_STORAGE_IT_PROFILE" -> profile,
      "SCHOLARCHAIN_LIVE_AWS_PROFILE" -> profile,
      "SCHOLARCHAIN_LIVE_AWS_REGION" -> region
    )

  /**
   * Policy self-check (verifyBuildPolicy): the opt-in path keeps every isolation entry except the
   * released file keys and the profile and Region, and the gate refuses an empty environment and a
   * missing or `default` profile.
   */
  def checkPolicy(isolation: Map[String, String]): Seq[String] = {
    val env = forkEnv(isolation, "policy-check", "eu-west-1")
    val overridden = Set("AWS_PROFILE", "AWS_DEFAULT_PROFILE")
    val kept = isolation.toSeq.sorted.collect {
      case (k, v) if !releasedIsolationKeys(k) && !overridden(k) && !env.get(k).contains(v) =>
        s"$CommandName must keep isolation entry $k"
    }
    val metadata =
      if (env.get("AWS_EC2_METADATA_DISABLED").contains("true")) Nil
      else Seq(s"$CommandName must keep AWS_EC2_METADATA_DISABLED=true")
    val ok = Map(OptInVar -> OptInValue, ProfileVar -> "p", RegionVar -> "eu-west-1")
    val gates = Seq(
      "an empty environment" -> Map.empty[String, String],
      "a missing opt-in" -> (ok - OptInVar),
      "opt-in 'true'" -> (ok + (OptInVar -> "true")),
      "a missing profile" -> (ok - ProfileVar),
      "the default profile" -> (ok + (ProfileVar -> "default")),
      "a missing Region" -> (ok - RegionVar)
    ).collect { case (what, e) if gate(e).isRight => s"$CommandName gate must refuse $what" }
    val accepts =
      if (gate(ok).isRight) Nil else Seq(s"$CommandName gate must accept a complete opt-in")
    kept ++ metadata ++ gates ++ accepts
  }

  private def show(plan: Seq[(String, Seq[String])]): String =
    plan.map { case (p, ss) => s"$p: ${ss.mkString(", ")}" }.mkString("; ")

  private def warning(profile: String, region: String): String =
    s"WARNING: $CommandName makes billable AWS calls (and a Voyage API call when VoyageLiveIT " +
      s"is selected) under profile '$profile' in $region; run it only with a recorded human " +
      "approval for this run."

  def command(tag: String): Command =
    Command.args(CommandName, "[--dry-run] [storage|rag] [Suite ...]") { (state, args) =>
      val log = state.log
      parse(args) match {
        case Left(err) =>
          log.error(s"$CommandName refused: $err")
          state.fail
        case Right(sel) if sel.dryRun =>
          log.info(s"$CommandName dry run (no task evaluated, nothing run): ${show(sel.plan)}")
          log.warn(warning(s"$$$ProfileVar", s"$$$RegionVar"))
          state
        case Right(sel) =>
          gate(sys.env) match {
            case Left(err) =>
              log.error(s"$CommandName refused before compiling or running any test: $err")
              state.fail
            case Right((profile, region)) =>
              log.info(s"$CommandName will run: ${show(sel.plan)}")
              log.warn(warning(profile, region))
              runPlan(state, sel.plan, tag, profile, region)
          }
      }
    }

  private def runPlan(
      state: State,
      plan: Seq[(String, Seq[String])],
      tag: String,
      profile: String,
      region: String
  ): State = {
    val extracted = Project.extract(state)
    val exclude = Tests.Argument(TestFrameworks.MUnit, s"--exclude-tags=$tag")
    val include = Tests.Argument(TestFrameworks.MUnit, s"--include-tags=$tag")
    // Projects run in order; the first failure stops the run (no further billable calls).
    val failures = plan.foldLeft(Seq.empty[String]) {
      case (failed, _) if failed.nonEmpty => failed
      case (_, (id, names)) =>
        val ref = ProjectRef(extracted.structure.root, id)
        val transient = extracted.appendWithoutSession(
          Seq(
            ref / Test / testOptions ~= (opts => opts.filterNot(_ == exclude) :+ include),
            ref / Test / envVars ~= (base => forkEnv(base, profile, region))
          ),
          state
        )
        val ex = Project.extract(transient)
        try {
          val (s1, defined) = ex.runTask(ref / Test / definedTestNames, transient)
          val missing = names.filterNot(defined.contains)
          if (missing.nonEmpty) Seq(s"$id: suite(s) not found: ${missing.mkString(", ")}")
          else {
            Project.extract(s1).runInputTask(ref / Test / testOnly, " " + names.mkString(" "), s1)
            Nil
          }
        } catch {
          case e: Exception => Seq(s"$id: ${Option(e.getMessage).getOrElse(e.toString)}")
        }
    }
    failures.foreach(f => state.log.error(s"$CommandName: $f"))
    // The original state: the transient settings never reach the session.
    if (failures.isEmpty) state else state.fail
  }
}
