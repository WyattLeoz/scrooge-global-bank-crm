output "configuration" {
  description = "Availability settings."
  value       = { node_count = aws_elasticache_replication_group.main.num_cache_clusters, automatic_failover = aws_elasticache_replication_group.main.automatic_failover_enabled, multi_az = aws_elasticache_replication_group.main.multi_az_enabled }
}


output "primary_endpoint" {
  description = "Primary endpoint."
  value       = aws_elasticache_replication_group.main.primary_endpoint_address
}
