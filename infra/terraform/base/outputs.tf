# Consumed by ../emr-run through terraform_remote_state (local backend, read-only).

output "bucket_name" {
  description = "Name of the run bucket."
  value       = aws_s3_bucket.run.bucket
}

output "spark_events_marker_key" {
  description = "Key of the zero-byte spark-events/ folder marker (spark.eventLog.dir must exist before the run)."
  value       = aws_s3_object.spark_events_marker.key
}

output "emr_service_role_arn" {
  description = "ARN of the EMR service role."
  value       = aws_iam_role.emr_service.arn
}

output "emr_instance_role_arn" {
  description = "ARN of the EMR EC2 instance role."
  value       = aws_iam_role.emr_instance.arn
}

output "emr_instance_profile_arn" {
  description = "ARN of the EMR EC2 instance profile."
  value       = aws_iam_instance_profile.emr_instance.arn
}

output "subnet_id" {
  description = "ID of the public subnet the cluster runs in."
  value       = aws_subnet.emr_public.id
}

output "emr_primary_security_group_id" {
  description = "ID of the EMR-managed primary security group."
  value       = aws_security_group.emr_primary.id
}

output "emr_core_security_group_id" {
  description = "ID of the EMR-managed core security group."
  value       = aws_security_group.emr_core.id
}
