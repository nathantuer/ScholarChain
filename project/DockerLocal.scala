import java.nio.file.{Files, Path, StandardCopyOption}

import scala.sys.process._

/**
 * Local-only container image build for runtime services (`sbt dockerLocal`).
 *
 * Stages the assembled jar and the Dockerfile from docker/<image>/ into target/docker/<image>/ and
 * runs `docker build` with the pinned Java runtime image as a build argument. The build context
 * contains only those two files. It never tags for, logs in to, or pushes to any registry, and
 * names no cloud endpoint.
 */
object DockerLocal {

  def build(
      root: Path,
      image: String,
      tag: String,
      jar: Path,
      javaRuntimeImage: String,
      log: sbt.util.Logger
  ): String = {
    val dockerfile = root.resolve("docker").resolve(image).resolve("Dockerfile")
    if (!Files.isRegularFile(dockerfile))
      throw new IllegalStateException(s"dockerLocal: $dockerfile is missing")
    if (Process(Seq("sh", "-c", "command -v docker")).!(ProcessLogger(_ => (), _ => ())) != 0)
      throw new IllegalStateException(
        "dockerLocal: the docker CLI is not on PATH; install Docker to build local images"
      )
    val context = root.resolve("target").resolve("docker").resolve(image)
    Files.createDirectories(context)
    Files.copy(jar, context.resolve("app.jar"), StandardCopyOption.REPLACE_EXISTING)
    Files.copy(dockerfile, context.resolve("Dockerfile"), StandardCopyOption.REPLACE_EXISTING)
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
