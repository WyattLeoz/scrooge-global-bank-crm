# The synthetic bank's own network. Core banking is an external system, so the simulator that plays it
# (bank-files.tf) runs in this VPC, not the CRM's: no peering, no route and no endpoint join the two, so
# nothing in it can reach the CRM's services, Aurora or Valkey. Its one link to the CRM is the
# bank-files bucket, reached over HTTPS through this VPC's internet gateway like any outside sender.
#
# Public subnets with a public IP on the task stand in for a NAT gateway, which would cost more than the
# rest of the bank together. Nothing can connect in: the task's security group has no inbound rules, and
# the VPC's default group is emptied. The address range is apart from the CRM's 10.0.0.0/16, so the two
# are never confused in logs.

locals {
  bank_network_cidr = "10.200.0.0/16"
}

resource "aws_vpc" "bank" {
  for_each             = local.bank_file_producer
  cidr_block           = local.bank_network_cidr
  enable_dns_hostnames = true
  enable_dns_support   = true
  tags                 = { Name = "${local.name}-bank-vpc" }
}

# A new VPC's default group lets its members reach each other; nothing uses it, so it keeps no rules.
resource "aws_default_security_group" "bank" {
  for_each = local.bank_file_producer
  vpc_id   = aws_vpc.bank["enabled"].id
  ingress  = []
  egress   = []
  tags     = { Name = "${local.name}-bank-default" }
}

resource "aws_internet_gateway" "bank" {
  for_each = local.bank_file_producer
  vpc_id   = aws_vpc.bank["enabled"].id
  tags     = { Name = "${local.name}-bank-igw" }
}

# One per zone, in the same zones as the CRM, so a run still starts when one zone is out.
resource "aws_subnet" "bank" {
  for_each                = var.enable_transaction_simulator ? { for zone in var.availability_zones : zone => index(sort(var.availability_zones), zone) } : {}
  vpc_id                  = aws_vpc.bank["enabled"].id
  availability_zone       = each.key
  cidr_block              = cidrsubnet(local.bank_network_cidr, 8, each.value)
  map_public_ip_on_launch = false
  tags                    = { Name = "${local.name}-bank-public-${each.value + 1}" }
}

resource "aws_route_table" "bank" {
  for_each = local.bank_file_producer
  vpc_id   = aws_vpc.bank["enabled"].id
  tags     = { Name = "${local.name}-bank-public" }
}

resource "aws_route" "bank_internet" {
  for_each               = local.bank_file_producer
  route_table_id         = aws_route_table.bank["enabled"].id
  destination_cidr_block = "0.0.0.0/0"
  gateway_id             = aws_internet_gateway.bank["enabled"].id
}

resource "aws_route_table_association" "bank" {
  for_each       = aws_subnet.bank
  subnet_id      = each.value.id
  route_table_id = aws_route_table.bank["enabled"].id
}

# The simulator only calls out over HTTPS: S3 for its files and roster, ECR for its image, CloudWatch
# Logs for its log. DNS goes to the VPC's own resolver, which security groups do not filter.
resource "aws_security_group" "bank_simulator" {
  for_each    = local.bank_file_producer
  name        = "${local.name}-bank-simulator"
  description = "Core banking simulator: no inbound, HTTPS out only"
  vpc_id      = aws_vpc.bank["enabled"].id
  tags        = { Name = "${local.name}-bank-simulator" }
}

resource "aws_vpc_security_group_egress_rule" "bank_simulator_https" {
  for_each          = local.bank_file_producer
  security_group_id = aws_security_group.bank_simulator["enabled"].id
  description       = "HTTPS to S3, ECR and CloudWatch Logs"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  cidr_ipv4         = "0.0.0.0/0"
}
