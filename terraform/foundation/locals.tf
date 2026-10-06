locals {
  common_tags = {
    Lifecycle = "Persistent"
    ManagedBy = "Terraform"
    Project   = var.project_name
  }
}
