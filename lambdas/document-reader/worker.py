"""Worker polling SQS for document read requests and publishing extraction results."""
import json
import logging
import os
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import boto3
from reader import extract, handler

logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(message)s")
log = logging.getLogger("document-reader-worker")

AWS_REGION = os.environ.get("AWS_REGION", "ap-southeast-1")
BEDROCK_REGION = os.environ.get("BEDROCK_REGION", "ap-southeast-1")
MODEL_ID = os.environ.get("MODEL_ID", "apac.amazon.nova-pro-v1:0")

def get_account_id():
    try:
        return boto3.client("sts", region_name=AWS_REGION).get_caller_identity().get("Account", "")
    except Exception:
        return ""

ACCOUNT_ID = os.environ.get("AWS_ACCOUNT_ID") or get_account_id()
READ_REQUESTS_QUEUE_URL = os.environ.get(
    "READ_REQUESTS_QUEUE_URL",
    f"https://sqs.ap-southeast-1.amazonaws.com/{ACCOUNT_ID}/scrooge-crm-dev-document-reads" if ACCOUNT_ID else ""
)
READINGS_QUEUE_URL = os.environ.get(
    "READINGS_QUEUE_URL",
    f"https://sqs.ap-southeast-1.amazonaws.com/{ACCOUNT_ID}/scrooge-crm-dev-client-onboarding-readings" if ACCOUNT_ID else ""
)


def run():
    sqs = boto3.client("sqs", region_name=AWS_REGION)
    s3 = boto3.client("s3", region_name=AWS_REGION)
    bedrock = boto3.client("bedrock-runtime", region_name=BEDROCK_REGION)
    model = handler.bedrock_model(bedrock, MODEL_ID, metered=True)

    log.info("Document reader worker started.")
    log.info("Bedrock region: %s, model: %s", BEDROCK_REGION, MODEL_ID)
    log.info("Read requests queue: %s", READ_REQUESTS_QUEUE_URL)
    log.info("Readings destination queue: %s", READINGS_QUEUE_URL)

    while True:
        try:
            resp = sqs.receive_message(
                QueueUrl=READ_REQUESTS_QUEUE_URL,
                MaxNumberOfMessages=5,
                WaitTimeSeconds=5
            )
            messages = resp.get("Messages", [])
            for msg in messages:
                receipt_handle = msg["ReceiptHandle"]
                body_str = msg["Body"]
                log.info("Received message: %s", body_str)
                event = {"Records": [{"messageId": msg["MessageId"], "body": body_str}]}
                result = handler.process(event, s3, model, sqs, READINGS_QUEUE_URL, MODEL_ID)
                if not result.get("batchItemFailures"):
                    sqs.delete_message(QueueUrl=READ_REQUESTS_QUEUE_URL, ReceiptHandle=receipt_handle)
                    log.info("Processed and deleted message %s", msg["MessageId"])
                else:
                    log.warning("Batch item failures: %s", result["batchItemFailures"])
        except Exception as e:
            log.error("Error in worker loop: %s", e)
            time.sleep(2)


if __name__ == "__main__":
    run()
