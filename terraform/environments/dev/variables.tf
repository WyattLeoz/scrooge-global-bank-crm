variable "aurora_engine_version" {
  description = "Aurora PostgreSQL engine version available in ap-southeast-1."
  type        = string
  default     = "16.3"
}

variable "aurora_max_capacity" {
  description = "Maximum Aurora Serverless v2 capacity in ACUs."
  type        = number
  default     = 2
}

variable "aurora_min_capacity" {
  description = "Minimum Aurora Serverless v2 capacity in ACUs. Use zero only after regional platform support is confirmed."
  type        = number
  default     = 0.5

  validation {
    condition     = contains([0, 0.5, 1], var.aurora_min_capacity)
    error_message = "aurora_min_capacity must be 0, 0.5, or 1 ACU."
  }
}

variable "availability_zones" {
  description = "Availability Zones used by the dev environment."
  type        = list(string)
  default     = ["ap-southeast-1a", "ap-southeast-1b"]
}

variable "aws_region" {
  description = "AWS Region for the dev environment."
  type        = string
  default     = "ap-southeast-1"
}

variable "environment" {
  description = "Deployment environment name."
  type        = string
  default     = "dev"
}

variable "project_name" {
  description = "Project name used for resource naming and tags."
  type        = string
  default     = "scrooge-crm"
}

variable "user_management_desired_count" {
  description = "Desired User Management ECS task count. Set to zero to stop the service."
  type        = number
  default     = 0

  validation {
    condition     = contains([0, 1], var.user_management_desired_count)
    error_message = "The dev service desired count must be zero or one."
  }
}

variable "user_management_image_tag" {
  description = "Immutable ECR image tag for User Management."
  type        = string
  default     = "bootstrap"
}
