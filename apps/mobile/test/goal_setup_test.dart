import 'package:pacepet_flutter/services/wear_sync_service.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/l10n/app_strings.dart';
import 'package:pacepet_flutter/models/home_data.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/screens/running/running_goal_sheet.dart';
import 'package:pacepet_flutter/services/running_api.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';

import 'running_test.dart'
    show
        FakeRunningApi,
        MemoryRunStore,
        FakeRunningWatch,
        MemorySensorConsentRepository;
import 'widget_test.dart' show stubNativeChannels;

class _RetryPrescriptionApi extends FakeRunningApi
    implements RunningPrescriptionApi {
  _RetryPrescriptionApi(this.store);

  final MemoryRunStore store;
  final keys = <String>[];
  bool failNext = true;

  @override
  Future<RunningGoal> createPrescription(
    RunningGoal requested, {
    required String idempotencyKey,
  }) async {
    keys.add(idempotencyKey);
    expect((await store.load())?['prescriptionRequestKey'], idempotencyKey);
    if (failNext) {
      failNext = false;
      throw StateError('response lost');
    }
    return RunningGoal(
      prescriptionId: '17',
      minutes: requested.minutes,
      zone: requested.zone,
      distanceKm: 4.2,
    );
  }
}

class _NotReadyPrescriptionApi extends FakeRunningApi
    implements RunningPrescriptionApi {
  @override
  Future<RunningGoal> createPrescription(
    RunningGoal requested, {
    required String idempotencyKey,
  }) async => throw const PaceOnApiException(
    statusCode: 422,
    code: 'RUNNER_STATE_NOT_READY',
    message: 'Runner state is not ready',
  );
}

void main() {
  late RunningController controller;
  late MemoryRunStore store;
  late FakeRunningWatch watch;

  Future<void> openGoal(
    WidgetTester tester, {
    Size size = const Size(390, 844),
    double textScale = 1,
    double bottomInset = 0,
  }) async {
    stubNativeChannels(tester);
    store = MemoryRunStore();
    watch = FakeRunningWatch();
    controller = RunningController(
      watch: watch,
      store: store,
      consentRepository: MemorySensorConsentRepository(),
    );
    addTearDown(controller.dispose);
    addTearDown(watch.stream.close);
    await tester.binding.setSurfaceSize(size);
    tester.view.padding = FakeViewPadding(bottom: bottomInset);
    tester.platformDispatcher.textScaleFactorTestValue = textScale;
    addTearDown(() {
      tester.binding.setSurfaceSize(null);
      tester.view.resetPadding();
      tester.platformDispatcher.clearTextScaleFactorTestValue();
    });
    await tester.pumpWidget(
      MaterialApp(
        theme: ThemeData.dark(),
        home: Scaffold(
          body: Builder(
            builder: (context) => TextButton(
              onPressed: () => showRunningGoal(context, controller),
              child: const Text('open'),
            ),
          ),
        ),
      ),
    );
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
  }

  Future<void> select(WidgetTester tester, String label) async {
    final scroll = find.descendant(
      of: find.byKey(const Key('goal-scroll')),
      matching: find.byType(Scrollable),
    );
    await tester.scrollUntilVisible(find.text(label), 140, scrollable: scroll);
    await tester.pumpAndSettle();
    await Scrollable.ensureVisible(
      tester.element(find.text(label)),
      alignment: .1,
    );
    await tester.pumpAndSettle();
    expect(find.text(label).hitTestable(), findsOneWidget);
    await tester.tap(find.text(label));
    await tester.pumpAndSettle();
  }

  testWidgets('goal setup opens directly and free running is unavailable', (
    tester,
  ) async {
    await openGoal(tester, bottomInset: 48);
    expect(find.byKey(const Key('running-goal-sheet')), findsOneWidget);
    expect(find.text(AppStrings.freeRunTitle), findsNothing);
    expect(find.text(AppStrings.chooseRun), findsNothing);
    expect(find.text(AppStrings.confirmGoal), findsOneWidget);
    expect(controller.goalConfigured, false);
    await tester.tap(find.byTooltip(AppStrings.close));
    await tester.pumpAndSettle();
  });

  test('production flow rejects free and unprescribed goals', () async {
    final controller = RunningController(
      watch: FakeRunningWatch(),
      store: MemoryRunStore(),
      consentRepository: MemorySensorConsentRepository(),
      enforcePrescribedGoals: true,
    );
    try {
      await controller.initialize();
      expect(
        await controller.setGoal(const RunningGoal(isFree: true)),
        isFalse,
      );
      expect(
        await controller.setGoal(const RunningGoal(minutes: 30, zone: 'Z2')),
        isFalse,
      );
      expect(controller.message, AppStrings.prescriptionUnavailable);
    } finally {
      controller.dispose();
      await (controller.watch as FakeRunningWatch).stream.close();
    }
  });

  test('an unready runner state explains where to check the tests', () async {
    final watch = FakeRunningWatch();
    final controller = RunningController(
      watch: watch,
      store: MemoryRunStore(),
      api: _NotReadyPrescriptionApi(),
      consentRepository: MemorySensorConsentRepository(),
      prescriptionApiEnabled: true,
      enforcePrescribedGoals: true,
    );
    try {
      await controller.initialize();
      expect(await controller.setGoal(const RunningGoal()), isFalse);
      expect(controller.message, AppStrings.prescriptionTestsNotReady);
    } finally {
      controller.dispose();
      await watch.stream.close();
    }
  });

  test(
    'a lost prescription response reuses the saved request after restart',
    () async {
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final api = _RetryPrescriptionApi(store);
      RunningController createController() => RunningController(
        store: store,
        watch: watch,
        api: api,
        consentRepository: MemorySensorConsentRepository(),
        prescriptionApiEnabled: true,
        enforcePrescribedGoals: true,
      );
      var running = createController();
      addTearDown(() async {
        running.dispose();
        await watch.stream.close();
      });
      const requested = RunningGoal(minutes: 30, zone: 'Z2');

      await running.initialize();
      expect(await running.setGoal(requested), isFalse);
      final savedKey = (await store.load())?['prescriptionRequestKey'];
      expect(savedKey, isA<String>());
      expect((await store.load())?['goalConfigured'], isFalse);

      running.dispose();
      running = createController();
      await running.initialize();
      expect(await running.setGoal(requested), isTrue);

      expect(api.keys, [savedKey, savedKey]);
      expect(running.goal.prescriptionId, '17');
      expect((await store.load())?['goalConfigured'], isTrue);
      expect((await store.load())?['prescriptionRequestKey'], isNull);
    },
  );

  test(
    'production flow blocks a prescription whose details were not loaded',
    () async {
      final watch = FakeRunningWatch();
      final controller = RunningController(
        api: FakeRunningApi(),
        watch: watch,
        store: MemoryRunStore(),
        consentRepository: MemorySensorConsentRepository(),
        prescriptionApiEnabled: true,
        enforcePrescribedGoals: true,
      );
      try {
        await controller.initialize();
        expect(
          await controller.setGoal(
            const RunningGoal(prescriptionId: '17', minutes: 30, zone: 'Z2'),
          ),
          isTrue,
        );
        await controller.setConsent(true);

        await controller.start();

        expect(watch.preparations, 0);
        expect(controller.message, AppStrings.prescriptionLoadFailed);
      } finally {
        controller.dispose();
        await watch.stream.close();
      }
    },
  );

  for (final free in [false, true]) {
    testWidgets('start command carries active time limit (free=$free)', (
      tester,
    ) async {
      stubNativeChannels(tester);
      final watch = FakeRunningWatch();
      final controller = RunningController(
        watch: watch,
        store: MemoryRunStore(),
        consentRepository: MemorySensorConsentRepository(),
      );
      try {
        await controller.initialize();
        await controller.setGoal(RunningGoal(minutes: 10, isFree: free));
        await controller.setConsent(true);
        await controller.start();
        watch.stream.add(
          WearStateEvent(sessionId: controller.sessionId!, state: 'prepared'),
        );
        await tester.pump();
        expect(watch.starts, 1);
        expect(watch.receivedLimit, free ? 0 : 600);
      } finally {
        controller.dispose();
        await watch.stream.close();
      }
    });
  }

  test('timed goals preserve legacy duration and all three test limits', () {
    expect(RunningGoal.fromJson({'minutes': 30}).limitSeconds, 1800);
    for (final test in InitialTest.values) {
      final goal = RunningGoal.fromHome(
        HomeData(
          localDate: DateTime(2026),
          weeklyDistanceKm: 0,
          activityDates: const [],
          runner: const HomeRunnerState(daysToTest: null),
          nextTest: test,
        ),
      );
      expect(
        goal.limitSeconds,
        {
          InitialTest.easy20: 1200,
          InitialTest.effort6: 360,
          InitialTest.effort12: 720,
          InitialTest.retest12: 720,
        }[test],
      );
    }
  });

  testWidgets(
    'light goal choices use reference descriptions and save protocol codes only on confirm',
    (tester) async {
      await openGoal(tester);
      expect(
        Theme.of(tester.element(find.byKey(const Key('running-goal-sheet'))))
            .brightness,
        Brightness.light,
      );
      expect(
        tester.widget<BottomSheet>(find.byType(BottomSheet)).backgroundColor,
        HomeColors.background,
      );
      final slider = find.byKey(const Key('goal-duration'));
      await tester.tap(slider);
      await tester.pumpAndSettle();
      expect(tester.widget<Slider>(slider).value, 50);
      expect(controller.goal.minutes, 30);
      for (final zone in ['Z1', 'Z2', 'Z3', 'Z4', 'Z5']) {
        await select(tester, AppStrings.intensityLabels[zone]!);
        expect(
          find.text(AppStrings.intensityGuides[zone]!.when),
          findsOneWidget,
        );
        expect(
          find.text(AppStrings.intensityGuides[zone]!.session),
          findsOneWidget,
        );
        expect(find.textContaining(RegExp(r'\bZ[1-5]\b')), findsNothing);
        expect(store.documents, isEmpty);
      }
      expect(find.text('50분 · 짧고 강하게'), findsOneWidget);
      await tester.tap(find.text(AppStrings.confirmGoal));
      await tester.pumpAndSettle();
      expect(controller.goal.zone, 'Z5');
      expect(controller.goal.minutes, 50);
      expect(store.documents['draft']?['goal']['zone'], 'Z5');
      expect(controller.goal.description, '50분 · 짧고 강하게');
      expect(watch.preparations, 0);
      expect(watch.starts, 0);

      await tester.tap(find.text('open'));
      await tester.pumpAndSettle();
      expect(find.text('50분 · 짧고 강하게'), findsOneWidget);
      await select(tester, '아주 가볍게');
      await tester.tap(find.byTooltip(AppStrings.close));
      await tester.pumpAndSettle();
      expect(controller.goal.zone, 'Z5');
    },
  );

  testWidgets('failed goal save keeps the selected choice for retry', (
    tester,
  ) async {
    await openGoal(tester);
    await select(tester, '적당히 힘들게');
    store.fail = true;
    await tester.tap(find.text(AppStrings.confirmGoal));
    await tester.pumpAndSettle();
    expect(find.text(AppStrings.runSaveFailed), findsOneWidget);
    expect(find.text('30분 · 적당히 힘들게'), findsOneWidget);
    expect(controller.goal.zone, 'Z2');
    store.fail = false;
    await tester.tap(find.text(AppStrings.confirmGoal));
    await tester.pumpAndSettle();
    expect(controller.goal.zone, 'Z3');
    expect(find.byKey(const Key('running-goal-sheet')), findsNothing);
  });

  for (final size in [const Size(320, 568), const Size(740, 360)]) {
    testWidgets('goal setup scrolls and confirms at $size with large text', (
      tester,
    ) async {
      await openGoal(tester, size: size, textScale: 1.5);
      await select(tester, '짧고 강하게');
      expect(find.text(AppStrings.confirmGoal).hitTestable(), findsOneWidget);
      await tester.tap(find.text(AppStrings.confirmGoal));
      await tester.pumpAndSettle();
      expect(controller.goal.zone, 'Z5');
      expect(tester.takeException(), isNull);
    });
  }

  testWidgets('test goal shows its light guide without editable intensities', (
    tester,
  ) async {
    await openGoal(tester);
    await tester.tap(find.byTooltip(AppStrings.close));
    await tester.pumpAndSettle();
    await controller.setGoal(
      const RunningGoal(test: InitialTest.effort6, minutes: 6),
    );
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    expect(find.text(AppStrings.effort6Guide), findsOneWidget);
    expect(
      Theme.of(tester.element(find.text(AppStrings.effort6Guide))).brightness,
      Brightness.light,
    );
    expect(find.byType(Slider), findsNothing);
    await tester.tap(find.text(AppStrings.close));
    await tester.pumpAndSettle();
    expect(controller.goal.test, InitialTest.effort6);
  });
}
