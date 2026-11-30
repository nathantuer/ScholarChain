package scholarchain.tests.infra

import munit.FunSuite

/**
 * T14-4 (H14-30: the IN14-4 Session Manager loader design is reinstated): the SSM-specific pins
 * that T14-3 deliberately skipped in LoaderHostSourceSuite. Text-level only: no Terraform
 * execution, no state, no AWS. Each pin fails when its safeguard is removed.
 */
class LoaderHostSsmSuite extends FunSuite {
  import InfraSupport.*

  private val Ssm = Vector("ssm", "ssmmessages", "ec2messages")
  private val Root = "loader-host"

  private def networkResources(tpe: String): Vector[Block] =
    resources(tpe).filter(_.root == "network")

  private def https: String =
    blocks("locals")
      .filter(_.root == "network")
      .flatMap(b => attr(b.body, "https_port"))
      .headOption
      .getOrElse(fail("network has no local.https_port"))

  // ----------------------------------------------------------------------------------------------
  // (1) network variables: the SSM services are allowed, never defaulted
  // ----------------------------------------------------------------------------------------------

  test(
    "network: the endpoint validation allows ssm, ssmmessages, ec2messages; the default has none"
  ) {
    val v = variable("network", "interface_endpoint_services")
      .getOrElse(fail("no interface_endpoint_services"))
    val cond = nested(v.body, "validation").flatMap(attr(_, "condition"))
    assertEquals(cond.size, 1, s"one validation condition: $cond")
    val allowed = """contains\(\[([^\]]*)\]""".r
      .findFirstMatchIn(cond.head)
      .map(m => """"([^"]*)"""".r.findAllMatchIn(m.group(1)).map(_.group(1)).toSet)
      .getOrElse(fail(s"no contains([...]) list in ${cond.head}"))
    Ssm.foreach(s => assert(allowed.contains(s), s"validation does not allow $s: $allowed"))
    assert(cond.head.contains("for s in var.interface_endpoint_services"), cond.head)
    val default = stringList(v.body, "default").getOrElse(fail("no default list"))
    assert(default.nonEmpty, "the default list is empty")
    Ssm.foreach(s => assert(!default.contains(s), s"the default contains $s: $default"))
  }

  // ----------------------------------------------------------------------------------------------
  // (2) network security groups
  // ----------------------------------------------------------------------------------------------

  test("network: the loader_host group has no inline rules and no ingress rule targets it") {
    val sg = networkResources("aws_security_group")
      .find(_.name == "loader_host")
      .getOrElse(fail("no aws_security_group.loader_host"))
    assertEquals(nested(sg.body, "ingress"), Vector.empty, "inline ingress on loader_host")
    assertEquals(nested(sg.body, "egress"), Vector.empty, "inline egress on loader_host")
    // No legacy rule resource anywhere in network (it could target the group invisibly here).
    assertEquals(networkResources("aws_security_group_rule"), Vector.empty)
    val ingressOnLoader = networkResources("aws_vpc_security_group_ingress_rule")
      .filter(b =>
        attr(b.body, "security_group_id").exists(_.contains("aws_security_group.loader_host"))
      )
    assertEquals(
      ingressOnLoader.map(_.address),
      Vector.empty,
      "an ingress rule targets loader_host"
    )
  }

  test("network: the only loader_host egress is TCP 443 to the endpoints group, no CIDR or list") {
    val egress = networkResources("aws_vpc_security_group_egress_rule")
      .filter(b =>
        attr(b.body, "security_group_id").exists(_.contains("aws_security_group.loader_host"))
      )
    assertEquals(egress.map(_.name), Vector("loader_host_to_endpoints"), "loader_host egress rules")
    val b = egress.head.body
    assertEquals(attr(b, "ip_protocol"), Some("\"tcp\""))
    assertEquals(https, "443")
    assertEquals(attr(b, "from_port"), Some("local.https_port"))
    assertEquals(attr(b, "to_port"), Some("local.https_port"))
    assertEquals(attr(b, "referenced_security_group_id"), Some("aws_security_group.endpoints.id"))
    Vector("cidr_ipv4", "cidr_ipv6", "prefix_list_id").foreach(a =>
      assertEquals(attr(b, a), None, s"loader_host egress sets $a")
    )
  }

  test("network: the endpoints ingress from loader_host is TCP 443 only") {
    val from = networkResources("aws_vpc_security_group_ingress_rule").filter(b =>
      attr(b.body, "referenced_security_group_id").exists(
        _.contains("aws_security_group.loader_host")
      )
    )
    assertEquals(from.map(_.name), Vector("endpoints_from_loader_host"))
    val b = from.head.body
    assertEquals(attr(b, "security_group_id"), Some("aws_security_group.endpoints.id"))
    assertEquals(attr(b, "ip_protocol"), Some("\"tcp\""))
    assertEquals(https, "443")
    assertEquals(attr(b, "from_port"), Some("local.https_port"))
    assertEquals(attr(b, "to_port"), Some("local.https_port"))
    Vector("cidr_ipv4", "cidr_ipv6", "prefix_list_id").foreach(a =>
      assertEquals(attr(b, a), None, s"endpoints_from_loader_host sets $a")
    )
  }

  test(
    "network: the loader_host group precondition requires endpoints and the three SSM services"
  ) {
    val sg = networkResources("aws_security_group")
      .find(_.name == "loader_host")
      .getOrElse(fail("no aws_security_group.loader_host"))
    val pre = nested(sg.body, "precondition").flatMap(attr(_, "condition"))
    assertEquals(
      pre,
      Vector(
        "var.interface_endpoints_enabled && length(setsubtract(toset([\"ssm\", \"ssmmessages\", \"ec2messages\"]), var.interface_endpoint_services)) == 0"
      )
    )
  }

  // ----------------------------------------------------------------------------------------------
  // (3) loader-host IAM
  // ----------------------------------------------------------------------------------------------

  test(
    "loader-host IAM: one attachment (AmazonSSMManagedInstanceCore), no inline or custom policy"
  ) {
    val att = resources("aws_iam_role_policy_attachment").filter(_.root == Root)
    assertEquals(att.size, 1, s"attachments: ${att.map(_.address)}")
    assertEquals(
      attr(att.head.body, "policy_arn"),
      Some("\"arn:${local.partition}:iam::aws:policy/AmazonSSMManagedInstanceCore\"")
    )
    assertEquals(attr(att.head.body, "role"), Some("aws_iam_role.loader_host.name"))
    Vector(
      "aws_iam_role_policy",
      "aws_iam_policy",
      "aws_iam_role_policies_exclusive",
      "aws_iam_role_policy_attachments_exclusive"
    ).foreach(t =>
      assertEquals(resources(t).filter(_.root == Root).map(_.address), Vector.empty, t)
    )
    // No inline policy on the role itself either.
    val role = resources("aws_iam_role")
      .filter(_.root == Root)
      .find(_.name == "loader_host")
      .getOrElse(fail("no aws_iam_role.loader_host"))
    assertEquals(nested(role.body, "inline_policy"), Vector.empty, "inline_policy on the role")
    assertEquals(attr(role.body, "managed_policy_arns"), None, "managed_policy_arns on the role")
  }

  test("loader-host IAM: the trust policy admits the ec2.amazonaws.com service principal only") {
    val role = resources("aws_iam_role")
      .filter(_.root == Root)
      .find(_.name == "loader_host")
      .getOrElse(fail("no aws_iam_role.loader_host"))
    assertEquals(
      attr(role.body, "assume_role_policy"),
      Some("data.aws_iam_policy_document.loader_host_trust.json")
    )
    val doc = blocks("data")
      .find(b =>
        b.root == Root && b.tpe == "aws_iam_policy_document" && b.name == "loader_host_trust"
      )
      .getOrElse(fail("no loader_host_trust policy document"))
    val statements = nested(doc.body, "statement")
    assertEquals(statements.size, 1, "one trust statement")
    val st = statements.head
    assertEquals(attr(st, "effect"), Some("\"Allow\""))
    assertEquals(stringList(st, "actions"), Some(Vector("sts:AssumeRole")))
    assertEquals(nested(st, "condition"), Vector.empty, "unexpected condition (review it)")
    assertEquals(nested(st, "not_principals"), Vector.empty, "not_principals widens the trust")
    val principals = nested(st, "principals")
    assertEquals(principals.size, 1, "one principals block")
    assertEquals(attr(principals.head, "type"), Some("\"Service\""))
    assertEquals(stringList(principals.head, "identifiers"), Some(Vector("ec2.amazonaws.com")))
  }
}
