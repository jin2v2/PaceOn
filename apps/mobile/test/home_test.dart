import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/app.dart';
import 'package:pacepet_flutter/controllers/home_controller.dart';
import 'package:pacepet_flutter/l10n/app_strings.dart';
import 'package:pacepet_flutter/models/home_data.dart';
import 'package:pacepet_flutter/services/home_repository.dart';

import 'support/completed_onboarding_repository.dart';

class DeferredRepository implements HomeRepository {
  final requests = <Completer<HomeData>>[];
  @override
  Future<HomeData> load() {
    final request = Completer<HomeData>();
    requests.add(request);
    return request.future;
  }
}

SampleHomeRepository sample(HomeScenario scenario) => SampleHomeRepository(
  scenario: scenario,
  clock: () => DateTime(2026, 9, 18),
);

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  setUp(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('com.isixs.paceon/onboarding'),
          (_) async => '{"version":2,"step":7,"setupComplete":true,"nickname":"테스터","birthYear":1997,"heightCm":170,"weightKg":65}',
        );
  });
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('com.isixs.paceon/onboarding'),
          null,
        );
  });
  test(
    'only the newest request applies; disposal ignores pending results',
    () async {
      final repository = DeferredRepository();
      final controller = HomeController(repository);
      final old = controller.refresh();
      final newest = controller.refresh();
      final ready = await sample(HomeScenario.ready).load();
      repository.requests[1].complete(ready);
      await newest;
      repository.requests[0].completeError(StateError('old failure'));
      await old;
      expect(controller.data, same(ready));
      expect(controller.failed, isFalse);
      final pending = controller.refresh();
      controller.dispose();
      repository.requests[2].complete(ready);
      await pending;
    },
  );

  test(
    'calendar indicators use recorded dates, including month boundaries',
    () {
      final data = HomeData(
        localDate: DateTime(2026, 10, 1),
        weeklyDistanceKm: 4,
        activityDates: [DateTime(2026, 9, 30)],
        runner: null,
      );
      expect(data.weekStart, DateTime(2026, 9, 28));
      expect(data.ranOn(DateTime(2026, 9, 30)), isTrue);
      expect(data.ranOn(DateTime(2026, 10, 1)), isFalse);
      expect(formatHomePace(null), '—');
      expect(formatHomePace(359.7), '6:00');
    },
  );

  Future<void> pumpHome(
    WidgetTester tester,
    HomeScenario scenario, {
    ValueChanged<HomeDestination>? onDestination,
    HomeRepository? repository,
    double width = 390,
    double textScale = 1,
  }) async {
    await tester.binding.setSurfaceSize(Size(width, 844));
    tester.platformDispatcher.textScaleFactorTestValue = textScale;
    addTearDown(() {
      tester.binding.setSurfaceSize(null);
      tester.platformDispatcher.clearTextScaleFactorTestValue();
    });
    await tester.pumpWidget(
      PacePetApp(
        onboardingRepository: CompletedOnboardingRepository(),
        homeRepository: repository ?? sample(scenario),
        onHomeDestination: onDestination,
      ),
    );
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  testWidgets(
    'home requests preparation and ranking navigation sends no sensor command',
    (tester) async {
      final destinations = <HomeDestination>[];
      final calls = <String>[];
      const channel = MethodChannel('com.isixs.paceon/wear-methods');
      tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (
        call,
      ) async {
        calls.add(call.method);
        return null;
      });
      addTearDown(
        () => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
          channel,
          null,
        ),
      );
      await pumpHome(
        tester,
        HomeScenario.ready,
        onDestination: destinations.add,
      );
      expect(find.text('5.3'), findsOneWidget);
      expect(find.text('6:12'), findsOneWidget);
      await tester.ensureVisible(find.byKey(const Key('home-primary-button')));
      await tester.tap(find.byKey(const Key('home-primary-button')));
      await tester.tap(find.byKey(const Key('home-primary-button')));
      await tester.pump(const Duration(milliseconds: 250));
      expect(destinations, [HomeDestination.runPreparation]);
      await tester.tap(find.text('랭킹').last);
      await tester.pump();
      expect(destinations, [HomeDestination.runPreparation]);
      expect(calls, isNot(contains('startRun')));
    },
  );

  testWidgets('unset goal has one setup entry point', (tester) async {
    final destinations = <HomeDestination>[];
    await pumpHome(tester, HomeScenario.unset, onDestination: destinations.add);
    expect(find.text('평균 목표 페이스'), findsNothing);
    await tester.tap(find.byKey(const Key('home-goal-helper')));
    await tester.pump();
    expect(destinations, isEmpty);
    await tester.ensureVisible(find.byKey(const Key('home-primary-button')));
    await tester.tap(find.byKey(const Key('home-primary-button')));
    await tester.pump(const Duration(milliseconds: 300));
    expect(destinations, [HomeDestination.goalSetup]);
  });

  testWidgets('a failed test analysis keeps the retry test button enabled', (
    tester,
  ) async {
    final repository = DeferredRepository();
    final destinations = <HomeDestination>[];
    await pumpHome(
      tester,
      HomeScenario.testingR2,
      repository: repository,
      onDestination: destinations.add,
    );
    repository.requests.single.complete(
      HomeData(
        localDate: DateTime(2026, 9, 24),
        weeklyDistanceKm: 0,
        activityDates: const [],
        runner: null,
        nextTest: InitialTest.effort6,
        initialTestsInProgress: true,
        reportStatus: HomeReportStatus.failed,
      ),
    );
    await tester.pump();

    final button = find.byKey(const Key('home-primary-button'));
    await tester.ensureVisible(button);
    expect(find.text(AppStrings.startTest), findsOneWidget);
    expect(tester.widget<InkWell>(button).onTap, isNotNull);
    await tester.tap(button);
    await tester.pump(const Duration(milliseconds: 300));
    expect(destinations, [HomeDestination.testPreparation]);
  });

  testWidgets('pending test verification opens the status screen', (
    tester,
  ) async {
    final repository = DeferredRepository();
    final destinations = <HomeDestination>[];
    await pumpHome(
      tester,
      HomeScenario.testingR3,
      repository: repository,
      onDestination: destinations.add,
    );
    repository.requests.single.complete(
      HomeData(
        localDate: DateTime(2026, 9, 25),
        weeklyDistanceKm: 0,
        activityDates: const [],
        runner: null,
        initialTestsInProgress: true,
      ),
    );
    await tester.pump();

    final button = find.byKey(const Key('home-primary-button'));
    await tester.ensureVisible(button);
    expect(find.text(AppStrings.testAnalysisPending), findsOneWidget);
    expect(tester.widget<InkWell>(button).onTap, isNotNull);
    await tester.tap(button);
    await tester.pump(const Duration(milliseconds: 300));
    expect(destinations, [HomeDestination.testPreparation]);
  });

  testWidgets('pull refresh keeps content rigid and uses native feedback', (
    tester,
  ) async {
    final repository = DeferredRepository();
    await pumpHome(tester, HomeScenario.ready, repository: repository);
    final data = await sample(HomeScenario.ready).load();
    repository.requests.single.complete(data);
    await tester.pump();

    expect(find.byType(StretchingOverscrollIndicator), findsNothing);
    expect(find.byType(RefreshProgressIndicator), findsNothing);

    final refresh = tester.state<RefreshIndicatorState>(
      find.byType(RefreshIndicator),
    );
    final refreshDone = refresh.show();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));

    expect(repository.requests, hasLength(2));
    expect(find.byType(RefreshProgressIndicator), findsOneWidget);

    repository.requests.last.complete(data);
    await tester.pump();
    await refreshDone;
    await tester.pumpAndSettle();
    expect(find.byType(RefreshProgressIndicator), findsNothing);
  });

  testWidgets(
    'explanation toggles and each secondary action has its own destination',
    (tester) async {
      final destinations = <HomeDestination>[];
      await pumpHome(
        tester,
        HomeScenario.capped,
        onDestination: destinations.add,
      );
      await tester.tap(find.text('5.3'));
      await tester.tap(find.byTooltip('설정'));
      await tester.tap(find.text('워치 연결됨'));
      await tester.ensureVisible(find.text('목표 안내 보기'));
      await tester.tap(find.text('목표 안내 보기'));
      await tester.pump();
      expect(find.textContaining('이번 러닝의 거리를 제한'), findsOneWidget);
      expect(find.textContaining('‘편하게 오래’로 조정'), findsOneWidget);
      await tester.tap(find.text('목표 안내 접기'));
      await tester.pump();
      expect(find.textContaining('이번 러닝의 거리를 제한'), findsNothing);
      final state = find.textContaining('오늘 상태 ·');
      await tester.ensureVisible(state);
      await tester.tap(state);
      expect(destinations, [
        HomeDestination.prescription,
        HomeDestination.settings,
        HomeDestination.watch,
        HomeDestination.runnerState,
      ]);
    },
  );

  for (final scenario in [
    HomeScenario.testingR1,
    HomeScenario.testingR2,
    HomeScenario.testingR3,
  ]) {
    testWidgets('$scenario guide matches the next test and can be dismissed', (
      tester,
    ) async {
      await pumpHome(tester, scenario);
      final test = (await sample(scenario).load()).nextTest!;
      expect(find.text('남은 테스트 ${test.remainingCount}/3'), findsOneWidget);
      expect(find.text(test.label), findsOneWidget);
      expect(find.textContaining('다음은 ${test.label}'), findsNothing);
      await tester.ensureVisible(find.text('테스트 안내 보기'));
      await tester.tap(find.text('테스트 안내 보기'));
      await tester.pumpAndSettle();
      expect(find.text(test.guide), findsOneWidget);
      await tester.tap(find.text('닫기'));
      await tester.pumpAndSettle();
      expect(find.byType(Dialog), findsNothing);
      await tester.tap(find.text('테스트 안내 보기'));
      await tester.pumpAndSettle();
      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();
      expect(find.byType(Dialog), findsNothing);
    });
  }

  testWidgets(
    'beginner bypasses maximum effort tests and retains server schedule',
    (tester) async {
      await pumpHome(tester, HomeScenario.beginner);
      expect(find.textContaining('다음 테스트까지 35일'), findsOneWidget);
      expect(find.text('테스트 러닝 시작'), findsNothing);
    },
  );

  testWidgets('loading, failure, retry and empty history are distinct', (
    tester,
  ) async {
    final repository = DeferredRepository();
    await pumpHome(tester, HomeScenario.unset, repository: repository);
    expect(find.byType(CircularProgressIndicator), findsOneWidget);
    repository.requests.first.completeError(StateError('offline'));
    await tester.pump();
    expect(find.text('홈 정보를 불러오지 못했어요'), findsOneWidget);
    await tester.tap(find.text('다시 불러오기'));
    await tester.pump();
    repository.requests.last.complete(await sample(HomeScenario.empty).load());
    await tester.pump();
    expect(find.text('이번 주에는 아직 러닝 기록이 없어요.'), findsNothing);
    expect(find.text('0.0'), findsOneWidget);
  });

  for (final scenario in [
    HomeScenario.unset,
    HomeScenario.ready,
    HomeScenario.analyzing,
    HomeScenario.reportFailed,
    HomeScenario.disconnected,
    HomeScenario.missing,
    HomeScenario.overdue,
    HomeScenario.testingR1,
    HomeScenario.testingR2,
    HomeScenario.testingR3,
  ]) {
    testWidgets('$scenario fits 360dp with 150% text', (tester) async {
      await pumpHome(tester, scenario, width: 360, textScale: 1.5);
      await tester.ensureVisible(find.byKey(const Key('home-primary-button')));
      await tester.pump();
      expect(tester.takeException(), isNull);
      if (scenario == HomeScenario.missing) {
        expect(find.text('—'), findsNWidgets(2));
        expect(find.text('0.0'), findsNothing);
      }
      if (scenario == HomeScenario.analyzing) {
        expect(find.textContaining('새 결과 반영 전'), findsOneWidget);
      }
      if (scenario == HomeScenario.overdue) {
        expect(find.textContaining('예정일이 3일 지났어요'), findsOneWidget);
      }
      if (scenario == HomeScenario.disconnected) {
        expect(find.text('워치 미연결'), findsOneWidget);
      }
    });
  }
}
