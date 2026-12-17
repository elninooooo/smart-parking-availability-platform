"""Optional AWS demo. Sends one aggregate only with explicit cloud configuration."""
import argparse
import json
import os
from urllib.request import Request, urlopen
from botocore.auth import SigV4Auth
from botocore.awsrequest import AWSRequest
from botocore.session import get_session

parser = argparse.ArgumentParser()
parser.add_argument("--lot", type=int, choices=range(1, 5), required=True)
args = parser.parse_args()
region = os.environ["AWS_REGION"]
url = os.environ["SUMMARY_URL"]
if not url.startswith("https://") or not url.endswith(f".execute-api.{region}.amazonaws.com/demo/summaries"):
    raise ValueError("Use the SAM output URL in the configured AWS region")
port = int(os.getenv("PARKING_PORT", "18080"))
with urlopen(f"http://127.0.0.1:{port}/api/lots", timeout=5) as response:
    lot = next(item for item in json.load(response) if item["id"] == args.lot)
data = {key: lot[key] for key in ("occupied", "capacity", "reserved")}
body = json.dumps(dict(data, lotId=args.lot)).encode()
req = AWSRequest(method="POST", url=url, data=body, headers={
    "Content-Type": "application/json", "x-api-key": os.environ["SUMMARY_API_KEY"]})
credentials = get_session().get_credentials().get_frozen_credentials()
SigV4Auth(credentials, "execute-api", region).add_auth(req)
with urlopen(Request(url, data=body, headers=dict(req.headers)), timeout=15) as response:
    print(response.status, response.read().decode())
