# 러닝 원문 수신·종료 계약

> v1.7.1 / HTTP 2.0.1

1. POST /api/v2/runs에서 run_id·SessionMeta·설정 스냅샷을 저장한다. run_id는 워치 sessionId와 같은 UUID v4다. 서버는 인증·테스트 순서·처방 소유권을 검증한다. 문진은 선택 입력이고 양성 응답은 입문자 분기에 사용한다.
2. POST /runs/{run_id}/chunks는 chunk_id·seq_from/to·messages·phone_events를 받는다. raw payload를 수정하지 않고 receipt/outbox와 폰 이벤트를 같은 트랜잭션에 저장한 뒤 ACK한다. 성공은 모델 보고 생성이 아니라 서버의 영구 수신을 뜻한다.
3. (run_id,chunk_id) 동일 키·동일 본문은 원래 receipt 재사용, 다른 본문은 409다. 네트워크 재전송은 같은 키다. 인증/형식/소유권 검사는 먼저, 품질·기기 샘플 범위 계산은 나중에 한다.
4. Kafka run.raw 릴레이와 레이크 manifest·checksum 커밋을 확인한다. ENDING이 먼저 도착해도 raw_uri 가용 전에는 워커가 대기/재시도한다. 임의 클라이언트 raw_uri를 읽지 않는다.
5. 첫 ACTIVE 이후 ENDING, POST /runs/{run_id}/end 또는 마지막 새 chunk 수신 뒤 10분 timeout으로 run.ended를 만든다. 중복 chunk는 timeout을 연장하지 않는다. RPE 없이 처리하고 RPE/late chunk는 같은 버전 재처리를 예약한다. 종료 후 30분 이내 제공 기준을 관측한다. timeout의 ended_at은 마지막 기기 관측 시각이며 감시자 실행 시각은 운영 열로 분리한다.
6. 보고 준비 전 RunDetail.report_json=null, report_status PENDING/PROCESSING, reward_status/badge_status PENDING이다. 성공 READY는 algo_version/config_hash와 최종 보고를 반환한다. 실패 FAILED는 명시적 오류와 재시도 안내를 반환한다.
7. RPE·늦은 원문·알고리즘 변경 시 입력 revision·사용자 상태 세대를 확인하고 최신 작업만 current를 교체한다. A층 불변 예외, 무효 테스트 격리, 사용자별 재생은 model-integration-contract.md를 따른다.
8. 원본 보관 상한·심박 동의 철회·삭제는 일반 원본 불변보다 우선한다. 탈퇴/기록 tombstone은 수신·claim·커밋·archive 복구마다 확인한다. receipt/원문 hash도 식별 가능한 데이터의 삭제 범위에 포함한다.

HTTP·watch_message·phone_event·run.*·Data Layer의 구체 필드는 기계 스키마를 따른다. ai2 실제 스키마와의 대조는 미완료이며 임시 식별자나 nullable 의미를 모델 원문과 같다고 단정하지 않는다.
