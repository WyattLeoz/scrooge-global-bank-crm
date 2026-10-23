resource "aws_ssm_parameter" "release" {
  name = "/${local.name}/release"
  type = "String"
  value = jsonencode({
    images = var.service_image_tags, tools = var.tools_image_tag, frontend = var.frontend_revision, gmail = var.enable_case_gmail, lake = var.enable_lake, transaction_simulator = var.enable_transaction_simulator, outreach_sync = var.enable_outreach_sync, paused = var.paused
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
