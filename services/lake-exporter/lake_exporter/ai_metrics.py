"""One CloudWatch metric line per Amazon Bedrock call, in Embedded Metric Format (EMF).

Each call writes one JSON object, alone on one stdout line, so the awslogs driver sends it to CloudWatch Logs as its
own log event and CloudWatch extracts the metrics from it: Calls by feature and outcome (and by outcome alone), and
Latency and tokens by feature and model, in the CRM/AI namespace. The line carries only the feature, the model id and
the outcome: never a question, prompt, answer, SQL or id. The Java services write the same shape.

Outcomes: ok (the answer was used), timeout, throttled, fallback (any other failure; the code goes on without the
answer), and blocked (the model answered, but the code's own checks rejected what it wrote).
"""
import json
import sys
import time

NAMESPACE = "CRM/AI"
OUTCOMES = ("ok", "timeout", "throttled", "fallback", "blocked")
THROTTLED = {"ThrottlingException", "TooManyRequestsException", "ServiceQuotaExceededException"}


def line(feature, model, outcome, latency_ms=None, input_tokens=None, output_tokens=None, now=None):
    """The metric line for one call. Latency and tokens are left out when not known, with their metric."""
    if outcome not in OUTCOMES:
        raise ValueError(f"unknown outcome {outcome}")
    measured = {name: int(value) for name, value in (("Latency", latency_ms), ("InputTokens", input_tokens),
                                                     ("OutputTokens", output_tokens)) if value is not None}
    units = {"Latency": "Milliseconds", "InputTokens": "Count", "OutputTokens": "Count"}
    directives = [{"Namespace": NAMESPACE, "Dimensions": [["feature", "outcome"], ["outcome"]],
                   "Metrics": [{"Name": "Calls", "Unit": "Count"}]}]
    if measured:
        directives.append({"Namespace": NAMESPACE, "Dimensions": [["feature", "model"]],
                           "Metrics": [{"Name": name, "Unit": units[name]} for name in measured]})
    timestamp = int((time.time() if now is None else now) * 1000)
    return json.dumps({"_aws": {"Timestamp": timestamp, "CloudWatchMetrics": directives},
                       "feature": feature, "model": model, "outcome": outcome, "Calls": 1, **measured},
                      separators=(",", ":"))


def emit(feature, model, outcome, latency_ms=None, input_tokens=None, output_tokens=None):
    # One write, so lines from threads answering at once never mix.
    sys.stdout.write(line(feature, model, outcome, latency_ms, input_tokens, output_tokens) + "\n")
    sys.stdout.flush()


def outcome_of(error):
    """timeout, throttled or fallback, for an error a Bedrock call raised."""
    names = {cls.__name__ for cls in type(error).__mro__}
    response = getattr(error, "response", None)
    if isinstance(response, dict):
        names.add(str(response.get("Error", {}).get("Code") or ""))
        if response.get("ResponseMetadata", {}).get("HTTPStatusCode") == 429:
            return "throttled"
    if names & THROTTLED:
        return "throttled"
    # botocore's ReadTimeoutError and ConnectTimeoutError, Bedrock's ModelTimeoutException, Python's TimeoutError.
    if any("Timeout" in name for name in names):
        return "timeout"
    return "fallback"


class Calls:
    """The Bedrock calls one piece of work makes, one after another, each written as one line.

    send(call) makes a call. One that raises is written at once, as timeout, throttled or fallback. One that answers
    stays open until the code using the answer is done with it: block() marks it rejected by the code's checks, and
    the next send() or close() writes it (ok unless blocked, or the outcome close() is given). With no feature
    (an evaluation run), nothing is written.
    """

    def __init__(self, feature, model):
        self.feature, self.model = feature, model
        self._open = None
        self._outcome = "ok"

    def send(self, call):
        self.close()
        started = time.monotonic()
        try:
            response = call()
        except BaseException as error:
            if self.feature:
                emit(self.feature, self.model, outcome_of(error), _since(started))
            raise
        usage = response.get("usage") if isinstance(response, dict) else None
        usage = usage if isinstance(usage, dict) else {}
        self._open = {"latency_ms": _since(started), "input_tokens": _count(usage.get("inputTokens")),
                      "output_tokens": _count(usage.get("outputTokens"))}
        self._outcome = "ok"
        return response

    def wrap(self, converse):
        """converse(**request), with each call sent through send(), on the caller's thread."""
        return lambda **request: self.send(lambda: converse(**request))

    def block(self):
        if self._open is not None:
            self._outcome = "blocked"

    def close(self, outcome=None):
        if self._open is None:
            return
        measured, self._open = self._open, None
        if self.feature:
            emit(self.feature, self.model, outcome or self._outcome, **measured)


def _since(started):
    return round((time.monotonic() - started) * 1000)


def _count(value):
    return value if isinstance(value, int) and not isinstance(value, bool) else None
