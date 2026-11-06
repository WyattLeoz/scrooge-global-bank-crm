mock_provider "aws" {}

mock_provider "aws" {
  alias = "edge"
}

run "preserve_existing_sender_configuration" {
  command = plan

  assert {
    condition     = var.aws_region == "ap-southeast-1" && output.ses_sender_email == "demo.user@example.com"
    error_message = "The default sender must match the existing Singapore SES email identity."
  }

  assert {
    condition     = aws_sesv2_email_identity.sender.configuration_set_name == null && aws_sesv2_email_identity_feedback_attributes.sender.email_forwarding_enabled
    error_message = "The existing sender has feedback forwarding enabled and no default configuration set."
  }

  assert {
    condition     = aws_sesv2_email_identity_mail_from_attributes.sender.mail_from_domain == null && aws_sesv2_email_identity_mail_from_attributes.sender.behavior_on_mx_failure == "USE_DEFAULT_VALUE"
    error_message = "The sender must retain the default MAIL FROM behavior without a custom domain."
  }
}

run "reject_domain_in_place_of_sender_address" {
  command = plan

  variables {
    ses_sender_email = "example.com"
  }

  expect_failures = [var.ses_sender_email]
}
