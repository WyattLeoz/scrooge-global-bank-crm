# Client Memory's AI notetaker, off unless enable_notetaker. An Agent sends a bot into a Google Meet
# call with a client; after the call the case service reads the transcript into client memory.
#
# - Vexa Lite (github.com/Vexa-ai/vexa) is the bot. One container runs Vexa's API and starts a
#   headless Chromium for each call. Chromium needs 2 GB of /dev/shm, which Fargate cannot give, so
#   Vexa runs on an EC2 instance of its own in the cluster. Only its API port is open, and only to
#   the CRM's tasks; the case service reaches it at vexa.crm.local:8056 with its own Vexa key.
# - services/notetaker-transcription, on Fargate, is where Vexa sends each speaker's audio. It asks
#   Amazon Transcribe in this region for the words and keeps nothing.
#
# Vexa keeps transcripts in its own `vexa` database on Aurora until the case service deletes them.
# Recording is off and Vexa is given no object storage, so no audio is ever kept.

locals {
  notetaker         = var.enable_notetaker ? { enabled = true } : {}
  notetaker_running = var.enable_notetaker && var.start_services && !var.paused
  # v0.12.29, the API the case service's adapter follows. Pinned by digest; pulled from Docker Hub.
  vexa_image        = "vexaai/vexa-lite@sha256:baaac073a129fa60bf71263985e702ee00863fd178fe78134b02902917c0ef55"
  vexa_url          = "http://vexa.crm.local:8056"
  transcription_url = "http://notetaker-transcription.crm.local:8080"
  vexa_environment = {
    # Vexa signs in as the owner of its own schema: it creates and updates its tables at start.
    DB_HOST = module.aurora.endpoint
    DB_PORT = "5432"
    DB_NAME = "vexa"
    # Vexa's image is third-party and pinned by digest, so it has no RDS CA bundle to verify against:
    # its connection is encrypted but does not check the server's certificate.
    PGSSLMODE                 = "require"
    DB_POOL_SIZE              = "2"
    DB_MAX_OVERFLOW           = "3"
    TRANSCRIPTION_SERVICE_URL = local.transcription_url
    # Belt and braces: the case service asks for no recording, and Vexa has no MINIO_ENDPOINT to store one.
    RECORDING_ENABLED = "false"
    DEFAULT_BOT_NAME  = "Scrooge notetaker"
    LOG_LEVEL         = "warning"
  }
}

resource "aws_cloudwatch_log_group" "notetaker" {
  for_each = var.enable_notetaker ? toset(["notetaker-transcription", "vexa"]) : toset([])
  name     = "/ecs/${local.name}/${each.key}"
  # Vexa is third-party code whose logging we don't control, so its logs are kept for a week only.
  retention_in_days = each.key == "vexa" ? 7 : 30
  kms_key_id        = aws_kms_key.main.arn
}

# Vexa's key for the case service. The key task beside Vexa mints it and replaces this placeholder;
# Terraform never overwrites it.
resource "aws_secretsmanager_secret_version" "notetaker_key" {
  for_each      = local.notetaker
  secret_id     = aws_secretsmanager_secret.runtime["notetaker-vexa-key"].id
  secret_string = "pending-first-vexa-start"
  lifecycle {
    ignore_changes = [secret_string]
  }
}

# The transcription service.

data "aws_ecr_repository" "notetaker_transcription" {
  for_each = local.notetaker
  name     = "${var.project_name}/notetaker-transcription"
}

resource "aws_iam_role" "notetaker_transcription" {
  for_each           = local.notetaker
  name               = "${local.name}-notetaker-transcription"
  assume_role_policy = data.aws_iam_policy_document.tasks.json
}

resource "aws_iam_role_policy" "notetaker_transcription" {
  for_each = local.notetaker
  role     = aws_iam_role.notetaker_transcription["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      {
        # Transcribe streaming has no resource-level permissions, so the resource is "*".
        Effect = "Allow", Action = ["transcribe:StartStreamTranscription"], Resource = ["*"]
      }
    ]
  })
}

resource "aws_service_discovery_service" "notetaker_transcription" {
  for_each = local.notetaker
  name     = "notetaker-transcription"
  dns_config {
    namespace_id = aws_service_discovery_private_dns_namespace.main.id
    dns_records {
      type = "A"
      ttl  = 10
    }
    routing_policy = "MULTIVALUE"
  }
}

resource "aws_ecs_task_definition" "notetaker_transcription" {
  for_each                 = local.notetaker
  family                   = "${local.name}-notetaker-transcription"
  cpu                      = 512
  memory                   = 1024
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.notetaker_transcription["enabled"].arn
  container_definitions = jsonencode([{
    name         = "notetaker-transcription"
    image        = "${data.aws_ecr_repository.notetaker_transcription["enabled"].repository_url}:${lookup(var.service_image_tags, "notetaker-transcription", "unpublished")}"
    essential    = true
    portMappings = [{ containerPort = 8080, protocol = "tcp" }]
    environment = [
      { name = "AWS_REGION", value = var.aws_region },
      { name = "TRANSCRIBE_REGION", value = var.aws_region },
    ]
    secrets = [
      { name = "TRANSCRIPTION_TOKEN", valueFrom = aws_secretsmanager_secret.runtime["notetaker-transcription"].arn },
    ]
    logConfiguration = {
      logDriver = "awslogs", options = {
        awslogs-group = aws_cloudwatch_log_group.notetaker["notetaker-transcription"].name, awslogs-region = var.aws_region, awslogs-stream-prefix = "app"
      }
    }
  }])
}

# One task: a call sends a request every 2 seconds per speaker, and each waits on Transcribe.
resource "aws_ecs_service" "notetaker_transcription" {
  for_each         = local.notetaker
  name             = "notetaker-transcription"
  cluster          = aws_ecs_cluster.main.id
  task_definition  = aws_ecs_task_definition.notetaker_transcription["enabled"].arn
  desired_count    = local.notetaker_running ? 1 : 0
  launch_type      = "FARGATE"
  platform_version = "1.4.0"
  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }
  network_configuration {
    assign_public_ip = false
    subnets          = module.network.application_subnet_ids
    security_groups  = [aws_security_group.application.id]
  }
  service_registries {
    registry_arn = aws_service_discovery_service.notetaker_transcription["enabled"].arn
  }
  depends_on = [aws_iam_role_policy.notetaker_transcription]
}

# Vexa's EC2 host: one ECS-optimized instance in the application subnets, removed while dev is
# paused (there is no NAT then, so it could reach neither ECS nor Google Meet).

data "aws_ssm_parameter" "ecs_ami" {
  for_each = local.notetaker
  name     = "/aws/service/ecs/optimized-ami/amazon-linux-2023/recommended/image_id"
}

data "aws_iam_policy_document" "ec2" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "vexa_host" {
  for_each           = local.notetaker
  name               = "${local.name}-vexa-host"
  assume_role_policy = data.aws_iam_policy_document.ec2.json
}

# Lets the ECS agent register the instance and run tasks; the tasks get their own roles.
resource "aws_iam_role_policy_attachment" "vexa_host" {
  for_each   = local.notetaker
  role       = aws_iam_role.vexa_host["enabled"].name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonEC2ContainerServiceforEC2Role"
}

resource "aws_iam_instance_profile" "vexa_host" {
  for_each = local.notetaker
  name     = "${local.name}-vexa-host"
  role     = aws_iam_role.vexa_host["enabled"].name
}

resource "aws_security_group" "vexa_host" {
  for_each    = local.notetaker
  name        = "${local.name}-vexa-host"
  description = "Vexa EC2 host, outbound only"
  vpc_id      = module.network.vpc_id
}

resource "aws_vpc_security_group_egress_rule" "vexa_host" {
  for_each          = local.notetaker
  security_group_id = aws_security_group.vexa_host["enabled"].id
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "-1"
}

resource "aws_launch_template" "vexa_host" {
  for_each = local.notetaker
  name     = "${local.name}-vexa-host"
  # Not marked sensitive: a public AMI id.
  image_id               = data.aws_ssm_parameter.ecs_ami["enabled"].insecure_value
  instance_type          = "t3.large"
  vpc_security_group_ids = [aws_security_group.vexa_host["enabled"].id]
  iam_instance_profile {
    arn = aws_iam_instance_profile.vexa_host["enabled"].arn
  }
  metadata_options {
    http_endpoint               = "enabled"
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
  }
  # Vexa's image is about 7 GB once unpacked.
  block_device_mappings {
    device_name = "/dev/xvda"
    ebs {
      volume_size           = 40
      volume_type           = "gp3"
      encrypted             = true
      delete_on_termination = true
    }
  }
  # Tasks may not reach the instance's metadata (and so its role); a restarted task reuses the image.
  user_data = base64encode(<<-EOT
    #!/bin/bash
    cat >> /etc/ecs/ecs.config <<'CONFIG'
    ECS_CLUSTER=${aws_ecs_cluster.main.name}
    ECS_AWSVPC_BLOCK_IMDS=true
    ECS_IMAGE_PULL_BEHAVIOR=prefer-cached
    CONFIG
  EOT
  )
  tag_specifications {
    resource_type = "instance"
    tags          = merge(local.tags, { Name = "${local.name}-vexa-host" })
  }
  tag_specifications {
    resource_type = "volume"
    tags          = merge(local.tags, { Name = "${local.name}-vexa-host" })
  }
}

resource "aws_autoscaling_group" "vexa_host" {
  for_each            = local.notetaker
  name                = "${local.name}-vexa-host"
  min_size            = var.paused ? 0 : 1
  max_size            = var.paused ? 0 : 1
  desired_capacity    = var.paused ? 0 : 1
  vpc_zone_identifier = module.network.application_subnet_ids
  health_check_type   = "EC2"
  launch_template {
    id      = aws_launch_template.vexa_host["enabled"].id
    version = aws_launch_template.vexa_host["enabled"].latest_version
  }
  tag {
    key                 = "Name"
    value               = "${local.name}-vexa-host"
    propagate_at_launch = true
  }
  depends_on = [aws_iam_role_policy_attachment.vexa_host]
}

# Vexa.

resource "aws_security_group" "vexa" {
  for_each    = local.notetaker
  name        = "${local.name}-vexa"
  description = "Vexa API, reached only by the CRM tasks"
  vpc_id      = module.network.vpc_id
}

# Only the gateway. Vexa's other front doors (its terminal, agent API and noVNC) stay closed.
resource "aws_vpc_security_group_ingress_rule" "vexa" {
  for_each                     = local.notetaker
  security_group_id            = aws_security_group.vexa["enabled"].id
  referenced_security_group_id = aws_security_group.application.id
  from_port                    = 8056
  to_port                      = 8056
  ip_protocol                  = "tcp"
}

resource "aws_iam_role" "vexa" {
  for_each           = local.notetaker
  name               = "${local.name}-vexa"
  assume_role_policy = data.aws_iam_policy_document.tasks.json
}

# Vexa itself needs no AWS access. The key task beside it stores the case service's key and then
# restarts the case service so its tasks read it.
resource "aws_iam_role_policy" "vexa" {
  for_each = local.notetaker
  role     = aws_iam_role.vexa["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      {
        Effect = "Allow", Action = ["secretsmanager:GetSecretValue", "secretsmanager:PutSecretValue"], Resource = [aws_secretsmanager_secret.runtime["notetaker-vexa-key"].arn]
      },
      {
        Effect = "Allow", Action = ["ecs:UpdateService"], Resource = ["arn:aws:ecs:${var.aws_region}:${data.aws_caller_identity.current.account_id}:service/${aws_ecs_cluster.main.name}/client-request-case-management"]
      }
    ]
  })
}

resource "aws_service_discovery_service" "vexa" {
  for_each = local.notetaker
  name     = "vexa"
  dns_config {
    namespace_id = aws_service_discovery_private_dns_namespace.main.id
    dns_records {
      type = "A"
      ttl  = 10
    }
    routing_policy = "MULTIVALUE"
  }
}

resource "aws_ecs_task_definition" "vexa" {
  for_each                 = local.notetaker
  family                   = "${local.name}-vexa"
  memory                   = 6656
  network_mode             = "awsvpc"
  requires_compatibilities = ["EC2"]
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.vexa["enabled"].arn
  container_definitions = jsonencode([
    {
      name              = "vexa"
      image             = local.vexa_image
      essential         = true
      memoryReservation = 4096
      portMappings      = [{ containerPort = 8056, protocol = "tcp" }]
      linuxParameters   = { sharedMemorySize = 2048 }
      environment       = [for name, value in local.vexa_environment : { name = name, value = value }]
      secrets = [
        { name = "DB_USER", valueFrom = "${aws_secretsmanager_secret.database["vexa/migrator"].arn}:username::" },
        { name = "DB_PASSWORD", valueFrom = "${aws_secretsmanager_secret.database["vexa/migrator"].arn}:password::" },
        { name = "ADMIN_API_TOKEN", valueFrom = aws_secretsmanager_secret.runtime["vexa-admin"].arn },
        { name = "TRANSCRIPTION_SERVICE_TOKEN", valueFrom = aws_secretsmanager_secret.runtime["notetaker-transcription"].arn },
      ]
      # The image's own check. A first start pulls the 2.3 GB image and creates the schema.
      healthCheck = {
        command = ["CMD-SHELL", "curl -sf http://localhost:8056/health > /dev/null || exit 1"], interval = 30, timeout = 10, retries = 3, startPeriod = 300
      }
      logConfiguration = {
        logDriver = "awslogs", options = {
          awslogs-group = aws_cloudwatch_log_group.notetaker["vexa"].name, awslogs-region = var.aws_region, awslogs-stream-prefix = "vexa"
        }
      }
    },
    {
      # Vexa's admin API answers on localhost only, which containers in one task share.
      name       = "notetaker-key"
      image      = "${data.aws_ecr_repository.database_tools.repository_url}:${var.tools_image_tag}"
      essential  = false
      memory     = 256
      entryPoint = ["python", "notetaker_key.py"]
      dependsOn  = [{ containerName = "vexa", condition = "HEALTHY" }]
      environment = [
        { name = "AWS_REGION", value = var.aws_region },
        { name = "KEY_SECRET_ID", value = aws_secretsmanager_secret.runtime["notetaker-vexa-key"].arn },
        { name = "CLUSTER", value = aws_ecs_cluster.main.name },
        { name = "CASE_SERVICE", value = "client-request-case-management" },
      ]
      secrets = [
        { name = "ADMIN_API_TOKEN", valueFrom = aws_secretsmanager_secret.runtime["vexa-admin"].arn },
      ]
      logConfiguration = {
        logDriver = "awslogs", options = {
          awslogs-group = aws_cloudwatch_log_group.notetaker["vexa"].name, awslogs-region = var.aws_region, awslogs-stream-prefix = "key"
        }
      }
    }
  ])
}

# One task: Vexa Lite shares one display between its bots. It is replaced, not rolled, since the
# instance has room for one; a replacement ends any call a bot is in.
resource "aws_ecs_service" "vexa" {
  for_each                           = local.notetaker
  name                               = "vexa"
  cluster                            = aws_ecs_cluster.main.id
  task_definition                    = aws_ecs_task_definition.vexa["enabled"].arn
  desired_count                      = local.notetaker_running ? 1 : 0
  launch_type                        = "EC2"
  deployment_minimum_healthy_percent = 0
  deployment_maximum_percent         = 100
  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }
  network_configuration {
    subnets         = module.network.application_subnet_ids
    security_groups = [aws_security_group.application.id, aws_security_group.vexa["enabled"].id]
  }
  service_registries {
    registry_arn = aws_service_discovery_service.vexa["enabled"].arn
  }
  depends_on = [aws_iam_role_policy.vexa, aws_autoscaling_group.vexa_host]
}
