variable "additional_tags" {
  description = "Additional tags to apply to bootstrap resources."
  type        = map(string)
  default     = {}
}

variable "aws_region" {
  description = "AWS Region in which to create the Terraform state bucket."
  type        = string
  default     = "ap-southeast-1"
}

variable "project_name" {
  description = "Short project name used when naming bootstrap resources."
  type        = string
  default     = "scrooge-crm"

  validation {
    condition     = can(regex("^[a-z0-9][a-z0-9-]*[a-z0-9]$", var.project_name))
    error_message = "Project name must contain lowercase letters, numbers, or hyphens and must start and end with a letter or number."
  }
}

variable "state_bucket_name" {
  description = "Globally unique name of the S3 bucket used for Terraform state."
  type        = string
  default     = "scrooge-crm-g1-t6-terraform-state"

  validation {
    condition     = can(regex("^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$", var.state_bucket_name))
    error_message = "State bucket name must be a valid S3 bucket name containing 3 to 63 lowercase letters, numbers, periods, or hyphens."
  }
}
