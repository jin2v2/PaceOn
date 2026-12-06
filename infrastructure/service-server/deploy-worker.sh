#!/usr/bin/env bash
set -Eeuo pipefail

environment="${1:?usage: deploy-worker.sh <dev> <worker-image>}"
worker_image="${2:?usage: deploy-worker.sh <dev> <worker-image>}"

case "$environment" in
  dev)
    project_name="paceon-dev-worker"
    app_directory="/opt/paceon/service-server/dev/worker"
    environment_file="/etc/paceon/service-server/dev-infra.env"
    paceon_network="paceon-dev-net"
    ;;
  *)
    echo "worker deployment is not enabled for environment: $environment" >&2
    exit 64
    ;;
esac

compose_file="$app_directory/compose.yaml"

if [[ ! -r "$environment_file" ]]; then
  echo "environment file is missing or unreadable: $environment_file" >&2
  exit 66
fi

export WORKER_IMAGE="$worker_image"
export PACEON_NETWORK="$paceon_network"

previous_container="$(
  docker ps -aq \
    --filter "label=com.docker.compose.project=$project_name" \
    --filter "label=com.docker.compose.service=report-worker" \
  | head -n 1
)"
previous_image=""

if [[ -n "$previous_container" ]]; then
  previous_image="$(docker inspect --format '{{.Config.Image}}' "$previous_container")"
fi

compose() {
  docker compose \
    --env-file "$environment_file" \
    --project-name "$project_name" \
    --file "$compose_file" \
    "$@"
}

compose config --quiet
compose pull report-worker
compose up -d --no-deps report-worker

for attempt in $(seq 1 60); do
  container="$(compose ps -q report-worker)"
  if [[ -n "$container" ]]; then
    status="$(docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$container")"
    if [[ "$status" == "healthy" ]]; then
      echo "PaceOn report worker deployment is healthy: environment=$environment image=$worker_image"
      exit 0
    fi
    if [[ "$(docker inspect --format '{{.State.Status}}' "$container")" == "exited" ]]; then
      break
    fi
  fi
  sleep 2
done

echo "PaceOn report worker health check failed: environment=$environment image=$worker_image" >&2
compose ps >&2
compose logs --tail 150 report-worker >&2

if [[ -n "$previous_image" && "$previous_image" != "$worker_image" ]]; then
  echo "Rolling back PaceOn report worker to $previous_image" >&2
  export WORKER_IMAGE="$previous_image"
  compose up -d --no-deps report-worker
else
  compose stop report-worker
fi

exit 1
