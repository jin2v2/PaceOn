import '../models/home_data.dart';

/// 테스트 러닝 종료 화면 문구.
///
/// 일반 러닝 완료 화면과 문구를 공유하지 않는다. 저쪽은 축하와 보상이 기본인데
/// 테스트는 측정이고, 미달로 끝난 사용자에게 "오늘도 한 걸음 더!"는 어긋난다.
abstract final class TestRunStrings {
  // "30초"는 서버 모델의 정지 허용치(TEST_PAUSE_TOL_S)와 같은 값이다.
  static String startGuide(InitialTest test) {
    const common = '신발끈을 미리 확인해주세요. 신호나 횡단보도가 없는 트랙이나 공원을 추천해요.';
    if (test == InitialTest.easy20) {
      const button =
          '멈춰야 하면 일시정지 버튼을 눌러주세요. 20분 테스트는 버튼 일시정지에 시간 제한이 없고, 누른 동안 운동 시간이 멈춰요.';
      return '$common $button 버튼 없이 10초 이상 멈춘 시간은 합쳐서 30초까지 허용돼요.';
    }
    return '$common 10초 이상 멈춘 시간은 합쳐서 30초까지 허용돼요. 30초를 넘으면 테스트를 다시 해야 해요. 걷기는 정지로 세지 않아요.';
  }

  static String pausedHint(InitialTest test) => test == InitialTest.easy20
      ? '일시정지 중에는 시간이 멈춰요.'
      : '30초 넘게 멈추면 테스트를 다시 해야 해요.';
  static const header = '테스트를 마쳤어요';

  static const validTitle = '이번 테스트를 기록했어요';
  static String validBody(int recorded, int total) =>
      '$total번 중 $recorded번째 테스트가 기록됐어요. 몸 상태를 확인하고 바로 이어서 하거나 원하는 때에 진행할 수 있어요.';
  static const validBodyLast =
      '초기 테스트를 모두 기록했어요. 이제 내 운동 능력을 바탕으로 목표 러닝을 받을 수 있어요.';

  static const awaitingTitle = '목표 시간을 채웠어요';
  static const awaitingBody = '기록이 유효한지 서버가 확인하고 있어요. 이 화면을 나가도 결과는 남아요.';
  static const awaitingRetry = '결과 다시 확인';
  static const awaitingChecking = '확인하고 있어요';

  static const shortTitle = '이번 테스트는 기록되지 않았어요';
  static String shortBody(int targetMinutes) =>
      '$targetMinutes분을 채워야 운동 능력을 계산할 수 있어요. 기록 자체는 러닝 기록에 남지만 테스트로는 인정되지 않아요.';
  static String shortMeasured(String target, String actual) =>
      '목표 $target · 기록 $actual';

  static const invalidTitle = '이번 테스트를 다시 진행해야 해요';
  static String invalidBody(InitialTest test) => test == InitialTest.easy20
      ? '일시정지 버튼 없이 멈춘 시간이 30초를 넘어 기록으로 인정되지 않았어요. 멈춰야 할 때는 일시정지 버튼을 눌러주세요.'
      : '테스트 중 멈춘 시간이 30초를 넘어 기록으로 인정되지 않았어요. 신호나 횡단보도가 없는 코스에서 다시 진행해주세요.';

  static const analysisFailedTitle = '테스트 분석에 실패했어요';
  static const analysisFailedBody =
      '서버에서 결과를 확정하지 못했어요. 이전 러닝 기록은 남아 있으며 같은 테스트를 다시 진행할 수 있어요.';

  static const retry = '이 테스트 다시 하기';
  static const nextTest = '다음 테스트 보기';
  static const goHome = '홈으로';
  static const resultHint = '센서 품질과 상세 수치는 러닝 기록에서 확인할 수 있어요.';

  /// 테스트 중 종료를 확인할 때. 되돌릴 수 있는 마지막 지점이다.
  static const finishQuestion = '테스트를 여기서 멈출까요?';
  static String finishWarning(int targetMinutes) =>
      '$targetMinutes분을 채워야 기록으로 인정돼요. 지금 멈추면 이 테스트를 다시 진행해야 해요.';
  static const finishAnyway = '그래도 멈추기';
}
