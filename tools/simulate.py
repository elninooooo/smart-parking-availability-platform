"""Simulate changes on a local test instance. Each round reports all 40 sensors."""
import argparse
import random
import time
from check import api, sensor_headers

parser = argparse.ArgumentParser()
parser.add_argument("--rounds", type=int, default=1)
args = parser.parse_args()
sensors = api("/api/sensors")[1]
for i in range(args.rounds):
    if i:
        time.sleep(3)
    for sensor in sensors:
        sensor["sequence"] += 1
        if random.random() < .2:
            sensor["occupied"] = not sensor["occupied"]
        api(f"/api/sensors/{sensor['id']}", "PUT",
            {k: sensor[k] for k in ("sequence", "occupied")}, sensor_headers, (200, 202))
    print(f"Round {i+1}: sent {len(sensors)} readings")
