# Root `emr-run` (one bounded run of one stage, graph or hadoop; I12-2). The human's apply of this
# root is the launch: it creates one self-terminating EMR cluster with the stage's steps inline
# (and, only with managed_scaling_enabled, its managed scaling policy). The human runs destroy
# after every run (infra/terraform/README.md, "Teardown"). Local backend (P7 undecided); state is
# gitignored. Default tags stay the single Phase 6 `project` tag (README section 12.1, HD-3).

terraform {
  required_version = "= 1.17.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "= 6.73.0"
    }
  }

  backend "local" {
    path = "terraform.tfstate"
  }
}

provider "aws" {
  region = "us-east-2"

  default_tags {
    tags = {
      project = "scholarchain"
    }
  }
}
