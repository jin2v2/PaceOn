abstract final class HistoryStrings {
  static const title = '러닝 기록';
  static const more = '더 보기';
  static const subtitle = '언제, 얼마나 달렸는지 한눈에';
  static const all = '전체';
  static const local = 'PaceOn';
  static const samsung = 'Samsung Health';
  static const connect = 'Health Connect';
  static const running = '일반 러닝';
  static const distance = '거리';
  static const duration = '운동 시간';
  static const elapsed = '경과 시간';
  static const pace = '평균 페이스';
  static const missing = '기록 없음';
  static const unknownDate = '날짜 정보 없음';
  static const empty = '아직 러닝 기록이 없어요';
  static const emptyHint = '러닝을 마치거나 삼성헬스 기록을 가져오면 여기에 모여요.';
  static const filterEmpty = '이 출처의 기록은 아직 없어요';
  static const retry = '다시 불러오기';
  static const partial = '일부 기록을 불러오지 못했어요. 확인된 기록부터 보여드려요.';
  static const openFailed = '기록을 열지 못했어요. 다시 눌러주세요.';
  static const loading = '러닝 기록을 불러오고 있어요';
  static const sourceHelp =
      'PaceOn은 워치로 측정한 기록, Samsung Health는 가져온 기록이에요. 같은 러닝을 여러 경로로 가져오면 각각 표시돼요.';
  static const sourceInfo = '기록 출처 안내';
  static const close = '닫기';
  static const detail = '상세 기록 보기';
  static String count(int count) => '$count개의 러닝';
  static String test(String code, String label) => '초기 테스트 $code · $label';
  static String month(DateTime date) => '${date.year}년 ${date.month}월';
  static String date(DateTime date) =>
      '${date.month}월 ${date.day}일 (${['월', '화', '수', '목', '금', '토', '일'][date.weekday - 1]}) · ${date.hour.toString().padLeft(2, '0')}:${date.minute.toString().padLeft(2, '0')}';
}
