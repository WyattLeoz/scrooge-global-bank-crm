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
