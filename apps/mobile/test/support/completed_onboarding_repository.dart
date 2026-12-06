import 'package:pacepet_flutter/services/onboarding_repository.dart';

class CompletedOnboardingRepository implements OnboardingRepository {
  OnboardingData data = const OnboardingData(
    step: 7,
    setupComplete: true,
    nickname: 'runner',
    birthYear: 1997,
    heightCm: 170,
    weightKg: 65,
  );

  @override
  Future<OnboardingData> load() async => data;

  @override
  Future<void> save(OnboardingData value) async => data = value;

  @override
  Future<void> openHealthGuide() async {}
}
