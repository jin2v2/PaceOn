#!/usr/bin/env bash
set -Eeuo pipefail

environment="${1:?usage: deploy-backend.sh <dev|prod> <api-image>}"
api_image="${2:?usage: deploy-backend.sh <dev|prod> <api-image>}"

case "$environment" in
  dev)
    project_name="paceon-dev-app"
    app_directory="/opt/paceon/service-server/dev/app"
    environment_file="/etc/paceon/service-server/dev-infra.env"
    api_host_port="8081"
    paceon_network="paceon-dev-net"
    ;;
  prod)
    project_name="paceon-prod-app"
    app_directory="/opt/paceon/service-server/prod/app"
    environment_file="/etc/paceon/service-server/prod-infra.env"
    api_host_port="8080"
    paceon_network="paceon-prod-net"
    ;;
  *)
    echo "unsupported environment: $environment" >&2
    exit 64
    ;;
esac

compose_file="$app_directory/compose.yaml"

if [[ ! -r "$environment_file" ]]; then
  echo "environment file is missing or unreadable: $environment_file" >&2
  exit 66
fi

require_environment_value() {
  local key="$1"
  local expected_value="$2"
  local configured_line
  local expected_pattern

  configured_line="$(
    grep -E "^[[:space:]]*${key}[[:space:]]*=" "$environment_file" \
      | tail -n 1 \
      || true
  )"
  expected_pattern="^[[:space:]]*${key}[[:space:]]*=[[:space:]]*(${expected_value}|'${expected_value}'|\"${expected_value}\")([[:space:]]+[#].*)?[[:space:]]*$"

  if ! printf '%s\n' "$configured_line" | grep -Eq "$expected_pattern"; then
    echo "production deployment requires ${key}=${expected_value} in $environment_file" >&2
    exit 78
  fi
}

if [[ "$environment" == "prod" ]]; then
  require_environment_value "SPRING_FLYWAY_ENABLED" "true"
  require_environment_value "SPRING_JPA_HIBERNATE_DDL_AUTO" "validate"
fi

export API_IMAGE="$api_image"
export API_HOST_PORT="$api_host_port"
export PACEON_NETWORK="$paceon_network"

previous_container="$(
  docker ps -aq \
    --filter "label=com.docker.compose.project=$project_name" \
    --filter "label=com.docker.compose.service=api" \
  | head -n 1
)"
previous_image=""

if [[ -n "$previous_container" ]]; then
  previous_image="$(docker inspect --format '{{.Config.Image}}' "$previous_container")"
fi

docker compose \
  --env-file "$environment_file" \
  --project-name "$project_name" \
  --file "$compose_file" \
  config --quiet

docker compose \
  --env-file "$environment_file" \
  --project-name "$project_name" \
  --file "$compose_file" \
  pull api

docker compose \
  --env-file "$environment_file" \
  --project-name "$project_name" \
  --file "$compose_file" \
  up -d --no-deps api

for attempt in $(seq 1 30); do
  if curl -fsS "http://127.0.0.1:${api_host_port}/actuator/health" >/dev/null; then
    echo "PaceOn API deployment is healthy: environment=$environment image=$api_image"
    exit 0
  fi

  sleep 2
done

echo "PaceOn API health check failed: environment=$environment image=$api_image" >&2
docker compose \
  --env-file "$environment_file" \
  --project-name "$project_name" \
  --file "$compose_file" \
  ps >&2
docker compose \
  --env-file "$environment_file" \
  --project-name "$project_name" \
  --file "$compose_file" \
  logs --tail 100 api >&2

if [[ -n "$previous_image" && "$previous_image" != "$api_image" ]]; then
  echo "Rolling back PaceOn API to $previous_image" >&2
  export API_IMAGE="$previous_image"
  docker compose \
    --env-file "$environment_file" \
    --project-name "$project_name" \
    --file "$compose_file" \
    up -d --no-deps api
fi

exit 1
