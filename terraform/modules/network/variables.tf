variable "availability_zones" {
  description = "Availability Zones used by the dev VPC."
  type        = list(string)

  validation {
    condition     = length(var.availability_zones) == 2 && length(distinct(var.availability_zones)) == 2 && alltrue([for zone in var.availability_zones : contains(keys(var.availability_zone_offsets), zone)])
    error_message = "Supply two distinct Availability Zones with explicit subnet offsets."
  }
}

variable "name_prefix" {
  description = "Prefix used to name network resources."
  type        = string
}

variable "tags" {
  description = "Tags applied to network resources."
  type        = map(string)
  default     = {}
}

variable "vpc_cidr" {
  description = "CIDR block assigned to the VPC."
  type        = string
  default     = "10.0.0.0/16"
}

variable "availability_zone_offsets" {
  description = "Stable AZ-to-subnet offsets; never reorder CIDRs by list position."
  type        = map(number)
  default     = { ap-southeast-1a = 0, ap-southeast-1b = 1 }
  validation {
    condition     = length(distinct(values(var.availability_zone_offsets))) == length(var.availability_zone_offsets) && alltrue([for offset in values(var.availability_zone_offsets) : offset >= 0 && offset < 10 && floor(offset) == offset])
    error_message = "Subnet offsets must be distinct integers from zero through nine."
  }
}

variable "nat_enabled" {
  description = "Create the zonal NAT gateways. Off while dev is paused."
  type        = bool
  default     = true
}

variable "interface_endpoints" {
  description = "AWS services (the part after com.amazonaws.<region>.) to reach through interface endpoints in the application subnets."
  type        = list(string)
  default     = []
}

variable "endpoint_client_security_group_id" {
  description = "Security group allowed to reach the interface endpoints on 443. Required when interface_endpoints is not empty."
  type        = string
  default     = null
  validation {
    condition     = length(var.interface_endpoints) == 0 || var.endpoint_client_security_group_id != null
    error_message = "Interface endpoints need the security group of the tasks that call them."
  }
}
