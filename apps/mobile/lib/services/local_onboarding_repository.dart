import 'package:flutter/services.dart';

import 'local_account_store.dart';
import 'onboarding_repository.dart';

class LocalOnboardingRepository implements OnboardingRepository {
  LocalOnboardingRepository(this.store);

  final LocalAccountStore store;
  static const _guideChannel = MethodChannel('com.isixs.paceon/onboarding');

  @override
  Future<OnboardingData> load() async {
    final data = await store.readJson('profile');
    if (data == null) return const OnboardingData(step: 1);
    return OnboardingData(
      step: data['step'] as int? ?? 1,
      setupComplete: data['setupComplete'] == true,
      nickname: data['nickname'] as String?,
      birthYear: data['birthYear'] as int?,
      heightCm: (data['heightCm'] as num?)?.toDouble(),
      weightKg: (data['weightKg'] as num?)?.toDouble(),
      profileConsentVersion: data['profileConsentVersion'] as int?,
      personalDataConsentedAt: data['personalDataConsentedAt'] as int?,
      healthProfileConsentedAt: data['healthProfileConsentedAt'] as int?,
    );
  }

  @override
  Future<void> save(OnboardingData data) {
    if (!data.hasCurrentProfileConsent &&
        (data.nickname != null ||
            data.birthYear != null ||
            data.heightCm != null ||
            data.weightKg != null)) {
      throw const ProfileConsentRequiredException();
    }
    return store.writeJson('profile', {
      'step': data.step,
      'setupComplete': data.setupComplete,
      'nickname': data.nickname,
      'birthYear': data.birthYear,
      'heightCm': data.heightCm,
      'weightKg': data.weightKg,
      'profileConsentVersion': data.profileConsentVersion,
      'personalDataConsentedAt': data.personalDataConsentedAt,
      'healthProfileConsentedAt': data.healthProfileConsentedAt,
    });
  }

  @override
  Future<void> openHealthGuide() =>
      _guideChannel.invokeMethod<void>('openHealthGuide');
}
