output "endpoint" {
  description = "Writer endpoint."
  value       = aws_rds_cluster.main.endpoint
}

output "reader_endpoint" {
  description = "Reader endpoint: spreads connections over every reader, the scaled ones included."
  value       = aws_rds_cluster.main.reader_endpoint
}

output "reader_scaling" {
  description = "Reader auto scaling bounds."
  value       = { min = aws_appautoscaling_target.readers.min_capacity, max = aws_appautoscaling_target.readers.max_capacity, resource_id = aws_appautoscaling_target.readers.resource_id, metric = one(one(aws_appautoscaling_policy.readers.target_tracking_scaling_policy_configuration).predefined_metric_specification).predefined_metric_type }
}

output "cluster_arn" {
  description = "Cluster ARN, for backup selections."
  value       = aws_rds_cluster.main.arn
}


output "master_secret_arn" {
  description = "AWS-managed administrator secret ARN; no secret value."
  value       = aws_rds_cluster.main.master_user_secret[0].secret_arn
}


output "cluster_id" {
  description = "Cluster identifier."
  value       = aws_rds_cluster.main.id
}


output "configuration" {
  description = "Availability and deletion settings."
  value       = { skip_final_snapshot = aws_rds_cluster.main.skip_final_snapshot, deletion_protection = aws_rds_cluster.main.deletion_protection, backup_retention_period = aws_rds_cluster.main.backup_retention_period, writer_public = aws_rds_cluster_instance.writer.publicly_accessible, reader_public = aws_rds_cluster_instance.reader.publicly_accessible, writer_az = aws_rds_cluster_instance.writer.availability_zone, reader_az = aws_rds_cluster_instance.reader.availability_zone, min_capacity = var.min_capacity }
}
