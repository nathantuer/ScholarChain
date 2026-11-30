output "instance_id" {
  description = "The SSM-only loader host (the --target of the port-forward session)."
  value       = aws_instance.loader_host.id
}

output "stop_by_utc" {
  description = "Approved stop time (tag only; stops nothing)."
  value       = var.stop_by_utc
}

output "self_stop_minutes" {
  description = "Minutes after first boot at which the instance terminates itself."
  value       = var.self_stop_minutes
}

output "port_forward_command" {
  description = "Session Manager port forward, laptop 127.0.0.1:8182 -> Neptune writer endpoint:8182 (README section 14.5, option D). Replace <neptune endpoint> unless neptune_cluster_endpoint was set. Needs the session-manager-plugin and ssm:StartSession."
  value       = "aws ssm start-session --region ${local.region} --target ${aws_instance.loader_host.id} --document-name AWS-StartPortForwardingSessionToRemoteHost --parameters host=${local.neptune_host},portNumber=${local.neptune_port},localPortNumber=${local.neptune_port}"
}
