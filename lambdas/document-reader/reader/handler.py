"""The document reader Lambda.

Each SQS message names one file in the documents bucket: an S3 "object created" event, or {"bucket", "key"} when a
service asks for a file to be read again. The file is read with Bedrock and the result is sent to the readings
queue, keyed by the file's S3 key. Files hold client data, so only failure types are logged, never content.

Client onboarding files (keys under onboarding/ or clients/) are read for their NRIC/FIN as well: the result carries
identityNumber (the normalised number, or null) and identityNumberStatus (READ, NOT_FOUND or INVALID_CHECKSUM) at its
top level, outside extraction, which stays masked. Client Management hashes the number on receipt. Case Desk files
never get these fields, and the number is never logged.

A Bedrock outage, throttling, timeout or lost connection leaves the message on the queue to be tried again (and,
after a few tries, in its dead-letter queue). Anything else gets a result saying the file was not read, so the asker
is never left waiting; that includes a file that is no longer stored.

Each Bedrock call writes one metric line (reader.ai_metrics), with no content: ok when its reading is used, blocked
when extract rejected the answer, or timeout, throttled or fallback when the call or the read failed.
"""

import json
import logging
import os
from datetime import datetime, timezone
from urllib.parse import unquote_plus

from reader import ai_metrics, extract

log = logging.getLogger()
log.setLevel(logging.INFO)

# Bedrock errors worth trying again later rather than reporting as a failed read.
TRANSIENT = {"ThrottlingException", "ServiceUnavailableException", "ModelNotReadyException", "InternalServerException",
             "ModelTimeoutException", "ServiceQuotaExceededException"}
# botocore's own errors for a call that timed out or lost its connection: also tried again later.
TRANSIENT_ERRORS = {"ReadTimeoutError", "ConnectTimeoutError", "EndpointConnectionError", "ConnectionClosedError"}
GONE = {"NoSuchKey", "404"}
GONE_DETAIL = "The file is no longer stored. Read it again to copy it in from the email."
# Keys of client onboarding documents, the only ones read for an NRIC/FIN.
ONBOARDING_PREFIXES = ("onboarding/", "clients/")
# One model call waits at most this long, and is tried twice; two calls (an answer asked for again) stay within the
# Lambda's timeout in Terraform.
READ_TIMEOUT_SECONDS = 60

_clients = {}


def client(name):
    if name not in _clients:
        import boto3
        from botocore.config import Config
        config = Config(connect_timeout=5, read_timeout=READ_TIMEOUT_SECONDS, retries={"mode": "standard", "total_max_attempts": 2})
        _clients[name] = boto3.client(name, config=config)
    return _clients[name]


def handler(event, context=None):
    return process(event, client("s3"), bedrock_model(client("bedrock-runtime"), os.environ["MODEL_ID"], metered=True),
                   client("sqs"), os.environ["READINGS_QUEUE_URL"], os.environ["MODEL_ID"])


def bedrock_model(bedrock, model_id, metered=False):
    """model(system, content) through Bedrock's Converse API. A `metered` one writes a metric line per call."""
    return BedrockModel(bedrock, model_id, "document-reading" if metered else None)


class BedrockModel:
    def __init__(self, bedrock, model_id, feature):
        self.bedrock, self.model_id = bedrock, model_id
        self.calls = ai_metrics.Calls(feature, model_id)

    def __call__(self, system, content):
        # extract asks again only when the last answer could not be used.
        self.calls.block()
        response = self.calls.send(lambda: self.bedrock.converse(
            modelId=self.model_id, system=[{"text": system}], messages=[{"role": "user", "content": content}],
            inferenceConfig={"temperature": 0, "maxTokens": 4000}))
        return "".join(block.get("text", "") for block in response["output"]["message"]["content"])


def process(event, s3, model, sqs, readings_queue_url, model_id):
    """Reads every file the batch names. Returns the messages to try again, as Lambda's partial batch response."""
    retry = []
    for record in event.get("Records", []):
        try:
            target_queue = resolve_queue(record.get("body", ""), readings_queue_url)
            for bucket, key in files(record["body"]):
                result = read_file(s3, model, bucket, key, model_id)
                dest = target_queue
                if key.startswith(ONBOARDING_PREFIXES) and os.environ.get("ONBOARDING_READINGS_QUEUE_URL"):
                    dest = os.environ["ONBOARDING_READINGS_QUEUE_URL"]
                sqs.send_message(QueueUrl=dest, MessageBody=json.dumps(result))
        except (ValueError, KeyError) as error:
            # A message that names no file can never succeed, so it is not tried again.
            log.warning("message ignored: %s", type(error).__name__)
        except Exception as error:  # noqa: BLE001 - Bedrock outages, S3 or SQS errors: tried again later
            log.warning("document read will be retried: %s %s", type(error).__name__, code(error) or "")
            retry.append({"itemIdentifier": record["messageId"]})
    return {"batchItemFailures": retry}


def resolve_queue(body, default_queue):
    try:
        msg = json.loads(body)
        return msg.get("readingsQueueUrl") or default_queue
    except Exception:
        return default_queue


def files(body):
    """The (bucket, key) pairs a message names. S3's test event names none."""
    message = json.loads(body)
    if "bucket" in message and "key" in message:
        return [(message["bucket"], message["key"])]
    return [(r["s3"]["bucket"]["name"], unquote_plus(r["s3"]["object"]["key"]))
            for r in message.get("Records", []) if r.get("eventName", "").startswith("ObjectCreated")]


def read_file(s3, model, bucket, key, model_id):
    result = {"bucket": bucket, "key": key, "model": model_id,
              "readAt": datetime.now(timezone.utc).isoformat(timespec="seconds")}
    if not key.startswith(ONBOARDING_PREFIXES):
        return read_into(result, s3, model, bucket, key, model_id, extract.read)
    # Not READ unless a valid number was read; a file that could not be read at all has none to compare.
    result.update(identityNumber=None, identityNumberStatus="NOT_FOUND")

    def onboarding(model, content, mime_type):
        reading, (status, number) = extract.read_onboarding(model, content, mime_type)
        result.update(identityNumber=number, identityNumberStatus=status)
        return reading

    return read_into(result, s3, model, bucket, key, model_id, onboarding)


def read_into(result, s3, model, bucket, key, model_id, reader):
    try:
        head = s3.head_object(Bucket=bucket, Key=key)
    except Exception as error:  # noqa: BLE001
        if code(error) not in GONE:
            raise
        # Deleted after its retention period, or before it was read: say so rather than leave the asker waiting.
        log.warning("document is no longer stored")
        return {**result, "status": "FAILED", "detail": GONE_DETAIL}
    mime_type = (head.get("ContentType") or "").split(";")[0].strip().lower()
    why_not = extract.unsupported(mime_type, head["ContentLength"])
    if why_not:
        return {**result, "status": "UNSUPPORTED", "detail": why_not}
    content = s3.get_object(Bucket=bucket, Key=key)["Body"].read()
    why_not = extract.wrong_contents(content, mime_type)
    if why_not:
        log.warning("file contents do not match its type %s", mime_type)
        return {**result, "status": "UNSUPPORTED", "detail": why_not}
    outcome = "fallback"  # the model's last answer, unless it is used or rejected below
    try:
        extraction = reader(model, content, mime_type)
        outcome = "ok"
        return {**result, "status": "READ", "extraction": extraction}
    except extract.Unusable:
        outcome = "blocked"
        log.warning("document reading by %s was unusable twice", model_id)
        return {**result, "status": "FAILED", "detail": "The document could not be read. Try again, or check it by eye."}
    except Exception as error:  # noqa: BLE001
        if transient(error):
            raise
        log.warning("document reading with %s failed: %s %s", model_id, type(error).__name__, code(error) or "")
        return {**result, "status": "FAILED", "detail": "The document could not be read just now. Try again shortly."}
    finally:
        if isinstance(model, BedrockModel):
            model.calls.close(outcome)


def transient(error):
    return code(error) in TRANSIENT or type(error).__name__ in TRANSIENT_ERRORS


def code(error):
    """The AWS error code of a botocore ClientError, or None for anything else."""
    response = getattr(error, "response", None)
    return response.get("Error", {}).get("Code") if isinstance(response, dict) else None
