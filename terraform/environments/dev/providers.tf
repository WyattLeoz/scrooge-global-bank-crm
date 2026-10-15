provider "aws" {

  region              = var.aws_region
  allowed_account_ids = ["123456789012"]

  default_tags {

    tags = local.tags
  }

}


provider "aws" {

  alias               = "edge"
  region              = "us-east-1"
  allowed_account_ids = ["123456789012"]
  default_tags {
    tags = local.tags
  }

}
