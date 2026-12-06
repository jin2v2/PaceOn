# PaceOn DB 덤프 및 복구 안내

사용자가 최신본으로 제공한 `db-backups.zip`의 개발·운영 덤프를 원본 바이트 그대로 포함했다. 확인일은 2026-09-28이다. 서버에 접속해 이후 백업 유무를 조회한 것은 아니다.

## 포함 파일

| 환경 | 파일 | 원본 DB | 덤프에 기록된 생성 시각 | 크기 |
|---|---|---|---|---:|
| 개발 | `paceon-dev_20260927_233947.dump` | `paceon_dev` | 2026-09-27 23:39:47 | 2,113,889 bytes |
| 운영 | `paceon-prod_20260927_233921.dump` | `paceon_prod` | 2026-09-27 23:39:21 | 67,554 bytes |

시각은 덤프 메타데이터 표기를 그대로 옮겼으며 해당 출력에 타임존은 없다. 파일명·압축 파일 수정 시각을 한국 표준시의 DB 백업 시각으로 간주하지 않는다.

- 원본 DB와 `pg_dump` 버전: **17.11 (Debian 17.11-1.pgdg12+2)**
- 형식: PostgreSQL **CUSTOM**, dump format **1.16-0**, 압축 **gzip**
- 운영 서버에서 전달받은 DB 이미지: `postgres:17.11-bookworm`
- 두 덤프 모두 `public`, `paceon_worker` 스키마 포함

## 확인한 구성과 migration 이력

| 구분 | 개발 덤프 | 운영 덤프 |
|---|---|---|
| TABLE / TABLE DATA 항목 | 각각 18개 | 각각 17개 |
| 객체 소유자 | `paceon_dev_admin` | `paceon_prod_admin` |
| Flyway 버전 이력 | 버전 3의 `BASELINE` — `existing dev schema` | V1 `initial public schema`, V2 `ai comment schema`, V3 `worker pipeline schema` |
| Repeatable 이력 | `badge catalog seed`, `worker views` | `badge catalog seed`, `worker views` |
| Worker 테이블 | `analysis_inputs`, `analysis_checkpoints`, `report_outbox`, `dev_test_override_backups` | `analysis_inputs`, `analysis_checkpoints`, `report_outbox` |

확인한 Flyway 이력의 `success`는 모두 true다. TABLE DATA 항목 수는 테이블별 데이터 구간 수이며 실제 행 수를 뜻하지 않는다. 개발 덤프의 BASELINE을 V1~V3 SQL을 순차 실행한 기록으로 해석하지 않는다. 복구 후 baseline을 새로 만들거나 초기 스키마 SQL을 중복 적용하지 않는다.

## 복구 전 확인

이 파일은 일반 `.sql`이 아니므로 `pg_restore`로 읽는다. 목록 확인은 DB에 연결하지 않는다. 복구에는 원본과 같은 PostgreSQL 17.11 환경을 기준으로 한다. [PostgreSQL pg_restore 문서](https://www.postgresql.org/docs/17/app-pgrestore.html)

```bash
# pg_restore 17.11이 있는 환경에서, exec 디렉터리를 기준으로 실행
pg_restore --version
pg_restore --list db-backups/paceon-dev_20260927_233947.dump
pg_restore --list db-backups/paceon-prod_20260927_233921.dump
sha256sum -c SHA256SUMS.txt
```

개발 덤프와 운영 덤프는 서로 다른 DB에 복구한다. 덤프에는 클러스터 전체의 로그인 역할 생성·비밀번호가 포함되지 않으므로, 원래 소유자를 유지할 때는 해당 역할을 별도로 준비해야 한다. 아래 예시는 새 DB에 복구하면서 객체 소유권을 복구 실행 계정에 부여하는 방식이다. [PostgreSQL pg_dump의 백업 범위](https://www.postgresql.org/docs/17/app-pgdump.html)

## 새 개발 DB에 복구하는 예시

전제: 상위 [실행·빌드·배포 가이드](../PaceOn_실행-빌드-배포_가이드.md) 5.4.2절의 신규 개발 PostgreSQL 17.11 컨테이너가 실행 중이다. 아래는 수동 실행용 예시이며 문서 작성 과정에서 실행하지 않았다.

복구 실행 계정 `$POSTGRES_USER`에는 **DB 생성 권한(`CREATEDB` 또는 슈퍼유저)**이 있어야 한다. 환경변수 이름이나 bootstrap 계정이라는 명칭만으로 실제 권한을 판단하지 않는다. 권한이 없으면 관리자가 새 DB를 생성하고 복구 계정을 소유자로 지정한 뒤, `createdb` 단계를 건너뛰고 복구한다. 템플릿 옵션을 생략해도 DB 생성 권한은 필요하다. [CREATE DATABASE 권한](https://www.postgresql.org/docs/17/sql-createdatabase.html)

`template0`을 명시하는 이유는 `template1`에 추가된 객체가 복구 대상에 섞여 덤프 객체와 충돌하는 것을 방지하기 위해서다. 기본 설정의 `template0`은 `datistemplate=true`여서 `CREATEDB` 권한으로 복제할 수 있다. `datallowconn=false`는 직접 접속을 금지하는 설정이며 복제 금지와 다르다. 서버에서 템플릿 속성을 변경했다면 관리자와 설정을 확인한다. [PostgreSQL 템플릿 DB 설명](https://www.postgresql.org/docs/17/manage-ag-templatedbs.html)

1. 제출 폴더 `exec`를 서버에 복사하고 그 디렉터리로 이동한다.
2. 아래 조회로 실제 계정의 권한과 `template0`의 상태를 확인한다. `rolsuper` 또는 `rolcreatedb`가 true인지 확인한 뒤 다음 단계로 진행한다. 일반 `CREATEDB` 계정은 `template0`의 `datistemplate=true`도 확인한다.
3. API·Worker가 아직 연결하지 않은 **새 DB** `paceon_dev_restore_20260928`을 만든다. 이미 같은 이름의 DB가 있으면 기존 DB를 삭제하지 말고 새 이름을 정해 모든 명령에 동일하게 적용한다.
4. 복구 성공 후 이력·스키마를 확인한 다음 API·Worker의 DB 연결 대상을 결정한다.

```bash
# exec 디렉터리에서. 신규 구축한 개발 DB 컨테이너에만 연결
infra() {
  sudo docker compose --env-file /etc/paceon/service-server/dev-infra.env -f /opt/paceon/service-server/dev/infra/compose.yaml "$@"
}
infra exec -T postgres pg_restore --version

# 기존 DB에 대한 조회만 수행. 출력에서 계정 권한과 템플릿 속성을 확인
infra exec -T postgres sh -c 'psql -v ON_ERROR_STOP=1 --username="$POSTGRES_USER" --dbname=postgres' <<'SQL'
SELECT current_user, rolsuper, rolcreatedb
FROM pg_roles WHERE rolname = current_user;
SELECT datname, datistemplate, datallowconn
FROM pg_database WHERE datname IN ('template0', 'template1');
SQL
```

권한·템플릿 조건을 확인했거나 관리자가 새 DB를 준비한 뒤 다음을 실행한다.

```bash
# 직접 DB를 생성할 권한이 있는 경우에만 실행. 관리자가 이미 만들었다면 생략
infra exec -T postgres sh -c 'createdb --username="$POSTGRES_USER" --maintenance-db=postgres --template=template0 paceon_dev_restore_20260928'

# --no-owner: 복구 실행 계정이 객체 소유자가 됨
# --single-transaction: 복구 중 SQL 오류가 나면 해당 복구 트랜잭션을 취소
infra exec -T postgres sh -c 'pg_restore --username="$POSTGRES_USER" --dbname=paceon_dev_restore_20260928 --no-owner --single-transaction --exit-on-error' < db-backups/paceon-dev_20260927_233947.dump

infra exec -T postgres sh -c 'psql -v ON_ERROR_STOP=1 --username="$POSTGRES_USER" --dbname=paceon_dev_restore_20260928 -c "SELECT version, description, type, success FROM public.flyway_schema_history ORDER BY installed_rank;"'
infra exec -T postgres sh -c 'psql -v ON_ERROR_STOP=1 --username="$POSTGRES_USER" --dbname=paceon_dev_restore_20260928 -c "\dt public.*" -c "\dt paceon_worker.*"'
infra exec -T postgres sh -c 'psql -v ON_ERROR_STOP=1 --username="$POSTGRES_USER" --dbname=paceon_dev_restore_20260928 -c "ANALYZE;"'
```

원본의 별도 runtime 계정·권한 구성을 재현하려면 역할과 접근 권한을 담당자의 설정에 맞춰 추가 대조한다. 신규 예시의 bootstrap 계정으로 복구했다는 사실만으로 기존 계정 구성을 재현했다고 보지 않는다. API를 실행하기 전에 Flyway 이력과 소스 migration을 대조하고, 개발 환경에서 실제 로그인·처방·리포트 조회까지 확인한다.

운영 덤프를 확인할 때도 같은 방식으로 **별도 새 DB** `paceon_prod_restore_20260928`을 만들고, 위 명령의 DB명과 덤프 파일을 운영용으로 함께 바꾼다. 두 덤프를 하나의 DB에 연속 적용하지 않는다. 운영 서비스 DB에 덮어쓰는 명령은 이 안내에 포함하지 않는다.

## 파일 무결성과 검증 범위

Markdown과 `SHA256SUMS.txt`는 `exec/.gitattributes`의 `text eol=lf` 규칙에 맞춰 UTF-8·LF로 저장한다. 문서를 수정하면 같은 규칙으로 저장한 파일을 기준으로 상위 `SHA256SUMS.txt`도 갱신한다. `.dump` 파일에는 개행 변환을 적용하지 않는다.

| 파일 | SHA-256 |
|---|---|
| `paceon-dev_20260927_233947.dump` | `b383edea0f551ce8a0f9fce364be664414da1e0c31ec3bde79e3231224b36a85` |
| `paceon-prod_20260927_233921.dump` | `81bac32d9c9bfc8c0733f69c637f2a3bea759ae4edc62d9ec456f530a96e3985` |

원본 ZIP CRC, 추출 파일의 SHA-256, `pg_restore --list`, 모든 덤프 구간의 SQL 변환 읽기를 통과했다. 검사용 로컬 도구는 `pg_restore 18.6`이며 출력은 폐기하고 DB에는 연결하지 않았다. **실제 PostgreSQL 17.11 DB로의 복구 성공과 앱 동작은 아직 검증하지 않았다.** 파일이 정상적으로 읽힌다는 결과와 실제 복구·서비스 검증은 구분한다.
