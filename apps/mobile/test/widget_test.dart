import 'package:pacepet_flutter/l10n/app_strings.dart';

import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/app.dart';
import 'package:pacepet_flutter/models/run_result.dart';
import 'package:pacepet_flutter/screens/records_screen.dart';
import 'package:pacepet_flutter/screens/run_screen.dart';
import 'package:pacepet_flutter/services/local_home_repository.dart';
import 'package:pacepet_flutter/screens/running_tab.dart';
import 'package:pacepet_flutter/screens/running/run_history_detail_screen.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/services/home_repository.dart';
import 'package:pacepet_flutter/services/auth_session.dart';
import 'package:pacepet_flutter/screens/google_login_screen.dart';
import 'package:pacepet_flutter/screens/initial_test_screen.dart';
import 'package:pacepet_flutter/widgets/adaptive_shell.dart';

import 'running_test.dart' show MemoryRunStore, FakeRunningWatch;
import 'support/completed_onboarding_repository.dart';

void stubNativeChannels(WidgetTester tester) {
  final messenger = tester.binding.defaultBinaryMessenger;
  const channels = [
    MethodChannel('com.isixs.paceon/running'),
    MethodChannel('com.isixs.paceon/preferences'),
    MethodChannel('com.isixs.paceon/run-audio'),
    MethodChannel('com.isixs.paceon/health-connect'),
    MethodChannel('com.isixs.paceon/samsung-health'),
    MethodChannel('com.isixs.paceon/wear-methods'),
    MethodChannel('com.isixs.paceon/wear-events'),
  ];
  for (final channel in channels) {
    messenger.setMockMethodCallHandler(
      channel,
      (call) async => switch (call.method) {
        'isWatchConnected' => false,
        'loadInterval' => 1000,
        'listRuns' => <String>[],
        'status' => {'availability': 'unavailable'},
        _ => null,
      },
    );
  }
  addTearDown(() {
    for (final channel in channels) {
      messenger.setMockMethodCallHandler(channel, null);
    }
  });
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  testWidgets('local test mode skips an injected Google login session', (
    tester,
  ) async {
    stubNativeChannels(tester);
    await tester.binding.setSurfaceSize(const Size(390, 844));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(
      PacePetApp(
        onboardingRepository: CompletedOnboardingRepository(),
        localTestMode: true,
        authSession: AuthSessionController.fromConfiguration(
          apiBaseUrl: 'https://api.paceon.test',
          serverClientId: 'test.apps.googleusercontent.com',
        ),
        homeRepository: SampleHomeRepository(scenario: HomeScenario.ready),
      ),
    );
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(find.byType(GoogleLoginScreen), findsNothing);
    expect(find.byType(HomeNavigation), findsOneWidget);
  });
  // These are existing-user navigation tests; first-launch is covered separately.
  setUp(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('com.isixs.paceon/onboarding'),
          (_) async => jsonEncode({
            'version': 2,
            'step': 7,
            'setupComplete': true,
            'nickname': '테스터',
            'birthYear': 1997,
            'heightCm': 170,
            'weightKg': 65,
          }),
        );
  });
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('com.isixs.paceon/onboarding'),
          null,
        );
  });
  testWidgets(
    'restored active run opens running controls instead of trapping the home tab',
    (tester) async {
      final document = <String, dynamic>{
        'sessionId': 'restored',
        'phase': 'paused',
        'goal': const RunningGoal().toJson(),
        'consent': true,
      };
      final messenger = tester.binding.defaultBinaryMessenger;
      const storage = MethodChannel('com.isixs.paceon/running');
      const wear = MethodChannel('com.isixs.paceon/wear-methods');
      const preferences = MethodChannel('com.isixs.paceon/preferences');
      const events = MethodChannel('com.isixs.paceon/wear-events');
      const audio = MethodChannel('com.isixs.paceon/run-audio');
      messenger.setMockMethodCallHandler(audio, (_) async => 1000);
      messenger.setMockMethodCallHandler(preferences, (_) async => null);
      messenger.setMockMethodCallHandler(events, (_) async => null);
      messenger.setMockMethodCallHandler(
        storage,
        (call) async => switch (call.method) {
          'listSessions' => jsonEncode([document]),
          'loadSession' => jsonEncode(document),
          'sessionById' =>
            call.arguments['sessionId'] == document['sessionId']
                ? jsonEncode(document)
                : null,
          _ => null,
        },
      );
      messenger.setMockMethodCallHandler(
        wear,
        (call) async => call.method == 'isWatchConnected' ? true : null,
      );
      addTearDown(() {
        messenger.setMockMethodCallHandler(storage, null);
        messenger.setMockMethodCallHandler(wear, null);
        messenger.setMockMethodCallHandler(preferences, null);
        messenger.setMockMethodCallHandler(events, null);
        messenger.setMockMethodCallHandler(audio, null);
      });
      await tester.pumpWidget(
        PacePetApp(onboardingRepository: CompletedOnboardingRepository()),
      );
      for (var frame = 0; frame < 8; frame++) {
        await tester.pump(const Duration(milliseconds: 100));
      }
      expect(find.byType(RunningTab), findsOneWidget);
      expect(find.text('종료'), findsOneWidget);
      expect(find.byType(HomeNavigation), findsNothing);
      expect(find.byType(NavigationRail), findsNothing);
      expect(find.byType(BackButton), findsNothing);
      await tester.binding.handlePopRoute();
      await tester.pump();
      expect(find.text('러닝이 진행 중이에요'), findsOneWidget);
      expect(find.byType(RunningTab), findsOneWidget);
      await tester.pumpWidget(const SizedBox.shrink());
    },
  );
  testWidgets(
    'home starts with the first required test when records are empty',
    (tester) async {
      final watch = FakeRunningWatch();
      addTearDown(watch.stream.close);
      await tester.pumpWidget(
        PacePetApp(
          onboardingRepository: CompletedOnboardingRepository(),
          homeRepository: LocalHomeRepository(
            store: MemoryRunStore(),
            watch: watch,
          ),
        ),
      );
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));

      expect(find.text(AppStrings.easyTestTitle), findsOneWidget);
      expect(find.text(AppStrings.startTest), findsOneWidget);
      expect(find.text(AppStrings.homeGoalUnset), findsNothing);
      expect(find.text('5.3'), findsNothing);
    },
  );

  testWidgets('bottom navigation indicator and page transition animate', (
    tester,
  ) async {
    await tester.binding.setSurfaceSize(const Size(390, 844));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(
      PacePetApp(onboardingRepository: CompletedOnboardingRepository()),
    );
    await tester.pump(const Duration(milliseconds: 300));

    final indicator = find.byKey(const Key('bottom-nav-indicator'));
    final start = tester.getTopLeft(indicator).dx;

    await tester.tap(find.text('마이').last);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 110));

    final middle = tester.getTopLeft(indicator).dx;
    expect(middle, greaterThan(start));
    expect(find.byType(FadeTransition), findsWidgets);

    await tester.pumpAndSettle();
    final end = tester.getTopLeft(indicator).dx;
    expect(end, greaterThan(middle));
    expect(find.text('나의 러닝'), findsOneWidget);
  });

  testWidgets(
    'home opens one running subpage and back restores home navigation',
    (tester) async {
      stubNativeChannels(tester);
      await tester.binding.setSurfaceSize(const Size(390, 844));
      addTearDown(() => tester.binding.setSurfaceSize(null));
      final calls = <String>[];
      const channel = MethodChannel('com.isixs.paceon/wear-methods');
      tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (
        call,
      ) async {
        calls.add(call.method);
        return call.method == 'isWatchConnected' ? true : null;
      });
      addTearDown(
        () => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
          channel,
          null,
        ),
      );
      await tester.pumpWidget(
        PacePetApp(
          onboardingRepository: CompletedOnboardingRepository(),
          homeRepository: SampleHomeRepository(scenario: HomeScenario.ready),
        ),
      );
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      final navigation = find.byType(HomeNavigation);
      expect(
        find.descendant(of: navigation, matching: find.text('홈')),
        findsOneWidget,
      );
      expect(
        find.descendant(of: navigation, matching: find.text('랭킹')),
        findsOneWidget,
      );
      expect(
        find.descendant(of: navigation, matching: find.text('마이')),
        findsOneWidget,
      );
      expect(
        find.descendant(of: navigation, matching: find.text('러닝')),
        findsNothing,
      );
      expect(find.text('펫'), findsNothing);
      expect(find.text('기록'), findsNothing);
      expect(tester.widget<HomeNavigation>(navigation).index, 1);
      expect(
        tester
            .getCenter(
              find.descendant(of: navigation, matching: find.text('홈')),
            )
            .dx,
        closeTo(195, 1),
      );

      final start = find.byKey(const Key('home-primary-button'));
      await tester.ensureVisible(start);
      await tester.tap(start);
      await tester.tap(start);
      for (var frame = 0; frame < 8; frame++) {
        await tester.pump(const Duration(milliseconds: 100));
      }
      expect(find.byType(RunningTab), findsOneWidget);
      expect(find.byType(HomeNavigation), findsNothing);
      expect(calls, isNot(contains('prepareRun')));
      expect(calls, isNot(contains('startRun')));
      await tester.tap(find.byType(BackButton));
      await tester.pumpAndSettle();
      expect(find.byType(RunningTab), findsNothing);
      expect(find.byType(HomeNavigation), findsOneWidget);
      expect(
        tester.widget<HomeNavigation>(find.byType(HomeNavigation)).index,
        1,
      );

      await tester.ensureVisible(start);
      await tester.tap(start);
      for (var frame = 0; frame < 8; frame++) {
        await tester.pump(const Duration(milliseconds: 100));
      }
      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();
      expect(find.byType(RunningTab), findsNothing);
      expect(find.byType(HomeNavigation), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );

  for (final width in [320.0, 800.0]) {
    testWidgets('ranking and my page work at width $width with large text', (
      tester,
    ) async {
      stubNativeChannels(tester);
      await tester.binding.setSurfaceSize(Size(width, 844));
      tester.platformDispatcher.textScaleFactorTestValue = 1.5;
      addTearDown(() {
        tester.binding.setSurfaceSize(null);
        tester.platformDispatcher.clearTextScaleFactorTestValue();
      });
      await tester.pumpWidget(
        PacePetApp(onboardingRepository: CompletedOnboardingRepository()),
      );
      await tester.pumpAndSettle();
      expect(
        find.byType(NavigationRail),
        width >= 600 ? findsOneWidget : findsNothing,
      );
      await tester.tap(find.text('랭킹').last);
      await tester.pumpAndSettle();
      expect(find.text('이번 주 랭킹'), findsOneWidget);
      await tester.tap(find.text('최고 1km 페이스'));
      await tester.pumpAndSettle();
      expect(
        find.text('유효한 처방 러닝에서 완주한 1km 구간의 최고 페이스를 비교해요.'),
        findsOneWidget,
      );
      await tester.tap(find.text('마이').last);
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.text('러닝 기록'));
      await tester.tap(find.text('러닝 기록'));
      await tester.pumpAndSettle();
      expect(find.text('아직 러닝 기록이 없어요'), findsOneWidget);
      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();
      await tester.scrollUntilVisible(find.byTooltip('설정'), -200);
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.byTooltip('설정'));
      await tester.tap(find.byTooltip('설정'));
      await tester.pumpAndSettle();
      await tester.scrollUntilVisible(
        find.text('권한 상태'),
        240,
        scrollable: find.byType(Scrollable).last,
      );
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.text('권한 상태'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('권한 상태'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('센서 데이터 동의'));
      await tester.pumpAndSettle();
      expect(find.text(AppStrings.consentTitle), findsOneWidget);
      expect(
        Theme.of(tester.element(find.byType(AlertDialog))).brightness,
        Brightness.light,
      );
      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();
      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();
      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();
      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('home-primary-button')), findsOneWidget);
      expect(tester.takeException(), isNull);
    });
  }

  testWidgets('saved history opens a result subpage and returns to my page', (
    tester,
  ) async {
    stubNativeChannels(tester);
    final document = <String, dynamic>{
      'sessionId': 'archived',
      'phase': 'ended',
      'goal': const RunningGoal().toJson(),
      'consent': false,
      'rpeAnswered': true,
    };
    final draft = <String, dynamic>{
      'phase': 'ready',
      'goal': const RunningGoal().toJson(),
    };
    const storage = MethodChannel('com.isixs.paceon/running');
    final messenger = tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(
      storage,
      (call) async => switch (call.method) {
        'listSessions' => jsonEncode([document]),
        'loadSession' => jsonEncode(draft),
        'sessionById' =>
          call.arguments['sessionId'] == 'archived'
              ? jsonEncode(document)
              : null,
        _ => null,
      },
    );
    addTearDown(() => messenger.setMockMethodCallHandler(storage, null));
    await tester.pumpWidget(
      PacePetApp(onboardingRepository: CompletedOnboardingRepository()),
    );
    await tester.pumpAndSettle();
    await tester.tap(find.text('마이').last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('러닝 기록'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('일반 러닝'));
    for (var frame = 0; frame < 8; frame++) {
      await tester.pump(const Duration(milliseconds: 100));
    }
    expect(find.byType(RunningTab), findsNothing);
    expect(find.byType(RunHistoryDetailScreen), findsOneWidget);
    expect(find.text('러닝 상세 기록'), findsOneWidget);
    expect(find.text('얼마나 힘들었는지 알려주기'), findsNothing);
    expect(find.text('저장된 러닝 기록 보기'), findsNothing);
    expect(find.byKey(const Key('complete-run')), findsNothing);
    expect(find.text('전체적으로 얼마나 힘들었나요?'), findsNothing);
    expect(find.byType(NavigationRail), findsNothing);
    await tester.tap(find.byType(BackButton));
    await tester.pumpAndSettle();
    expect(find.text('일반 러닝'), findsOneWidget);
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    expect(find.text('나의 러닝'), findsOneWidget);
    await tester.tap(find.text('홈').last);
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.byKey(const Key('home-primary-button')));
    await tester.tap(find.byKey(const Key('home-primary-button')));
    await tester.pumpAndSettle();
    expect(find.byType(InitialTestScreen), findsOneWidget);
    expect(find.text(AppStrings.freeRunTitle), findsNothing);
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);
  });

  testWidgets('existing run screen retains its countdown and metrics', (
    tester,
  ) async {
    await tester.pumpWidget(
      MaterialApp(
        home: RunScreen(
          sessionId: 'test-run',
          startAtEpochMs: DateTime.now().millisecondsSinceEpoch + 3000,
          onClose: () {},
          onFinished: (_) {},
        ),
      ),
    );

    expect(find.byKey(const Key('run-countdown')), findsOneWidget);
    await tester.pump(const Duration(seconds: 3));

    expect(find.text('페이스 유지 · 3구간'), findsOneWidget);
    expect(find.text('러닝 종료'), findsOneWidget);
    expect(find.text('0.00'), findsOneWidget);
    expect(find.text('00:00'), findsOneWidget);
    expect(find.text('3.02'), findsNothing);
    expect(find.text('18:42'), findsNothing);
    expect(find.text("6'18″"), findsNothing);
  });

  testWidgets('active run fits a narrow phone without overflow', (
    tester,
  ) async {
    await tester.binding.setSurfaceSize(const Size(320, 568));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(
      MaterialApp(
        home: RunScreen(
          sessionId: 'narrow-run',
          startAtEpochMs: DateTime.now().millisecondsSinceEpoch + 3000,
          onClose: () {},
          onFinished: (_) {},
        ),
      ),
    );
    expect(find.byKey(const Key('run-countdown')), findsOneWidget);
    await tester.pump(const Duration(seconds: 3));
    await tester.pump();

    expect(find.byKey(const Key('finish-run-button')), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('leaving during countdown cancels pending run timers', (
    tester,
  ) async {
    await tester.pumpWidget(
      MaterialApp(
        home: RunScreen(
          sessionId: 'session-dispose',
          startAtEpochMs:
              DateTime.now().millisecondsSinceEpoch +
              const Duration(seconds: 3).inMilliseconds,
          onClose: () {},
          onFinished: (_) {},
        ),
      ),
    );

    expect(find.byKey(const Key('run-countdown')), findsOneWidget);

    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump(const Duration(seconds: 4));

    expect(tester.takeException(), isNull);
  });

  testWidgets('records show the persisted latest run result', (tester) async {
    await tester.pumpWidget(
      const MaterialApp(
        home: Scaffold(
          body: RecordsScreen(
            completedRuns: 1,
            latestRunResult: RunResult(
              sessionId: 'session-1',
              seconds: 1122,
              distanceKm: 3.02,
              averagePaceMillisPerKilometer: 378000,
              averageSpeedMetersPerSecond: 2.65,
              averageHeartRateBpm: 147.8,
            ),
          ),
        ),
      ),
    );

    expect(find.text('최근 러닝 결과'), findsOneWidget);
    expect(find.text('6′18″ /km'), findsOneWidget);
    expect(find.text('3.02 km'), findsOneWidget);
    expect(find.text('18:42'), findsOneWidget);
    expect(find.text('평균 속도'), findsNothing);
    expect(find.text('148 bpm'), findsOneWidget);
  });

  testWidgets(
    'records derive pace and show activity time when averages are absent',
    (tester) async {
      await tester.pumpWidget(
        const MaterialApp(
          home: Scaffold(
            body: RecordsScreen(
              completedRuns: 1,
              latestRunResult: RunResult(
                sessionId: 'session-fallback',
                seconds: 1200,
                distanceKm: 4,
              ),
            ),
          ),
        ),
      );

      expect(find.text('5′00″ /km'), findsOneWidget);
      expect(find.text('20:00'), findsOneWidget);
    },
  );
}
