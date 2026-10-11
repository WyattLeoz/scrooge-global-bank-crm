variable "aws_region" {
  type    = string
  default = "ap-southeast-1"
  validation {
    condition     = var.aws_region == "ap-southeast-1"
    error_message = "This tester deployment is reviewed for Singapore only."
  }
}

variable "enable_model_endpoint" {
  description = "Enable only after the model image and verified artifact have been published."
  type        = bool
  default     = false
}

variable "model_image_digest" {
  description = "Immutable ECR digest of the published Linux amd64 model image."
  type        = string
  default     = ""
  validation {
    condition     = var.model_image_digest == "" || can(regex("^sha256:[a-f0-9]{64}$", var.model_image_digest))
    error_message = "Use an ECR sha256 digest."
  }
}

variable "model_artifact_key" {
  description = "Version-specific S3 key of the verified model.tar.gz. Never overwrite a published key."
  type        = string
  default     = ""
  validation {
    condition     = var.model_artifact_key == "" || startswith(var.model_artifact_key, "models/")
    error_message = "Artifact keys must be under models/."
  }
}

variable "model_instance_type" {
  description = "GPU capacity for the document tester model."
  type        = string
  default     = "ml.g5.xlarge"
}

variable "database_instance_class" {
  description = "Single-AZ tester PostgreSQL capacity."
  type        = string
  default     = "db.t4g.micro"
}

variable "enable_api" {
  description = "Enable after publishing images/artifact and populating the tester secret."
  type        = bool
  default     = false
}
variable "api_image_digest" {
  type    = string
  default = ""
  validation {
    condition     = var.api_image_digest == "" || can(regex("^sha256:[a-f0-9]{64}$", var.api_image_digest))
    error_message = "Use an immutable ECR image digest."
  }
}
variable "model_version" {
  type    = string
  default = "cuenet-localization-v1"
  validation {
    condition     = length(trimspace(var.model_version)) > 0
    error_message = "Model version is required."
  }
}
variable "checkpoint_sha256" {
  description = "Hash of converted weights.pt, matching the artifact manifest."
  type        = string
  default     = ""
  validation {
    condition     = var.checkpoint_sha256 == "" || can(regex("^[a-f0-9]{64}$", var.checkpoint_sha256))
    error_message = "Use the converted checkpoint SHA256 from the verified manifest."
  }
}
