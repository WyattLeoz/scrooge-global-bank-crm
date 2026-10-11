# Tester cost estimate — Singapore, 10 October 2026

USD before tax and credits. Estimate assumes 730 hours/month and low test traffic. It is not a spending cap. The model endpoint now uses one `ml.g5.xlarge` GPU instance.

| Component | Rate / assumption | Approx. monthly |
| --- | --- | ---: |
| SageMaker ml.g5.xlarge real-time endpoint | $1.9712/hour, one instance | $1,438.98 |
| ECS Linux x86, 0.5 vCPU / 1 GiB | $0.05056/vCPU-hour + $0.00553/GiB-hour | $22.49 |
| RDS PostgreSQL db.t4g.micro, Single-AZ | $0.025/hour | $18.25 |
| RDS 20 GiB gp3 storage | $0.138/GiB-month | $2.76 |
| Internal ALB | $0.0252/hour plus capacity usage | $18.40 + usage |
| NAT gateway | provisional $0.059/hour plus processed data | $43.07 + usage |
| NAT public IPv4 | $0.005/hour | $3.65 |

Subtotal of the listed fixed charges: approximately **$1,548/month**. Allow about **$1,560/month (roughly $52/day)** for a lightly used complete deployment, before request/data charges and taxes. The GPU endpoint costs $1.6832/hour more than the previous `ml.m5.xlarge` CPU endpoint, or about $1,229 more over 730 hours. One ALB capacity unit used continuously adds approximately $5.84/month. The initial infrastructure phase, without SageMaker and the API task, has roughly $87/month of listed fixed charges.

Also billed: API Gateway requests/data transfer, Textract OCR, S3 storage/requests, ECR storage, Secrets Manager storage/API calls, CloudWatch logs, NAT processed data, possible cross-AZ traffic, RDS burst CPU credits and retained backups. These are excluded from the fixed subtotal. No free-tier eligibility or credits have been assumed. Cost rises if the model needs a larger GPU instance.

Rates for SageMaker, ECS, RDS, ALB and IPv4 were read from AWS's published regional offer files; NAT remains a provisional rate from AWS's published regional guidance. The account's organization policy denies `pricing:GetProducts`, so public pricing sources were used.

Sources:

- https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonSageMaker/current/ap-southeast-1/index.json
- https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonECS/current/ap-southeast-1/index.json
- https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonRDS/current/ap-southeast-1/index.json
- https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AWSELB/current/ap-southeast-1/index.json
- https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonVPC/current/ap-southeast-1/index.json
- https://aws.amazon.com/vpc/pricing/
- https://aws.amazon.com/api-gateway/pricing/
- https://aws.amazon.com/sagemaker/ai/pricing/
