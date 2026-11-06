mock_provider "aws" {
  mock_data "aws_iam_policy_document" {
    defaults = { json = "{\"Version\":\"2012-10-17\",\"Statement\":[]}" }
  }
  mock_data "aws_caller_identity" {
    defaults = { account_id = "123456789012" }
  }
  mock_resource "aws_cloudfront_distribution" {
    override_during = plan
    defaults = {
      domain_name    = "dev.example.cloudfront.net"
      hosted_zone_id = "Z2FDTNDATAQYW2"
    }
  }
}
mock_provider "aws" {
  alias = "edge"
  mock_data "aws_acm_certificate" {
    defaults = { arn = "arn:aws:acm:us-east-1:123456789012:certificate/site" }
  }
}

run "without_a_site_domain_only_the_cloudfront_domain_is_served" {
  command = plan
  variables {
    site_domain = ""
  }
  assert {
    condition     = local.website_url == "https://dev.example.cloudfront.net" && output.deployment.website == "https://dev.example.cloudfront.net"
    error_message = "With no site_domain the website is the CloudFront domain, as before."
  }
  assert {
    condition = (local.service_environment["client-management"].CRM_ONBOARDING_PORTAL_URL == "https://dev.example.cloudfront.net/onboard/verify"
      && local.service_environment["client-request-case-management"].CRM_GMAIL_REDIRECT_BASE_URL == "https://dev.example.cloudfront.net"
    && local.service_environment["client-request-case-management"].CRM_GMAIL_FRONTEND_BASE_URL == "https://dev.example.cloudfront.net")
    error_message = "Onboarding and Gmail links stay on the CloudFront domain without a site_domain."
  }
  assert {
    condition     = length(aws_route53_record.site) == 0 && length(data.aws_route53_zone.site) == 0 && length(data.aws_acm_certificate.site) == 0
    error_message = "Without a site_domain dev looks up no zone or certificate and adds no record, so it plans before foundation has them."
  }
  assert {
    condition     = length(module.api_edge.viewer.aliases) == 0 && module.api_edge.viewer.default_certificate
    error_message = "Without a site_domain the distribution keeps the CloudFront default certificate, as before."
  }
}

run "a_site_domain_serves_the_crm_at_it_with_its_certificate" {
  command = plan
  variables {
    site_domain = "crm.example.com"
  }
  override_data {
    target = data.aws_route53_zone.site["enabled"]
    values = { zone_id = "Z0SITE" }
  }
  override_data {
    target = data.aws_acm_certificate.site["enabled"]
    values = { arn = "arn:aws:acm:us-east-1:123456789012:certificate/site" }
  }
  assert {
    condition     = local.website_url == "https://crm.example.com" && output.deployment.website == "https://crm.example.com"
    error_message = "With a site_domain every link uses it."
  }
  assert {
    condition = (local.service_environment["client-management"].CRM_ONBOARDING_PORTAL_URL == "https://crm.example.com/onboard/verify"
      && local.service_environment["client-request-case-management"].CRM_GMAIL_REDIRECT_BASE_URL == "https://crm.example.com"
    && local.service_environment["client-request-case-management"].CRM_GMAIL_FRONTEND_BASE_URL == "https://crm.example.com")
    error_message = "Onboarding emails and the Gmail redirect must use the site domain, or they send people to the old address."
  }
  assert {
    condition = alltrue([for type in ["A", "AAAA"] : (aws_route53_record.site[type].zone_id == "Z0SITE"
      && aws_route53_record.site[type].name == "crm.example.com"
      && one(aws_route53_record.site[type].alias).name == "dev.example.cloudfront.net"
    && one(aws_route53_record.site[type].alias).zone_id == "Z2FDTNDATAQYW2")])
    error_message = "IPv4 and IPv6 alias records in foundation's zone must point the domain at the distribution."
  }
  assert {
    condition     = data.aws_acm_certificate.site["enabled"].domain == "crm.example.com" && data.aws_acm_certificate.site["enabled"].statuses == tolist(["ISSUED"])
    error_message = "Dev must use foundation's issued certificate for the domain."
  }
  assert {
    condition = (module.api_edge.viewer.aliases == tolist(["crm.example.com"])
      && module.api_edge.viewer.certificate_arn == "arn:aws:acm:us-east-1:123456789012:certificate/site"
      && !module.api_edge.viewer.default_certificate
      && module.api_edge.viewer.ssl_support_method == "sni-only"
    && module.api_edge.viewer.minimum_protocol_version == "TLSv1.2_2021")
    error_message = "The distribution must answer for the site domain with its ACM certificate over SNI and TLS 1.2 or later."
  }
}
