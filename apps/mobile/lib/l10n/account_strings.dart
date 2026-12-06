class AccountStrings {
  const AccountStrings._();

  static const retry = '다시 시도';
  static const profileLoadFailed = '내 정보를 불러오지 못했어요.';
  static const profileSummary = '달린 기록과 나의 성장을 한눈에 확인해요.';
  static const localProfileNotice = '개발 테스트 중 이 기기에 저장된 정보예요.';
  static const localProfileTitle = '내 정보';
  static const localProfileMissing = '이 계정의 프로필이 아직 비어 있어요.';
  static const openSettings = '내 정보 입력';
  static const runnerStatePending = '러너 상태 분석 중';
  static const noEarnedBadges = '아직 획득한 뱃지가 없어요.';
  static const badgeFallback = '뱃지';
  static const rankingLoadFailed = '랭킹을 불러오지 못했어요.';
  static const noWeeklyRanking = '이번 주 집계된 러닝이 없어요.';
  static const runnerFallback = '러너';

  static String runnerTier(Object? tier) => '러너 티어 · ${runnerTierLabel(tier)}';

  /// The runner model exposes stable English protocol values. Keep those
  /// values out of the Korean presentation layer while preserving unknown
  /// future values so the UI remains informative when the contract expands.
  static String runnerTierLabel(Object? tier) {
    final value = tier?.toString().trim() ?? '';
    return switch (value.toLowerCase()) {
      'beginner' => '입문',
      'intermediate' => '중급',
      'advanced' => '상급',
      _ => value,
    };
  }

  static String tier(Object? tier) => '티어 $tier';
}
