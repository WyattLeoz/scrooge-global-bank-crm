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
  backup_retention_period     = 1
  deletion_protection         = false
  skip_final_snapshot         = true
  serverlessv2_scaling_configuration {
    min_capacity = var.min_capacity
    max_capacity = 4
    # At zero capacity the cluster pauses after this idle time and resumes on the next connection.
    seconds_until_auto_pause = var.min_capacity == 0 ? 300 : null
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

