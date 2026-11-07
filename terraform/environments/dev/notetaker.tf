# Client Memory's AI notetaker, on unless enable_notetaker is false. An Agent sends a bot into a Google Meet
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
#
# If Vexa's host dies, the Auto Scaling group replaces it in either AZ and ECS starts Vexa again; a call
# in progress loses its bot, and the case service tells the Agent to upload the call's transcript instead.

locals {
  notetaker         = var.enable_notetaker ? { enabled = true } : {}
  notetaker_running = var.enable_notetaker && var.start_services && !var.paused
  # Transcription tasks: 2 across both AZs once running, as for the CRM services, scaling out on CPU.
  transcription_tasks = local.notetaker_running ? 2 : 0
  # Counted from the case service's and the transcription service's log lines, which carry nothing said.
  notetaker_namespace = "${local.name}/notetaker"
  # v0.12.29, the API the case service's adapter follows. Pinned by digest; pulled from Docker Hub.
  vexa_image      = "vexaai/vexa-lite@sha256:baaac073a129fa60bf71263985e702ee00863fd178fe78134b02902917c0ef55"
  vexa_url        = "http://vexa.crm.local:8056"
  vexa_host_group = "${local.name}-vexa-host"
  # HTTPS, with a certificate of its own for this name that Vexa alone trusts (see below).
  transcription_url = "https://notetaker-transcription.crm.local:8443"
  # Files the certs container writes for Vexa at start, in the volume they share.
  vexa_certs = "/etc/vexa-certs"
  vexa_environment = {
    # Vexa signs in as the owner of its own schema: it creates and updates its tables at start.
    DB_HOST = module.aurora.endpoint
    DB_PORT = "5432"
    DB_NAME = "vexa"
    # Vexa's asyncpg reads these: the connection is encrypted and checks Aurora's certificate and name
    # against the RDS bundle, which the certs container copies in from the tools image at start.
    PGSSLMODE     = "verify-full"
    PGSSLROOTCERT = "${local.vexa_certs}/rds-ap-southeast-1-bundle.pem"
    # The transcription service's certificate: Node (the bots) adds it to its public CAs; Python (the
    # meeting API's check before sending a bot) reads this whole bundle, the public CAs plus it.
    NODE_EXTRA_CA_CERTS       = "${local.vexa_certs}/notetaker-transcription.pem"
    SSL_CERT_FILE             = "${local.vexa_certs}/ca-bundle.pem"
    DB_POOL_SIZE              = "2"
    DB_MAX_OVERFLOW           = "3"
    TRANSCRIPTION_SERVICE_URL = local.transcription_url
    # Each bot re-sends a speaker's unsettled audio until two transcripts in a row agree, every 2 s
    # by default with up to 30 s kept, and every request is billed. The CRM reads a transcript only
    # after the call, so it sends every 4 s and settles by 20 s: about half the requests.
    BOT_SPEAKER_SUBMIT_INTERVAL_SEC = "4"
    BOT_SPEAKER_MAX_BUFFER_SEC      = "20"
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

# HTTPS between Vexa and the transcription service. A certificate of its own for the service's Cloud
# Map name, which Vexa trusts alone: no CA, so nothing else can be issued under it. Its key is kept in
# this state (encrypted in S3) and in Secrets Manager. An apply in its last 30 days makes a new one,
# which restarts Vexa as any change to it does, ending a call in progress.
resource "tls_private_key" "notetaker_transcription" {
  for_each    = local.notetaker
  algorithm   = "ECDSA"
  ecdsa_curve = "P256"
}

resource "tls_self_signed_cert" "notetaker_transcription" {
  for_each        = local.notetaker
  private_key_pem = tls_private_key.notetaker_transcription["enabled"].private_key_pem
  dns_names       = ["notetaker-transcription.crm.local"]
  subject {
    common_name = "notetaker-transcription.crm.local"
  }
  validity_period_hours = 24 * 365
  early_renewal_hours   = 24 * 30
  allowed_uses          = ["digital_signature", "key_encipherment", "server_auth"]
}

resource "aws_secretsmanager_secret_version" "notetaker_transcription_tls" {
  for_each  = local.notetaker
  secret_id = aws_secretsmanager_secret.runtime["notetaker-transcription-tls"].id
  secret_string = jsonencode({
    certificate = tls_self_signed_cert.notetaker_transcription["enabled"].cert_pem
    private_key = tls_private_key.notetaker_transcription["enabled"].private_key_pem_pkcs8
  })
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
    portMappings = [{ containerPort = 8443, protocol = "tcp" }]
    environment = [
      { name = "AWS_REGION", value = var.aws_region },
      { name = "TRANSCRIBE_REGION", value = var.aws_region },
      # HTTPS only, from the certificate above (application-tls.yml).
      { name = "SERVER_PORT", value = "8443" },
      { name = "SPRING_PROFILES_ACTIVE", value = "tls" },
    ]
    secrets = [
      { name = "TRANSCRIPTION_TOKEN", valueFrom = aws_secretsmanager_secret.runtime["notetaker-transcription"].arn },
      { name = "TLS_CERTIFICATE", valueFrom = "${aws_secretsmanager_secret.runtime["notetaker-transcription-tls"].arn}:certificate::" },
      { name = "TLS_PRIVATE_KEY", valueFrom = "${aws_secretsmanager_secret.runtime["notetaker-transcription-tls"].arn}:private_key::" },
    ]
    logConfiguration = {
      logDriver = "awslogs", options = {
        awslogs-group = aws_cloudwatch_log_group.notetaker["notetaker-transcription"].name, awslogs-region = var.aws_region, awslogs-stream-prefix = "app"
      }
    }
  }])
}

# Two tasks, one per AZ: a call sends a request every 4 seconds per speaker, and each waits on
# Transcribe. Vexa reaches them through Cloud Map, which answers with the healthy tasks only.
resource "aws_ecs_service" "notetaker_transcription" {
  for_each                      = local.notetaker
  name                          = "notetaker-transcription"
  cluster                       = aws_ecs_cluster.main.id
  task_definition               = aws_ecs_task_definition.notetaker_transcription["enabled"].arn
  desired_count                 = local.transcription_tasks
  availability_zone_rebalancing = "ENABLED"
  launch_type                   = "FARGATE"
  platform_version              = "1.4.0"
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
  depends_on = [aws_iam_role_policy.notetaker_transcription, aws_secretsmanager_secret_version.notetaker_transcription_tls]
}

# Only Vexa reaches the transcription service's HTTPS port.
resource "aws_vpc_security_group_ingress_rule" "notetaker_transcription" {
  for_each                     = local.notetaker
  security_group_id            = aws_security_group.application.id
  referenced_security_group_id = aws_security_group.vexa["enabled"].id
  from_port                    = 8443
  to_port                      = 8443
  ip_protocol                  = "tcp"
  description                  = "Vexa to the notetaker transcription service over HTTPS"
}

# CPU target tracking like the CRM services. An apply sets the count back to 2; scaling adds tasks again
# within minutes if they are still needed.
resource "aws_appautoscaling_target" "notetaker_transcription" {
  for_each           = local.notetaker
  min_capacity       = local.transcription_tasks
  max_capacity       = local.notetaker_running ? 6 : 0
  resource_id        = "service/${aws_ecs_cluster.main.name}/${aws_ecs_service.notetaker_transcription["enabled"].name}"
  scalable_dimension = "ecs:service:DesiredCount"
  service_namespace  = "ecs"
  suspended_state {
    dynamic_scaling_in_suspended  = !local.notetaker_running
    dynamic_scaling_out_suspended = !local.notetaker_running
    scheduled_scaling_suspended   = !local.notetaker_running
  }
}

resource "aws_appautoscaling_policy" "notetaker_transcription_cpu" {
  for_each           = local.notetaker
  name               = "${local.name}-notetaker-transcription-cpu"
  policy_type        = "TargetTrackingScaling"
  resource_id        = aws_appautoscaling_target.notetaker_transcription["enabled"].resource_id
  scalable_dimension = aws_appautoscaling_target.notetaker_transcription["enabled"].scalable_dimension
  service_namespace  = aws_appautoscaling_target.notetaker_transcription["enabled"].service_namespace
  target_tracking_scaling_policy_configuration {
    target_value       = 60
    scale_in_cooldown  = 300
    scale_out_cooldown = 60
    predefined_metric_specification {
      predefined_metric_type = "ECSServiceAverageCPUUtilization"
    }
  }
}

# Vexa's EC2 host: one ECS-optimized instance in the application subnets of both AZs, removed while
# dev is paused (there is no NAT then, so it could reach neither ECS nor Google Meet). The group's EC2
# health check replaces a failed or stopped instance on its own, in whichever AZ has room.
#
# A warm pool keeps one more instance stopped, with Vexa's 2.3 GB image already pulled, so a
# replacement starts that one instead of launching and pulling (see the disaster recovery runbook).
# A stopped instance costs only its volume. The launch hook holds an instance entering the pool until
# its boot script has pulled the image, and one coming into service until the same script, run on
# every boot, says so; if the script fails, the hook carries on after 15 minutes regardless.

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

# The boot script tells the group its launch hook is done, for its own group only.
resource "aws_iam_role_policy" "vexa_host" {
  for_each = local.notetaker
  name     = "${local.name}-vexa-host-launch-hook"
  role     = aws_iam_role.vexa_host["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [{
      Effect   = "Allow", Action = ["autoscaling:CompleteLifecycleAction"]
      Resource = ["arn:aws:autoscaling:${var.aws_region}:${data.aws_caller_identity.current.account_id}:autoScalingGroup:*:autoScalingGroupName/${local.vexa_host_group}"]
    }]
  })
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
  # ECS_WARM_POOLS_CHECK keeps the ECS agent from registering an instance that is still in the pool.
  user_data = base64encode(<<-EOT
    #!/bin/bash
    cat >> /etc/ecs/ecs.config <<'CONFIG'
    ECS_CLUSTER=${aws_ecs_cluster.main.name}
    ECS_AWSVPC_BLOCK_IMDS=true
    ECS_IMAGE_PULL_BEHAVIOR=prefer-cached
    ECS_WARM_POOLS_CHECK=true
    CONFIG
    mkdir -p /var/lib/cloud/scripts/per-boot
    install -m 0755 /dev/stdin /var/lib/cloud/scripts/per-boot/vexa-launch-hook.sh <<'SCRIPT'
    #!/bin/bash
    # Every boot: entering the warm pool, pull Vexa's image first; then let the group carry on.
    token=$(curl -sS -X PUT http://169.254.169.254/latest/api/token -H 'X-aws-ec2-metadata-token-ttl-seconds: 300')
    metadata() { curl -sS -f -H "X-aws-ec2-metadata-token: $token" "http://169.254.169.254/latest/meta-data/$1"; }
    if [[ "$(metadata autoscaling/target-lifecycle-state)" == Warmed:* ]]; then
      systemctl start docker
      for attempt in 1 2 3 4 5; do docker pull '${local.vexa_image}' && break; sleep 20; done
    fi
    command -v aws > /dev/null || dnf install -y awscli-2
    aws autoscaling complete-lifecycle-action --region '${var.aws_region}' \
      --auto-scaling-group-name '${local.vexa_host_group}' --lifecycle-hook-name vexa-host-launch \
      --instance-id "$(metadata instance-id)" --lifecycle-action-result CONTINUE
    SCRIPT
    # cloud-init runs the per-boot scripts before this one on the first boot, so run it now too.
    /var/lib/cloud/scripts/per-boot/vexa-launch-hook.sh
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
  name                = local.vexa_host_group
  min_size            = var.paused ? 0 : 1
  max_size            = var.paused ? 0 : 1
  desired_capacity    = var.paused ? 0 : 1
  vpc_zone_identifier = module.network.application_subnet_ids
  # EC2 status checks: a host that fails one is terminated and replaced. No load balancer check, as
  # Vexa sits behind none; ECS restarts a Vexa task that fails its own health check.
  health_check_type         = "EC2"
  health_check_grace_period = 300
  # For the host alarm and the dashboard.
  enabled_metrics = ["GroupDesiredCapacity", "GroupInServiceInstances"]
  launch_template {
    id      = aws_launch_template.vexa_host["enabled"].id
    version = aws_launch_template.vexa_host["enabled"].latest_version
  }
  # One spare, stopped, while dev runs. Paused, the group has no instances and no pool.
  dynamic "warm_pool" {
    for_each = var.paused ? [] : [true]
    content {
      pool_state = "Stopped"
      min_size   = 1
    }
  }
  tag {
    key                 = "Name"
    value               = "${local.name}-vexa-host"
    propagate_at_launch = true
  }
  depends_on = [aws_iam_role_policy_attachment.vexa_host, aws_iam_role_policy.vexa_host]
}

# Its own resource, as the group already exists (initial_lifecycle_hook applies only when one is
# created). The first spare can be launched before the hook exists and stopped before its pull ends;
# its layers then finish pulling when it comes into service.
resource "aws_autoscaling_lifecycle_hook" "vexa_host_launch" {
  for_each               = local.notetaker
  name                   = "vexa-host-launch"
  autoscaling_group_name = aws_autoscaling_group.vexa_host["enabled"].name
  lifecycle_transition   = "autoscaling:EC2_INSTANCE_LAUNCHING"
  heartbeat_timeout      = 900
  default_result         = "CONTINUE"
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
  # Vexa's image has neither the RDS CA bundle nor the transcription service's certificate. The
  # tools image has the region's RDS bundle, pinned by checksum, and Debian's public CAs.
  volume {
    name = "certs"
  }
  container_definitions = jsonencode([
    {
      name      = "certs"
      image     = "${data.aws_ecr_repository.database_tools.repository_url}:${var.tools_image_tag}"
      essential = false
      memory    = 64
      user      = "0"
      entryPoint = ["sh", "-c", join(" && ", [
        "cp /etc/ssl/certs/rds-ap-southeast-1-bundle.pem /certs/",
        "printf '%s\\n' \"$TRANSCRIPTION_CERTIFICATE\" > /certs/notetaker-transcription.pem",
        "cat /etc/ssl/certs/ca-certificates.crt /certs/notetaker-transcription.pem > /certs/ca-bundle.pem",
      ])]
      secrets = [
        { name = "TRANSCRIPTION_CERTIFICATE", valueFrom = "${aws_secretsmanager_secret.runtime["notetaker-transcription-tls"].arn}:certificate::" },
      ]
      mountPoints = [{ sourceVolume = "certs", containerPath = "/certs" }]
      logConfiguration = {
        logDriver = "awslogs", options = {
          awslogs-group = aws_cloudwatch_log_group.notetaker["vexa"].name, awslogs-region = var.aws_region, awslogs-stream-prefix = "certs"
        }
      }
    },
    {
      name              = "vexa"
      image             = local.vexa_image
      essential         = true
      memoryReservation = 4096
      dependsOn         = [{ containerName = "certs", condition = "SUCCESS" }]
      mountPoints       = [{ sourceVolume = "certs", containerPath = local.vexa_certs, readOnly = true }]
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

# Monitoring: alarms to the alarm topic, and one dashboard. The counts come from log lines that say
# only what happened (a bot sent, in the call, failed to get in; seconds of audio transcribed).

resource "aws_cloudwatch_log_metric_filter" "notetaker" {
  for_each = var.enable_notetaker ? {
    BotsSent         = { log = "client-request-case-management", pattern = "\"Notetaker sent to a call\"", value = "1" }
    BotsJoined       = { log = "client-request-case-management", pattern = "\"Notetaker joined a call\"", value = "1" }
    BotsFailedToJoin = { log = "client-request-case-management", pattern = "\"Notetaker failed to join a call\"", value = "1" }
    BotsDropped      = { log = "client-request-case-management", pattern = "\"Notetaker dropped out of a call\"", value = "1" }
    # A transcript Vexa still returned after it was deleted: the 48-hour deletion is not holding.
    TranscriptsNotDeleted = { log = "client-request-case-management", pattern = "\"Notetaker transcript still readable after delete\"", value = "1" }
    SecondsTranscribed    = { log = "notetaker-transcription", pattern = "[..., label = \"audio_seconds\", seconds]", value = "$seconds" }
    TranscribeErrors      = { log = "notetaker-transcription", pattern = "?\"Transcribe failed\" ?\"Transcribe took over\"", value = "1" }
    # 503s it answered, and anything unexpected (Spring logs an unhandled 500 at ERROR).
    TranscriptionServerErrors = { log = "notetaker-transcription", pattern = "?\"Answered 503\" ?ERROR", value = "1" }
  } : {}
  name           = "${local.name}-notetaker-${each.key}"
  log_group_name = each.value.log == "notetaker-transcription" ? aws_cloudwatch_log_group.notetaker["notetaker-transcription"].name : aws_cloudwatch_log_group.task[each.value.log].name
  pattern        = each.value.pattern
  metric_transformation {
    name          = each.key
    namespace     = local.notetaker_namespace
    value         = each.value.value
    default_value = "0"
  }
}

# Only while it should be running, so a paused dev raises nothing.
resource "aws_cloudwatch_metric_alarm" "vexa_host" {
  for_each            = local.notetaker_running ? { enabled = true } : {}
  alarm_name          = "${local.name}-vexa-host-down"
  alarm_description   = "No Vexa host in service for 10 minutes: the Auto Scaling group could not replace it. Agents can't send the notetaker; they upload transcripts instead."
  comparison_operator = "LessThanThreshold"
  evaluation_periods  = 10
  metric_name         = "GroupInServiceInstances"
  namespace           = "AWS/AutoScaling"
  period              = 60
  statistic           = "Minimum"
  threshold           = 1
  treat_missing_data  = "breaching"
  dimensions = {
    AutoScalingGroupName = aws_autoscaling_group.vexa_host["enabled"].name
  }
  alarm_actions = [aws_sns_topic.alarms.arn]
  ok_actions    = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "vexa_task" {
  for_each            = local.notetaker_running ? { enabled = true } : {}
  alarm_name          = "${local.name}-vexa-not-running"
  alarm_description   = "Vexa has not been running for 15 minutes, longer than a host replacement and image pull take. See its ECS events and logs."
  comparison_operator = "LessThanThreshold"
  evaluation_periods  = 15
  metric_name         = "RunningTaskCount"
  namespace           = "ECS/ContainerInsights"
  period              = 60
  statistic           = "Minimum"
  threshold           = 1
  treat_missing_data  = "breaching"
  dimensions = {
    ClusterName = aws_ecs_cluster.main.name
    ServiceName = aws_ecs_service.vexa["enabled"].name
  }
  alarm_actions = [aws_sns_topic.alarms.arn]
  ok_actions    = [aws_sns_topic.alarms.arn]
}

# The bot retries a 5xx, so a few are normal; a run of them means calls are losing words.
resource "aws_cloudwatch_metric_alarm" "notetaker" {
  for_each = var.enable_notetaker ? {
    transcription-5xx = { metric = "TranscriptionServerErrors", period = 300, threshold = 10, description = "The transcription service answered over 10 5xx in 5 minutes. See its logs." }
    transcribe-errors = { metric = "TranscribeErrors", period = 300, threshold = 10, description = "Amazon Transcribe failed or timed out over 10 times in 5 minutes. See the transcription service's logs." }
    # One is enough: the sweep retries, but a transcript Vexa keeps after a delete breaks the 48-hour promise.
    transcript-not-deleted = { metric = "TranscriptsNotDeleted", period = 3600, threshold = 0, description = "Vexa still returned a notetaker transcript after deleting it. The sweep retries every 10 minutes; check Vexa's DELETE /meetings/{id} and its database." }
  } : {}
  alarm_name          = "${local.name}-notetaker-${each.key}"
  alarm_description   = each.value.description
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 1
  metric_name         = aws_cloudwatch_log_metric_filter.notetaker[each.value.metric].metric_transformation[0].name
  namespace           = local.notetaker_namespace
  period              = each.value.period
  statistic           = "Sum"
  threshold           = each.value.threshold
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.alarms.arn]
}

# How many times over each second of speech is sent to Transcribe. Vexa re-sends a speaker's unsettled
# window (2 to 30 s) every 2 s, and each request is billed per second with no minimum, so this factor is
# the cost multiplier. Run it over one call: billed seconds per minute, divided by the people talking.
resource "aws_cloudwatch_query_definition" "notetaker_audio_billed" {
  for_each        = local.notetaker
  name            = "${local.name}/notetaker-audio-seconds-billed"
  log_group_names = [aws_cloudwatch_log_group.notetaker["notetaker-transcription"].name]
  query_string    = <<-EOT
    filter @message like /audio_seconds/
    | parse @message "audio_seconds *" as seconds
    | stats sum(seconds) as billed_seconds, count(*) as requests by bin(1m)
  EOT
}

resource "aws_cloudwatch_dashboard" "notetaker" {
  for_each       = local.notetaker
  dashboard_name = "${local.name}-notetaker"
  dashboard_body = jsonencode({
    widgets = [
      {
        type = "metric", x = 0, y = 0, width = 12, height = 6
        properties = {
          title = "Bots", region = var.aws_region, view = "timeSeries", stat = "Sum", period = 3600
          metrics = [
            [local.notetaker_namespace, "BotsSent", { label = "Sent" }],
            [local.notetaker_namespace, "BotsJoined", { label = "Joined" }],
            [local.notetaker_namespace, "BotsFailedToJoin", { label = "Failed to join" }],
            [local.notetaker_namespace, "BotsDropped", { label = "Dropped out" }],
          ]
        }
      },
      {
        type = "metric", x = 12, y = 0, width = 12, height = 6
        properties = {
          title = "Minutes transcribed", region = var.aws_region, view = "timeSeries", period = 3600
          metrics = [
            [{ expression = "seconds / 60", label = "Minutes", id = "minutes" }],
            [local.notetaker_namespace, "SecondsTranscribed", { id = "seconds", stat = "Sum", visible = false }],
          ]
        }
      },
      {
        type = "metric", x = 0, y = 6, width = 12, height = 6
        properties = {
          title = "Errors", region = var.aws_region, view = "timeSeries", stat = "Sum", period = 300
          metrics = [
            [local.notetaker_namespace, "TranscriptionServerErrors", { label = "Transcription 5xx" }],
            [local.notetaker_namespace, "TranscribeErrors", { label = "Transcribe errors" }],
          ]
        }
      },
      {
        type = "metric", x = 12, y = 6, width = 12, height = 6
        properties = {
          title = "Vexa host and tasks", region = var.aws_region, view = "timeSeries", stat = "Minimum", period = 60
          metrics = [
            ["AWS/AutoScaling", "GroupInServiceInstances", "AutoScalingGroupName", aws_autoscaling_group.vexa_host["enabled"].name, { label = "Vexa hosts in service" }],
            ["ECS/ContainerInsights", "RunningTaskCount", "ClusterName", aws_ecs_cluster.main.name, "ServiceName", "vexa", { label = "Vexa tasks" }],
            ["ECS/ContainerInsights", "RunningTaskCount", "ClusterName", aws_ecs_cluster.main.name, "ServiceName", "notetaker-transcription", { label = "Transcription tasks" }],
          ]
        }
      },
    ]
  })
}
