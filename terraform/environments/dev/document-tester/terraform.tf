terraform {
  required_version = ">= 1.14, < 2.0"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }
  backend "s3" {
    bucket              = "scrooge-crm-g1-t6-terraform-state"
    key                 = "environments/dev/document-tester/terraform.tfstate"
    region              = "ap-southeast-1"
    encrypt             = true
    use_lockfile        = true
    allowed_account_ids = ["123456789012"]
  }
}

provider "aws" {
  region              = var.aws_region
  allowed_account_ids = ["123456789012"]
  default_tags {
    tags = {
      Project     = "scrooge-crm"
      Service     = "document-verification"
      Environment = "tester"
      ManagedBy   = "terraform"
    }
  }
}

data "aws_caller_identity" "current" {}
data "aws_partition" "current" {}
locals {
  name  = "scrooge-document-tester"
  zones = ["${var.aws_region}a", "${var.aws_region}b"]
}
