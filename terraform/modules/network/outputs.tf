output "application_subnet_ids" {
  description = "IDs of the private application subnets."
  value       = values(aws_subnet.application)[*].id
}

output "data_subnet_ids" {
  description = "IDs of the isolated data subnets."
  value       = values(aws_subnet.data)[*].id
}

output "public_subnet_ids" {
  description = "IDs of the public subnets."
  value       = values(aws_subnet.public)[*].id
}

output "vpc_id" {
  description = "ID of the VPC."
  value       = aws_vpc.main.id
  # CloudFront VPC origins require the gateway to be attached first.
  depends_on = [aws_internet_gateway.main]
}

output "nat_gateway_ids" {
  description = "Zonal NAT gateway IDs; empty while dev is paused."
  value       = values(aws_nat_gateway.main)[*].id
}

output "interface_endpoints" {
  description = "Interface endpoints by service: subnets, security groups and whether private DNS is on."
  value       = { for name, endpoint in aws_vpc_endpoint.interface : name => { subnet_ids = endpoint.subnet_ids, security_group_ids = endpoint.security_group_ids, private_dns_enabled = endpoint.private_dns_enabled } }
}

output "endpoint_security_group_id" {
  description = "Security group of the interface endpoints; null when there are none."
  value       = one(aws_security_group.endpoints[*].id)
}
