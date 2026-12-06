#!/usr/bin/env bash
# 서버2 최초 1회 부트스트랩. 디렉터리와 외부 네트워크만 만든다.
# 컨테이너 기동, NameNode 포맷, 토픽 생성은 하지 않는다.
#
#   sudo ./bootstrap-server.sh
#
# 소유권은 이미지 실행 UID 기준이다. 이 값이 틀리면 컨테이너가 데이터 디렉터리에
# 쓰지 못하고 기동에 실패한다.
#   apache/kafka:3.9.1   -> 1000:1000 (appuser)
#   apache/hadoop:3.4.1  -> 1000:100  (hadoop:users)
set -Eeuo pipefail

opt_root="/opt/paceon/data-server"
etc_root="/etc/paceon/data-server"
srv_root="${PACEON_DATA_ROOT:-/srv/paceon/data-server}"
owner="${PACEON_CONFIG_OWNER:-ubuntu}"

kafka_uid_gid="1000:1000"
hdfs_uid_gid="1000:100"

if [[ "$(id -u)" -ne 0 ]]; then
  echo "run as root: sudo $0" >&2
  exit 1
fi

# 설정과 compose. 배포가 여기에 파일을 올린다.
for directory in platform prod dev batch monitoring/exporters scripts runbooks; do
  install -d -m 0755 "$opt_root/$directory"
done
chown -R "$owner:$owner" "$opt_root"

# 비밀값. 배포 사용자만 읽는다.
install -d -m 0700 "$etc_root"
chown -R "$owner:$owner" "$etc_root"

# 영구 데이터. docker compose down -v 로 지워지지 않게 named volume 이 아닌 경로다.
install -d -m 0750 "$srv_root"
install -d -m 0750 -o "${kafka_uid_gid%%:*}" -g "${kafka_uid_gid##*:}" "$srv_root/kafka" "$srv_root/kafka/data"
install -d -m 0750 -o "${hdfs_uid_gid%%:*}" -g "${hdfs_uid_gid##*:}" \
  "$srv_root/hdfs" "$srv_root/hdfs/namenode" "$srv_root/hdfs/datanode"
install -d -m 0750 -o "${hdfs_uid_gid%%:*}" -g "${hdfs_uid_gid##*:}" "$srv_root/spark" "$srv_root/spark/tmp" "$srv_root/exports"

# platform compose 가 external 로 참조한다. compose 밖에서 만들어야
# docker compose down 에 함께 지워지지 않는다.
if ! docker network inspect paceon-data-net >/dev/null 2>&1; then
  docker network create paceon-data-net
fi

echo "bootstrap complete"
echo "  opt: $opt_root"
echo "  etc: $etc_root  (env 파일을 0600 으로 배치)"
echo "  srv: $srv_root"
echo
echo "다음 단계"
echo "  1) /etc/paceon/data-server/{platform,prod,dev}.env 작성"
echo "  2) docker compose -f $opt_root/platform/compose.yaml --profile format run --rm namenode-format"
echo "  3) docker compose -f $opt_root/platform/compose.yaml up -d"
