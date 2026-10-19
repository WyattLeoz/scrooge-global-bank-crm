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
