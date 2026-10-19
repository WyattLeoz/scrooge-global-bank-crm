output "endpoint" {
  description = "Writer endpoint."
  value       = aws_rds_cluster.main.endpoint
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
  value       = { skip_final_snapshot = aws_rds_cluster.main.skip_final_snapshot, writer_public = aws_rds_cluster_instance.writer.publicly_accessible, reader_public = aws_rds_cluster_instance.reader.publicly_accessible, writer_az = aws_rds_cluster_instance.writer.availability_zone, reader_az = aws_rds_cluster_instance.reader.availability_zone, min_capacity = var.min_capacity }
}
