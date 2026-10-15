resource "aws_ssm_parameter" "release" {
  name = "/${local.name}/release"
  type = "String"
  value = jsonencode({
    ses_sender_identity = var.ses_sender_identity, ses_test_recipient = var.ses_test_recipient, document = var.enable_document_service, document_access_ready = var.document_access_api_ready, document_model_version = var.document_model_version, document_checkpoint = var.document_checkpoint_sha256, images = var.service_image_tags, tools = var.tools_image_tag, frontend = var.frontend_revision, copilot = var.enable_copilot, model = var.enable_model_endpoint, model_image = var.model_image_digest, model_key = var.model_artifact_key
    }
  )
}

resource "aws_ssm_parameter" "status" {
  name  = "/${local.name}/status"
  type  = "String"
  value = "provisioning"
  lifecycle {
    ignore_changes = [value]
  }
}

resource "aws_ssm_parameter" "previous_release" {
  name  = "/${local.name}/previous-release"
  type  = "String"
  value = "{}"
  lifecycle {
    ignore_changes = [value]
  }
}
