variable "name" {
  description = "Resource prefix."
  type        = string
}


variable "vpc_id" {
  description = "VPC ID."
  type        = string
}


variable "subnet_ids" {
  description = "Isolated data subnets."
  type        = list(string)
}


variable "application_security_group_id" {
  description = "Application and migration task security group."
  type        = string
}


variable "kms_key_arn" {
  description = "Encryption key ARN."
  type        = string
}


variable "engine_version" {
  description = "Reviewed Aurora PostgreSQL version."
  type        = string
}


variable "availability_zones" {
  description = "Writer and reader AZs in stable order."
  type        = list(string)
}

variable "min_capacity" {
  description = "Minimum ACUs. 0 lets the cluster auto-pause (used while dev is paused)."
  type        = number
  default     = 0.5
}

variable "backup_retention_period" {
  description = "Days of automated backups, which point-in-time restore can reach back to (1 to 35)."
  type        = number
  default     = 7
  validation {
    condition     = var.backup_retention_period >= 1 && var.backup_retention_period <= 35
    error_message = "Aurora keeps automated backups for 1 to 35 days."
  }
}

variable "deletion_protection" {
  description = "Refuse to delete the cluster. Off where the environment must be destroyable."
  type        = bool
  default     = false
}

variable "skip_final_snapshot" {
  description = "Delete the cluster without a final snapshot. False keeps one named <name>-aurora-final."
  type        = bool
  default     = true
}

variable "snapshot_identifier" {
  description = "Cluster snapshot (name or ARN) to create the cluster from; null creates an empty one. Ignored after creation."
  type        = string
  default     = null
}

variable "max_readers" {
  description = "Most readers Aurora Auto Scaling may run, counting the fixed reader. 1 turns scaling out off and removes added readers."
  type        = number
  default     = 2
  validation {
    condition     = var.max_readers >= 1 && var.max_readers <= 15
    error_message = "An Aurora cluster has 1 to 15 readers."
  }
}

variable "reader_cpu_target" {
  description = "Readers' average CPU (percent) that Aurora Auto Scaling keeps them near."
  type        = number
  default     = 70
}
