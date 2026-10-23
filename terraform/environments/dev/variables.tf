variable "aurora_engine_version" {
  description = "Explicit supported Aurora PostgreSQL version; upgrades require a reviewed change."
  type        = string
  default     = "17.7"
}

variable "availability_zones" {
  description = "The two AZs for the shared environment."
  type        = list(string)
  default     = ["ap-southeast-1a", "ap-southeast-1b"]
  validation {
    condition     = length(var.availability_zones) == 2 && toset(var.availability_zones) == toset(["ap-southeast-1a", "ap-southeast-1b"])
    error_message = "The reviewed dev architecture uses Singapore AZs a and b."
  }
}

variable "aws_region" {
  description = "Primary workload region."
  type        = string
  default     = "ap-southeast-1"
  validation {
    condition     = var.aws_region == "ap-southeast-1"
    error_message = "The reviewed dev environment is Singapore only."
  }
}

variable "document_access_api_ready" {
  description = "Operator attestation that the required Client Management document access API passes integration checks."
  type        = bool
  default     = false
}

variable "document_checkpoint_sha256" {
  description = "Expected converted checkpoint hash from the verified inference manifest."
  type        = string
  default     = ""
}

variable "document_model_version" {
  description = "Expected model version from the verified inference manifest."
  type        = string
  default     = ""
}

variable "enable_lake" {
  description = "Run the data lake exporter every 15 minutes into an S3 Tables bucket that Athena can query."
  type        = bool
  default     = false
}

variable "enable_case_gmail" {
  description = "Give the case service Gmail OAuth credentials; requires the operator/gmail secret."
  type        = bool
  default     = false
}

variable "case_classification_model_id" {
  description = "Bedrock model or inference profile for request classification; empty uses keyword rules only."
  type        = string
  default     = "apac.amazon.nova-lite-v1:0"
}

variable "enable_copilot" {
  description = "Start Copilot only after operator credentials are configured."
  type        = bool
  default     = false
}

variable "enable_document_service" {
  description = "Enable Document Verification only after its CRM access API is implemented and verified."
  type        = bool
  default     = false
  validation {
    condition     = !var.enable_document_service || (var.enable_model_endpoint && var.document_access_api_ready && length(trimspace(var.document_model_version)) > 0 && can(regex("^[a-f0-9]{64}$", var.document_checkpoint_sha256)))
    error_message = "Document Verification requires the model endpoint, verified CRM access API, model version and checkpoint SHA256."
  }
}

variable "enable_model_endpoint" {
  description = "Create the GPU endpoint independently of the gated Document Verification service."
  type        = bool
  default     = false
}

variable "frontend_revision" {
  description = "Immutable frontend artifact revision."
  type        = string
  default     = "unpublished"
}

variable "model_artifact_key" {
  description = "Verified model artifact key in the persistent artifact bucket."
  type        = string
  default     = ""
}

variable "model_image_digest" {
  description = "Verified model image digest in the persistent model ECR repository."
  type        = string
  default     = ""
}

variable "project_name" {
  description = "Project resource prefix."
  type        = string
  default     = "scrooge-crm"
}

variable "service_image_tags" {
  description = "Immutable application and matching migration image revisions."
  type        = map(string)
  default     = {}
  validation {
    condition     = !var.start_services || alltrue([for name in keys(local.active) : can(regex("^[a-f0-9]{40}$", lookup(var.service_image_tags, name, "")))])
    error_message = "Starting services requires a full immutable Git SHA image tag for each enabled service."
  }
}

variable "start_services" {
  description = "False during provisioning/migration; true only after successful migrations."
  type        = bool
  default     = false
}

variable "tools_image_tag" {
  description = "Immutable database provisioning image revision."
  type        = string
  default     = "unpublished"
  validation {
    condition     = !var.start_services || can(regex("^[a-f0-9]{40}$", var.tools_image_tag))
    error_message = "Starting services requires a full immutable Git SHA database-tools tag."
  }
}

variable "paused" {
  description = "Keep accounts, data and the website address, but stop the services, NAT gateways and cache and let Aurora pause."
  type        = bool
  default     = false
}

variable "core_banking_base_url" {
  description = "Core banking API that transaction import reads; the placeholder keeps Client Management starting while import is off."
  type        = string
  default     = "https://core-banking-unconfigured.invalid"
  validation {
    condition     = can(regex("^https://[^/?#]+/?$", var.core_banking_base_url))
    error_message = "core_banking_base_url must be an HTTPS origin with no path, as Client Management requires."
  }
}
