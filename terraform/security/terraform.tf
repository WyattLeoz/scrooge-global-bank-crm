terraform {
  required_version = ">= 1.14, < 2.0"
  required_providers {
    aws = {
      source = "hashicorp/aws", version = "~> 6.0"
    }

  }

  backend "s3" {
    bucket              = "scrooge-crm-g1-t6-terraform-state"
    key                 = "security/terraform.tfstate"
    region              = "ap-southeast-1"
    encrypt             = true
    use_lockfile        = true
    allowed_account_ids = ["123456789012"]
  }

}

provider "aws" {
  region              = "ap-southeast-1"
  allowed_account_ids = ["123456789012"]
  default_tags {
    tags = {
      Project = "scrooge-crm", Environment = "persistent", ManagedBy = "Terraform"
    }
  }

}

