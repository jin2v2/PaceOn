import 'package:flutter/services.dart';

import 'onboarding_repository.dart';
import 'paceon_backend_api.dart';

class ApiOnboardingRepository
    implements OnboardingRepository, NicknameAvailabilityRepository {
  ApiOnboardingRepository({
    required this.api,
    required this.heartRateConsent,
    required this.pendingProfile,
  });

  final PaceOnBackendApi api;
  final bool Function() heartRateConsent;
  // The profile API currently exposes only heart-rate consent. Keep the two
  // profile consent receipts separately in account-scoped secure storage.
  final OnboardingRepository pendingProfile;
  static const _guideChannel = MethodChannel('com.isixs.paceon/onboarding');
  OnboardingData? _lastSynced;

  @override
  Future<OnboardingData> load() async {
    final profile = await api.profile();
    final pending = await pendingProfile.load();
    if (profile['profile_completed'] != true) {
      _lastSynced = null;
      return pending.copyWith(
        step: pending.hasCurrentProfileConsent ? pending.step.clamp(2, 7) : 1,
        setupComplete: false,
      );
    }
    final server = OnboardingData(
      step: 7,
      setupComplete: true,
      nickname: profile['nickname'] as String?,
      birthYear: profile['birth_year'] as int?,
      heightCm: (profile['height_cm'] as num?)?.toDouble(),
      weightKg: (profile['weight_kg'] as num?)?.toDouble(),
      profileConsentVersion: pending.profileConsentVersion,
      personalDataConsentedAt: pending.personalDataConsentedAt,
      healthProfileConsentedAt: pending.healthProfileConsentedAt,
    );
    _lastSynced = server;
    return server;
  }

  @override
  Future<void> save(OnboardingData data) async {
    if (!data.hasCurrentProfileConsent &&
        (data.nickname != null ||
            data.birthYear != null ||
            data.heightCm != null ||
            data.weightKg != null)) {
      throw const ProfileConsentRequiredException();
    }
    // Persist the receipt before sending any profile fields to the server.
    await pendingProfile.save(data);
    if (data.setupComplete) {
      final previous = _lastSynced;
      if (previous?.setupComplete != true) {
        await api.completeProfile(
          nickname: data.nickname!,
          birthYear: data.birthYear!,
          heightCm: data.heightCm!,
          weightKg: data.weightKg!,
          heartRateConsent: heartRateConsent(),
        );
      } else {
        if (previous?.nickname != data.nickname) {
          await api.updateNickname(data.nickname!);
        }
        if (previous?.birthYear != data.birthYear ||
            previous?.heightCm != data.heightCm ||
            previous?.weightKg != data.weightKg) {
          await api.updateBodyProfile(
            birthYear: previous?.birthYear == data.birthYear
                ? null
                : data.birthYear,
            heightCm: previous?.heightCm == data.heightCm
                ? null
                : data.heightCm,
            weightKg: previous?.weightKg == data.weightKg
                ? null
                : data.weightKg,
          );
        }
      }
      _lastSynced = data;
    }
  }

  @override
  Future<bool> nicknameAvailable(String nickname) =>
      api.nicknameAvailable(nickname);

  @override
  Future<void> openHealthGuide() =>
      _guideChannel.invokeMethod<void>('openHealthGuide');
}
