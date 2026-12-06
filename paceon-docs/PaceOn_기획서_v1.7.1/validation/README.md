# v1.7.1 가이드 정합성 검증

02번 running_model_service_guide를 최우선 기준으로 적용한다. 기존 계약/수신·상태/랭킹·뱃지 검사 43개와 이번 문서 간 모순에 대한 회귀 18개를 실행한다. 심박 양끝 포함, 드리프트 ±2 이상, R1 실패, 선택 문진, 자동 정지, ENDING/timeout, 리포트 null·RPE·폭, 스키마 복제 일치를 확인한다.

model_reference.py는 가이드의 통합 정책을 표현한 직렬 실행 참조 예시다. ranking_reference/badge_reference는 기존 성취 정책 예시다. reference_formulas.py는 제공 계산 명세의 순수 계산 부록으로, 가이드와 일치하는 대표 벡터만 검사한다. 문서 전체/실제 ai2 패키지의 규범 구현으로 삼지 않는다.

61개 통과는 계약과 참조 예시 검증이다. 실제 ai2 134개 테스트·Row/DDL 호환·워커·DB 동시성·실기기·부하를 검증한 결과는 아니다. 코드/DDL 확보 후 가이드 기준으로 대조한다.

```text
python -X utf8 -B -m unittest discover -s validation -p "validate*.py" -v
```
