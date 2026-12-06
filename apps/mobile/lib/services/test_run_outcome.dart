import '../models/home_data.dart';
import '../models/test_run_status.dart';
import 'initial_test_progress.dart';

/// 테스트 러닝 하나의 판정.
///
/// 네 가지를 갈라야 사용자가 할 일이 정해진다. 다시 뛰기, 기다리기, 다음으로
/// 가기, 그리고 다시 뛰기.
enum TestRunOutcome {
  /// 서버 판정이 없고 기기 기록의 활동 시간이 목표에 못 미쳤다.
  tooShort,

  /// 목표 시간은 채웠고 서버 판정을 기다린다.
  awaiting,

  /// 서버가 유효한 기록으로 인정했다.
  valid,

  /// 서버가 무효로 판정했다. 시간은 채웠지만 측정이 부족했다는 뜻이다.
  invalid,

  /// The report for this exact test failed, while test status may still say PROCESSING.
  analysisFailed;

  bool get needsRetry =>
      this == tooShort || this == invalid || this == analysisFailed;
}

/// 테스트 판정을 고른다.
///
/// 서버 판정이 있으면 그것이 먼저다. 서버는 측정 품질까지 보고 앱은 시간만
/// 보므로, 둘이 엇갈리면 서버가 맞다.
///
/// 서버 판정이 없을 때만 워치 시간으로 미달 여부를 안내한다.
TestRunOutcome testRunOutcome({
  required InitialTest test,
  required int? activeSeconds,
  TestStepState? serverState,
  bool reportFailed = false,
}) {
  switch (serverState) {
    case TestStepState.completed:
      return TestRunOutcome.valid;
    case TestStepState.invalid:
      return TestRunOutcome.invalid;
    case null:
      if (reportFailed) return TestRunOutcome.analysisFailed;
      if (activeSeconds != null &&
          activeSeconds <
              initialTestMinutes(test) * 60 - testDurationToleranceSeconds) {
        return TestRunOutcome.tooShort;
      }
      return TestRunOutcome.awaiting;
    default:
      return reportFailed
          ? TestRunOutcome.analysisFailed
          : TestRunOutcome.awaiting;
  }
}
