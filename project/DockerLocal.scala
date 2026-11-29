import java.nio.file.{Files, Path, StandardCopyOption}

import scala.jdk.CollectionConverters._
import scala.sys.process._

/**
 * Local-only container image build for runtime services (`sbt dockerLocal`, `sbt dockerStage`).
 *
 * Stages the assembled jar, the deployed configuration and the Dockerfile from docker/<image>/ into
 * target/docker/<image>/, then (dockerLocal only) runs `docker build` with the pinned Java runtime
 * image as a build argument. The build context contains exactly these three files:
 *
 * app.jar the services assembly application.conf
 * modules/services/src/main/resources/scholarchain/services/application.aws.conf
 * (service-engineer); the Dockerfile copies it to /app/config/application.conf, the
 * SCHOLARCHAIN_SERVICES_CONFIG path Dockerfile docker/<image>/Dockerfile
 *
 * It never tags for, logs in to, or pushes to any registry, and names no cloud endpoint.
 *
 * Image tag interface (work order B13-2, for scripts/package.sh): the local image is
 * `scholarchain-<image>:<tag>`. The tag is the build version by default. When the environment
 * variable SCHOLARCHAIN_IMAGE_TAG is set and non-empty, the tag is its value, which must be a full
 * 40-character lowercase hexadecimal Git commit SHA; any other value fails the task before anything
 * is staged or built. Example: `SCHOLARCHAIN_IMAGE_TAG=<sha> sbt -batch dockerLocal`. The variable
 * is read only when dockerLocal or dockerStage runs; no other task reads it.
 */
object DockerLocal {

  /** Environment variable that overrides the local image tag (40-hex Git SHA only). */
  val ImageTagEnv = "SCHOLARCHAIN_IMAGE_TAG"

  /** Repository-relative source of the configuration staged as application.conf. */
  val ServicesConfigSource =
    "modules/services/src/main/resources/scholarchain/services/application.aws.conf"

  /** In-image path of the configuration; equals SCHOLARCHAIN_SERVICES_CONFIG in the Dockerfile. */
  val ServicesConfigTarget = "/app/config/application.conf"

  private val GitSha = "^[0-9a-f]{40}$".r

  private val ContextFiles = Set("app.jar", "application.conf", "Dockerfile")

  /** The image tag: SCHOLARCHAIN_IMAGE_TAG when set and non-empty, otherwise `default`. */
  def tag(default: String, env: Map[String, String] = sys.env): String =
    env.get(ImageTagEnv).filter(_.nonEmpty) match {
      case None => default
      case Some(sha) if GitSha.pattern.matcher(sha).matches() => sha
      case Some(other) =>
        throw new IllegalArgumentException(
          s"dockerLocal: $ImageTagEnv must be a 40-character lowercase hexadecimal Git SHA " +
            s"(got ${other.length} characters)"
        )
    }

  /**
   * Stages the build context in target/docker/<image>/ and returns its path. Removes any other file
   * left there by an earlier run, so the context holds exactly ContextFiles.
   */
  def stage(root: Path, image: String, jar: Path, log: sbt.util.Logger): Path = {
    val dockerfile = root.resolve("docker").resolve(image).resolve("Dockerfile")
    if (!Files.isRegularFile(dockerfile))
      throw new IllegalStateException(s"dockerLocal: $dockerfile is missing")
    val config = root.resolve(ServicesConfigSource)
    if (!Files.isRegularFile(config))
      throw new IllegalStateException(s"dockerLocal: $config is missing")
    val context = root.resolve("target").resolve("docker").resolve(image)
    Files.createDirectories(context)
    val stream = Files.list(context)
    val existing =
      try stream.iterator().asScala.toList
      finally stream.close()
    existing.filterNot(p => ContextFiles(p.getFileName.toString)).foreach { p =>
      if (Files.isDirectory(p))
        throw new IllegalStateException(s"dockerLocal: unexpected directory $p in the context")
      Files.delete(p)
    }
    Files.copy(jar, context.resolve("app.jar"), StandardCopyOption.REPLACE_EXISTING)
    Files.copy(config, context.resolve("application.conf"), StandardCopyOption.REPLACE_EXISTING)
    Files.copy(dockerfile, context.resolve("Dockerfile"), StandardCopyOption.REPLACE_EXISTING)
    log.info(s"dockerLocal: staged ${ContextFiles.toList.sorted.mkString(", ")} in $context")
    context
  }

  def build(
      root: Path,
      image: String,
      tag: String,
      jar: Path,
      javaRuntimeImage: String,
      log: sbt.util.Logger
  ): String = {
    if (Process(Seq("sh", "-c", "command -v docker")).!(ProcessLogger(_ => (), _ => ())) != 0)
      throw new IllegalStateException(
        "dockerLocal: the docker CLI is not on PATH; install Docker to build local images"
      )
    val context = stage(root, image, jar, log)
    val ref = s"scholarchain-$image:$tag"
    val cmd = Seq(
      "docker",
      "build",
      "--build-arg",
      s"JAVA_RUNTIME_IMAGE=$javaRuntimeImage",
      "--tag",
      ref,
      context.toString
    )
    log.info(s"dockerLocal: ${cmd.mkString(" ")}")
    val rc = Process(cmd, root.toFile).!(ProcessLogger(l => log.info(l), l => log.info(l)))
    if (rc != 0) throw new IllegalStateException(s"dockerLocal: docker build exited $rc")
    ref
  }
}
