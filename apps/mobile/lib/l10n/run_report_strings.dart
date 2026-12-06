abstract final class RunReportStrings {
  static const summary = '오늘의 러닝 기록';
  static const watchSummary = '워치 기록 · 분석 후 수치가 달라질 수 있어요';
  static const confirmedSummary = '분석이 완료된 기록';
  static String distanceMismatch(String watchKm, String analysisKm) =>
      '워치 기록 $watchKm km · 분석 결과 $analysisKm km. 거리 차이가 커서 분석 결과를 다시 확인해 주세요.';
  static String distanceComparison(
    String watchKm,
    String analysisKm,
    String percent,
  ) => '워치 $watchKm km · 분석 $analysisKm km ($percent% 차이)';
  static const activeTime = '활동 시간';
  static const averageHeartRate = '평균 심박 bpm';
  static const newBadgesTitle = '새 뱃지를 획득했어요!';
  static const newBadgesChecking = '새로 획득한 뱃지를 확인하고 있어요';
  static const newBadgesFailed = '새 뱃지를 불러오지 못했어요.';
  static const retry = '다시 시도';
  static const aiComment = '오늘 러닝 해설';
  static const aiCommentPending = '오늘 러닝 해설을 만들고 있어요';
  static const aiCommentPendingHint = '잠시 뒤 이 화면에 나타나요. 지금 나가도 기록은 그대로예요.';
  static const aiCommentDelayed = '해설 준비가 평소보다 오래 걸리고 있어요';
  static const aiCommentDelayedHint = '나중에 다시 확인하거나 지금 결과를 다시 조회해 주세요.';
  static const aiCommentFailed = '해설을 불러오지 못했어요.';
  static const aiCommentSections = {
    'today': '오늘의 러닝',
    'character': '이번 러닝의 특징',
    'vs_usual': '평소와 비교',
    'trend': '기록 추세',
  };
  static const nextSuggestion = '다음 세션 제안';
  static const nextSuggestionApply = '이대로 설정';
  static const nextSuggestionMatched = '제안과 같은 목표예요';
  static String nextSuggestionGoal(String zone, int minutes) =>
      '$zone · $minutes분';
  static const condition = '오늘의 컨디션';
  static const conditionExcluded = '오늘은 능력 평가에서 제외했어요. 충분히 회복한 뒤 다시 달려보세요.';
  static const level = '예상 기록 변화';
  static const levelUnchanged = '유지';
  static const levelHint = '러닝 능력의 변화예요. 캐릭터 레벨과는 달라요.';
  static const segments = '계획 vs 실제';
  static const segmentLabels = {
    'WU': '준비 러닝',
    'CD': '마무리 러닝',
    'E': '편안한 러닝',
    'M': '지속 러닝',
    'T': '템포 러닝',
    'I': '인터벌',
    'jog': '회복 조깅',
  };
  static const passed = '목표 범위 안';
  static const notPassed = '목표 범위 밖';
  static const notEvaluated = '판정 대상 아님';
  static const next = '다음 러닝 안내';
  static const charts = '분 단위 러닝 흐름';
  static const paceChart = '페이스 /km';
  static const heartRateChart = '심박 bpm';
  static const chartsSeries = '러닝 흐름';
  static const chartHint = '활동 시간 1분 단위 · 빈 구간은 측정값이 없어요. 점선은 일시정지예요.';
  static const chartSeriesHint =
      '활동 시간 5초 간격 · 페이스는 앞뒤 20초 평균이에요. 점선은 일시정지예요.';
  static const paceFasterUp = '위로 갈수록 빠름';
  static const chartTimeAxis = '가로축 · 활동 시간 (일시정지 제외)';
  static const chartSelectHint =
      '그래프를 누르거나 좌우로 밀면 그 시점의 페이스와 심박이 여기에 보여요.';
  static String chartSelectedTime(int seconds) =>
      '${seconds ~/ 60}분 ${(seconds % 60).toString().padLeft(2, '0')}초';
  static const chartProvisionalHint =
      '활동 시간 1분 단위 · 기기에서 바로 계산한 잠정값이에요. 서버 분석이 끝나면 '
      'GPS·심박 보정을 거친 값으로 바뀌어요.';
  static const chartEmpty = '표시할 분 단위 측정값이 없어요.';
  static const chartDetails = '분 단위 수치 보기';
  static const notes = '기록 데이터 안내';
  static const rpeAgain = '얼마나 힘들었는지 알려주기';
  static const rpeUpdateHint = '응답을 추가하면 분석 결과가 갱신될 수 있어요.';
  static const delayed = '분석이 평소보다 오래 걸리고 있어요';
  static const delayedHint = '기록은 보관되어 있어요. 이 화면을 나가도 나중에 다시 확인할 수 있어요.';
  static const checking = '새 분석 결과를 확인하고 있어요';
  static const retained = '마지막으로 받은 분석 결과를 표시하고 있어요.';
  static const saveAndEnd = '저장하고 종료';
  static const rpeTestQuestion = '끝까지 최대로 뛰었나요?';
  static const rpeTestHint = '최대 노력보다 여유가 있었다면 이번 테스트는 참고용으로 기록될 수 있어요.';
  static const rpeChoices = {
    0: ('전혀 힘들지 않음', '휴식과 비슷했어요'),
    1: ('매우 편함', '아주 가볍게 움직였어요'),
    2: ('편함', '계속 대화하면서 뛸 수 있었어요'),
    3: ('약간 힘듦', '편하지만 운동하는 느낌이었어요'),
    4: ('조금 힘듦', '짧은 문장 정도는 말할 수 있었어요'),
    5: ('힘듦', '대화가 점점 어려워졌어요'),
    6: ('꽤 힘듦', '몇 마디만 겨우 나왔어요'),
    7: ('매우 힘듦', '한두 단어만 말할 수 있었어요'),
    8: ('많이 힘듦', '말하기 어려웠어요'),
    9: ('극도로 힘듦', '거의 한계에 가까웠어요'),
    10: ('최대한 힘듦', '더는 못 뛸 것 같았어요'),
  };
  static const reasons = {
    'all_segments_in_range': '모든 구간을 목표 범위 안에서 달렸어요.',
    'segments_partially_out_of_range': '일부 구간이 목표 페이스를 벗어났어요.',
    'main_set_incomplete': '주요 구간을 모두 마치지는 못했어요.',
    'too_fast': '목표보다 빠르게 달렸어요',
    'too_slow': '목표보다 천천히 달렸어요',
    'cut_short': '계획보다 일찍 마쳤어요',
    'paused_often': '일시정지가 잦았어요',
    'hr_below_usual': '같은 페이스에서 평소보다 심박 부담이 낮았어요.',
    'hr_as_usual': '평소와 비슷한 심박 반응을 보였어요.',
    'hr_slightly_above_usual': '평소보다 심박 부담이 조금 높았어요.',
    'hr_well_above_usual': '평소보다 심박 부담이 높았어요.',
    'hr_drift_high': '후반으로 갈수록 심박 부담이 높아졌어요.',
    'no_hr': '심박 기록이 없어 컨디션을 분석하지 못했어요.',
    'hr_quality_low': '심박 기록이 부족해 분석에 제한이 있어요.',
    'hr_quality_none': '심박 기록이 없어요.',
    'no_baseline': '평소 컨디션을 비교할 기록을 모으고 있어요.',
    'insufficient_steady_hr': '안정적으로 달린 구간이 부족해 컨디션을 분석하지 못했어요.',
    'gps_quality_low':
        '거리 측정값에 급격한 변화가 있어 일부 증가분을 분석에서 제외했어요. 워치 거리와 분석 거리가 다를 수 있어요.',
    'session_truncated': '러닝 기록 일부가 누락되어 있어요.',
    'rpe_missing': '얼마나 힘들었는지 알려주면 분석에 도움이 돼요.',
    'alignment_planned': '구간 전환 기록이 없어 계획된 시간을 기준으로 비교했어요.',
  };
  static String plannedActual(String planned, String actual) =>
      '목표 $planned /km · 실제 $actual /km';
  static String tolerance(String fast, String slow) =>
      '허용 범위 $fast ~ $slow /km';
  static String raceChange(String distance, String before, String after) =>
      '$distance 예상  $before → $after';
  static String maxDistance(double km) =>
      '다음 러닝은 최대 ${km.toStringAsFixed(2)}km';
  static String weekDistance(double km) => '이번 주 ${km.toStringAsFixed(2)}km';
  static String weekSessions(int count) => '$count회 달렸어요';
  static String testCountdown(int days) =>
      days <= 0 ? '재테스트할 때가 되었어요' : '재테스트까지 $days일';
  static String minute(int minute) => '$minute분';
  static String pause(String time, String duration, bool automatic) =>
      '$time · ${automatic ? '자동' : '수동'} 일시정지 $duration';
}
