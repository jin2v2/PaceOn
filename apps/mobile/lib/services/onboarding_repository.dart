/// Setup state associated with the signed-in account.
class OnboardingData {
  const OnboardingData({
    this.step = 0,
    this.setupComplete = false,
    this.nickname,
    this.birthYear,
    this.heightCm,
    this.weightKg,
    this.profileConsentVersion,
    this.personalDataConsentedAt,
    this.healthProfileConsentedAt,
  });
  final int step;
  final bool setupComplete;
  final String? nickname;
  final int? birthYear;
  final double? heightCm, weightKg;
  static const currentProfileConsentVersion = 1;
  final int? profileConsentVersion;
  final int? personalDataConsentedAt, healthProfileConsentedAt;

  bool get hasCurrentPersonalDataConsent =>
      profileConsentVersion == currentProfileConsentVersion &&
      personalDataConsentedAt != null;

  bool get hasCurrentHealthProfileConsent =>
      profileConsentVersion == currentProfileConsentVersion &&
      healthProfileConsentedAt != null;

  bool get hasCurrentProfileConsent =>
      hasCurrentPersonalDataConsent && hasCurrentHealthProfileConsent;

  bool get profileComplete =>
      nickname != null &&
      nickname!.trim().isNotEmpty &&
      birthYear != null &&
      heightCm != null &&
      weightKg != null;

  OnboardingData copyWith({
    int? step,
    bool? setupComplete,
    String? nickname,
    int? birthYear,
    double? heightCm,
    double? weightKg,
    int? profileConsentVersion,
    int? personalDataConsentedAt,
    int? healthProfileConsentedAt,
  }) => OnboardingData(
    step: step ?? this.step,
    setupComplete: setupComplete ?? this.setupComplete,
    nickname: nickname ?? this.nickname,
    birthYear: birthYear ?? this.birthYear,
    heightCm: heightCm ?? this.heightCm,
    weightKg: weightKg ?? this.weightKg,
    profileConsentVersion: profileConsentVersion ?? this.profileConsentVersion,
    personalDataConsentedAt:
        personalDataConsentedAt ?? this.personalDataConsentedAt,
    healthProfileConsentedAt:
        healthProfileConsentedAt ?? this.healthProfileConsentedAt,
  );
}

class ProfileConsentRequiredException implements Exception {
  const ProfileConsentRequiredException();

  @override
  String toString() =>
      'ProfileConsentRequiredException: current profile data consent is required';
}

abstract interface class OnboardingRepository {
  Future<OnboardingData> load();
  Future<void> save(OnboardingData data);
  Future<void> openHealthGuide();
}

abstract interface class NicknameAvailabilityRepository {
  Future<bool> nicknameAvailable(String nickname);
}
