#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
umask 077
if [ ! -e .env ]; then
  {
    echo "DB_PASSWORD=$(openssl rand -hex 24)"
    echo "SENSOR_KEY=$(openssl rand -hex 32)"
  } >.env
fi
grep -Eq '^DB_PASSWORD=[a-f0-9]{48}$' .env
grep -Eq '^SENSOR_KEY=[a-f0-9]{64}$' .env
export COMPOSE_FILE=compose.yaml:compose.small.yaml
docker compose config -q
docker build -t smart-parking:local .
docker compose up -d --no-build
for i in $(seq 1 90); do
  if curl -fsS --max-time 3 http://127.0.0.1:18080/api/lots | grep -q 'Harbor Exchange'; then
    echo "Garage API is ready"
    exit 0
  fi
  sleep 3
done
docker compose ps
exit 1
