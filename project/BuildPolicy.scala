import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

import sbt._

/**
 * Executable build policy checked by `verifyBuildPolicy`, the first step of `sbt check` and a
 * precondition of `markTestRun`.
 *
 *   - The internal module graph equals the CLAUDE.md "Module boundaries" table exactly.
 *   - Every library dependency and every dependency override revision is an exact, non-floating
 *     version; so is every project's scalaVersion.
 *   - project/plugins.sbt contains only `addSbtPlugin(...)` entries with exact versions, and
 *     project/build.properties pins `sbt.version` to an exact version.
 *   - The Java runtime image in the ledger is pinned by tag and sha256 digest.
 *   - Ledger pins that are not JVM dependencies (Versions.pyyaml) are exact versions.
 *   - The scalafmt version in .scalafmt.conf equals Versions.scalafmt (ledger mirror).
 *   - Every project with tests forks its test JVM and sets the AWS isolation environment (at least
 *     the fixed Anthropic and AWS floors), and its default Test options exclude the RequiresAws tag
 *     and include no tag.
 *   - The awsIntegrationTest opt-in path (project/AwsIntegrationTest.scala) keeps instance metadata
 *     disabled and every other isolation entry, and its gate refuses without the opt-in.
 *   - The only *.sbt files sbt can load are ./build.sbt and project/plugins.sbt, and
 *     project/project/ holds nothing but sbt's own output (R2-L4). Checked on the file system, so
 *     .gitignore and git excludes cannot hide an extra meta-build input.
 *
 * Not checked (impractical inside the build): version ranges declared in transitive POMs (there is
 * no lockfile), and the meta-build's own transitive dependencies.
 */
object BuildPolicy {

  val verifyBuildPolicy = taskKey[Unit](
    "Fails unless the module graph, version pins, meta-build files, and scalafmt mirror obey policy."
  )

  /**
   * CLAUDE.md "Module boundaries", keyed by sbt project id. `tests` is the cross-module test
   * project (directory tests, human decision P6), which may depend on any module. `scholarchain` is
   * the aggregating root and has no classpath dependencies.
   */
  val allowedGraph: Map[String, Set[String]] = Map(
    "scholarchain" -> Set.empty,
    "core" -> Set.empty,
    "hadoop" -> Set("core"),
    "entityResolution" -> Set("core"),
    "sparkAnalytics" -> Set("core"),
    "storage" -> Set("core"),
    "rag" -> Set("core", "storage"),
    "services" -> Set("core", "rag", "storage"),
    "tests" -> Set(
      "core",
      "hadoop",
      "entityResolution",
      "sparkAnalytics",
      "storage",
      "rag",
      "services"
    )
  )

  def checkGraph(actual: Map[String, Set[String]]): Seq[String] = {
    val unknown = (actual.keySet -- allowedGraph.keySet).toSeq.sorted
      .map(p => s"project '$p' is not in the approved module table (CLAUDE.md)")
    val missing = (allowedGraph.keySet -- actual.keySet).toSeq.sorted
      .map(p => s"approved project '$p' is not defined in build.sbt")
    val wrong = actual.toSeq.sortBy(_._1).collect {
      case (p, deps) if allowedGraph.get(p).exists(_ != deps) =>
        s"project '$p' depends on ${deps.toSeq.sorted.mkString("[", ", ", "]")}, " +
          s"but CLAUDE.md allows exactly ${allowedGraph(p).toSeq.sorted.mkString("[", ", ", "]")}"
    }
    unknown ++ missing ++ wrong
  }

  // N.N[.N...][-qualifier]: the form the dependency-updater guard masks.
  private val exactVersion = """^[0-9]+(\.[0-9]+)+(-[A-Za-z0-9]+([.-][A-Za-z0-9]+)*)?$""".r

  private def isFloating(rev: String): Boolean = {
    val r = rev.toLowerCase
    r.contains("snapshot") || r.contains("latest") || r.contains("+") ||
    r.exists(c => c == '[' || c == ']' || c == '(' || c == ')' || c == ',')
  }

  def isExact(rev: String): Boolean =
    exactVersion.findFirstIn(rev).isDefined && !isFloating(rev)

  /** `kind` names the setting the modules came from, for example "dependencyOverrides". */
  def checkRevisions(deps: Seq[ModuleID], kind: String = "dependency"): Seq[String] =
    deps.distinct
      .filterNot(m => isExact(m.revision))
      .map(m => s"$kind ${m.organization}:${m.name} has non-exact version '${m.revision}'")

  def checkScalaVersions(versions: Seq[String]): Seq[String] =
    versions.distinct.filterNot(isExact).map(v => s"scalaVersion '$v' is not an exact version")

  private def lines(file: Path): Seq[String] =
    new String(Files.readAllBytes(file), StandardCharsets.UTF_8).split("\n", -1).toSeq

  private def isCommentOrBlank(l: String): Boolean = {
    val t = l.trim
    t.isEmpty || t.startsWith("//") || t.startsWith("#")
  }

  private val addSbtPluginLine =
    """^\s*addSbtPlugin\(\s*"([^"]+)"\s*%%?\s*"([^"]+)"\s*%\s*"([^"]+)"\s*\)\s*$""".r

  /**
   * project/plugins.sbt: every non-comment, non-blank line must be one `addSbtPlugin("org" % "name"
   * % "N.N.N")` with an exact version. Any other statement is rejected, so nothing can add an
   * unchecked dependency, resolver, or floating version to the meta-build.
   */
  def checkPluginLedger(root: Path): Seq[String] = {
    val file = root.resolve("project").resolve("plugins.sbt")
    if (!Files.isRegularFile(file)) Seq("project/plugins.sbt is missing")
    else
      lines(file).zipWithIndex.filterNot(li => isCommentOrBlank(li._1)).flatMap {
        case (addSbtPluginLine(_, _, rev), _) if isExact(rev) => Nil
        case (addSbtPluginLine(org, name, rev), i) =>
          Seq(s"project/plugins.sbt:${i + 1}: plugin $org:$name has non-exact version '$rev'")
        case (_, i) =>
          Seq(
            s"project/plugins.sbt:${i + 1}: only single-line addSbtPlugin(org % name % " +
              "\"N.N.N\") entries are allowed"
          )
      }
  }

  private val sbtVersionLine = """^\s*sbt\.version\s*=\s*(\S+)\s*$""".r

  /** project/build.properties: exactly one `sbt.version=N.N.N` line and nothing else. */
  def checkSbtVersionLedger(root: Path): Seq[String] = {
    val file = root.resolve("project").resolve("build.properties")
    if (!Files.isRegularFile(file)) Seq("project/build.properties is missing")
    else {
      val content = lines(file).zipWithIndex.filterNot(li => isCommentOrBlank(li._1))
      val versions = content.collect { case (sbtVersionLine(v), _) => v }
      val other = content.collect {
        case (l, i) if sbtVersionLine.findFirstIn(l).isEmpty =>
          s"project/build.properties:${i + 1}: only the sbt.version line is allowed"
      }
      val pin = versions match {
        case Seq(v) if isExact(v) => Nil
        case Seq(v) => Seq(s"project/build.properties: sbt.version '$v' is not an exact version")
        case vs => Seq(s"project/build.properties must set sbt.version once (found ${vs.size})")
      }
      pin ++ other
    }
  }

  /** A ledger value that is not a JVM dependency (for example Versions.pyyaml) is still exact. */
  def checkExactPin(label: String, version: String): Seq[String] =
    if (isExact(version)) Nil else Seq(s"$label '$version' is not an exact version")

  private val pinnedImage = """^[a-z0-9][a-z0-9._/-]*:[A-Za-z0-9._-]+@sha256:[0-9a-f]{64}$""".r

  def checkImagePin(label: String, image: String): Seq[String] =
    if (pinnedImage.findFirstIn(image).isDefined) Nil
    else Seq(s"$label '$image' is not pinned as name:tag@sha256:<64 hex>")

  /**
   * Fixed floor of the forked-test isolation environment for the Anthropic Java SDK 2.75.0 (review
   * finding R-DP3B MINOR-1). Each name is passed to System.getenv in the resolved jars (javap):
   * anthropic-java-core AnthropicBackend$Builder (API_KEY, AUTH_TOKEN, BASE_URL), ClientOptions
   * $Builder (CUSTOM_HEADERS, WEBHOOK_SIGNING_KEY), CredentialResolver$Companion and
   * ConfigurationFileProvider$Builder (PROFILE, FEDERATION_RULE_ID, ORGANIZATION_ID,
   * SERVICE_ACCOUNT_ID, WORKSPACE_ID, IDENTITY_TOKEN, IDENTITY_TOKEN_FILE), ConfigDir (CONFIG_DIR);
   * anthropic-java-aws AwsBackend$Builder (AWS_API_KEY, AWS_WORKSPACE_ID, AWS_BASE_URL);
   * anthropic-java-bedrock BedrockMantleBackend$Builder (BEDROCK_MANTLE_BASE_URL, AWS_API_KEY,
   * AWS_BEARER_TOKEN_BEDROCK) and BedrockBackend$Builder (AWS_BEARER_TOKEN_BEDROCK). The build's
   * isolation map must contain each entry with exactly this value, so removing one from build.sbt
   * fails verifyBuildPolicy.
   */
  val anthropicIsolationFloor: Map[String, String] = Map(
    "ANTHROPIC_API_KEY" -> "",
    "ANTHROPIC_AUTH_TOKEN" -> "",
    "ANTHROPIC_BASE_URL" -> "",
    "ANTHROPIC_CUSTOM_HEADERS" -> "",
    "ANTHROPIC_WEBHOOK_SIGNING_KEY" -> "",
    "ANTHROPIC_PROFILE" -> "",
    "ANTHROPIC_CONFIG_DIR" -> "/dev/null/scholarchain-no-anthropic",
    "ANTHROPIC_FEDERATION_RULE_ID" -> "",
    "ANTHROPIC_ORGANIZATION_ID" -> "",
    "ANTHROPIC_SERVICE_ACCOUNT_ID" -> "",
    "ANTHROPIC_WORKSPACE_ID" -> "",
    "ANTHROPIC_IDENTITY_TOKEN" -> "",
    "ANTHROPIC_IDENTITY_TOKEN_FILE" -> "",
    "ANTHROPIC_AWS_API_KEY" -> "",
    "ANTHROPIC_AWS_WORKSPACE_ID" -> "",
    "ANTHROPIC_AWS_BASE_URL" -> "",
    "ANTHROPIC_BEDROCK_MANTLE_BASE_URL" -> "",
    "AWS_BEARER_TOKEN_BEDROCK" -> ""
  )

  /**
   * Fixed floor of the AWS part of the forked-test isolation environment (work order B8-2): the
   * default Test configuration keeps exactly these values, so a change to build.sbt awsIsolationEnv
   * that weakens one fails verifyBuildPolicy. AWS_BEARER_TOKEN_BEDROCK is in the Anthropic floor.
   */
  val awsIsolationFloor: Map[String, String] = Map(
    "AWS_EC2_METADATA_DISABLED" -> "true",
    "AWS_CONFIG_FILE" -> "/dev/null/scholarchain-no-aws/config",
    "AWS_SHARED_CREDENTIALS_FILE" -> "/dev/null/scholarchain-no-aws/credentials",
    "AWS_PROFILE" -> "scholarchain-no-aws",
    "AWS_DEFAULT_PROFILE" -> "scholarchain-no-aws",
    "AWS_ACCESS_KEY_ID" -> "",
    "AWS_SECRET_ACCESS_KEY" -> "",
    "AWS_SESSION_TOKEN" -> "",
    "AWS_SECURITY_TOKEN" -> "",
    "AWS_WEB_IDENTITY_TOKEN_FILE" -> "",
    "AWS_ROLE_ARN" -> "",
    "AWS_CONTAINER_CREDENTIALS_RELATIVE_URI" -> "",
    "AWS_CONTAINER_CREDENTIALS_FULL_URI" -> "",
    "AWS_CONTAINER_AUTHORIZATION_TOKEN" -> "",
    "AWS_CONTAINER_AUTHORIZATION_TOKEN_FILE" -> ""
  )

  private val isolationFloor: Map[String, String] = anthropicIsolationFloor ++ awsIsolationFloor

  /**
   * Every project that has test sources configured must fork its test JVM and set every variable of
   * the AWS isolation environment to the required value. `(projectId, fork, envVars)`. `required`
   * must also contain every anthropicIsolationFloor and awsIsolationFloor entry with the floor
   * value, and the floors are enforced on every project even if `required` omits them.
   */
  def checkTestIsolation(
      projects: Seq[(String, Boolean, Map[String, String])],
      required: Map[String, String],
      exempt: Set[String]
  ): Seq[String] =
    isolationFloor.toSeq.sorted.collect {
      case (k, v) if !required.get(k).contains(v) =>
        s"isolation environment (build.sbt awsIsolationEnv) must set $k to the " +
          "BuildPolicy isolation floor value"
    } ++ checkProjectIsolation(projects, isolationFloor ++ required, exempt)

  /**
   * The default Test configuration of every project with tests excludes `tag` (work order B8-2):
   * its Test / testOptions contain the MUnit argument `--exclude-tags=<tag>` and no
   * `--include-tags` argument. `check`, `test`, and markTestRun all run with these options; only
   * the awsIntegrationTest command changes them, in a transient state.
   */
  def checkTagExclusion(
      projects: Seq[(String, Seq[TestOption])],
      tag: String,
      exempt: Set[String]
  ): Seq[String] = {
    val exclude = Tests.Argument(TestFrameworks.MUnit, s"--exclude-tags=$tag")
    projects.sortBy(_._1).filterNot(p => exempt(p._1)).flatMap { case (id, opts) =>
      val missing =
        if (opts.contains(exclude)) Nil
        else Seq(s"project '$id' Test / testOptions must exclude tag $tag (--exclude-tags=$tag)")
      val includes = opts.collect {
        case Tests.Argument(_, args) if args.exists(_.startsWith("--include-tags")) =>
          s"project '$id' Test / testOptions must not pass --include-tags (${args.mkString(" ")})"
      }
      missing ++ includes
    }
  }

  private def checkProjectIsolation(
      projects: Seq[(String, Boolean, Map[String, String])],
      required: Map[String, String],
      exempt: Set[String]
  ): Seq[String] =
    projects.sortBy(_._1).filterNot(p => exempt(p._1)).flatMap { case (id, fork, env) =>
      val forkProblem =
        if (fork) Nil
        else Seq(s"project '$id' must set Test / fork := true (AWS isolation needs a forked JVM)")
      val envProblems = required.toSeq.sorted.collect {
        case (k, v) if !env.get(k).contains(v) =>
          s"project '$id' Test / envVars must set $k to the AWS isolation value"
      }
      forkProblem ++ envProblems
    }

  private def children(dir: Path): Seq[Path] =
    if (!Files.isDirectory(dir)) Nil
    else {
      val s = Files.list(dir)
      try {
        val it = s.iterator()
        val b = Seq.newBuilder[Path]
        while (it.hasNext) b += it.next()
        b.result().sortBy(_.getFileName.toString)
      } finally s.close()
    }

  private def isSbtFile(p: Path): Boolean =
    p.getFileName.toString.endsWith(".sbt") && !Files.isDirectory(p)

  private def rel(root: Path, p: Path): String =
    root.relativize(p).toString.replace(java.io.File.separatorChar, '/')

  /**
   * Meta-build inputs (R2-L4). sbt loads *.sbt files from the root and from every project base
   * directory, and compiles project/ (plugins.sbt, *.scala) and project/project/ as further
   * meta-builds. Only ./build.sbt and project/plugins.sbt are allowed, because only those are
   * covered by this policy; everything sbt loads must also be visible to git so the test-marker
   * hash covers it. Rules, checked on the file system (not through git, so ignore rules cannot hide
   * a file):
   *   - the root and every project base directory: no *.sbt except ./build.sbt;
   *   - project/ at any depth, except sbt's output project/target/: no *.sbt except plugins.sbt;
   *   - project/project/: nothing except sbt's output directories target/ and project/, and
   *     recursively the same inside each nested project/ (for example a Metals metals.sbt fails).
   */
  def checkMetaBuildFiles(root: Path, projectBases: Seq[Path]): Seq[String] = {
    val rootN = root.toAbsolutePath.normalize
    val bases = (rootN +: projectBases.map(_.toAbsolutePath.normalize)).distinct
    val inBases = bases.flatMap(children).filter(isSbtFile).collect {
      case p if p != rootN.resolve("build.sbt") =>
        s"${rel(rootN, p)}: only ./build.sbt and project/plugins.sbt may define the build"
    }
    val projectDir = rootN.resolve("project")
    def walkProject(dir: Path): Seq[String] = children(dir).flatMap { p =>
      if (Files.isDirectory(p)) {
        if (p == projectDir.resolve("target") || p == projectDir.resolve("project")) Nil
        else walkProject(p)
      } else if (isSbtFile(p) && p != projectDir.resolve("plugins.sbt"))
        Seq(s"${rel(rootN, p)}: only ./build.sbt and project/plugins.sbt may define the build")
      else Nil
    }
    def walkMetaMeta(dir: Path): Seq[String] = children(dir).flatMap { p =>
      val name = p.getFileName.toString
      val isDir = Files.isDirectory(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)
      if (isDir && name == "target") Nil
      else if (isDir && name == "project") walkMetaMeta(p)
      else
        Seq(
          s"${rel(rootN, p)}: project/project/ may contain only sbt build output (target/ and " +
            "nested project/); any other file there is an unchecked, unhashed meta-build input " +
            "(remove it; for Metals, disable its sbt plugin injection)"
        )
    }
    (inBases ++ walkProject(projectDir) ++ walkMetaMeta(projectDir.resolve("project"))).distinct
  }

  private val scalafmtVersionLine = """^\s*version\s*=\s*"?([^"\s]+)"?\s*$""".r

  def checkScalafmtMirror(root: Path, expected: String): Seq[String] = {
    val conf = root.resolve(".scalafmt.conf")
    if (!Files.isRegularFile(conf)) Seq(".scalafmt.conf is missing")
    else {
      val found = lines(conf).collect { case scalafmtVersionLine(v) => v }
      found match {
        case Seq(v) if v == expected => Nil
        case Seq(v) =>
          Seq(s".scalafmt.conf version '$v' differs from Versions.scalafmt '$expected'")
        case _ =>
          Seq(s".scalafmt.conf must contain exactly one 'version = ' line (found ${found.size})")
      }
    }
  }
}
