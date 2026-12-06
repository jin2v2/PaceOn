#!/usr/bin/env bash
# 서버1에서 실행한다. 서버2 Kafka에 실제로 붙는지 확인하는 유일한 방법이다.
#
#   ./verify-kafka-reach.sh <데이터서버-private-IP>:19092
#
# 서버2 안에서는 되는데 서버1에서만 안 되면 원인은 대개 advertised listener다.
# 클라이언트는 부트스트랩으로 접속한 뒤 브로커가 알려준 주소로 다시 접속하므로,
# advertised 가 localhost 면 클라이언트가 자기 자신에게 접속하려 한다.
# 이 경우 포트를 열어도 붙지 않고, 방화벽을 아무리 봐도 원인이 안 나온다.
set -Eeuo pipefail

bootstrap="${1:-${KAFKA_BOOTSTRAP_SERVERS:-}}"
kafka_image="${KAFKA_IMAGE:-apache/kafka:3.9.1}"
timeout_seconds="${TIMEOUT_SECONDS:-25}"

if [[ -z "$bootstrap" ]]; then
  echo "usage: $0 <host:port>" >&2
  exit 64
fi

echo "bootstrap: $bootstrap"

if docker run --rm "$kafka_image" \
    timeout "$timeout_seconds" /opt/kafka/bin/kafka-topics.sh --bootstrap-server "$bootstrap" --list; then
  echo "verify-kafka-reach: 통과"
  exit 0
fi

cat >&2 <<'MESSAGE'
verify-kafka-reach: 실패

다음 순서로 좁힌다.
  1) 서버2 안에서 같은 명령이 되는가
     되면 브로커는 정상이고 도달 경로 문제다.
  2) KAFKA_ADVERTISED_HOST 가 서버2의 private IP 인가
     localhost 나 컨테이너 이름이면 서버1에서 재접속이 실패한다.
  3) 포트 바인딩이 127.0.0.1 이 아닌 private IP 인가
  4) UFW 가 서버1의 private IP 를 허용하는가
     sudo ufw allow from <서버1 private IP> to any port <포트> proto tcp
MESSAGE
exit 1
