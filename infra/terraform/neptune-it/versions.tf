# Root `neptune-it` (Phase 7, STORAGE.md section 11 item 4: "Neptune (last, separately
# approved)"). Kept separate from `storage-it` because Neptune is the only item with a running
# hourly charge: a forgotten cluster without the free trial costs up to about $8 per day and
# reaches the $25 ceiling (B-25) in about three days.
#
# With the defaults (neptune_enabled = false) a plan creates only non-billable pieces: two private
# subnets, a route table, an S3 gateway endpoint, security groups, a Neptune subnet group and the
# bulk-loader IAM role. The cluster and its one instance exist only when the human sets
# neptune_enabled = true together with stop_by_utc and engine_version.
#
# Created and destroyed by the human per approved test window (D2, B-25). Agents never plan,
# apply or destroy this root. Local backend (P7 undecided); state is gitignored.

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
      project      = "scholarchain"
      phase        = "phase-07"
      stack        = "neptune-it"
      "cost-guard" = "destroy-after-test"
      # Phase 12 (I12-1 item 1): the two required tag keys this root lacked. Additive; this root
      # has never been planned or applied, so no existing resource changes.
      environment  = "integration-test"
      "owner-role" = "infra-engineer"
    }
  }
}
