# The SSM-only loader host (IN14-4; README section 14.5, option D).
#
# - Private application subnet of `network` (no public subnet, no public IP, no NAT, no internet
#   route); security groups `loader_host` (no inbound; 443 to the interface endpoints only) and
#   `neptune_client` (8182 to the Neptune cluster only). No key pair, no inbound rule anywhere.
# - IMDSv2 only (http_tokens = "required"), hop limit 1, no instance tags in metadata.
# - Encrypted gp3 root volume (AWS managed key, H12-A7), deleted with the instance.
# - CPU credits "standard": a burst can never add an unlimited-mode surplus charge.
#
# REAL SELF-STOP. instance_initiated_shutdown_behavior = "terminate" plus user data that runs
# `shutdown -h +<self_stop_minutes>` (default 120) at first boot: the instance terminates ITSELF
# 2 hours after boot whatever happens (a reboot re-arms the same deadline, user-data.sh.tftpl).
# After a self-stop the Terraform state still lists the instance until the next refresh, which then
# shows it as gone. The role, the instance profile and the policy attachment remain: a reviewed
# TEARDOWN (destroy) PLAN IS STILL REQUIRED. Never run a normal plan and apply of this root after
# a self-stop: it would launch a replacement instance with a new 2-hour timer.
#
# stop_by_utc: required, carried as the cost-guard-stop-by tag and checked by a precondition. THE
# PRECONDITION DOES NOT STOP ANYTHING; it only refuses a plan whose stop time is past or more than 6
# hours away. Neptune, the interface endpoints and the ECS tasks have NO automatic stop.

resource "aws_instance" "loader_host" {
  ami                                  = data.aws_ssm_parameter.al2023_ami.insecure_value
  instance_type                        = var.instance_type
  subnet_id                            = local.app_subnet_id
  vpc_security_group_ids               = compact([local.loader_host_sg, local.neptune_client])
  iam_instance_profile                 = aws_iam_instance_profile.loader_host.name
  associate_public_ip_address          = false
  instance_initiated_shutdown_behavior = "terminate"
  disable_api_termination              = false
  monitoring                           = false

  user_data = templatefile("${path.module}/user-data.sh.tftpl", {
    self_stop_minutes = var.self_stop_minutes
  })
  user_data_replace_on_change = true

  metadata_options {
    http_endpoint               = "enabled"
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
    instance_metadata_tags      = "disabled"
  }

  root_block_device {
    encrypted             = true
    volume_type           = "gp3"
    delete_on_termination = true
  }

  credit_specification {
    cpu_credits = "standard"
  }

  tags = {
    Name                 = local.host_name
    "cost-guard-stop-by" = var.stop_by_utc
  }

  volume_tags = {
    Name                 = "${local.host_name}-root"
    "cost-guard-stop-by" = var.stop_by_utc
  }

  lifecycle {
    # A newer AL2023 image published between two plans must not replace a running host.
    ignore_changes = [ami]

    precondition {
      condition     = local.loader_host_sg != null
      error_message = "The network state has no loader_host_security_group_id: apply network with loader_host_enabled = true first (README section 14.5, option D)."
    }

    precondition {
      condition     = length(local.ssm_services_found) == length(local.ssm_services)
      error_message = "The network state has no ssm, ssmmessages and ec2messages interface endpoints: apply network with interface_endpoints_enabled = true and the three SSM services first."
    }

    # Plan-time only. This refuses a plan; it does NOT stop or terminate anything at stop_by_utc.
    precondition {
      condition     = timecmp(var.stop_by_utc, plantimestamp()) > 0 && timecmp(var.stop_by_utc, timeadd(plantimestamp(), "6h")) <= 0
      error_message = "stop_by_utc must be in the future and at most 6 hours after the plan time. Note: this check stops nothing; the instance self-terminates after self_stop_minutes and the human tears the root down."
    }
  }
}
