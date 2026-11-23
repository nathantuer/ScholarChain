# Root `emr-run` (one bounded run). The human's apply of this root is the launch: it creates one
# self-terminating EMR cluster with the GraphRun step inline. The human runs destroy after every
# run (infra/terraform/README.md, "Teardown"). Local backend (P7 undecided); state is gitignored.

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
