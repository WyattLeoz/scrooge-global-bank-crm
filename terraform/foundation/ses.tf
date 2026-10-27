# Persistent sender identity. Verification is completed by the mailbox owner after creation.
# This is an email-address identity, so no domain DKIM or DNS records are configured.
resource "aws_sesv2_email_identity" "sender" {
  email_identity         = var.ses_sender_email
  configuration_set_name = null
}

resource "aws_sesv2_email_identity_feedback_attributes" "sender" {
  email_identity           = aws_sesv2_email_identity.sender.email_identity
  email_forwarding_enabled = true
}

resource "aws_sesv2_email_identity_mail_from_attributes" "sender" {
  email_identity         = aws_sesv2_email_identity.sender.email_identity
  mail_from_domain       = null
  behavior_on_mx_failure = "USE_DEFAULT_VALUE"
}
