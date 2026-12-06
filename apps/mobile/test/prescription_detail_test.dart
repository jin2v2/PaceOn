import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/l10n/app_strings.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/screens/running/prescription_detail_screen.dart';
import 'package:pacepet_flutter/services/running_api.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';

import 'running_test.dart'
    show
        FakeRunningApi,
        FakeRunningWatch,
        MemoryRunStore,
        MemorySensorConsentRepository;

class _PrescriptionApi extends FakeRunningApi
    implements RunningPrescriptionApi, RunningPrescriptionDetailApi {
  int detailCalls = 0;

  @override
  Future<RunningGoal> createPrescription(
    RunningGoal requested, {
    required String idempotencyKey,
  }) async => RunningGoal(
    minutes: requested.minutes,
    zone: requested.zone,
    requestedZone: requested.zone,
    prescriptionId: '42',
    distanceKm: 4,
    paceSeconds: 360,
  );

  @override
  Future<RunningGoal> prescription(String prescriptionId) async {
    detailCalls++;
    return const RunningGoal(
      minutes: 25,
      zone: 'Z3',
      requestedZone: 'Z4',
      prescriptionId: '42',
      distanceKm: 4,
      paceSeconds: 375,
      capped: true,
      flags: ['session_distance_capped'],
      segments: [
        RunningSegment('WU', 300, 390, targetHeartRate: 135),
        RunningSegment('T', 900, 300, targetHeartRate: 165),
        RunningSegment('JOG', 180, null, targetHeartRate: 145),
        RunningSegment('CD', 300, 420),
      ],
    );
  }
}

void main() {
  testWidgets('loads and displays the received prescription details', (
    tester,
  ) async {
    final api = _PrescriptionApi();
    final watch = FakeRunningWatch();
    final controller = RunningController(
      api: api,
      prescriptionApiEnabled: true,
      watch: watch,
      store: MemoryRunStore(),
      consentRepository: MemorySensorConsentRepository(),
    );
    addTearDown(watch.stream.close);
    addTearDown(controller.dispose);
    controller
      ..goal = const RunningGoal(
        minutes: 25,
        zone: 'Z4',
        requestedZone: 'Z4',
        prescriptionId: '42',
      )
      ..goalConfigured = true;
    await tester.binding.setSurfaceSize(const Size(390, 844));
    addTearDown(() => tester.binding.setSurfaceSize(null));

    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: PrescriptionDetailScreen(controller: controller),
      ),
    );
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));

    expect(api.detailCalls, 1);
    expect(find.text(AppStrings.prescriptionReady), findsOneWidget);
    expect(find.text('숨차게'), findsOneWidget);
    expect(find.text('적당히 힘들게'), findsOneWidget);
    expect(find.text('준비 운동'), findsOneWidget);
    expect(find.text('템포 러닝'), findsOneWidget);
    expect(find.text('135 bpm'), findsOneWidget);
    expect(find.text(AppStrings.freePace), findsOneWidget);
    expect(find.text('145 bpm'), findsOneWidget);
    expect(find.textContaining('이번 러닝의 거리를 제한'), findsOneWidget);
    expect(find.text(AppStrings.prepareRun), findsOneWidget);
    expect(controller.goal.segments, hasLength(4));
  });

  testWidgets('a storage failure keeps details retryable and blocks prepare', (
    tester,
  ) async {
    final api = _PrescriptionApi();
    final watch = FakeRunningWatch();
    final store = MemoryRunStore()..fail = true;
    final controller = RunningController(
      api: api,
      prescriptionApiEnabled: true,
      watch: watch,
      store: store,
      consentRepository: MemorySensorConsentRepository(),
    );
    addTearDown(watch.stream.close);
    addTearDown(controller.dispose);
    controller
      ..goal = const RunningGoal(
        minutes: 25,
        zone: 'Z4',
        requestedZone: 'Z4',
        prescriptionId: '42',
      )
      ..goalConfigured = true;

    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: PrescriptionDetailScreen(controller: controller),
      ),
    );
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));

    expect(controller.goal.segments, isEmpty);
    expect(controller.message, AppStrings.runSaveFailed);
    expect(find.text(AppStrings.runSaveFailed), findsOneWidget);

    store.fail = false;
    await tester.tap(find.text(AppStrings.prescriptionRetry));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));

    expect(controller.goal.segments, hasLength(4));
    expect(controller.message, isNull);
    expect(find.text(AppStrings.runSaveFailed), findsNothing);
  });

  testWidgets('details remain scrollable on a narrow large-text screen', (
    tester,
  ) async {
    final api = _PrescriptionApi();
    final watch = FakeRunningWatch();
    final controller = RunningController(
      api: api,
      prescriptionApiEnabled: true,
      watch: watch,
      store: MemoryRunStore(),
      consentRepository: MemorySensorConsentRepository(),
    );
    addTearDown(watch.stream.close);
    addTearDown(controller.dispose);
    controller
      ..goal = const RunningGoal(
        minutes: 25,
        zone: 'Z4',
        requestedZone: 'Z4',
        prescriptionId: '42',
      )
      ..goalConfigured = true;
    await tester.binding.setSurfaceSize(const Size(320, 568));
    addTearDown(() => tester.binding.setSurfaceSize(null));

    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        builder: (context, child) => MediaQuery(
          data: MediaQuery.of(context)
              .copyWith(textScaler: const TextScaler.linear(2)),
          child: child!,
        ),
        home: PrescriptionDetailScreen(controller: controller),
      ),
    );
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));

    expect(tester.takeException(), isNull);
    expect(find.byKey(const Key('prescription-detail-scroll')), findsOneWidget);
    await tester.drag(
      find.byKey(const Key('prescription-detail-scroll')),
      const Offset(0, -400),
    );
    await tester.pump();
    expect(tester.takeException(), isNull);
  });
}
