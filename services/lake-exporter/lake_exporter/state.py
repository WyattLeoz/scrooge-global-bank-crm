"""What the lake agent keeps between questions: cached answers, questions still being worked out, how often
each question is asked, feedback and saved tests.

On AWS it is one DynamoDB table (LAKE_STATE_TABLE), so every copy of the agent shares it and nothing is lost
when a copy restarts or is replaced. Locally it is kept in memory, with the lasting parts written as JSON to
a folder.

Records are grouped by kind ("answer", "job", "count", ...) and keyed within it; each value is a JSON
object. One with a lifetime expires: DynamoDB's TTL removes it eventually, and reads ignore it from the
moment it is due.
"""
import json
import threading
import time
from pathlib import Path


def open_state(env):
    table = env.get("LAKE_STATE_TABLE")
    if table:
        import boto3

        return Dynamo(table, boto3.client("dynamodb", region_name=env.get("AWS_REGION", "ap-southeast-1")))
    return Memory(env.get("LAKE_STATE_DIR") or Path(env.get("LAKE_DIR", "lake-data")) / "agent-state")


class Memory:
    """In this process. Kinds with no lifetime (counts, feedback, tests) are also written to the folder."""

    def __init__(self, folder):
        self.folder = Path(folder)
        self.folder.mkdir(parents=True, exist_ok=True)
        self.lock = threading.Lock()
        self.kinds = {}
        for path in self.folder.glob("*.json"):
            self.kinds[path.stem] = {key: (value, None) for key, value in json.loads(path.read_text()).items()}

    def put(self, kind, key, value, ttl=None):
        with self.lock:
            self.kinds.setdefault(kind, {})[key] = (value, time.time() + ttl if ttl else None)
            self._save(kind, ttl)

    def get(self, kind, key):
        with self.lock:
            value, expires = self.kinds.get(kind, {}).get(key, (None, None))
            return None if expires and expires < time.time() else value

    def drop(self, kind, key):
        with self.lock:
            self.kinds.get(kind, {}).pop(key, None)
            self._save(kind)

    def items(self, kind):
        now = time.time()
        with self.lock:
            return {key: value for key, (value, expires) in self.kinds.get(kind, {}).items() if not expires or expires >= now}

    def add(self, kind, key, value):
        """Counts one more under the key ("n") and keeps `value`'s fields alongside."""
        with self.lock:
            current = self.kinds.setdefault(kind, {}).get(key, ({}, None))[0]
            self.kinds[kind][key] = ({**value, "n": current.get("n", 0) + 1}, None)
            self._save(kind)

    def _save(self, kind, ttl=None):
        records = self.kinds.get(kind, {})
        if ttl or any(expires for _, expires in records.values()):
            return
        (self.folder / f"{kind}.json").write_text(json.dumps({key: value for key, (value, _) in records.items()}, default=str))


class Dynamo:
    """One table: partition key pk (the kind), sort key sk (the key), the value as JSON, and `expires` (epoch
    seconds) for DynamoDB's TTL."""

    def __init__(self, table, client):
        self.table, self.client = table, client

    def _key(self, kind, key):
        return {"pk": {"S": kind}, "sk": {"S": key}}

    def put(self, kind, key, value, ttl=None):
        item = {**self._key(kind, key), "value": {"S": json.dumps(value, default=str)}}
        if ttl:
            item["expires"] = {"N": str(int(time.time() + ttl))}
        self.client.put_item(TableName=self.table, Item=item)

    def get(self, kind, key):
        item = self.client.get_item(TableName=self.table, Key=self._key(kind, key), ConsistentRead=True).get("Item")
        return self._value(item) if item and not self._expired(item) else None

    def drop(self, kind, key):
        self.client.delete_item(TableName=self.table, Key=self._key(kind, key))

    def items(self, kind):
        found, start = {}, None
        while True:
            page = self.client.query(TableName=self.table, KeyConditionExpression="pk = :kind",
                                     ExpressionAttributeValues={":kind": {"S": kind}}, ConsistentRead=True,
                                     **({"ExclusiveStartKey": start} if start else {}))
            found.update({item["sk"]["S"]: self._value(item) for item in page["Items"] if not self._expired(item)})
            start = page.get("LastEvaluatedKey")
            if not start:
                return found

    def add(self, kind, key, value):
        self.client.update_item(TableName=self.table, Key=self._key(kind, key),
                                UpdateExpression="ADD #n :one SET #value = :value",
                                ExpressionAttributeNames={"#n": "n", "#value": "value"},
                                ExpressionAttributeValues={":one": {"N": "1"}, ":value": {"S": json.dumps(value, default=str)}})

    @staticmethod
    def _value(item):
        value = json.loads(item["value"]["S"])
        if "n" in item:
            value["n"] = int(item["n"]["N"])
        return value

    @staticmethod
    def _expired(item):
        return "expires" in item and int(item["expires"]["N"]) < time.time()
