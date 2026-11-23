package scholarchain.spark

import org.apache.hadoop.conf.Configuration
import org.apache.spark.SparkConf

/**
 * Work order S6 Part C (I1 finding F1, I2 finding): the cluster usage of `GraphRun` under
 * `spark-submit --master yarn --deploy-mode client`. Unit level, no real YARN: argument parsing,
 * the session settings chosen for a cluster master against a local master, a pre-set
 * `spark.master`, and the `spark.hadoop.*` settings of the configuration used before the session.
 */
class ClusterSessionSuite extends munit.FunSuite {

  import GraphFixtures.{ErRun, GraphRunId, HadoopRun}

  private val Base = Seq(
    "--curated-root",
    "s3a://bucket/input/curated",
    "--hadoop-run",
    HadoopRun,
    "--er-root",
    "s3a://bucket/input/er",
    "--er-run",
    ErRun,
    "--graph-root",
    "s3a://bucket/output",
    "--graph-run",
    GraphRunId,
    "--started-at",
    "2026-11-21T00:00:00Z",
    "--config",
    "s3a://bucket/config/graph.conf"
  )

  test("cluster arguments: s3a:// roots and config, no --master") {
    val a = GraphRunArgs.parse(Base).fold(es => fail(es.mkString("; ")), identity)
    assertEquals(a.master, None)
    assertEquals(a.graphRoot, "s3a://bucket/output")
    assertEquals(a.configPath, "s3a://bucket/config/graph.conf")
    val y =
      GraphRunArgs.parse(Base ++ Seq("--master", "yarn")).fold(es => fail(es.mkString), identity)
    assertEquals(y.master, Some("yarn"))
    assertEquals(
      GraphRunArgs.parse(Base ++ Seq("--master", " ")).left.toOption,
      Some(Vector("--master must not be blank"))
    )
  }

  test("session settings: a cluster master gets no loopback driver address; a local one does") {
    val yarn = SparkSessions.plan(None, Some("yarn")).fold(m => fail(m), identity)
    assertEquals(yarn.master, None)
    assertEquals(yarn.effectiveMaster, "yarn")
    assertEquals(yarn.source, "spark-conf")
    assertEquals(
      yarn.conf,
      Map("spark.ui.enabled" -> "false", "spark.sql.session.timeZone" -> "UTC")
    )
    assert(!yarn.conf.contains("spark.driver.host"))
    assert(!yarn.conf.contains("spark.driver.bindAddress"))
    val local = SparkSessions.plan(None, None).fold(m => fail(m), identity)
    assertEquals(local.master, Some("local[*]"))
    assertEquals(local.source, "default")
    assertEquals(local.conf, SparkSessions.FixedConf)
    assertEquals(local.conf("spark.driver.host"), "127.0.0.1")
    assertEquals(local.conf("spark.driver.bindAddress"), "127.0.0.1")
    val arg = SparkSessions.plan(Some("local[2]"), None).fold(m => fail(m), identity)
    assertEquals(
      (arg.master, arg.source, arg.conf),
      (Some("local[2]"), "argument", SparkSessions.FixedConf)
    )
    // An explicit cluster master without spark-submit: set on the builder, no loopback.
    val explicitYarn = SparkSessions.plan(Some("yarn"), None).fold(m => fail(m), identity)
    assertEquals(
      (explicitYarn.master, explicitYarn.conf),
      (Some("yarn"), SparkSessions.ClusterConf)
    )
    assert(SparkSessions.isLocal("local"))
    assert(SparkSessions.isLocal("local-cluster[2,1,1024]"))
    assert(!SparkSessions.isLocal("yarn"))
    assert(!SparkSessions.isLocal("spark://host:7077"))
  }

  test("a pre-set spark.master is respected; a different --master is a usage error") {
    val same = SparkSessions.plan(Some("yarn"), Some("yarn")).fold(m => fail(m), identity)
    assertEquals((same.master, same.source), (None, "spark-conf"))
    // spark-submit --master local[2]: the pre-set local master keeps the loopback settings.
    val presetLocal = SparkSessions.plan(None, Some("local[2]")).fold(m => fail(m), identity)
    assertEquals((presetLocal.master, presetLocal.conf), (None, SparkSessions.FixedConf))
    assertEquals(
      SparkSessions.plan(Some("local[2]"), Some("yarn")),
      Left(
        "--master 'local[2]' differs from spark.master 'yarn' already set (by spark-submit); " +
          "omit --master on a cluster"
      )
    )
    // The pre-set master is read from the SparkConf (spark-submit's system properties).
    assertEquals(
      SparkSessions.presetMaster(new SparkConf(false).set("spark.master", "yarn")),
      Some("yarn")
    )
    assertEquals(SparkSessions.presetMaster(new SparkConf(false)), None)
    // At run level the conflict is an exit-2 usage error before anything is read.
    GraphRun.execute(
      Base ++ Seq("--master", "local[2]"),
      new Configuration(false),
      presetMaster = Some("yarn")
    ) match {
      case Right(s) => fail(s"expected a usage error, got $s")
      case Left(f) =>
        assertEquals(f.code, 2)
        assertEquals(
          f.messages,
          Vector(
            "--master 'local[2]' differs from spark.master 'yarn' already set (by spark-submit); " +
              "omit --master on a cluster"
          )
        )
    }
  }

  test("I2 finding: the launch configuration carries spark.hadoop.* settings (core-site kept)") {
    val base = new Configuration(false)
    base.set("fs.s3a.endpoint.region", "us-east-2") // as from the cluster's core-site
    base.set("fs.defaultFS", "hdfs://primary:8020")
    val c = GraphRun.launchConfiguration(
      base,
      Seq(
        "spark.hadoop.fs.s3a.connection.maximum" -> "64",
        "spark.hadoop.fs.defaultFS" -> "file:///",
        "spark.master" -> "yarn",
        "spark.hadoop." -> "ignored"
      )
    )
    assertEquals(c.get("fs.s3a.endpoint.region"), "us-east-2")
    assertEquals(c.get("fs.s3a.connection.maximum"), "64")
    assertEquals(c.get("fs.defaultFS"), "file:///")
    assertEquals(c.get("spark.master"), null)
    // The base is copied, not changed.
    assertEquals(base.get("fs.defaultFS"), "hdfs://primary:8020")
    assertEquals(base.get("fs.s3a.connection.maximum"), null)
  }
}
