variable "aws_region" {
  description = "AWS Region for persistent delivery resources."
  type        = string
  default     = "ap-southeast-1"
}

variable "frontend_build_retention_days" {
  description = "Days to retain immutable frontend builds."
  type        = number
  default     = 30
}

variable "image_retention_count" {
  description = "Number of recent images retained in each ECR repository."
  type        = number
  default     = 20
}

variable "project_name" {
  description = "Project name used for resource naming and tags."
  type        = string
  default     = "scrooge-crm"
}

variable "repository_names" {
  description = "Persistent ECR repositories for the CRM services, the lake exporter and the notetaker's transcription service."
  type        = set(string)
  default = [
    "client-management",
    "client-request-case-management",
    "engagement-outreach",
    "lake-exporter",
    "notetaker-transcription",
    "user-management",
  ]
}

variable "ses_sender_email" {
  description = "Persistent SES email-address identity; the mailbox owner completes verification."
  type        = string
  default     = "demo.user@example.com"

  validation {
    condition     = can(regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", var.ses_sender_email))
    error_message = "SES sender must be an email address, not a domain identity."
  }
}

variable "site_domain" {
  description = "Domain registered to this account in Route 53 Domains that the CRM is served at. Foundation owns its public zone, the registration's nameservers and its certificate; dev's site_domain turns it on."
  type        = string
  default     = "crm.example.com"
}
