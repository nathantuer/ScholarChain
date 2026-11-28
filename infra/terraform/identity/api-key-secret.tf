# The one secret of the services: the JSON array of API key hashes
# (`[{"id", "sha256", "scopes"}]`, SERVICES.md section 5), injected by ECS into the variable
# SCHOLARCHAIN_API_KEY_HASHES of every task (I12-2 task definitions, `secrets` by ARN).
#
# Terraform creates the secret CONTAINER only. There is deliberately no
# aws_secretsmanager_secret_version resource and no value anywhere in this repository, in state
# written by this root or in a plan (H12-A7): the human sets the value after the apply, outside
# Terraform (README section 13.10). The value holds hashes, never raw keys, but it is still treated
# as secret. Until the human sets it, a task that references the secret fails to start, which is
# the intended fail-closed behaviour (ServiceConfig.KeysEnvAbsent).
#
# Encryption: the AWS managed key aws/secretsmanager (kms_key_id not set). The execution role needs
# no kms:Decrypt grant for the AWS managed key [U]; README section 13.8.

resource "aws_secretsmanager_secret" "api_key_hashes" {
  name                    = module.naming.api_key_hashes_secret_name
  description             = "ScholarChain ${var.environment} services: JSON array of API key SHA-256 hashes and scopes (no raw keys). Value set by the human."
  recovery_window_in_days = var.secret_recovery_window_days
}
