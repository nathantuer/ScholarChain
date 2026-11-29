# ScholarChain runtime services: local image (built only by `sbt dockerLocal`).
#
# The Java runtime base image is pinned by exact tag and digest in project/Versions.scala
# (Versions.javaRuntimeImage) and passed in as a build argument. There is deliberately no
# default, so a build without the pinned value fails instead of floating.
ARG JAVA_RUNTIME_IMAGE
FROM ${JAVA_RUNTIME_IMAGE}

# Dedicated non-root user with a fixed numeric id.
RUN groupadd --system --gid 10001 scholarchain \
 && useradd --system --uid 10001 --gid 10001 --no-create-home --home-dir /nonexistent \
      --shell /usr/sbin/nologin scholarchain

WORKDIR /app
# The jar is owned by root and readable by the service user, which cannot modify it.
COPY --chown=root:root --chmod=0444 app.jar /app/app.jar
# The deployed, non-secret configuration (service-engineer's application.aws.conf, staged by
# project/DockerLocal.scala as application.conf), read-only and root-owned. The path is the
# default for SCHOLARCHAIN_SERVICES_CONFIG; the task definition may set the same value.
COPY --chown=root:root --chmod=0444 application.conf /app/config/application.conf
ENV SCHOLARCHAIN_SERVICES_CONFIG=/app/config/application.conf

USER 10001:10001

# Percentage-based memory limits: the JVM sizes its heap from the container memory limit.
ENTRYPOINT ["java", "-XX:InitialRAMPercentage=50.0", "-XX:MaxRAMPercentage=75.0", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/app.jar"]
