# Pace On 기획서 v1.7.1

02번을 새 러닝 모델 서비스 가이드 전체로 교체하고 초기 테스트·존/시간 처방·리포트·상태·RPE 재처리·새 수집 흐름을 전체 기획에 반영했다. 03 TTS, 04 캐릭터/주간 랭킹, 뱃지 6개 카테고리·25종은 연결 조건을 갱신해 유지한다.

HTTP 23 path / 27 operation, Kafka 12종, Data Layer 4종, 모델 입력 2종. HTTP2.0.1 /api/v2, bridgeVersion4. 문서별 역할은 00번, 미결은 09번, 의미/형식은 contracts, 실행 검증은 validation을 따른다. references는 새 입력 원문이다.

현재 모델 계약은 실제 ai2 스키마·DDL 대조 전 초안이다. 가이드에 보고된 모델 134개 테스트·실기기 캡처와 이번 문서/계약 검증은 구분한다. 결과·한계는 검토_및_변경_결과.md에 기록한다.

```text
python -B -m unittest discover -s validation -p "validate*.py" -v
```

사용자 지정에 따라 모델 동작·입출력·운영 규칙의 최우선 기준은 02번 running_model_service_guide다. 계산 명세·기존 문서·contracts·validation이 다르면 가이드에 맞춘다. references의 원문 우선순위 문장은 출처 기록이며 현재 기획의 우선순위가 아니다.
