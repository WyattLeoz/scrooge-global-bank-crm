provider "aws" {
  region = var.aws_region

  default_tags {
    tags = local.common_tags
  }
}

# Route 53 Domains and the certificates CloudFront serves exist only in us-east-1.
provider "aws" {
  alias  = "edge"
  region = "us-east-1"

  default_tags {
    tags = local.common_tags
  }
}
