# Hadoop HDFS

`paceon_hadoop/storage.py`는 WebHDFS 입출력, `raw_lake.py`는 실제 원본 청크 object·manifest,
`summary_lake.py`는 이전 요약 Parquet·manifest를 담당한다.
Spark에는 checksum 확인을 통과한 commit 목록만 전달한다. 구버전과 최신 버전은 별도로 보존한다.
storage 구현은 이전 원본 실험에서 검증한 연결 방식을 이 폴더에 독립적으로 가져왔다.
새 요약 런타임은 `raw-sink` 패키지를 설치하거나 불러오지 않는다.

v2는 실수 거리·활동 시간·nullable 평균값을 보존한다. v1과 v2는 다른 HDFS 루트를 사용한다.
[앱 결과 실행 안내](../README.app-summary.md). HDFS 서버 설정은 `infrastructure/data-server/hadoop`에서 관리한다.

`raw_lake.py`는 백엔드 `run.raw`의 `(run_id, run_session_id, batch_id)` 소유권·충돌과
내장 `raw_batch` 메타데이터, object checksum 및 `run.ended.last_sequence/total_sample_count` 완결성을 검사한다.
세부 실행은 [실제 청크 실행 안내](../README.raw-run.md)를 참고한다.
