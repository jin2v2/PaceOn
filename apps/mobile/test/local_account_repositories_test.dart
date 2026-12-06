import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/screens/my_page_screen.dart';
import 'package:pacepet_flutter/services/local_account_store.dart';
import 'package:pacepet_flutter/services/local_onboarding_repository.dart';
import 'package:pacepet_flutter/services/local_sensor_consent_repository.dart';
import 'package:pacepet_flutter/services/onboarding_repository.dart';
import 'package:pacepet_flutter/services/sensor_consent_repository.dart';

String _token(String accountId) =>
    'e30.${base64Url.encode(utf8.encode(jsonEncode({'sub': accountId})))}.sig';

void main() {
  test(
    'profile and consent survive restart and stay in the OAuth account',
    () async {
      final saved = <String, String>{};
      var token = _token('101');
      LocalAccountStore createStore() => LocalAccountStore(
        accessToken: () async => token,
        read: (key) async => saved[key],
        write: (key, value) async {
          if (value == null) {
            saved.remove(key);
          } else {
            saved[key] = value;
          }
        },
      );

      final profile = LocalOnboardingRepository(createStore());
      final consent = LocalSensorConsentRepository(createStore());
      await profile.save(
        const OnboardingData(
          step: 7,
          setupComplete: true,
          nickname: '첫 계정',
          birthYear: 1998,
          heightCm: 170,
          weightKg: 60,
          profileConsentVersion: OnboardingData.currentProfileConsentVersion,
          personalDataConsentedAt: 12345,
          healthProfileConsentedAt: 12346,
        ),
      );
      await consent.save(const SensorConsent(version: 1, acceptedAt: 12345));

      expect(
        (await LocalOnboardingRepository(createStore()).load()).nickname,
        '첫 계정',
      );
      final receipt = await LocalOnboardingRepository(createStore()).load();
      expect(receipt.hasCurrentProfileConsent, isTrue);
      expect(receipt.personalDataConsentedAt, 12345);
      expect(receipt.healthProfileConsentedAt, 12346);
      expect(
        (await LocalSensorConsentRepository(createStore()).load())?.acceptedAt,
        12345,
      );

      token = _token('202');
      expect((await profile.load()).setupComplete, false);
      expect((await profile.load()).hasCurrentProfileConsent, false);
      expect(await consent.load(), isNull);
      await profile.save(
        const OnboardingData(
          step: 3,
          nickname: '둘째 계정',
          profileConsentVersion: OnboardingData.currentProfileConsentVersion,
          personalDataConsentedAt: 22345,
          healthProfileConsentedAt: 22346,
        ),
      );

      token = _token('101');
      expect((await profile.load()).nickname, '첫 계정');
      expect((await profile.load()).healthProfileConsentedAt, 12346);
      await consent.save(null);
      expect(await consent.load(), isNull);
      token = _token('202');
      expect((await profile.load()).nickname, '둘째 계정');
      expect((await profile.load()).healthProfileConsentedAt, 22346);
    },
  );

  test('account data cannot be read without a valid account token', () async {
    final store = LocalAccountStore(
      accessToken: () async => 'invalid-token',
      read: (_) async => null,
      write: (_, _) async {},
    );
    await expectLater(store.readJson('profile'), throwsStateError);
  });

  testWidgets('my page shows the locally saved profile', (tester) async {
    final saved = <String, String>{};
    final store = LocalAccountStore(
      accessToken: () async => _token('101'),
      read: (key) async => saved[key],
      write: (key, value) async => saved[key] = value!,
    );
    final profile = LocalOnboardingRepository(store);
    await profile.save(
      const OnboardingData(
        step: 7,
        setupComplete: true,
        nickname: '로컬 러너',
        profileConsentVersion: OnboardingData.currentProfileConsentVersion,
        personalDataConsentedAt: 12345,
        healthProfileConsentedAt: 12346,
      ),
    );

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: MyPageScreen(
            localProfile: profile,
            onOpenRunningHistory: () {},
            onOpenSettings: () {},
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('로컬 러너'), findsOneWidget);
    expect(find.text('개발 테스트 중 이 기기에 저장된 정보예요.'), findsOneWidget);
    expect(find.text('내 정보를 불러오지 못했어요.'), findsNothing);
  });

  testWidgets(
    'my page offers settings when this account has no local profile',
    (tester) async {
      final profile = LocalOnboardingRepository(
        LocalAccountStore(
          accessToken: () async => _token('303'),
          read: (_) async => null,
          write: (_, _) async {},
        ),
      );
      var openedSettings = false;
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: MyPageScreen(
              localProfile: profile,
              onOpenRunningHistory: () {},
              onOpenSettings: () => openedSettings = true,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('내 정보를 불러오지 못했어요.'), findsNothing);
      expect(find.text('이 계정의 프로필이 아직 비어 있어요.'), findsOneWidget);
      await tester.tap(find.text('내 정보 입력').last);
      expect(openedSettings, isTrue);
    },
  );
}
