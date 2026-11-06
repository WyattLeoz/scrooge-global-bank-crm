# The synthetic bank's upload page, with enable_transaction_simulator: a demo stand-in for how core banking
# hands over a transaction file, so a person can send one without AWS access (lambdas/bank-upload). It is
# the bank's, not the CRM's: its own role, address, subnets and security group, in the bank's network
# (bank-network.tf), with no path to the CRM.
#
# A Lambda function URL serves the page. It sends the repository's import scenarios itself, written for one
# of the bank's demo accounts from the roster, and hands out 5-minute upload links for a person's own CSV,
# which the browser puts straight into inbound/. The 5-minute import collects both.
#
# The page is open to anyone with its address, like the CRM's own sign-in page; what a visitor can do is
# small: create new upload_ files of at most 1 MB in inbound/, which the import checks like any bank file,
# with at most 5 requests at a time.

# The function's own subnets: no internet route, only the bank network's S3 gateway endpoint, which reaches
# the bank-files bucket and nothing else.
resource "aws_subnet" "bank_private" {
  for_each          = var.enable_transaction_simulator ? { for zone in var.availability_zones : zone => index(sort(var.availability_zones), zone) } : {}
  vpc_id            = aws_vpc.bank["enabled"].id
  availability_zone = each.key
  cidr_block        = cidrsubnet(local.bank_network_cidr, 8, 10 + each.value)
  tags              = { Name = "${local.name}-bank-private-${each.value + 1}" }
}

resource "aws_route_table" "bank_private" {
  for_each = local.bank_file_producer
  vpc_id   = aws_vpc.bank["enabled"].id
  tags     = { Name = "${local.name}-bank-private" }
}

resource "aws_route_table_association" "bank_private" {
  for_each       = aws_subnet.bank_private
  subnet_id      = each.value.id
  route_table_id = aws_route_table.bank_private["enabled"].id
}

resource "aws_vpc_endpoint" "bank_s3" {
  for_each          = local.bank_file_producer
  vpc_id            = aws_vpc.bank["enabled"].id
  service_name      = "com.amazonaws.${var.aws_region}.s3"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = [aws_route_table.bank_private["enabled"].id]
  policy = jsonencode({
    Version = "2012-10-17", Statement = [{
      Effect = "Allow", Principal = "*", Action = ["s3:GetObject", "s3:PutObject"], Resource = ["${local.bank_files_arn}/*"]
    }]
  })
  tags = { Name = "${local.name}-bank-s3" }
}

resource "aws_security_group" "bank_upload" {
  for_each    = local.bank_file_producer
  name        = "${local.name}-bank-upload"
  description = "Bank upload page: no inbound, HTTPS to S3 only"
  vpc_id      = aws_vpc.bank["enabled"].id
  tags        = { Name = "${local.name}-bank-upload" }
}

resource "aws_vpc_security_group_egress_rule" "bank_upload_s3" {
  for_each          = local.bank_file_producer
  security_group_id = aws_security_group.bank_upload["enabled"].id
  description       = "HTTPS to S3 through the gateway endpoint"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  prefix_list_id    = aws_vpc_endpoint.bank_s3["enabled"].prefix_list_id
}

# The function and the repository's import scenarios. Terraform packages text only, so each fixture goes in
# as base64 (several are broken on purpose: not UTF-8, a spreadsheet, zero bytes).
locals {
  bank_upload_source    = "${path.module}/../../../lambdas/bank-upload"
  bank_upload_scenarios = "${path.module}/../../../services/client-management/demo/transaction-scenarios"
}

data "archive_file" "bank_upload" {
  type        = "zip"
  output_path = "${path.module}/.build/bank-upload.zip"
  dynamic "source" {
    for_each = toset(["bank_upload/__init__.py", "bank_upload/handler.py", "bank_upload/page.html", "bank_upload/page.js"])
    content {
      content  = file("${local.bank_upload_source}/${source.value}")
      filename = source.value
    }
  }
  dynamic "source" {
    for_each = fileset(local.bank_upload_scenarios, "*.{csv,xml,xlsx}")
    content {
      content  = filebase64("${local.bank_upload_scenarios}/${source.value}")
      filename = "scenarios/${source.value}.b64"
    }
  }
}

resource "aws_iam_role" "bank_upload" {
  for_each           = local.bank_file_producer
  name               = "${local.name}-bank-upload"
  assume_role_policy = data.aws_iam_policy_document.lambda_trust.json
}

# Logs, and the network interfaces Lambda places in the bank subnets.
resource "aws_iam_role_policy_attachment" "bank_upload_vpc" {
  for_each   = local.bank_file_producer
  role       = aws_iam_role.bank_upload["enabled"].name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AWSLambdaVPCAccessExecutionRole"
}

# The function sends scenarios with this role, and an upload link can do what it can: put a new upload_
# object in inbound/, encrypted with the bucket's key. The one object it reads is the roster. It cannot
# list, delete or read anything else.
resource "aws_iam_role_policy" "bank_upload" {
  for_each = local.bank_file_producer
  role     = aws_iam_role.bank_upload["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      { Effect = "Allow", Action = ["s3:PutObject"], Resource = ["${local.bank_files_arn}/inbound/upload_*"] },
      { Effect = "Allow", Action = ["s3:GetObject"], Resource = ["${local.bank_files_arn}/${local.bank_roster_key}"] },
      { Effect = "Allow", Action = ["kms:GenerateDataKey", "kms:Decrypt"], Resource = [aws_kms_key.main.arn] },
    ]
  })
}

resource "aws_cloudwatch_log_group" "bank_upload" {
  for_each          = local.bank_file_producer
  name              = "/aws/lambda/${local.name}-bank-upload"
  retention_in_days = 30
  kms_key_id        = aws_kms_key.main.arn
}

resource "aws_lambda_function" "bank_upload" {
  for_each                       = local.bank_file_producer
  function_name                  = "${local.name}-bank-upload"
  role                           = aws_iam_role.bank_upload["enabled"].arn
  runtime                        = "python3.13"
  handler                        = "bank_upload.handler.handler"
  filename                       = data.archive_file.bank_upload.output_path
  source_code_hash               = data.archive_file.bank_upload.output_base64sha256
  timeout                        = 15
  memory_size                    = 128
  reserved_concurrent_executions = 5

  vpc_config {
    subnet_ids         = [for subnet in aws_subnet.bank_private : subnet.id]
    security_group_ids = [aws_security_group.bank_upload["enabled"].id]
  }

  environment {
    variables = {
      BANK_FILES_BUCKET = local.bank_files_bucket
      ROSTER_KEY        = local.bank_roster_key
      CRM_URL           = local.website_url
    }
  }

  depends_on = [
    aws_iam_role_policy.bank_upload,
    aws_iam_role_policy_attachment.bank_upload_vpc,
    aws_cloudwatch_log_group.bank_upload,
  ]
}

resource "aws_lambda_function_url" "bank_upload" {
  for_each           = local.bank_file_producer
  function_name      = aws_lambda_function.bank_upload["enabled"].function_name
  authorization_type = "NONE"
}

# A public function URL needs both permissions: to call the URL, and to invoke the function through it.
resource "aws_lambda_permission" "bank_upload_url" {
  for_each               = local.bank_file_producer
  statement_id           = "PublicFunctionUrl"
  action                 = "lambda:InvokeFunctionUrl"
  function_name          = aws_lambda_function.bank_upload["enabled"].function_name
  principal              = "*"
  function_url_auth_type = "NONE"
}

resource "aws_lambda_permission" "bank_upload_invoke" {
  for_each                 = local.bank_file_producer
  statement_id             = "PublicFunctionUrlInvoke"
  action                   = "lambda:InvokeFunction"
  function_name            = aws_lambda_function.bank_upload["enabled"].function_name
  principal                = "*"
  invoked_via_function_url = true
}

# The browser puts the file from the page's address, so the bucket allows that one origin to PUT, with
# the headers an upload link signs.
resource "aws_s3_bucket_cors_configuration" "bank_files" {
  for_each = local.bank_file_producer
  bucket   = aws_s3_bucket.bank_files["enabled"].id
  cors_rule {
    allowed_origins = [trimsuffix(aws_lambda_function_url.bank_upload["enabled"].function_url, "/")]
    allowed_methods = ["PUT"]
    allowed_headers = ["content-type", "x-amz-checksum-sha256", "if-none-match"]
    expose_headers  = ["ETag"]
    max_age_seconds = 300
  }
}

output "bank_upload_url" {
  description = "The synthetic bank's upload page, with enable_transaction_simulator."
  value       = var.enable_transaction_simulator ? aws_lambda_function_url.bank_upload["enabled"].function_url : null
}
