"""Receive an aggregate snapshot from an IAM-authorized API Gateway caller."""
from datetime import datetime, timezone
import json
import os
import uuid


def store(event, s3, bucket):
    try:
        raw = event["body"]
        if event.get("isBase64Encoded") or not isinstance(raw, str) or len(raw) > 512:
            raise ValueError()
        data = json.loads(raw)
        if not isinstance(data, dict) or set(data) != {"lotId", "capacity", "occupied", "reserved"}:
            raise ValueError()
        if not all(type(v) is int and 0 <= v <= 1000000 for v in data.values()):
            raise ValueError()
        capacity = data["capacity"]
        if not data["lotId"] or not capacity or max(data["occupied"], data["reserved"]) > capacity:
            raise ValueError()
    except (ValueError, KeyError, TypeError):
        return {"statusCode": 400, "body": "Invalid garage snapshot"}
    now = datetime.now(timezone.utc)
    data["receivedAt"] = now.isoformat()
    data["available"] = max(0, capacity - data["occupied"] - data["reserved"])
    key = f"summaries/{now:%Y/%m/%d}/{data['lotId']}/{uuid.uuid4()}.json"
    s3.put_object(Bucket=bucket, Key=key, Body=json.dumps(data).encode(),
                  ContentType="application/json")
    return {"statusCode": 201, "body": "Summary stored"}


def handle(event, context):
    import boto3
    return store(event, boto3.client("s3"), os.environ["BUCKET"])
