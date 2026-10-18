# Secret values are populated by operators/runtime tasks, never Terraform.
resource "aws_ecr_repository" "tools" {
  for_each             = toset(["database-tools", "document-model"])
  name                 = "${var.project_name}/${each.key}"
  image_tag_mutability = "IMMUTABLE"
  force_delete         = false
  image_scanning_configuration {
    scan_on_push = true
  }

  encryption_configuration {
    encryption_type = "AES256"
  }

}

resource "aws_secretsmanager_secret" "operator" {
  for_each                = toset(["copilot", "gmail", "root-email", "sender-address", "staff"])
  name                    = "${var.project_name}/operator/${each.key}"
  recovery_window_in_days = 7
  description             = "Persistent operator configuration; value supplied outside Terraform"
}

resource "aws_ssm_parameter" "model" {
  for_each = toset(["image-digest", "artifact-key"])
  name     = "/${var.project_name}/operator/model/${each.key}"
  type     = "String"
  value    = "unconfigured"
  lifecycle {
    ignore_changes = [value]
  }
}

