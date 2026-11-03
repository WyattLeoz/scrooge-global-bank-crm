resource "aws_security_group" "database" {
  name        = "${var.name}-database"
  description = "Aurora reachable only by application and migration tasks"
  vpc_id      = var.vpc_id
}

resource "aws_vpc_security_group_ingress_rule" "database" {
  security_group_id            = aws_security_group.database.id
  referenced_security_group_id = var.application_security_group_id
  ip_protocol                  = "tcp"
  from_port                    = 5432
  to_port                      = 5432
}

resource "aws_db_subnet_group" "main" {
  name       = var.name
  subnet_ids = var.subnet_ids
}

resource "aws_rds_cluster" "main" {
  cluster_identifier          = "${var.name}-aurora"
  engine                      = "aurora-postgresql"
  engine_mode                 = "provisioned"
  engine_version              = var.engine_version
  database_name               = "postgres"
  master_username             = "crm_admin"
  manage_master_user_password = true
  storage_encrypted           = true
  kms_key_id                  = var.kms_key_arn
  db_subnet_group_name        = aws_db_subnet_group.main.name
  vpc_security_group_ids      = [aws_security_group.database.id]
  backup_retention_period     = var.backup_retention_period
  deletion_protection         = var.deletion_protection
  skip_final_snapshot         = var.skip_final_snapshot
  final_snapshot_identifier   = var.skip_final_snapshot ? null : "${var.name}-aurora-final"
  # Only when the cluster is created: a restore (docs/cloud/disaster-recovery.md) replaces it from a snapshot.
  snapshot_identifier = var.snapshot_identifier
  serverlessv2_scaling_configuration {
    min_capacity = var.min_capacity
    max_capacity = 4
    # At zero capacity the cluster pauses after this idle time and resumes on the next connection.
    seconds_until_auto_pause = var.min_capacity == 0 ? 300 : null
  }

  lifecycle {
    # Clearing the restore variable after a restore must not replace the restored cluster.
    ignore_changes = [snapshot_identifier]
  }
}

resource "aws_rds_cluster_instance" "writer" {
  identifier          = "${var.name}-writer"
  cluster_identifier  = aws_rds_cluster.main.id
  instance_class      = "db.serverless"
  engine              = aws_rds_cluster.main.engine
  engine_version      = aws_rds_cluster.main.engine_version
  publicly_accessible = false
  availability_zone   = var.availability_zones[0]
}

resource "aws_rds_cluster_instance" "reader" {
  identifier          = "${var.name}-reader"
  cluster_identifier  = aws_rds_cluster.main.id
  instance_class      = "db.serverless"
  engine              = aws_rds_cluster.main.engine
  engine_version      = aws_rds_cluster.main.engine_version
  publicly_accessible = false
  availability_zone   = var.availability_zones[1]
  promotion_tier      = 1
  depends_on          = [aws_rds_cluster_instance.writer]
}


# Aurora Auto Scaling adds readers (application-autoscaling-*, same class as the writer, promotion tier 15)
# when the readers' average CPU passes the target, and removes only the readers it added. The reader above
# is the minimum of one. The cluster endpoint and failover are unchanged; the reader endpoint spreads
# connections over every reader.
resource "aws_appautoscaling_target" "readers" {
  service_namespace  = "rds"
  scalable_dimension = "rds:cluster:ReadReplicaCount"
  resource_id        = "cluster:${aws_rds_cluster.main.cluster_identifier}"
  min_capacity       = 1
  max_capacity       = var.max_readers
  depends_on         = [aws_rds_cluster_instance.reader]
}

resource "aws_appautoscaling_policy" "readers" {
  name               = "${var.name}-aurora-readers-cpu"
  policy_type        = "TargetTrackingScaling"
  service_namespace  = aws_appautoscaling_target.readers.service_namespace
  scalable_dimension = aws_appautoscaling_target.readers.scalable_dimension
  resource_id        = aws_appautoscaling_target.readers.resource_id
  target_tracking_scaling_policy_configuration {
    target_value       = var.reader_cpu_target
    scale_in_cooldown  = 600
    scale_out_cooldown = 300
    predefined_metric_specification {
      predefined_metric_type = "RDSReaderAverageCPUUtilization"
    }
  }
}
