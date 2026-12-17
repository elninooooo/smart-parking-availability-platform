# Smart Parking Availability Platform

Find a garage, inspect its live occupancy and reserve capacity from a phone or desktop browser. This is a reconstruction of an earlier course project. It uses four fictional garages and 40 simulated space sensors. All measurements below refer to this implementation.

![Garage search and reservation on desktop](docs/desktop.png)

[Mobile view](docs/mobile.png) · [Cloud deployment notes](deploy/README.md) · [中文演示说明](QUICKSTART.txt)

## Run locally

On Windows, double-click `Open-Parking.cmd` to start the full stack and open it in a browser. It checks Docker Desktop and reuses any existing project containers and reservations. If you stop Docker manually, reopen it before the next session. The optional [private EC2 sandbox](deploy/EC2.md) has a separate database and requires AWS authorization.

Use JDK 17 or 21, Maven 3.9 and a modern browser. Check that `mvn -version` uses a suitable JDK. The optional integration scripts need Python 3.9+.

On Windows, `powershell.exe -NoProfile -File .\Build-Local.ps1` finds an installed JDK under Program Files and uses Maven's default Central repository in place of machine-wide mirror settings for this build. Add `-MySql` for the Docker tests. For a managed environment, use your usual Maven configuration and the command below.

**Standalone** runs Spring Boot with an in-memory database. A restart restores all sample data.

```sh
mvn -B clean verify
java -jar target/parking.jar
```

Open [the standalone page](http://127.0.0.1:8080/). The Windows demo archive includes a prebuilt JAR and a launcher named `Start-Parking.cmd`. Extract both before launching. Search for **Eastside**, reserve the final space, then open the same page in a private browser window to see the garage marked full. Return to the first window to cancel.

**Full stack** runs the same JAR in Docker with MySQL 8, Kafka and Redis. The Dockerfile expects the packaged JAR.

```sh
mvn -B clean verify
docker compose up -d --build
docker compose ps
python tools/check.py
```

Open [the Compose page](http://127.0.0.1:18080/). Only the application port is published on the loopback interface. The project name defaults to `smart-parking`. If you use `docker compose -p NAME`, include the same option for subsequent commands. Use `docker compose down` to stop the stack and retain the MySQL volume. Change the port through `PARKING_PORT` in the shell if necessary.

Run `python tools/simulate.py --rounds 10` to send a new reading from every sensor about every three seconds. This changes the stored occupancy. Use one simulator at a time. The page polls every four seconds.

## Data flow

```mermaid
flowchart LR
    Sensor[Sensor simulator] -->|PUT| API[Spring Boot]
    API -->|readings by sensor| K[Kafka]
    K --> Consumer[Reading consumer]
    Consumer --> SQL[(MySQL)]
    Web[Browser] -->|search and reserve| API
    API -->|transactions| SQL
    SQL --> Relay[Pending lot revisions]
    Relay --> Snap[Kafka snapshots]
    Snap --> Projection[Cache consumer]
    Projection --> Redis[(Redis)]
    API -->|single-lot availability| Redis
    Client[Optional signed exporter] -->|read aggregates| API
    Client --> Gateway[API Gateway] --> Lambda --> S3
```

- Each sensor has a monotonically increasing sequence. The database ignores older or duplicate readings. A stream upload returns 202 when Kafka acknowledges it. The database and cache can lag.
- A reservation locks its lot row and checks committed capacity. A unique key limits each driver to one active hold per garage. Concurrent requests for the last space return one success and conflicts for the others.
- Availability is `max(0, capacity - occupied - reserved)`. A hold reserves garage capacity. The diagram shows physical sensor states, so an empty bay can be covered by a hold. The demo has no vehicle identification or automatic check-in. Holds remain until canceled.
- A transaction increments the lot revision and marks it pending. A relay publishes the latest committed snapshot and clears the flag only if the revision still matches. Rapid changes can be coalesced. The Redis consumer re-reads current state and rejects older revisions with a Lua check. Entries expire after 30 seconds.
- The browser uses database-backed lists for fresh state. The single-lot endpoint uses Redis first and falls back to SQL. The response header `X-Availability-Source` identifies the read path.
- In standalone mode the application applies readings synchronously and reads directly from H2.

## API

| Method and route | Input | Behavior |
| --- | --- | --- |
| GET /api/lots?q=market | Optional garage or district substring | Fresh list of matching garages |
| GET /api/lots/1/availability | Lot ID | Availability, counts and revision |
| POST /api/reservations | JSON with lotId and driverId (UUID) | 201 created or 409 conflict |
| GET /api/reservations | X-Driver-Id header | Active reservations for the driver |
| DELETE /api/reservations/{id} | X-Driver-Id header | 204 on cancellation or repeat, 404 for unknown or wrong owner |
| GET /api/sensors | None | Physical state and last sequence |
| PUT /api/sensors/1 | X-Sensor-Key header in stream mode, JSON with occupied and sequence | 202 queued or 200 applied/ignored in standalone |
| GET /actuator/health/readiness | None | Spring Boot readiness probe |

## Verification

The Java suite runs five scenarios with H2. Set the environment variable `PARKING_TEST_MYSQL=true` to run them again with a temporary Docker MySQL instance via Testcontainers. Run `python -m unittest discover -s aws` for the Lambda tests with mocked S3.

Use `tools/check.py` on an isolated Compose instance with the initial counts and no other writers. It inverts and restores all 40 sensor states, checks Redis convergence, races 12 clients for one remaining space and cancels the winning reservation. It advances sensor sequence numbers and leaves a canceled booking in the test database.

| Verified locally | Result |
| --- | --- |
| Java tests on H2 and MySQL | 5 + 5 passed |
| Lambda handler tests with mock storage | 3 passed |
| Compose sensor updates | 80 acknowledged and reconciled |
| Last-space race over HTTP | 1 created, 11 conflicts |
| Chrome at 1280 and 390 px widths | Search, reserve, reload and cancel passed |
| Infrastructure templates | SAM passed cfn-lint and Kubernetes passed strict schema validation for 1.32 |

One Windows Docker Desktop run measured **500 of 500 requests below 50 ms**. Median 1.34 ms, p95 2.07 ms, p99 2.86 ms and maximum 23.65 ms. The Python client timed the entire HTTP response for `GET /api/lots/1/availability` on loopback with a reused connection, one caller, 30 warmups, and 500 consecutive Redis hits. This sample excludes cache misses, the search page, Kafka propagation and external network latency. It establishes no production SLA.

## Private EC2 deployment

The full Docker Compose stack was deployed on a single Amazon EC2 t3.small instance in Ohio using [CloudFormation](deploy/ec2.yaml). The security group allowed no inbound connections. A browser connected through an AWS Systems Manager port-forwarding session.

The cloud test reserved a space at Union Market, verified the reservation after a page reload and canceled it. Availability returned from seven spaces to eight. Two simulated readings passed through Kafka, and both MySQL and Redis reflected the changed and restored occupancy counts. The timing results above are from the local benchmark.

See the [EC2 sandbox guide](deploy/EC2.md) for the account checks, launch procedure, private access and cleanup instructions.

## Scope

This project is a demonstration for local use or a private AWS sandbox. Driver UUIDs stored in the browser are for demo identity only. Replace them with authenticated principals, authorize device writes, add TLS and managed secrets, and define arrival, expiry and reconciliation rules before exposing a service publicly. The Compose credentials and single-broker cluster are for local testing only. Keep the API on a trusted network.

The Jenkins pipeline, EKS manifests and serverless reporting stack have not been deployed in this demonstration.
