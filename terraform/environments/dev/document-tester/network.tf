# Dedicated tester network. No shared network module or existing VPC is modified.
resource "aws_vpc" "tester" {
  cidr_block           = "10.76.0.0/16"
  enable_dns_support   = true
  enable_dns_hostnames = true
  tags                 = { Name = local.name }
}

resource "aws_internet_gateway" "tester" {
  vpc_id = aws_vpc.tester.id
}

resource "aws_subnet" "public" {
  for_each          = { for index, zone in local.zones : zone => index }
  vpc_id            = aws_vpc.tester.id
  availability_zone = each.key
  cidr_block        = cidrsubnet(aws_vpc.tester.cidr_block, 8, each.value)
  tags              = { Name = "${local.name}-public-${each.value}" }
}

resource "aws_subnet" "application" {
  for_each          = { for index, zone in local.zones : zone => index }
  vpc_id            = aws_vpc.tester.id
  availability_zone = each.key
  cidr_block        = cidrsubnet(aws_vpc.tester.cidr_block, 8, 10 + each.value)
  tags              = { Name = "${local.name}-application-${each.value}" }
}

resource "aws_subnet" "database" {
  for_each          = { for index, zone in local.zones : zone => index }
  vpc_id            = aws_vpc.tester.id
  availability_zone = each.key
  cidr_block        = cidrsubnet(aws_vpc.tester.cidr_block, 8, 20 + each.value)
  tags              = { Name = "${local.name}-database-${each.value}" }
}

resource "aws_route_table" "public" {
  vpc_id = aws_vpc.tester.id
}
resource "aws_route" "internet" {
  route_table_id         = aws_route_table.public.id
  destination_cidr_block = "0.0.0.0/0"
  gateway_id             = aws_internet_gateway.tester.id
}
resource "aws_route_table_association" "public" {
  for_each       = aws_subnet.public
  subnet_id      = each.value.id
  route_table_id = aws_route_table.public.id
}

# One NAT is proposed for tester cost review. This is not a production HA design.
resource "aws_eip" "nat" {
  domain = "vpc"
}
resource "aws_nat_gateway" "tester" {
  allocation_id = aws_eip.nat.id
  subnet_id     = aws_subnet.public[local.zones[0]].id
  depends_on    = [aws_internet_gateway.tester]
}
resource "aws_route_table" "application" {
  vpc_id = aws_vpc.tester.id
}
resource "aws_route" "outbound" {
  route_table_id         = aws_route_table.application.id
  destination_cidr_block = "0.0.0.0/0"
  nat_gateway_id         = aws_nat_gateway.tester.id
}
resource "aws_route_table_association" "application" {
  for_each       = aws_subnet.application
  subnet_id      = each.value.id
  route_table_id = aws_route_table.application.id
}
resource "aws_route_table" "database" {
  vpc_id = aws_vpc.tester.id
}
resource "aws_route_table_association" "database" {
  for_each       = aws_subnet.database
  subnet_id      = each.value.id
  route_table_id = aws_route_table.database.id
}
resource "aws_vpc_endpoint" "s3" {
  vpc_id            = aws_vpc.tester.id
  service_name      = "com.amazonaws.${var.aws_region}.s3"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = [aws_route_table.application.id]
}

resource "aws_security_group" "application" {
  name        = "${local.name}-application"
  description = "Tester API task; ingress will be granted only from the selected API ingress"
  vpc_id      = aws_vpc.tester.id
}
resource "aws_vpc_security_group_egress_rule" "application" {
  security_group_id = aws_security_group.application.id
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "-1"
}
resource "aws_security_group" "database" {
  name        = "${local.name}-database"
  description = "Private document tester PostgreSQL"
  vpc_id      = aws_vpc.tester.id
}
resource "aws_vpc_security_group_ingress_rule" "postgres" {
  security_group_id            = aws_security_group.database.id
  referenced_security_group_id = aws_security_group.application.id
  ip_protocol                  = "tcp"
  from_port                    = 5432
  to_port                      = 5432
}
