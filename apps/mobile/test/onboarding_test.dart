import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/app.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/models/home_data.dart';
import 'package:pacepet_flutter/models/profile_field.dart';
import 'package:pacepet_flutter/screens/google_login_screen.dart';
import 'package:pacepet_flutter/screens/onboarding_screen.dart';
import 'package:pacepet_flutter/screens/profile_consent_dialog.dart';
import 'package:pacepet_flutter/screens/onboarding_splash_screen.dart';
import 'package:pacepet_flutter/screens/initial_test_screen.dart';
import 'package:pacepet_flutter/services/auth_session.dart';
import 'package:pacepet_flutter/services/onboarding_repository.dart';
import 'package:pacepet_flutter/services/initial_test_progress.dart';
import 'package:pacepet_flutter/services/home_repository.dart';
import 'package:pacepet_flutter/services/local_home_repository.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';
import 'package:pacepet_flutter/services/paceon_backend_api.dart';
import 'package:pacepet_flutter/services/sensor_consent_repository.dart';
import 'package:pacepet_flutter/services/wear_sync_service.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/onboarding_design.dart';

import 'running_test.dart' show MemoryRunStore, FakeRunningWatch;
import 'widget_test.dart' show stubNativeChannels;

class MemoryOnboarding implements OnboardingRepository {
  OnboardingData data = const OnboardingData();
  bool fail = false;
  Completer<void>? pending;
  int writes = 0;
  @override
  Future<OnboardingData> load() async => data;
  @override
  Future<void> save(OnboardingData value) async {
    writes++;
    await pending?.future;
    if (fail) throw StateError('full');
    data = value;
  }

  @override
  Future<void> openHealthGuide() async {}
}

class FlakyOnboarding extends MemoryOnboarding {
  int failuresRemaining = 0;
  int reads = 0;

  @override
  Future<OnboardingData> load() async {
    reads++;
    if (failuresRemaining-- > 0) {
      throw PlatformException(code: 'SETUP_READ_FAILED');
    }
    return super.load();
  }
}

class PendingOnboarding extends MemoryOnboarding {
  final result = Completer<OnboardingData>();

  @override
  Future<OnboardingData> load() => result.future;
}

class VisualCredentials implements AuthCredentialStore {
  @override
  Future<String?> accessToken() async => null;

  @override
  Future<String?> refreshToken() async => null;

  @override
  Future<void> clear() async {}

  @override
  Future<String> deviceId() async => '00000000-0000-4000-8000-000000000001';

  @override
  Future<void> save({
    required String accessToken,
    required String refreshToken,
  }) async {}
}

class VisualGoogle implements GoogleIdTokenProvider {
  @override
  Future<String> authenticate() async => 'visual-token';
}

class TestResultsWatch extends FakeRunningWatch {
  final results = <String, WearStoredRunResult>{};
  @override
  Future<WearStoredRunResult?> result(String id) async => results[id];
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  late MemoryOnboarding repository;
  late MemoryRunStore store;
  late TestResultsWatch watch;
  late RunningController running;
  setUp(() {
    repository = MemoryOnboarding();
    store = MemoryRunStore();
    watch = TestResultsWatch();
    running = RunningController(
      store: store,
      watch: watch,
      consentRepository: store.consentRepository,
    );
  });
  tearDown(() async {
    running.dispose();
    await watch.stream.close();
  });

  Future<void> setup(
    WidgetTester tester, {
    OnboardingData data = const OnboardingData(),
    ValueChanged<OnboardingData>? done,
    Future<bool> Function()? onExit,
    bool profileConsented = true,
  }) async {
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: OnboardingScreen(
          initial: profileConsented && data.step > 1
              ? data.copyWith(
                  profileConsentVersion:
                      OnboardingData.currentProfileConsentVersion,
                  personalDataConsentedAt: 12345,
                  healthProfileConsentedAt: 12346,
                )
              : data,
          repository: repository,
          running: running,
          onDone: done ?? (_) {},
          onExit: onExit,
        ),
      ),
    );
    await tester.pumpAndSettle();
  }

  void record(
    String id,
    InitialTest test,
    int day, {
    int? seconds,
    bool finalData = true,
  }) {
    store.documents[id] = {
      'sessionId': id,
      'phase': 'ended',
      'startedAt': DateTime(2026, 9, day).millisecondsSinceEpoch,
      'goal': {'test': test.name},
    };
    watch.results[id] = WearStoredRunResult(
      sessionId: id,
      distanceMeters: 1000,
      activeDurationSeconds: seconds ?? initialTestMinutes(test) * 60,
      isFinal: finalData,
    );
  }

  test(
    'final full-duration tests in order can advance on the same day',
    () async {
      record('short', InitialTest.easy20, 10, seconds: 5);
      record('pending', InitialTest.easy20, 11, finalData: false);
      record('r2-early', InitialTest.effort6, 11);
      expect((await InitialTestProgress.load(store, watch)).recorded, 0);
      record('r1', InitialTest.easy20, 12);
      record('r2-same-day', InitialTest.effort6, 12);
      var progress = await InitialTestProgress.load(store, watch);
      expect(progress.recorded, 2);
      expect(progress.next, InitialTest.effort12);
      record('r3', InitialTest.effort12, 12);
      progress = await InitialTestProgress.load(store, watch);
      expect(progress.next, isNull);
      expect(progress.recorded, 3);
    },
  );

  testWidgets(
    'temporary setup read failure retries without changing saved data',
    (tester) async {
      stubNativeChannels(tester);
      final saved = const OnboardingData(
        step: 7,
        setupComplete: true,
        nickname: 'runner',
        birthYear: 1995,
        heightCm: 168.5,
        weightKg: 60,
      );
      final flaky = FlakyOnboarding()
        ..data = saved
        ..failuresRemaining = 1;
      await tester.pumpWidget(
        PacePetApp(
          homeRepository: SampleHomeRepository(),
          onboardingRepository: flaky,
          startupSplashMinimum: Duration.zero,
        ),
      );
      await tester.pump(const Duration(milliseconds: 150));
      await tester.pumpAndSettle();
      expect(flaky.reads, 2);
      expect(flaky.writes, 0);
      expect(flaky.data, same(saved));
      expect(find.byType(OnboardingScreen), findsNothing);
      expect(find.textContaining('처음 설정을 불러오지 못했어요'), findsNothing);
    },
  );

  testWidgets('retry button reloads saved setup after repeated read failures', (
    tester,
  ) async {
    stubNativeChannels(tester);
    final saved = const OnboardingData(
      step: 7,
      setupComplete: true,
      nickname: 'runner',
      birthYear: 1995,
      heightCm: 168.5,
      weightKg: 60,
    );
    final flaky = FlakyOnboarding()
      ..data = saved
      ..failuresRemaining = 3;
    await tester.pumpWidget(
      PacePetApp(
        homeRepository: SampleHomeRepository(),
        onboardingRepository: flaky,
        startupSplashMinimum: Duration.zero,
      ),
    );
    await tester.pump(const Duration(milliseconds: 150));
    await tester.pump(const Duration(milliseconds: 300));
    await tester.pumpAndSettle();
    expect(find.byType(FilledButton), findsOneWidget);
    flaky.failuresRemaining = 0;
    await tester.tap(find.byType(FilledButton));
    await tester.pumpAndSettle();
    expect(flaky.reads, 4);
    expect(flaky.writes, 0);
    expect(flaky.data, same(saved));
    expect(find.byType(OnboardingScreen), findsNothing);
  });

  test(
    'saved initial test remains a test when loading the home goal',
    () async {
      store.documents['draft'] = {
        'phase': 'ready',
        'goalConfigured': true,
        'goalDate': '2026-09-15',
        'goal': {'test': 'effort6', 'minutes': 6, 'zone': 'Z2'},
      };
      final data = await LocalHomeRepository(
        store: store,
        watch: watch,
        clock: () => DateTime(2026, 9, 15),
      ).load();
      expect(data.nextTest, InitialTest.effort6);
    },
  );

  testWidgets(
    'one field at a time, validation, durable resume and save failure',
    (tester) async {
      await setup(tester, data: const OnboardingData(step: 3));
      expect(find.byType(TextField), findsOneWidget);
      await tester.enterText(find.byType(TextField), '1899');
      await tester.tap(find.text('다음'));
      await tester.pumpAndSettle();
      expect(find.textContaining('사이의 연도를 입력해주세요.'), findsOneWidget);
      await tester.enterText(find.byType(TextField), '1997');
      repository.fail = true;
      await tester.tap(find.text('다음'));
      await tester.pumpAndSettle();
      expect(find.textContaining('저장하지 못했어요'), findsOneWidget);
      expect(repository.data.step, 0);
      repository.fail = false;
      await tester.tap(find.text('다음'));
      await tester.pumpAndSettle();
      expect(repository.data.step, 4);
      expect(repository.data.birthYear, 1997);
      await tester.pumpWidget(const SizedBox());
      await setup(tester, data: await repository.load());
      expect(find.text('키를 알려주세요'), findsOneWidget);
      await tester.tap(find.byTooltip('이전'));
      await tester.pumpAndSettle();
      expect(
        tester.widget<TextField>(find.byType(TextField)).controller!.text,
        '1997',
      );
    },
  );

  testWidgets('double tap cannot skip a step and required setup cannot defer', (
    tester,
  ) async {
    await setup(tester);
    repository.pending = Completer<void>();
    await tester.tap(find.text('처음 시작하기'));
    await tester.tap(find.text('처음 시작하기'));
    expect(repository.writes, 1);
    repository.pending!.complete();
    await tester.pumpAndSettle();
    expect(find.text('홈으로 가기'), findsNothing);
    expect(repository.data.step, 1);
    expect(repository.data.setupComplete, false);
  });

  testWidgets('sensor consent button reflects the saved consent state', (
    tester,
  ) async {
    await setup(tester, data: const OnboardingData(step: 1));

    expect(find.text('심박·운동 기록 이용 안내와 동의 ›'), findsOneWidget);
    expect(find.byIcon(Icons.check_circle_rounded), findsNothing);

    store.consentRepository.value = SensorConsent(
      version: SensorConsent.currentVersion,
      acceptedAt: DateTime(2026, 9, 19).millisecondsSinceEpoch,
    );
    await running.refreshConsent();
    await tester.pump();

    expect(find.text('심박·운동 기록 동의 완료 · 확인·변경'), findsOneWidget);
    expect(find.byIcon(Icons.check_circle_rounded), findsOneWidget);
    final button = tester.widget<OutlinedButton>(
      find.descendant(
        of: find.byKey(const ValueKey('sensor-consent-button')),
        matching: find.byType(OutlinedButton),
      ),
    );
    expect(
      button.style?.backgroundColor?.resolve(<WidgetState>{}),
      OnboardingColors.lavender,
    );
  });

  testWidgets(
    'profile fields require two explicit consents before collection',
    (tester) async {
      await setup(
        tester,
        data: const OnboardingData(step: 4),
        profileConsented: false,
      );
      expect(find.byType(TextField), findsNothing);
      await tester.tap(find.text('다음'));
      await tester.pumpAndSettle();
      expect(find.byType(ProfileConsentDialog), findsOneWidget);
      final accept = find.byKey(const ValueKey('profile-consent-accept'));
      expect(tester.widget<FilledButton>(accept).onPressed, isNull);
      final personal = find.byKey(const ValueKey('personal-data-consent'));
      await tester.ensureVisible(personal);
      await tester.tap(personal);
      await tester.pumpAndSettle();
      expect(tester.widget<FilledButton>(accept).onPressed, isNull);
      await tester.tap(find.text('취소'));
      await tester.pumpAndSettle();
      expect(repository.writes, 0);
      expect(find.byType(TextField), findsNothing);

      await tester.tap(find.text('다음'));
      await tester.pumpAndSettle();
      expect(tester.widget<CheckboxListTile>(personal).value, isFalse);
      await tester.ensureVisible(personal);
      await tester.tap(personal);
      final health = find.byKey(const ValueKey('health-profile-consent'));
      await tester.ensureVisible(health);
      await tester.tap(health);
      await tester.pumpAndSettle();
      await tester.tap(accept);
      await tester.pumpAndSettle();
      expect(repository.data.step, 2);
      expect(repository.data.hasCurrentProfileConsent, isTrue);
      expect(repository.data.personalDataConsentedAt, isNotNull);
      expect(repository.data.healthProfileConsentedAt, isNotNull);
      expect(find.byType(TextField), findsOneWidget);
      expect(running.consent, isFalse);
    },
  );

  for (final (name, initial, personal, health) in [
    (
      'current',
      const OnboardingData(
        step: 1,
        profileConsentVersion: OnboardingData.currentProfileConsentVersion,
        personalDataConsentedAt: 12345,
        healthProfileConsentedAt: 12346,
      ),
      true,
      true,
    ),
    (
      'partial',
      const OnboardingData(
        step: 1,
        profileConsentVersion: OnboardingData.currentProfileConsentVersion,
        personalDataConsentedAt: 12345,
      ),
      true,
      false,
    ),
    (
      'outdated',
      const OnboardingData(
        step: 1,
        profileConsentVersion: 0,
        personalDataConsentedAt: 12345,
        healthProfileConsentedAt: 12346,
      ),
      false,
      false,
    ),
  ]) {
    testWidgets('$name consent review restores only current item receipts', (
      tester,
    ) async {
      await setup(tester, data: initial);
      final open = find.byKey(const ValueKey('profile-consent-button'));
      await tester.ensureVisible(open);
      await tester.tap(open);
      await tester.pumpAndSettle();
      final accept = find.byKey(const ValueKey('profile-consent-accept'));
      expect(
        tester.widget<FilledButton>(accept).onPressed != null,
        personal && health,
      );
      for (final (key, checked) in [
        ('personal-data-consent', personal),
        ('health-profile-consent', health),
      ]) {
        final checkbox = find.byKey(ValueKey(key));
        expect(tester.widget<CheckboxListTile>(checkbox).value, checked);
        if (!checked) {
          await tester.ensureVisible(checkbox);
          await tester.tap(checkbox);
          await tester.pumpAndSettle();
        }
      }
      await tester.tap(accept);
      await tester.pumpAndSettle();
      expect(repository.data.hasCurrentProfileConsent, isTrue);
      expect(repository.data.step, 1);
      expect(
        repository.data.personalDataConsentedAt,
        personal ? 12345 : isNot(12345),
      );
      expect(
        repository.data.healthProfileConsentedAt,
        health ? 12346 : isNot(12346),
      );
    });
  }

  for (final selected in [false, true]) {
    testWidgets(
      'outline button grows to fit wrapped large text selected=$selected',
      (tester) async {
        await tester.binding.setSurfaceSize(const Size(320, 1000));
        tester.platformDispatcher.textScaleFactorTestValue = 3;
        addTearDown(() => tester.binding.setSurfaceSize(null));
        addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
        const label = '프로필·건강정보 수집·이용 동의 내용을 확인하고 동의 상태를 변경합니다';
        await tester.pumpWidget(
          MaterialApp(
            theme: buildHomeTheme(),
            home: Scaffold(
              body: Align(
                alignment: Alignment.topCenter,
                child: SizedBox(
                  width: 220,
                  child: OnboardingOutlineButton(
                    label: label,
                    selected: selected,
                    onPressed: () {},
                  ),
                ),
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
        final button = tester.getRect(find.byType(OutlinedButton));
        final text = tester.getRect(find.text(label));
        expect(button.height, greaterThan(48));
        expect(text.top, greaterThanOrEqualTo(button.top));
        expect(text.bottom, lessThanOrEqualTo(button.bottom));
        expect(text.left, greaterThanOrEqualTo(button.left));
        expect(text.right, lessThanOrEqualTo(button.right));
      },
    );
  }

  testWidgets('failed profile consent save keeps profile entry blocked', (
    tester,
  ) async {
    await setup(tester, data: const OnboardingData(step: 1));
    repository.fail = true;
    await tester.tap(find.text('다음'));
    await tester.pumpAndSettle();
    for (final key in ['personal-data-consent', 'health-profile-consent']) {
      final checkbox = find.byKey(ValueKey(key));
      await tester.ensureVisible(checkbox);
      await tester.tap(checkbox);
      await tester.pumpAndSettle();
    }
    await tester.tap(find.byKey(const ValueKey('profile-consent-accept')));
    await tester.pumpAndSettle();
    expect(repository.data.hasCurrentProfileConsent, isFalse);
    expect(find.byType(TextField), findsNothing);
    expect(find.textContaining('저장하지 못했어요'), findsOneWidget);
  });

  for (final size in [const Size(320, 568), const Size(740, 360)]) {
    testWidgets('profile consent is usable at $size with large text', (
      tester,
    ) async {
      await tester.binding.setSurfaceSize(size);
      tester.platformDispatcher.textScaleFactorTestValue = 1.5;
      addTearDown(() => tester.binding.setSurfaceSize(null));
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
      await setup(tester, data: const OnboardingData(step: 1));
      final profileButton = find.byKey(
        const ValueKey('profile-consent-button'),
      );
      await tester.ensureVisible(profileButton);
      await tester.tap(profileButton);
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      for (final key in ['personal-data-consent', 'health-profile-consent']) {
        final checkbox = find.byKey(ValueKey(key));
        await tester.ensureVisible(checkbox);
        await tester.tap(checkbox);
        await tester.pumpAndSettle();
      }
      final accept = find.byKey(const ValueKey('profile-consent-accept'));
      await tester.ensureVisible(accept);
      await tester.tap(accept);
      await tester.pumpAndSettle();
      expect(repository.data.hasCurrentProfileConsent, isTrue);
      expect(repository.data.step, 1);
      expect(tester.takeException(), isNull);
    });
  }

  testWidgets('watch setup does not show a fake add-device control', (
    tester,
  ) async {
    await setup(
      tester,
      data: const OnboardingData(
        step: 7,
        nickname: 'runner',
        birthYear: 1997,
        heightCm: 170,
        weightKg: 65,
      ),
    );

    expect(
      find.byWidgetPredicate(
        (widget) =>
            widget is OnboardingAsset && widget.name == 'Add device.png',
      ),
      findsNothing,
    );
    expect(find.text('워치는 나중에 연결하기'), findsNothing);
    expect(find.text('Galaxy Watch'), findsNothing);

    await running.checkWatch();
    await tester.pumpAndSettle();
    expect(find.text('테스트 워치'), findsOneWidget);
    expect(find.textContaining('ID test-watch-id'), findsOneWidget);
  });

  testWidgets(
    'nickname and all profile fields are required before completion',
    (tester) async {
      OnboardingData? completed;
      await setup(
        tester,
        data: const OnboardingData(step: 2),
        done: (value) => completed = value,
      );
      await tester.enterText(find.byType(TextField), 'a_');
      await tester.tap(find.text('다음'));
      await tester.pumpAndSettle();
      expect(find.text(NicknameField.error), findsOneWidget);

      await tester.pumpWidget(const SizedBox());
      await setup(
        tester,
        data: const OnboardingData(step: 7),
        done: (value) => completed = value,
      );
      await tester.tap(find.text('설정 마치기'));
      await tester.pumpAndSettle();
      expect(completed, isNull);
      expect(repository.data.step, 2);
      expect(repository.data.setupComplete, false);
    },
  );

  testWidgets('nickname input check validates locally without saving', (
    tester,
  ) async {
    await setup(tester, data: const OnboardingData(step: 2));
    await tester.enterText(find.byType(TextField), '러너01');
    final inputCheck = find.widgetWithText(OutlinedButton, '입력 확인');
    await tester.ensureVisible(inputCheck);
    await tester.pumpAndSettle();
    await tester.tap(inputCheck);
    await tester.pump();
    expect(find.text('사용할 수 있는 닉네임이에요!'), findsOneWidget);
    expect(repository.writes, 0);
    expect(repository.data.step, 0);
  });

  testWidgets('nickname cannot continue before explicit duplicate check', (
    tester,
  ) async {
    await setup(tester, data: const OnboardingData(step: 2));
    await tester.enterText(find.byType(TextField), '러너01');

    await tester.tap(find.text('다음'));
    await tester.pumpAndSettle();

    expect(find.textContaining('입력 확인을 눌러'), findsOneWidget);
    expect(repository.writes, 0);
    expect(repository.data.step, 0);

    await tester.tap(find.widgetWithText(OutlinedButton, '입력 확인'));
    await tester.pump();
    await tester.tap(find.text('다음'));
    await tester.pumpAndSettle();

    expect(repository.writes, 1);
    expect(repository.data.step, 3);
    expect(repository.data.nickname, '러너01');
  });

  testWidgets('loading splash leaves the saved onboarding flow unchanged', (
    tester,
  ) async {
    stubNativeChannels(tester);
    final pending = PendingOnboarding();
    await tester.pumpWidget(
      PacePetApp(
        homeRepository: SampleHomeRepository(),
        onboardingRepository: pending,
        startupSplashMinimum: const Duration(milliseconds: 2400),
      ),
    );
    await tester.pump();
    expect(find.byType(OnboardingSplashScreen), findsOneWidget);
    pending.result.complete(const OnboardingData());
    await tester.pump();
    await tester.pump(const Duration(seconds: 2));
    expect(find.byType(OnboardingSplashScreen), findsOneWidget);
    await tester.pump(const Duration(milliseconds: 400));
    await tester.pumpAndSettle();
    expect(find.byType(OnboardingSplashScreen), findsNothing);
    expect(find.byType(OnboardingScreen), findsOneWidget);
  });

  testWidgets('test guide shows one test and health deferral blocks start', (
    tester,
  ) async {
    int starts = 0;
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: InitialTestScreen(
          running: running,
          repository: repository,
          onStart: (_) async {
            starts++;
          },
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text('20:00'), findsOneWidget);
    expect(find.text('6:00'), findsNothing);
    await tester.tap(find.text('이 테스트 준비하기'));
    await tester.pumpAndSettle();
    final negative = find.text('추가 확인이 필요하거나, 오늘은 쉬고 싶어요');
    await tester.ensureVisible(negative);
    await tester.tap(negative);
    await tester.pumpAndSettle();
    expect(
      tester
          .widget<FilledButton>(find.widgetWithText(FilledButton, '워치·센서 확인으로'))
          .onPressed,
      isNull,
    );
    final affirmative = find.text('건강 확인을 마쳤고, 오늘 진행할 수 있어요');
    await tester.ensureVisible(affirmative);
    await tester.tap(affirmative);
    await tester.pumpAndSettle();
    await tester.tap(find.text('워치·센서 확인으로'));
    await tester.pumpAndSettle();
    expect(starts, 1);
  });

  testWidgets(
    'first setup is shown once and stays finished after root recreation',
    (tester) async {
      stubNativeChannels(tester);
      Future<void> root() async {
        await tester.pumpWidget(
          PacePetApp(
            homeRepository: SampleHomeRepository(),
            onboardingRepository: repository,
            startupSplashMinimum: Duration.zero,
          ),
        );
        await tester.pumpAndSettle();
      }

      await root();
      repository.data = const OnboardingData(
        profileConsentVersion: OnboardingData.currentProfileConsentVersion,
        personalDataConsentedAt: 12345,
        healthProfileConsentedAt: 12346,
        step: 7,
        nickname: '러너',
        birthYear: 1997,
        heightCm: 170,
        weightKg: 65,
      );
      await tester.pumpWidget(const SizedBox());
      await root();
      await tester.tap(find.text('설정 마치기'));
      await tester.pumpAndSettle();
      expect(find.text('처음 설정·테스트 이어하기'), findsNothing);
      expect(repository.data.setupComplete, true);
      await tester.pumpWidget(const SizedBox());
      await root();
      expect(find.byType(OnboardingScreen), findsNothing);
      await tester.pumpWidget(const SizedBox());
      repository.data = const OnboardingData(
        profileConsentVersion: OnboardingData.currentProfileConsentVersion,
        personalDataConsentedAt: 12345,
        healthProfileConsentedAt: 12346,
        step: 7,
        nickname: '러너',
        birthYear: 1997,
        heightCm: 170,
        weightKg: 65,
      );
      await root();
      await tester.tap(find.text('설정 마치기'));
      await tester.pumpAndSettle();
      expect(find.byType(InitialTestScreen), findsNothing);
      expect(repository.data.setupComplete, true);
      await tester.pumpWidget(const SizedBox());
      await root();
      expect(find.byType(OnboardingScreen), findsNothing);
    },
  );

  for (final size in [const Size(320, 568), const Size(740, 360)]) {
    testWidgets('setup scrolls at $size and large text with keyboard', (
      tester,
    ) async {
      await tester.binding.setSurfaceSize(size);
      tester.platformDispatcher.textScaleFactorTestValue = 1.5;
      addTearDown(() => tester.binding.setSurfaceSize(null));
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
      await setup(tester, data: const OnboardingData(step: 4));
      expect(tester.takeException(), isNull);
      await tester.ensureVisible(find.byType(TextField));
      await tester.enterText(find.byType(TextField), '170');
      tester.view.viewInsets = const FakeViewPadding(bottom: 220);
      addTearDown(tester.view.resetViewInsets);
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      await tester.ensureVisible(find.text('다음'));
      await tester.tap(find.text('다음'));
      await tester.pumpAndSettle();
      expect(repository.data.heightCm, 170);
      expect(tester.takeException(), isNull);
    });
  }

  testWidgets('onboarding visual references', (tester) async {
    await tester.binding.setSurfaceSize(const Size(390, 844));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await (FontLoader(
      'Pretendard',
    )..addFont(rootBundle.load('assets/fonts/Pretendard-Regular.otf'))).load();
    await (FontLoader(
      'MaterialIcons',
    )..addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'))).load();
    await (FontLoader('BarlowCondensed')..addFont(
          rootBundle.load('assets/fonts/BarlowCondensed-SemiBold.ttf'),
        ))
        .load();
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: const Scaffold(
          body: Column(
            key: ValueKey('golden-precache'),
            children: [
              Text('한글 기준', style: TextStyle(fontWeight: FontWeight.w400)),
              Text('한글 기준', style: TextStyle(fontWeight: FontWeight.w600)),
              Text('한글 기준', style: TextStyle(fontWeight: FontWeight.w700)),
            ],
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    final precacheContext = tester.element(
      find.byKey(const ValueKey('golden-precache')),
    );
    await tester.runAsync(() async {
      await Future.wait(
        [
          'assets/home/logo.png',
          'assets/pets/run_rabbit.png',
          'assets/pets/nickname_rabbit.png',
          'assets/onboard/Guide icon.png',
          'assets/onboard/Permission icon.png',
          'assets/onboard/Permission icon-1.png',
          'assets/onboard/Info icon.png',
          'assets/onboard/Success check.png',
          'assets/onboard/출생연도 icon.png',
          'assets/onboard/키 icon.png',
          'assets/onboard/Weight icon.png',
          'assets/onboard/galaxy_watch.png',
          'assets/onboard/Samsung Health.png',
        ].map((asset) => precacheImage(AssetImage(asset), precacheContext)),
      );
    });
    await tester.pump();
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: const OnboardingSplashScreen(playVideo: false),
      ),
    );
    await tester.pump();
    await expectLater(
      find.byType(OnboardingSplashScreen),
      matchesGoldenFile('goldens/onboarding_splash.png'),
    );
    final credentials = VisualCredentials();
    final session = AuthSessionController(
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: credentials,
        ),
      ),
      google: VisualGoogle(),
      credentials: credentials,
    );
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: GoogleLoginScreen(session: session),
      ),
    );
    await tester.pump();
    await expectLater(
      find.byType(GoogleLoginScreen),
      matchesGoldenFile('goldens/google_login.png'),
    );
    await setup(tester, onExit: () async => true);
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/onboarding_welcome.png'),
    );
    await tester.pumpWidget(const SizedBox());
    await setup(tester, data: const OnboardingData(step: 1));
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/onboarding_permission.png'),
    );
    await tester.pumpWidget(const SizedBox());
    await setup(tester, data: const OnboardingData(step: 2));
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/onboarding_nickname.png'),
    );
    await tester.pumpWidget(const SizedBox());
    await setup(tester, data: const OnboardingData(step: 3));
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/onboarding_birth_year.png'),
    );
    await tester.pumpWidget(const SizedBox());
    await setup(tester, data: const OnboardingData(step: 4));
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/onboarding_profile.png'),
    );
    await tester.pumpWidget(const SizedBox());
    await setup(tester, data: const OnboardingData(step: 5));
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/onboarding_weight.png'),
    );
    await tester.pumpWidget(const SizedBox());
    await setup(
      tester,
      data: const OnboardingData(
        step: 6,
        nickname: '러너',
        birthYear: 1999,
        heightCm: 175,
        weightKg: 66,
      ),
    );
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/onboarding_confirm.png'),
    );
    await tester.pumpWidget(const SizedBox());
    await setup(
      tester,
      data: const OnboardingData(
        step: 7,
        nickname: '러너',
        birthYear: 1999,
        heightCm: 175,
        weightKg: 66,
      ),
    );
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/onboarding_watch.png'),
    );
    await running.checkWatch();
    await tester.pumpAndSettle();
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/onboarding_watch_connected.png'),
    );
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: InitialTestScreen(
          running: running,
          repository: repository,
          onStart: (_) async {},
        ),
      ),
    );
    await tester.pumpAndSettle();
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/onboarding_test.png'),
    );
  });
}
