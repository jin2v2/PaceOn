# Spark

`paceon_spark/weekly.py`는 HDFS에 확정된 요약을 실제 PySpark로 집계한다.
최신 revision 선택 → 한국 시간 주차·TEST/TARGET 구분 → 횟수/거리/시간 합산 순서다.
결과는 HDFS Parquet와 입력 fingerprint가 포함된 manifest로 저장한다.

현재 앱용 `--contract-version 2`는 종료 관측 수·실수 거리·활동 시간을 집계한다.
날짜 누락은 `week_start=null`로 남기며 유효 판정·이동 시간·기간 평균 심박은 만들지 않는다.
기존 ERD 합성 샘플 집계는 버전 1로 보존한다.

`aggregate_run_results_weekly`는 새 ERD의 `run_sessions + run_results` READY projection을 입력으로 받아
리포트 API의 `run_count`, 거리, 시간, 가중 평균 페이스를 계산한다. 재분석 행은 최신 `processed_at` 한 건만 사용한다.
실제 DB 조회와 적재는 백엔드 저장 책임이 확정된 뒤 연결한다.

`publication.py`가 입력 fingerprint·시간대·집계 버전으로 작업을 식별하고 검증된 결과를 재사용한다.
수정·지연 입력은 전체 snapshot을 재계산하며, 동시 실행은 하나의 불변 manifest만 공개한다.
출력 검증은 Parquet 전체를 드라이버 메모리에 읽지 않고 파일 상태·파일시스템 checksum·footer range read를 사용한다.
`--plan-only`로 범위, `--status`로 현재 snapshot 결과 준비 상태를 조회한다.
실행·재실행 명령과 장애 복구/지표는 [운영 안내](../README.operations.md)에 정리했다.
로컬 `local[2]` batch이며 정기 스케줄 등록·다중 호스트 배포·백엔드 결과 반영은 아직 없다.
[앱 결과 실행 안내](../README.app-summary.md).
[실제 청크 실행 안내](../README.raw-run.md).
