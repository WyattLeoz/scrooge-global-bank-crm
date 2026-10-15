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
  description = "Application security group."
  type        = string
}


variable "kms_key_arn" {
  description = "Encryption key ARN."
  type        = string
}


variable "availability_zones" {
  description = "Primary and replica AZs."
  type        = list(string)
}
