#!/usr/bin/env bash
# HDFS 왕복과 환경 격리를 함께 확인한다. 서버2 호스트에서 실행한다.
#
#   ./verify-hdfs.sh
#
# 확인하는 것
#   1) WebHDFS 쓰기가 NameNode 307 -> DataNode 본문 전송까지 실제로 끝나는가
#      NameNode 응답 200 만 보고 넘어가면 DataNode 이름 해석 실패를 놓친다.
#   2) 읽은 내용이 쓴 내용과 같은가
#   3) 개발 주체가 운영 경로에 쓰지 못하는가  <- 플랫폼 한 벌 구성의 유일한 강제 수단
set -Eeuo pipefail

network="${PACEON_DATA_NET:-paceon-data-net}"
namenode="${WEBHDFS_URL:-http://namenode:9870}"
curl_image="${CURL_IMAGE:-curlimages/curl:8.11.1}"
prod_user="${PROD_HDFS_USER:-paceon-prod}"
dev_user="${DEV_HDFS_USER:-paceon-dev}"
prod_root="${PROD_HDFS_ROOT:-/paceon/prod}"
dev_root="${DEV_HDFS_ROOT:-/paceon/dev}"
probe="verify-$(date +%s)-$$.json"
payload='{"verify":"webhdfs-roundtrip"}'
failures=0

run_curl() {
  docker run --rm --network "$network" "$curl_image" "$@"
}

check() {
  local label="$1" expected="$2" actual="$3"
  if [[ "$actual" == "$expected" ]]; then
    printf 'ok    %-46s %s\n' "$label" "$actual"
  else
    printf 'FAIL  %-46s got %s, want %s\n' "$label" "$actual" "$expected"
    failures=$((failures + 1))
  fi
}

# 1) 리다이렉트 대상 호스트가 이 위치에서 해석되는지부터 본다.
location="$(run_curl -s -o /dev/null -D - -X PUT \
  "$namenode/webhdfs/v1$prod_root/$probe?op=CREATE&user.name=$prod_user&overwrite=true" \
  | tr -d '\r' | awk '/^[Ll]ocation:/ {print $2}')"
if [[ -z "$location" ]]; then
  echo "FAIL  NameNode가 DataNode로 리다이렉트하지 않았다" >&2
  exit 1
fi
printf 'info  redirect -> %s\n' "${location%%\?*}"

# 2) 쓰기 왕복
code="$(run_curl -s -o /dev/null -L -w '%{http_code}' -X PUT --data-binary "$payload" \
  "$namenode/webhdfs/v1$prod_root/$probe?op=CREATE&user.name=$prod_user&overwrite=true")"
check "prod 주체 -> 운영 경로 쓰기" "201" "$code"

body="$(run_curl -s -L "$namenode/webhdfs/v1$prod_root/$probe?op=OPEN&user.name=$prod_user")"
check "읽은 내용이 쓴 내용과 동일" "$payload" "$body"

# 3) 격리. 개발 주체가 운영 경로에 쓰면 거부되어야 한다.
code="$(run_curl -s -o /dev/null -L -w '%{http_code}' -X PUT --data-binary 'x' \
  "$namenode/webhdfs/v1$prod_root/intrusion-$probe?op=CREATE&user.name=$dev_user&overwrite=true")"
check "dev 주체 -> 운영 경로 쓰기 (거부되어야 함)" "403" "$code"

# 4) 개발 주체는 자기 경로에는 쓸 수 있어야 한다.
code="$(run_curl -s -o /dev/null -L -w '%{http_code}' -X PUT --data-binary 'x' \
  "$namenode/webhdfs/v1$dev_root/$probe?op=CREATE&user.name=$dev_user&overwrite=true")"
check "dev 주체 -> 개발 경로 쓰기" "201" "$code"

# 흔적 정리. 실패해도 검증 결과를 바꾸지 않는다.
run_curl -s -o /dev/null -X DELETE "$namenode/webhdfs/v1$prod_root/$probe?op=DELETE&user.name=$prod_user" || true
run_curl -s -o /dev/null -X DELETE "$namenode/webhdfs/v1$dev_root/$probe?op=DELETE&user.name=$dev_user" || true

if [[ "$failures" -ne 0 ]]; then
  echo "verify-hdfs: $failures 건 실패" >&2
  exit 1
fi
echo "verify-hdfs: 통과"
