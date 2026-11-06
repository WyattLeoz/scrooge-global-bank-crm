mock_provider "aws" {}

mock_provider "aws" {
  alias = "edge"
}

override_resource {
  target          = aws_route53_zone.site
  override_during = plan
  values = {
    zone_id      = "Z0SITE"
    name_servers = ["ns-1.awsdns-01.org", "ns-2.awsdns-02.co.uk", "ns-3.awsdns-03.com", "ns-4.awsdns-04.net"]
  }
}

override_resource {
  target          = aws_acm_certificate.site
  override_during = plan
  values = {
    arn = "arn:aws:acm:us-east-1:123456789012:certificate/site"
    domain_validation_options = [
      { domain_name = "crm.example.com", resource_record_name = "_x.crm.example.com.", resource_record_type = "CNAME", resource_record_value = "_y.acm-validations.aws." },
      { domain_name = "*.crm.example.com", resource_record_name = "_x.crm.example.com.", resource_record_type = "CNAME", resource_record_value = "_y.acm-validations.aws." },
    ]
  }
}

run "the_site_domain_has_a_public_zone_the_registration_points_to" {
  command = plan

  assert {
    condition     = aws_route53_zone.site.name == "crm.example.com" && length(aws_route53_zone.site.vpc) == 0
    error_message = "The site zone must be public and named for the registered domain."
  }

  assert {
    condition     = tolist([for server in aws_route53domains_registered_domain.site.name_server : server.name]) == tolist(aws_route53_zone.site.name_servers)
    error_message = "The registration must name exactly the zone's nameservers, or the domain does not resolve."
  }

  assert {
    condition     = aws_route53domains_registered_domain.site.domain_name == "crm.example.com" && !aws_route53domains_registered_domain.site.auto_renew
    error_message = "Terraform adopts the existing registration and leaves auto-renew off, as it was."
  }
}

run "the_certificate_covers_the_domain_and_its_subdomains_for_cloudfront" {
  command = plan

  assert {
    condition = (aws_acm_certificate.site.domain_name == "crm.example.com"
      && toset(aws_acm_certificate.site.subject_alternative_names) == toset(["*.crm.example.com"])
    && aws_acm_certificate.site.validation_method == "DNS")
    error_message = "The certificate must cover the apex and the wildcard and validate by DNS."
  }

  assert {
    condition     = length(aws_route53_record.site_validation) == 2 && alltrue([for record in aws_route53_record.site_validation : record.zone_id == "Z0SITE" && record.allow_overwrite])
    error_message = "Each validation record goes into the site zone; the apex and wildcard share one, so it may be overwritten."
  }

  assert {
    condition     = output.site_certificate_arn == "arn:aws:acm:us-east-1:123456789012:certificate/site" && output.site_zone_id == "Z0SITE"
    error_message = "Foundation must output the zone and the validated certificate for dev."
  }
}
