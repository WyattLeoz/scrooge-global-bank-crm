# The CRM's own domain. It lives here, not in disposable dev: a zone recreated with dev would get new
# nameservers, and the registration would have to be repointed after every rebuild. Dev's CloudFront
# distribution uses the certificate and adds its own alias records to the zone.

resource "aws_route53_zone" "site" {
  name    = var.site_domain
  comment = "Public zone for the CRM website; dev adds its CloudFront alias records."
}

# Adopts the existing registration (created 2021). Terraform only sets its nameservers: destroying this
# resource removes it from state and never deregisters the domain. Auto-renew stays off, as it was; the
# registration expires on 2027-05-03 unless it is renewed.
resource "aws_route53domains_registered_domain" "site" {
  provider    = aws.edge
  domain_name = var.site_domain
  auto_renew  = false

  dynamic "name_server" {
    for_each = aws_route53_zone.site.name_servers
    content {
      name = name_server.value
    }
  }
}

# CloudFront serves only certificates from us-east-1. The apex and the wildcard share one validation
# record, so the second write of it is allowed to overwrite the first.
resource "aws_acm_certificate" "site" {
  provider                  = aws.edge
  domain_name               = var.site_domain
  subject_alternative_names = ["*.${var.site_domain}"]
  validation_method         = "DNS"

  lifecycle {
    create_before_destroy = true
  }
}

# Keyed by the names from configuration, which are known before the certificate exists; its
# validation options are not.
locals {
  site_certificate_names = toset([var.site_domain, "*.${var.site_domain}"])
  site_validation        = { for option in aws_acm_certificate.site.domain_validation_options : option.domain_name => option }
}

resource "aws_route53_record" "site_validation" {
  for_each        = local.site_certificate_names
  zone_id         = aws_route53_zone.site.zone_id
  name            = local.site_validation[each.key].resource_record_name
  type            = local.site_validation[each.key].resource_record_type
  records         = [local.site_validation[each.key].resource_record_value]
  ttl             = 300
  allow_overwrite = true
}

# Waits until ACM has seen the records, which needs the registration's new nameservers to be live. If
# that takes longer than the apply allows, rerun the apply later; the zone and nameservers stay set.
resource "aws_acm_certificate_validation" "site" {
  provider                = aws.edge
  certificate_arn         = aws_acm_certificate.site.arn
  validation_record_fqdns = [for record in aws_route53_record.site_validation : record.fqdn]
  depends_on              = [aws_route53domains_registered_domain.site]
}
