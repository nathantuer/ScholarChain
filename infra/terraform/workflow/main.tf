data "terraform_remote_state" "identity" {
  backend = "local"

  config = {
    path = var.identity_state_path
  }
}

module "naming" {
  source      = "../modules/naming"
  environment = var.environment
}

locals {
  states_role_arn = data.terraform_remote_state.identity.outputs.step_functions_role_arn
}
