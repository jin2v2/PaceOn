#!/usr/bin/env bash
# 환경별 애플리케이션 Compose 프로젝트만 갱신한다. CI가 SSH로 실행한다.
#
#   deploy-data.sh <dev|prod> <runtime-image> <spark-image>
#
# 공용 플랫폼(Kafka/HDFS)은 건드리지 않는다. 상시 실행이고 최초 구축은 수동이다.
# 그래서 이 스크립트에는 down 도 -v 도 없다. 플랫폼이 한 벌이라 그 명령 하나로
# 운영과 개발 데이터가 함께 사라진다.
set -Eeuo pipefail

environment="${1:?usage: deploy-data.sh <dev|prod> <runtime-image> <spark-image>}"
data_image="${2:?usage: deploy-data.sh <dev|prod> <runtime-image> <spark-image>}"
spark_image="${3:?usage: deploy-data.sh <dev|prod> <runtime-image> <spark-image>}"

case "$environment" in
  dev)
    project_name="paceon-data-dev"
    services="summary-sink raw-sink model-service"
    ;;
  prod)
    project_name="paceon-data-prod"
    services="summary-sink raw-sink"
    ;;
  *)
    echo "unsupported environment: $environment" >&2
    exit 64
    ;;
esac

app_directory="/opt/paceon/data-server/$environment"
batch_directory="/opt/paceon/data-server/batch"
environment_file="/etc/paceon/data-server/$environment.env"
compose_file="$app_directory/compose.yaml"

if [[ ! -r "$environment_file" ]]; then
  echo "environment file is missing or unreadable: $environment_file" >&2
  exit 66
fi

# 플랫폼이 먼저 떠 있어야 한다. 네트워크가 없으면 external 참조가 실패한다.
if ! docker network inspect paceon-data-net >/dev/null 2>&1; then
  echo "paceon-data-net is missing; bring up the platform first" >&2
  exit 69
fi

export PACEON_DATA_IMAGE="$data_image"
export PACEON_SPARK_IMAGE="$spark_image"

compose() {
  docker compose --env-file "$environment_file" --project-name "$project_name" --file "$compose_file" "$@"
}

previous_image=""
had_previous_model=false
previous_container="$(
  docker ps -aq \
    --filter "label=com.docker.compose.project=$project_name" \
    --filter "label=com.docker.compose.service=summary-sink" \
  | head -n 1
)"

if [[ -n "$previous_container" ]]; then
  previous_image="$(docker inspect --format '{{.Config.Image}}' "$previous_container")"
fi

if [[ "$environment" == "dev" && -n "$(compose ps -aq model-service 2>/dev/null || true)" ]]; then
  had_previous_model=true
fi

compose config --quiet
# 토픽 생성은 --if-not-exists라 반복 배포에서도 안전하다. sink를 교체하기 전에
# Kafka 내부 리스너 연결과 환경별 토픽 준비를 함께 검증한다.
compose --profile init run --rm topic-init
compose pull $services
compose up -d --no-deps $services

# sink 는 HTTP 헬스 엔드포인트가 없다. 컨테이너가 살아남는지로 판정한다.
# 설정 오류는 대개 기동 직후 종료로 나타난다.
healthy=false
for _ in $(seq 1 30); do
  sleep 2
  running="$(compose ps --status running --services | tr '\n' ' ')"
  missing=false
  for service in $services; do
    case " $running " in
      *" $service "*) ;;
      *) missing=true ;;
    esac
  done

  model_ready=true
  if [[ "$environment" == "dev" ]]; then
    model_container="$(compose ps -q model-service)"
    model_health=""
    if [[ -n "$model_container" ]]; then
      model_health="$(
        docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' \
          "$model_container" 2>/dev/null || true
      )"
    fi
    if [[ "$model_health" != "healthy" ]]; then
      model_ready=false
    fi
  fi

  if [[ "$missing" == false && "$model_ready" == true ]]; then
    healthy=true
    break
  fi
done

if [[ "$healthy" == true ]]; then
  # 배치는 상시 실행하지 않는다. 다음 수동 실행이 같은 이미지를 쓰도록 태그만 남긴다.
  printf 'PACEON_SPARK_IMAGE=%s\n' "$spark_image" | sudo tee "$batch_directory/image.env" >/dev/null
  echo "PaceOn data deployment is healthy: environment=$environment image=$data_image"
  exit 0
fi

echo "PaceOn data deployment failed to stay running: environment=$environment image=$data_image" >&2
compose ps >&2
compose logs --tail 100 $services >&2

if [[ -n "$previous_image" && "$previous_image" != "$data_image" ]]; then
  echo "Rolling back PaceOn data sinks to $previous_image" >&2
  export PACEON_DATA_IMAGE="$previous_image"
  compose up -d --no-deps summary-sink raw-sink

  if [[ "$environment" == "dev" ]]; then
    if [[ "$had_previous_model" == true ]]; then
      compose up -d --no-deps model-service
    else
      # 첫 도입 전 이미지는 running_model을 포함하지 않는다. 새 서비스만 제거하고
      # 기존 sink 두 개는 위에서 복구한 이미지로 계속 운영한다.
      compose rm -f -s model-service || true
    fi
  fi
fi

exit 1
