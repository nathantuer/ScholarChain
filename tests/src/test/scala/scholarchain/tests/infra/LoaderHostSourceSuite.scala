package scholarchain.tests.infra

import java.nio.file.Files

import munit.FunSuite

/**
 * T14-3 task 2 (IN14-4; R-P14-3a; H14-24, H14-27): text-level pins of the `loader-host` root and of
 * the `network` flag that gates it. Only what holds whatever the access mechanism (Session Manager
 * or an EC2 Instance Connect Endpoint, ssm-blocker-assessment.md) is pinned here: the SSM service
 * list, the security-group rules to `endpoints` and the managed-policy attachment are deliberately
 * not pinned here. They are pinned in LoaderHostSsmSuite (T14-4, H14-30: the Session Manager design
 * is reinstated). No Terraform execution, no state, no AWS.
 */
class LoaderHostSourceSuite extends FunSuite {
  import InfraSupport.*

  private val Root = "loader-host"

  private def instance: Block =
    resources("aws_instance")
      .find(b => b.root == Root && b.name == "loader_host")
      .getOrElse(fail("loader-host has no aws_instance.loader_host"))

  private def defaultOf(root: String, name: String): Option[String] =
    variable(root, name).flatMap(v => attr(v.body, "default"))

  // ----------------------------------------------------------------------------------------------
  // network: the loader_host_enabled flag
  // ----------------------------------------------------------------------------------------------

  test("network: loader_host_enabled is a non-null bool that defaults to false") {
    val v = variable("network", "loader_host_enabled").getOrElse(fail("no loader_host_enabled"))
    assertEquals(attr(v.body, "default"), Some("false"))
    assertEquals(attr(v.body, "type"), Some("bool"))
    assertEquals(attr(v.body, "nullable"), Some("false"))
  }

  test("network: every resource named for the loader host is count-gated by loader_host_enabled") {
    val gated =
      blocks("resource").filter(b => b.root == "network" && b.name.contains("loader_host"))
    assert(gated.nonEmpty, "network has no loader_host resource")
    gated.foreach { b =>
      assertEquals(attr(b.body, "count"), Some("var.loader_host_enabled ? 1 : 0"), b.where)
      assertEquals(attr(b.body, "for_each"), None, b.where)
    }
    // Every network block that mentions the flag is one of these, or a variable or output.
    val users = allBlocks.filter(b =>
      b.root == "network" && b.body.contains("var.loader_host_enabled") && b.kind == "resource"
    )
    assertEquals(users.map(_.address).toSet, gated.map(_.address).toSet)
    // A resource that references the gated security group is itself gated (no dangling [0]).
    val refs = blocks("resource").filter(b =>
      b.root == "network" && b.body.contains("aws_security_group.loader_host")
    )
    refs.foreach(b =>
      assertEquals(attr(b.body, "count"), Some("var.loader_host_enabled ? 1 : 0"), b.where)
    )
    // The output is null while the flag is off (one() over the splat, never an index).
    val out = blocks("output")
      .find(b => b.root == "network" && b.tpe == "loader_host_security_group_id")
      .getOrElse(fail("network has no loader_host_security_group_id output"))
    assertEquals(attr(out.body, "value"), Some("one(aws_security_group.loader_host[*].id)"))
  }

  // ----------------------------------------------------------------------------------------------
  // loader-host: the instance
  // ----------------------------------------------------------------------------------------------

  test("loader-host: exactly one instance, no public IP, no key pair, terminate on shutdown") {
    assertEquals(resources("aws_instance").count(_.root == Root), 1)
    val b = instance.body
    assertEquals(attr(b, "associate_public_ip_address"), Some("false"))
    assertEquals(attr(b, "instance_initiated_shutdown_behavior"), Some("\"terminate\""))
    assert(
      """(?m)^\s*key_name\s*=""".r.findFirstIn(stripComments(b)).isEmpty,
      "the instance names a key pair"
    )
    val anywhere = tfFiles
      .filter(f => tfDir.relativize(f.getParent).toString == Root)
      .map(f => tfRel(f) -> stripComments(read(f)))
    anywhere.foreach { case (f, t) =>
      assert("""(?m)^\s*key_name\s*=""".r.findFirstIn(t).isEmpty, s"key_name in $f")
      assert(!t.contains("aws_key_pair"), s"a key pair resource in $f")
    }
  }

  test("loader-host: IMDSv2 required with hop limit 1") {
    val md = nested(instance.body, "metadata_options")
    assertEquals(md.size, 1, "one metadata_options block")
    assertEquals(attr(md.head, "http_tokens"), Some("\"required\""))
    assertEquals(attr(md.head, "http_put_response_hop_limit"), Some("1"))
  }

  test("loader-host: the root volume is encrypted and deleted on termination") {
    val rb = nested(instance.body, "root_block_device")
    assertEquals(rb.size, 1, "one root_block_device block")
    assertEquals(attr(rb.head, "encrypted"), Some("true"))
    assertEquals(attr(rb.head, "delete_on_termination"), Some("true"))
    assertEquals(nested(instance.body, "ebs_block_device"), Vector.empty, "an extra EBS volume")
  }

  // ----------------------------------------------------------------------------------------------
  // loader-host: the self-stop
  // ----------------------------------------------------------------------------------------------

  private lazy val userData: String =
    readRel(s"infra/terraform/$Root/user-data.sh.tftpl")

  test("loader-host: user data passes self_stop_minutes to the template") {
    val b = instance.body
    assert(
      b.contains("templatefile(\"${path.module}/user-data.sh.tftpl\""),
      "user data is not the template"
    )
    assert(
      """self_stop_minutes\s*=\s*var\.self_stop_minutes""".r.findFirstIn(b).isDefined,
      "the template does not get var.self_stop_minutes"
    )
    assertEquals(attr(b, "user_data_replace_on_change"), Some("true"))
  }

  test("loader-host: shutdown -h +${self_stop_minutes} is the first command, before set -euo") {
    val shutdown = userData.indexOf("shutdown -h +${self_stop_minutes}")
    val strict = userData.indexOf("set -euo")
    assert(shutdown >= 0, "no shutdown -h +${self_stop_minutes}")
    assert(strict >= 0, "no set -euo")
    assert(shutdown < strict, "the self-stop comes after set -euo (a failure would skip it)")
    // Nothing but the shebang, comments and blank lines comes before it.
    val before = userData.substring(0, shutdown).linesIterator.toVector
    assert(before.headOption.contains("#!/bin/bash"), before.headOption.toString)
    before.foreach { l =>
      val t = l.trim
      assert(t.isEmpty || t.startsWith("#"), s"a command before the self-stop: $l")
    }
    // The command is not guarded by an operator that could skip it.
    val line = userData.linesIterator.find(_.contains("shutdown -h +${self_stop_minutes}")).get
    assert(line.trim.startsWith("shutdown -h +${self_stop_minutes}"), line)
    assert(!line.contains("||") && !line.contains("&&") && !line.contains(";"), line)
  }

  test("loader-host: self_stop_minutes defaults to 120 and is validated to whole 15-120") {
    val v = variable(Root, "self_stop_minutes").getOrElse(fail("no self_stop_minutes"))
    assertEquals(attr(v.body, "default"), Some("120"))
    assertEquals(attr(v.body, "type"), Some("number"))
    assertEquals(attr(v.body, "nullable"), Some("false"))
    val cond = nested(v.body, "validation").flatMap(attr(_, "condition")).mkString("\n")
    assert(cond.contains("var.self_stop_minutes >= 15"), cond)
    assert(cond.contains("var.self_stop_minutes <= 120"), cond)
    assert(cond.contains("floor(var.self_stop_minutes) == var.self_stop_minutes"), cond)
    assert(!cond.contains("||"), s"a disjunction can bypass the bound: $cond")
  }

  // ----------------------------------------------------------------------------------------------
  // loader-host: stop_by_utc
  // ----------------------------------------------------------------------------------------------

  private val StopByRegex = "^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$"

  test("loader-host: stop_by_utc has no default and is validated as ISO-8601 UTC") {
    val v = variable(Root, "stop_by_utc").getOrElse(fail("no stop_by_utc"))
    assertEquals(attr(v.body, "default"), None, "stop_by_utc must have no default")
    assertEquals(attr(v.body, "nullable"), Some("false"))
    val cond = nested(v.body, "validation").flatMap(attr(_, "condition"))
    assertEquals(cond, Vector(s"can(regex(\"$StopByRegex\", var.stop_by_utc))"))
    // The pattern itself: a UTC instant only (RE2 and java.util.regex agree on this pattern).
    val rx = StopByRegex.r
    assert(rx.matches("2026-11-30T01:30:00Z"))
    Vector(
      "2026-11-30T01:30:00",
      "2026-11-30T01:30:00+00:00",
      "2026-11-30 01:30:00Z",
      "2026-11-30T01:30Z",
      "2026-11-30T01:30:00Z\n",
      "x2026-11-30T01:30:00Z",
      ""
    ).foreach(s => assert(!rx.matches(s), s"accepted '$s'"))
  }

  test("loader-host: a precondition refuses stop_by_utc in the past or more than 6 h ahead") {
    val pre = nested(instance.body, "precondition").flatMap(attr(_, "condition"))
    assert(
      pre.contains(
        "timecmp(var.stop_by_utc, plantimestamp()) > 0 && timecmp(var.stop_by_utc, timeadd(plantimestamp(), \"6h\")) <= 0"
      ),
      pre.mkString("\n")
    )
  }

  // ----------------------------------------------------------------------------------------------
  // loader-host: remote state and the lock file
  // ----------------------------------------------------------------------------------------------

  test("loader-host: exactly one terraform_remote_state (network), local, with no defaults") {
    val remote = blocks("data").filter(b => b.root == Root && b.tpe == "terraform_remote_state")
    assertEquals(remote.map(_.name), Vector("network"))
    val b = remote.head.body
    assert("""(?m)^\s*defaults\s*=""".r.findFirstIn(b).isEmpty, "remote state sets defaults")
    assertEquals(attr(b, "backend"), Some("\"local\""))
    assertEquals(defaultOf(Root, "network_state_path"), Some("\"../network/terraform.tfstate\""))
  }

  test("loader-host: .terraform.lock.hcl is byte-identical to network's") {
    val mine = path(s"infra/terraform/$Root/.terraform.lock.hcl")
    val network = path("infra/terraform/network/.terraform.lock.hcl")
    assert(Files.isRegularFile(mine), s"$mine is missing")
    assert(Files.isRegularFile(network), s"$network is missing")
    assert(
      java.util.Arrays.equals(Files.readAllBytes(mine), Files.readAllBytes(network)),
      "the loader-host lock file differs from network's"
    )
  }
}
