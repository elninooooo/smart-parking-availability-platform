"""Exercise an isolated, freshly seeded Compose stack with Python 3.9+."""
import concurrent.futures
import http.client
import json
import math
import os
import time
import uuid
from urllib.request import urlopen, Request
from urllib.error import HTTPError, URLError

port = int(os.getenv("PARKING_PORT", "18080"))
base = f"http://127.0.0.1:{port}"
sensor_headers = {"X-Sensor-Key": os.getenv("SENSOR_KEY", "local-sensor-key")}


def api(path, method="GET", data=None, headers=None, expected=(200,)):
    req = Request(base + path, method=method,
                  data=json.dumps(data).encode() if data is not None else None,
                  headers={"Content-Type": "application/json", **(headers or {})})
    try:
        response = urlopen(req, timeout=12)
    except HTTPError as exc:
        response = exc
    with response:
        body = response.read()
        if response.code not in expected:
            raise RuntimeError((path, response.code, body[:250]))
        return response.code, json.loads(body) if body else None, response.headers


def wait(check, timeout=30):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            if check():
                return
        except (URLError, ConnectionError, TimeoutError):
            pass
        time.sleep(.2)
    raise RuntimeError("Timed out waiting for " + check.__name__)


def ready():
    return api("/actuator/health/readiness", expected=(200, 503))[0] == 200


def matches(lot):
    _, value, headers = api(f"/api/lots/{lot['id']}/availability")
    return value == lot and headers["X-Availability-Source"] == "redis"


def exercise():
    wait(ready, 100)
    before = api("/api/lots")[1]
    sensors = api("/api/sensors")[1]
    if len(sensors) != 40 or [lot["available"] for lot in before] != [6, 3, 8, 1]:
        raise ValueError("Use a separate, freshly seeded stack without other writers.")
    api("/api/sensors/1", "PUT", {"occupied": False, "sequence": 1}, expected=(403,))
    for lot in before:
        wait(lambda: matches(lot))
    for step in (1, 2):
        for sensor in sensors:
            state = sensor["occupied"] if step == 2 else not sensor["occupied"]
            api(f"/api/sensors/{sensor['id']}", "PUT",
                {"occupied": state, "sequence": sensor["sequence"] + step},
                sensor_headers, (202,))
        def processed():
            return all(a["revision"] == b["revision"] + step * 10
                       for a, b in zip(api("/api/lots")[1], before))
        wait(processed)
        for lot, original in zip(api("/api/lots")[1], before):
            target = original["occupied"] if step == 2 else 10 - original["occupied"]
            if lot["occupied"] != target:
                raise ValueError(lot)
            wait(lambda: matches(lot))
    print("PASS: sensor key, 40 simulated sensors, 80 Kafka writes, MySQL and Redis convergence")

    def reserve(_):
        driver = str(uuid.uuid4())
        code, result, _ = api("/api/reservations", "POST", {"lotId": 4, "driverId": driver},
                              expected=(201, 409))
        return code, result, driver

    with concurrent.futures.ThreadPoolExecutor(12) as pool:
        outcomes = list(pool.map(reserve, range(12)))
    winners = [(booking["id"], driver) for code, booking, driver in outcomes if code == 201]
    try:
        if len(winners) != 1 or api("/api/lots")[1][-1]["available"] != 0:
            raise RuntimeError(outcomes)
        full = api("/api/lots")[1][-1]
        wait(lambda: matches(full))
    finally:
        for booking, driver in winners:
            api(f"/api/reservations/{booking}", "DELETE", headers={"X-Driver-Id": driver}, expected=(204,))
    restored = api("/api/lots")[1][-1]
    wait(lambda: matches(restored))
    if restored["available"] != 1:
        raise RuntimeError(restored)
    print("PASS: 12 reservation requests, 1 success, 11 conflicts, cancellation restored availability")


def benchmark(n=500):
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
    times = []
    try:
        for i in range(n + 30):
            start = time.perf_counter()
            conn.request("GET", "/api/lots/1/availability")
            response = conn.getresponse()
            response.read()
            elapsed = (time.perf_counter() - start) * 1000
            if response.status != 200 or (i >= 30 and response.getheader("X-Availability-Source") != "redis"):
                raise ValueError("Expected a Redis hit after warmup")
            if i >= 30:
                times.append(elapsed)
    finally:
        conn.close()
    times.sort()
    print(f"{n} sequential localhost cache hits, 30 warmups, {sum(t < 50 for t in times)}/{n} under 50ms")
    for p in (50, 95, 99, 100):
        print(f"p{p}: {times[math.ceil(n*p/100)-1]:.2f} ms")


if __name__ == "__main__":
    exercise()
    benchmark()
