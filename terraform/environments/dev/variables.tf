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
  description = "The two AZs for the environment, in aws_region. Their sorted order sets the subnet CIDRs."
  type        = list(string)
  default     = ["ap-southeast-1a", "ap-southeast-1b"]
  validation {
    condition     = length(distinct(var.availability_zones)) == 2 && length(var.availability_zones) == 2 && alltrue([for zone in var.availability_zones : startswith(zone, var.aws_region)])
    error_message = "Use two distinct AZs in aws_region."
  }
}

variable "aws_region" {
  description = "Workload region. Singapore normally; Sydney only to rebuild after a Singapore outage (docs/cloud/disaster-recovery.md)."
  type        = string
  default     = "ap-southeast-1"
  validation {
    condition     = contains(["ap-southeast-1", "ap-southeast-2"], var.aws_region)
    error_message = "The environment runs in Singapore, or in Sydney for a disaster-recovery rebuild."
  }
}

variable "aurora_backup_retention_days" {
  description = "Days of Aurora automated backups; point-in-time restore reaches back this far."
  type        = number
  default     = 7
  validation {
    condition     = var.aurora_backup_retention_days >= 7 && var.aurora_backup_retention_days <= 35
    error_message = "Keep 7 to 35 days of Aurora backups."
  }
}

variable "aurora_deletion_protection" {
  description = "Refuse to delete the Aurora cluster. Off in dev, so destroy works; on for production."
  type        = bool
  default     = false
}

variable "audit_deletion_protection" {
  description = "Refuse to delete the audit table. Off in dev, so destroy works; on for production."
  type        = bool
  default     = false
}

variable "aurora_final_snapshot" {
  description = "Take a final snapshot when the Aurora cluster is deleted. Off in dev; a second destroy would clash with the first snapshot's name."
  type        = bool
  default     = false
}

variable "aurora_max_readers" {
  description = "Most Aurora readers while dev runs, counting the fixed one; Aurora Auto Scaling adds up to this many on reader CPU. Paused dev keeps one."
  type        = number
  default     = 2
  validation {
    condition     = var.aurora_max_readers >= 1 && var.aurora_max_readers <= 15
    error_message = "An Aurora cluster has 1 to 15 readers."
  }
}

variable "aurora_restore_snapshot" {
  description = "Aurora cluster snapshot ARN to create the cluster from, for a restore; null in normal runs. Only read when the cluster is created or replaced."
  type        = string
  default     = null
}

variable "enable_cross_region_backup" {
  description = "Copy each AWS Backup recovery point to a vault in backup_region, for a rebuild after a regional outage. Off: the course account's service control policy denies every region but ap-southeast-1, so the copy vault cannot be created there. Turn on only in an account whose policy allows backup_region."
  type        = bool
  default     = false
}

variable "backup_region" {
  description = "Region the backup copies go to."
  type        = string
  default     = "ap-southeast-2"
  validation {
    condition     = var.backup_region != var.aws_region
    error_message = "Backup copies must go to a different region."
  }
}

variable "backup_force_destroy" {
  description = "Let destroy delete the backup vaults with their recovery points. True in dev, so destroy works; false for production."
  type        = bool
  default     = true
}

variable "totp_exempt_emails" {
  description = "Comma-separated staff emails that User Management activates without an authenticator app. Evaluation accounts only; clear this after the evaluation."
  type        = string
  default     = "admin@crm.com,rootadmin@crm.com,agent1@crm.com"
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
  description = "Client Memory's AI notetaker, on by default: Vexa Lite on an EC2 host, which joins Google Meet calls, and the transcription service (two tasks) that sends its audio to Amazon Transcribe in this region. Costs about USD 140 a month while dev runs, plus Transcribe per minute; pausing dev removes it. Set false to leave it out."
  type        = bool
  default     = true
}

variable "enable_interface_endpoints" {
  description = "Also reach ECR, Secrets Manager, CloudWatch Logs, SQS and STS through interface endpoints (about USD 115 a month more while dev runs). The Bedrock endpoint is always on while dev runs."
  type        = bool
  default     = false
}

variable "alarm_email" {
  description = "Email address that receives every alarm and the Bedrock budget alerts; it must confirm the subscription once. Null sends them nowhere but the SNS topic."
  type        = string
  default     = null
  validation {
    condition     = var.alarm_email == null || can(regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", var.alarm_email))
    error_message = "alarm_email must be an email address."
  }
}

variable "bedrock_monthly_budget" {
  description = "Monthly Bedrock spend (USD) that the budget alerts measure against, at 50% and 80%."
  type        = number
  default     = 100
  validation {
    condition     = var.bedrock_monthly_budget > 0
    error_message = "The Bedrock budget must be above zero."
  }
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

variable "legal_entity_id" {
  description = "The bank entity the CRM serves, stored with every client, account and transaction, and part of each NRIC's encryption context. Set once: changing it on an existing environment hides the data stored under the old one."
  type        = string
  default     = "sg"
  validation {
    condition     = can(regex("^[A-Za-z0-9][A-Za-z0-9-]{0,63}$", var.legal_entity_id))
    error_message = "legal_entity_id is 1 to 64 letters, digits or hyphens, starting with a letter or digit (the database columns hold 64)."
  }
}

variable "enable_waf_logging" {
  description = "Log the CloudFront web ACL's blocked and counted requests to aws-waf-logs-<name> in us-east-1. Off: the course account's service control policy denies CloudWatch Logs in us-east-1, through which every WAF log destination is delivered."
  type        = bool
  default     = false
}

variable "site_domain" {
  description = "The CRM's own domain (foundation's site_domain, such as crm.example.com), served beside the CloudFront domain. Empty serves the CloudFront domain only. Set it only once foundation's zone exists and its certificate is issued."
  type        = string
  default     = "crm.example.com"
}
