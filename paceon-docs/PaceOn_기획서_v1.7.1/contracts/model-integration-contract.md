# 러닝 모델 통합 계약

> 배포본 v1.7.1 · HTTP 2.0.1 · 새 모델 가이드 연결 기준안

## 1. 적용 자료와 상태

사용자 지정에 따라 모델 동작·입출력·운영 규칙의 최우선 기준은 02번 running_model_service_guide다. 계산 명세·기존 문서·contracts·validation이 다르면 가이드에 맞춘다. references의 원문 우선순위 문장은 출처 기록이며 현재 기획의 우선순위가 아니다.

사용자 제공 running_model_service_guide.md 전체를 02번에 반영했다. 같은 바탕화면에서 가이드가 직접 참조한 running_model_spec_v0.2.md도 확인하여 references에 원문을 보존한다. 원문 안의 코드 작업 지시는 설계 자료이지 이 작업에 대한 별도 명령이 아니다. running_data_storage_design_v0.2.md·ai2/src·sql/schema.sql·원래 contracts/*.schema.json은 현재 미제공이다. 이 폴더의 모델 wire 스키마는 가이드에서 도출한 통합 초안이며 실제 패키지와의 호환 확인 전이다.

원문을 모두 보존하고 달라진 제품 흐름에 매핑했다. 문서 간 차이는 09번에서 관리한다. 계산층의 근거 서지·실기기 성능·134개 테스트 보고는 제공 자료의 주장이고 이번 계약 검사의 결과와 구분한다. 별도로 발견한 running_bigdata_design_v0.1.md는 요청 문서가 아니고 다른 추천 층을 제안하므로 통합 범위로 자동 추가하지 않는다.

## 2. 식별자·단위·버전

| 항목 | 연결 기준 |
|---|---|
| run_id | 기존 클라이언트 생성 UUID v4. watch.sessionId와 1:1, 별도 게임화 clientRunId와 동일한 값 |
| chunk_id/batchId | UUID v4. 폰→서버 chunk와 워치→폰 batch는 다른 재전송 단위 |
| prescription_id | 서버 UUID v4. 앱은 서버가 저장한 불변 처방에 연결 |
| snapshot_id | 모델 결정적 UUID v5. run_id/추천 ID로 대체하지 않음 |
| 시각 | 워치 필드별 epoch ms, API ISO-8601 offset, 저장 UTC. 계산은 기기 측정 시각 |
| 단위 | 모델 m/s·m/min·초/km·m·활동 초/벽시계 초. 소수 보존, UI 변환만 앱 |
| 거리 | DISTANCE_TOTAL 누적 원값을 모델 필터로 처리. 폰 GPS 경로 길이로 보정하지 않음 |
| 게임화 | 원장 meter는 floor(distance_m) 정수, 최고 FULL pace는 양수 half-up 정수 초/km |
| algo_version | YYYY.MM.DD-N. model_versions에 config_json/config_hash·패키지 식별 정보 저장 |
| 입력 세대 | input_revision/활성 generation을 서버 운영 행에 저장. 모델 함수에 미정의 인자를 추가하지 않음 |
| 주간 | 모델 추세는 세션 tz_offset_min, 공개 랭킹·뱃지는 Asia/Seoul. 목적별 별도 키 |

기간별 시간대 변경 처리와 tz_offset_min만으로 서머타임을 표현할 수 없는 한계는 운영 정책에 남긴다. 현재 요청 가이드의 고정 offset 계약을 유지한다. model tier/level과 character level/ranking tier를 같은 DB 열이나 UI 라벨로 합치지 않는다.

## 3. 초기화·처방·시작

가입에서 age/height_cm/weight_kg를 필수로 받고 단위·양수·형식을 검사한다. 사용자 대상 나이 범위와 문진 최종 문안은 출시 결정 항목이며 임의 의학적 연령 제한을 만들지 않는다. 문진 7개 중 양성이면 최대 노력 대신 입문자 경로다. 미응답은 가이드의 선택 입력으로 처리하며 필수화는 권고·미결이다. R1 통과 표준 경로는 R1→R2→R3이며, 가이드에 없는 날짜 간격을 API 필수 조건으로 추가하지 않는다. 재테스트는 12분 1회다. 유효 노력 시간의 −15초 허용·일시정지 없음·GPS 잠금 이후 effort_start_s는 모델 검증을 따른다.

build_session은 요청 zone/available_min과 서버 최신 상태만 읽는다. 클라이언트 state·VDOT·처방 segment를 입력으로 받아 저장하지 않는다. 생성 결과 requested_zone/zone/capped/flags/state_snapshot/version을 보존한다. 처방 시작은 소유권·현재 사용 상태·단일 연결을 사용자 lock에서 검사한다. 재처리가 이미 시작한 처방을 바꾸지 않는다. 테스트 kind에는 일반 처방을 연결하지 않으며 daily에서 prescription_id=null이면 자유 러닝이다.

가이드가 필수/권고/미결로 나눈 모든 입력을 구분한다. distance.source/heartRate.status/cadence는 선택 입력, age는 필수다. 모델의 낮은 품질/무심박 대체 경로를 HTTP validator가 생리 범위 검사로 선제 차단하지 않는다. watch state enum은 현재 11개만 새 입력으로 허용하고 unknown_state 방어는 기존 저장 원본·패키지 내부 재생용이다.

## 4. 수신·종료·재처리

POST chunk의 인증·형식·중복/충돌은 수신층 책임, 품질·stale·활동 시간축은 모델 책임이다. run.raw에는 가이드의 필드만 넣고 phone_events는 같은 receipt 트랜잭션에서 별도 A층 원문 행에 저장한다. 같은 (run_id,t_ms,type,segment_idx)·동일 payload는 중복, 다른 payload는 충돌로 격리한다. user_id는 인증에서 채우며 클라이언트가 타인 ID를 제출하지 않는다.

chunk_id는 원문 hash와 결합하여 멱등 처리하고 seq_from/to는 messages의 최솟값/최댓값과 같아야 한다. 배열 내부 sequence 중복은 400, 청크 간 같은 sequence/같은 원문은 중복 제거, 다른 원문은 충돌이다. sequence 공백은 거부하지 않고 모델 transport_quality_low 평가에 전달한다. ENDING은 마지막 거리 포함 여부를 검사하되 누락 시 원문 보존·품질 플래그 경로를 사용한다.

새 chunk 수락 시 last_chunk_received_at을 갱신한다. 중복 재전송은 timeout을 연장하지 않는다. 10분 동안 종료가 없으면 감시자가 단 한 번 timeout 종료를 기록한다. 명시 종료와 경합하면 같은 논리 종료를 중복 실행하지 않는다. 늦은 정상 ENDING/chunk는 원문 사실을 보완하고 late_chunk 재처리를 예약한다. 기기 시각은 운동 종료시각, 서버 시각은 timeout의 기준으로 분리한다. timeout event의 ended_at도 마지막 기기 관측을 사용하며 감시자 실행 시각을 운동 종료로 넣지 않는다. 첫 ACTIVE 이후 ENDING 수신도 phone_ended 종료 경로로 처리하고 /end·timeout과 중복 발행하지 않는다.

RPE는 첫 값만 기록하고 같은 멱등 요청은 재사용한다. 다른 값 수정은 별도 정책 확정 전 409다. RPE 도착 전 보고를 발행하며 rpe.asked=true다. 같은 버전 재처리는 해당 보고뿐 아니라 바뀐 러닝 뒤의 사용자 상태를 시간순 재생한다. 재시도로 VDOT·부하를 중복 누적하지 않는다.

## 5. DB 커밋·세대·알림

모델 순수 함수 입력의 시각을 외부에서 고정해 결정성을 유지한다. B/C 행의 키·algo_version/config_hash·state source_kind는 02 §7·9를 따른다. run_records·compliance·condition·metrics·report와 snapshot/current 갱신은 사용자 단위 일관성을 갖는다. snapshot은 입력+버전이 바뀌면 새 ID, 같은 입력은 같은 ID로 저장한다. config_hash가 바뀌는데 algo_version을 그대로 재사용하는 배포는 거절한다.

처리 전 입력 revision/generation을 읽고 커밋 시 아직 최신인지 CAS로 확인한다. 오래된 작업은 결과를 current에 적용하지 않고 새 입력으로 재실행한다. algo_change는 새 버전의 행을 생성하고 검증 완료 후 사용자 current/활성 버전을 원자 전환한다. 기존 버전 raw 재생은 감사용으로만 수행하고 최신 UI를 역행시키지 않는다.

run.report.ready payload에는 revision이 없으므로 소비자는 DB의 현재 활성 버전/최신 report_revision을 읽는다. 이벤트 label만으로 성취 지급·상태 갱신·오래된 알림을 확정하지 않는다. 네 모델 토픽은 key=run_id, 메시지 ID/추적 헤더는 운송 메타이며 payload 스키마에 임의 공통 7필드를 추가하지 않는다. 사용자 상태 순서는 Kafka key가 아닌 사용자 lock/rebuild 순서로 보장한다.

## 6. UI와 성취

ReportJson·StateJson·Prescription·WeeklyStats는 02번에 나열된 모든 표시 필드를 포함한다. 표기 라벨은 그대로 유지하고 reason_key/flags는 앱이 문구로 매핑한다. 자유 러닝 verdict.label/score null, 미입력 RPE, 없는 HR·condition·pace는 null을 유지한다. run.report.ready는 내부 Kafka 알림이며 클라이언트는 REST 재조회/추후 정한 push를 사용한다.

1분 스플릿은 활동 시간 60초 단위·마지막 불완전분 제외. 게임화 FULL 1km는 같은 정제 누적 거리에서 별도 산출하며 단위를 혼용하지 않는다. rewardEligible은 보고 성공·비수동 거리·gps_quality 정상·1000m 이상이라는 기존 일반 보상 연결 조건이다. 모델 초기화/상태 업데이트 가능 여부와 별개다. invalid 테스트의 모델 회차 처리와 보상 처리는 별도 평가한다.

`report_json.chart_series`는 결과 그래프 전용 시계열이다. 1분 스플릿과 같은 정제 샘플·활동 시간축에서 `CHART_STEP_S`(5초)마다 `{t, pace, hr}`를 낸다. pace는 점 앞뒤 `CHART_PACE_WINDOW_S`(20초) 구간 거리로, hr은 직전 5초의 유효 심박 평균으로 계산하며 없는 값은 null이다. 판정·VDOT·AI 코멘트 입력에는 쓰지 않는다.

뱃지 catalogVersion2는 기존 25개 코드를 유지한다. 초기화 0/1 및 첫 처방 유효 완료로 온보딩 조건을 교체한다. 같은 run 재처리·버전 변경은 기여를 교체하고 뱃지를 중복 지급하지 않는다. 이미 획득한 v1 뱃지는 보존한다. 신규 획득은 현재 catalogVersion2, 회수는 획득 당시 catalogVersion을 기록한다.

## 7. 개인정보·재현 한계

원본 INSERT-only는 일반 수정 금지 규칙이다. 동의 철회·기록 삭제·탈퇴·보존 기간 만료는 예외다. 심박 철회 후 raw의 HR 필드/사본을 제거하고 심박 유래 상태·보고를 재생한다. 스냅샷 감사 이력에 철회된 심박을 우회 보관하지 않는다. 탈퇴 후 late chunk·워커·outbox·백업 복원은 tombstone을 확인해 재생성을 막는다. 원본 만료 후 전체 로그 재생 보장은 하지 않는다.

## 8. 가이드 기준으로 통일한 해석

- 심박 유효 범위는 40 ≤ HR ≤ 220이며 초당 점프가 15를 초과하면 무효다. 유효율·커버리지 모두 80% 이상이어야 ok다. HTTP 원문 수신은 이 품질 범위로 차단하지 않는다.
- condition은 비율 ≤0.97/≤1.02/≤1.05, 그 초과 또는 디커플링 >5%에서 높음이다. 심박 비용 비율은 실제 심박/기준선 예측 심박이며 패시브의 VO2 비율과 혼용하지 않는다.
- 드리프트는 |패시브 추정−vdot_calib| ≥2.0에서 당일 재테스트다. passive_drift_gt_2라는 기존 키 이름은 유지해도 경계는 가이드의 ‘이상’이다.
- I 총량은 §6.4의 2km 하한을 함께 적용한 max(2,min(10,지난주 km×0.08)) km다. 이는 총량 상한의 하한이며 최소 2km를 반드시 뛰라는 지시가 아니다. 최종 세션 전체 거리 캡(30일 최장×1.10)이 우선한다.
- 모델 불확실 폭 vdot_band/level.band는 ±폭의 숫자 하나다(예: 1.5는 ±1.5). 두 원소 구간 배열로 보내지 않는다. 존 pace_sec_km 배열은 [느림,빠름], hr_bpm 배열은 [낮음,높음]이다.
- SessionMeta의 생략 가능한 prescription_id/effort_start_s는 각각 null/0으로 정규화한다. RPE는 별도 후행 입력이며 user_id는 인증에서 주입한다. 폰 이벤트가 없으면 []로 보내 planned 정렬을 사용한다.
- 폰에서 같은 구간을 다시 진입해도 한 세션 내 구간 순번을 안정적으로 기록한다. 세그먼트 행 PK에는 segment_idx가 포함된다. 상태 snapshot은 추가형이고 current는 캐시 교체다.
- 신규 선택 고도 필드는 현재 수집 범위에서 제외한다. 언덕 완화는 비활성이라는 가이드 한계를 유지한다.

모델이 정의하지 않은 HTTP 상세 타입·운송 버전·보상 하한·공개 랭킹의 한국 주차는 제품 연결 계약이다. 모델 출력과의 실제 호환 검사는 ai2 코드 확보 후 수행하며 그 코드가 가이드와 다르면 가이드 기준으로 정정 대상에 올린다.
