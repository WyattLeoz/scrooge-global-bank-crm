locals {
  migration_image_tags = { for name in keys(local.active) : name => lookup(var.migration_image_tags, name, lookup(var.service_image_tags, name, "unpublished")) }
  simulator_image_tag  = coalesce(var.simulator_image_tag, var.tools_image_tag)
}

resource "aws_ssm_parameter" "release" {
  name = "/${local.name}/release"
  type = "String"
  value = jsonencode({
    migrations = local.migration_image_tags
    simulator  = local.simulator_image_tag
    images     = var.service_image_tags, tools = var.tools_image_tag, frontend = var.frontend_revision, gmail = var.enable_case_gmail, lake = var.enable_lake, transaction_simulator = var.enable_transaction_simulator, notetaker = var.enable_notetaker, outreach_sync = var.enable_outreach_sync, paused = var.paused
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
