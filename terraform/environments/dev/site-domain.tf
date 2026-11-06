# The CRM's own domain, when site_domain is set. Foundation owns the public zone, the registration's
# nameservers and the us-east-1 certificate (terraform/foundation/domain.tf); dev only adds the
# distribution's aliases and the records pointing the name at it, which come and go with dev.

locals {
  site_domain = var.site_domain == "" ? {} : { enabled = var.site_domain }
  # What every link, redirect and invitation uses: the own domain when set, the CloudFront one otherwise.
  website_host = var.site_domain == "" ? module.api_edge.domain_name : var.site_domain
  website_url  = "https://${local.website_host}"
}

data "aws_route53_zone" "site" {
  for_each     = local.site_domain
  name         = each.value
  private_zone = false
}

data "aws_acm_certificate" "site" {
  for_each    = local.site_domain
  provider    = aws.edge
  domain      = each.value
  statuses    = ["ISSUED"]
  most_recent = true
}

resource "aws_route53_record" "site" {
  for_each = toset(var.site_domain == "" ? [] : ["A", "AAAA"])
  zone_id  = data.aws_route53_zone.site["enabled"].zone_id
  name     = var.site_domain
  type     = each.key
  alias {
    name                   = module.api_edge.domain_name
    zone_id                = module.api_edge.hosted_zone_id
    evaluate_target_health = false
  }
}
