variable "aurora_engine_version" {
  description = "Explicit supported Aurora PostgreSQL version; upgrades require a reviewed change."
  type        = string
  default     = "17.7"
  validation {
    # From version 17 Aurora refuses unencrypted connections by default (rds.force_ssl = 1).
    condition     = tonumber(split(".", var.aurora_engine_version)[0]) >= 17
    error_message = "Aurora PostgreSQL must be version 17 or later, which refuses unencrypted connections by default."
  }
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

variable "enable_lake" {
  description = "Run the data lake exporter every 15 minutes into an S3 Tables bucket that Athena can query."
  type        = bool
  default     = false
}

variable "enable_transaction_simulator" {
  description = "Run the synthetic bank (services/client-management/simulator), which drops a transaction file for the seeded demo clients into the bank-files bucket every 15 minutes. The bucket and the 5-minute import exist either way. Needs the core-banking-simulator repository from the foundation."
  type        = bool
  default     = false
}

variable "enable_notetaker" {
  description = "Run Client Memory's AI notetaker: Vexa Lite on an EC2 host, which joins Google Meet calls, and the transcription service that sends its audio to Amazon Transcribe in this region. Costs about USD 140 a month while on, plus Transcribe per minute."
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

variable "document_retention_days" {
  description = "Days a document clients send is kept in the documents bucket before it is deleted."
  type        = number
  default     = 90
  validation {
    condition     = var.document_retention_days >= 1
    error_message = "Keep documents for at least a day."
  }

}

variable "frontend_revision" {
  description = "Immutable frontend artifact revision."
  type        = string
  default     = "unpublished"
}

variable "project_name" {
  description = "Project resource prefix."
  type        = string
  default     = "scrooge-crm"
}

variable "service_image_tags" {
  description = "Immutable per-service application image revisions."
  type        = map(string)
  default     = {}
  validation {
    condition     = !var.start_services || alltrue([for name in keys(local.active) : can(regex("^[a-f0-9]{40}$", lookup(var.service_image_tags, name, "")))])
    error_message = "Starting services requires a full immutable Git SHA image tag for each enabled service."
  }
}

variable "migration_image_tags" {
  description = "Independent migration revisions; omitted entries retain the legacy application revision."
  type        = map(string)
  default     = {}
  validation {
    condition     = alltrue([for tag in values(var.migration_image_tags) : can(regex("^[a-f0-9]{40}$", tag))])
    error_message = "Migration revisions must be full immutable Git SHA tags."
  }
}

variable "simulator_image_tag" {
  description = "Independent simulator revision; null retains the legacy database-tools revision."
  type        = string
  default     = null
  validation {
    condition     = var.simulator_image_tag == null || can(regex("^[a-f0-9]{40}$", var.simulator_image_tag))
    error_message = "Simulator revision must be a full immutable Git SHA tag."
  }
}

variable "alb_target_protocol" {
  description = "Where the internal ALB sends traffic: http, attach (still HTTP while services also register with the HTTPS:8443 groups) or https. The delivery runner works it out from ECS before each apply; https suits a new environment."
  type        = string
  default     = "https"
  validation {
    condition     = contains(["http", "attach", "https"], var.alb_target_protocol)
    error_message = "alb_target_protocol must be http, attach or https."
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
  description = "Unused since transaction import reads bank files; kept until the follow-up change removes it with the JSON import path."
  type        = string
  default     = "https://core-banking-unconfigured.invalid"
  validation {
    condition     = can(regex("^https://[^/?#]+/?$", var.core_banking_base_url))
    error_message = "core_banking_base_url must be an HTTPS origin with no path, as Client Management requires."
  }
}
