// Offline store artwork capture. Uses production widgets and test-only data.
// Run with --dart-define=STORE_SCREENSHOTS=true; normal tests skip this export.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/controllers/home_controller.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/models/analysis_report.dart';
import 'package:pacepet_flutter/models/home_data.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/screens/home_screen.dart';
import 'package:pacepet_flutter/screens/ranking_screen.dart';
import 'package:pacepet_flutter/screens/running/prescription_detail_screen.dart';
import 'package:pacepet_flutter/screens/running/run_history_detail_screen.dart';
import 'package:pacepet_flutter/screens/running_tab.dart';
import 'package:pacepet_flutter/services/home_repository.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';
import 'package:pacepet_flutter/services/paceon_backend_api.dart';
import 'package:pacepet_flutter/services/running_api.dart';
import 'package:pacepet_flutter/services/wear_sync_service.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/adaptive_shell.dart';
import 'package:pacepet_flutter/widgets/running/run_analysis_panel.dart';
import 'running_test.dart' show FakeRunningApi, FakeRunningWatch, MemoryRunStore;

const storeGoal = RunningGoal(
  minutes: 30, zone: 'Z2', prescriptionId: 'store-example',
  distanceKm: 4.8, paceSeconds: 375,
  segments: [
    RunningSegment('WU', 300, 390, targetHeartRate: 135),
    RunningSegment('E', 1200, 368, targetHeartRate: 148),
    RunningSegment('CD', 300, 390, targetHeartRate: 135),
  ],
);

class StoreHomeRepository implements HomeRepository {
  @override
  Future<HomeData> load() async => HomeData(
    localDate: DateTime(2026, 9, 25), weeklyDistanceKm: 12.4,
    activityDates: [DateTime(2026, 9, 21), DateTime(2026, 9, 23), DateTime(2026, 9, 25)],
    runner: const HomeRunnerState(daysToTest: 24),
    prescription: const HomePrescription(
      id: 'store-example', distanceKm: 4.8, averagePaceSecKm: 375,
      zone: 'Z2', availableMinutes: 30,
    ),
    watch: WatchConnection.connected,
  );
}

class StorePrescriptionApi extends FakeRunningApi implements RunningPrescriptionDetailApi {
  @override
  Future<RunningGoal> prescription(String id) async => storeGoal;
}

class StoreRankingTransport implements JsonApiTransport {
  @override
  Future<ApiResponse> send({required String method, required Uri uri,
    required Map<String, String> headers, Object? body}) async {
    final entries = [
      ('새벽러너', 18600, 348), ('달빛산책', 15200, 361),
      ('나의페이스', 12400, 368), ('한걸음씩', 10800, 380), ('느긋한러너', 8600, 396),
    ];
    Map<String, Object?> entry(int index) => {
      'rank': index + 1, 'nickname': entries[index].$1, 'tier': 1,
      'distance_m': entries[index].$2, 'best_1km_pace_s': entries[index].$3,
      'is_me': index == 2,
    };
    return ApiResponse(statusCode: 200, body: {'data': {
      'week_start': '2026-09-20T15:00:00Z', 'week_end': '2026-09-27T15:00:00Z',
      'metric': uri.queryParameters['metric'] ?? 'distance',
      'selected_tier': 1, 'my_tier': 1,
      'top': [for (var i = 0; i < entries.length; i++) entry(i)],
      'me': entry(2), 'neighbors': <Object>[],
    }});
  }
}

AnalysisReport storeReport() => AnalysisReport.fromJson({
  'run_id': 'store-example-run', 'report_status': 'READY', 'report_revision': 1,
  'error': null, 'report_json': {
    'summary': {'distance_m': 4800, 'duration_s': 1800, 'avg_pace_sec_km': 375, 'avg_hr': 148},
    'verdict': {'label': '계획대로', 'score': 97.3,
      'reason_keys': ['all_segments_in_range'], 'tags': <String>[]},
    'condition': {'label': '평소와 비슷해요', 'reason_key': 'hr_as_usual',
      'excluded_from_vdot': false, 'hr_cost_ratio': 1.01},
    'level': <String, Object?>{},
    'segments': [
      {'label': 'WU', 'planned_pace': 390, 'actual_pace': 390, 'tol': null, 'passed': null},
      {'label': 'E', 'planned_pace': 368, 'actual_pace': 368, 'tol': [-0.04, 0.04], 'passed': true},
      {'label': 'CD', 'planned_pace': 390, 'actual_pace': 390, 'tol': null, 'passed': null},
    ],
    'splits': [for (var minute = 1; minute <= 30; minute++) {
      'min': minute,
      'pace': minute <= 5 || minute > 25 ? 390 + (minute % 3 - 1) * 3 : 368 + (minute % 5 - 2) * 3,
      'hr': minute <= 5 ? 130 + minute * 3 : minute > 25 ? 150 - (minute - 25) * 3 : 150 + minute % 4,
    }],
    'pauses': <Object>[],
    'next': {'max_session_km': 5.3, 'week_km': 12.4, 'week_sessions': 3, 'days_to_test': 24},
    'data_notes': <String>[], 'rpe': {'value': 3, 'asked': true},
  },
});

void main() {
  const enabled = bool.fromEnvironment('STORE_SCREENSHOTS');
  testWidgets('export six current mobile store screens at 3x', (tester) async {
    final output = Directory(const String.fromEnvironment('STORE_CAPTURE_DIR',
      defaultValue: '../../paceon-docs/store-assets/ko-KR/source/screens'));
    await tester.runAsync(() async {
    await output.create(recursive: true);
    await (FontLoader('Pretendard')
      ..addFont(rootBundle.load('assets/fonts/Pretendard-Regular.otf'))
      ..addFont(rootBundle.load('assets/fonts/Pretendard-SemiBold.otf'))
      ..addFont(rootBundle.load('assets/fonts/Pretendard-Bold.otf'))).load();
    await (FontLoader('BarlowCondensed')
      ..addFont(rootBundle.load('assets/fonts/BarlowCondensed-SemiBold.ttf'))).load();
    await (FontLoader('MaterialIcons')
      ..addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'))).load();
    });
    await tester.binding.setSurfaceSize(const Size(390, 844));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    final captureKey = GlobalKey();

    Future<void> render(Widget screen) async {
      await tester.pumpWidget(RepaintBoundary(key: captureKey,
        child: MaterialApp(debugShowCheckedModeBanner: false,
          theme: buildHomeTheme(), home: screen)));
      for (var i = 0; i < 30; i++) {
        await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 20)));
        await tester.pump(const Duration(milliseconds: 20));
      }
      expect(tester.takeException(), isNull);
      expect(tester.widgetList<RawImage>(find.byType(RawImage))
        .every((image) => image.image != null), isTrue);
    }

    Future<void> save(String name) async {
      await tester.pump();
      final boundary = captureKey.currentContext!.findRenderObject()! as RenderRepaintBoundary;
      final image = await tester.runAsync(() => boundary.toImage(pixelRatio: 3));
      expect(image!.width, 1170);
      expect(image.height, 2532);
      final data = await tester.runAsync(() => image.toByteData(format: ui.ImageByteFormat.png));
      await tester.runAsync(() => File('${output.path}/$name.png').writeAsBytes(data!.buffer.asUint8List()));
      image.dispose();
      expect(tester.takeException(), isNull);
    }

    final home = HomeController(StoreHomeRepository());
    addTearDown(home.dispose);
    await home.refresh();
    await render(AdaptiveShell(index: homeDestinationIndex, homeStyle: true,
      onDestinationSelected: (_) {}, child: HomeScreen(controller: home, onDestination: (_) {})));
    expect(find.text('4.8'), findsOneWidget);
    await save('01-home');

    final watch = FakeRunningWatch();
    final store = MemoryRunStore();
    final controller = RunningController(watch: watch, store: store,
      api: StorePrescriptionApi(), consentRepository: store.consentRepository,
      clock: () => DateTime(2026, 9, 25, 7, 45));
    addTearDown(controller.dispose);
    addTearDown(watch.stream.close);
    await controller.setConsent(true);
    controller..goal = storeGoal..goalConfigured = true..connected = true;
    await render(PrescriptionDetailScreen(controller: controller));
    expect(controller.goal.segments, hasLength(3));
    await save('02-plan');

    controller..sessionId = 'store-example-run'..phase = RunPhase.running;
    // Deliver through the existing channel so freshness is recorded normally.
    watch.stream.add(const WearMetricsEvent(
      sessionId: 'store-example-run', sequence: 1, displayAtEpochMs: 0,
      distanceMeters: 1234, activeDurationSeconds: 465, isMoving: true,
      isFinal: false, heartRateBpm: 148, stepsPerMinute: 172,
      paceMillisPerKilometer: 375000, exerciseState: 'ACTIVE'));
    await render(AdaptiveShell(index: homeDestinationIndex, homeStyle: true,
      hideNavigation: true, onDestinationSelected: (_) {},
      child: RunningTab(controller: controller, onBack: () {})));
    expect(controller.stale, isFalse);
    expect(find.text('148'), findsOneWidget);
    expect(find.text('172'), findsOneWidget);
    await save('03-live');

    controller..phase = RunPhase.ended..viewingHistory = true
      ..delivery = RunDelivery.ready..report = storeReport()
      ..rpe = 3..rpeAnswered = true..newBadgesLoaded = true
      ..photo = RunPhotoSnapshot(sessionId: 'store-example-run',
        seconds: 1800, distanceMeters: 4800, paceMillis: 375000,
        speedMps: 2.6666667, heartRate: 148);
    await render(Scaffold(body: SafeArea(child: RunHistoryDetailScreen(controller: controller))));
    expect(find.text('러닝 기록 요약'), findsOneWidget);
    await save('04-record');
    await tester.scrollUntilVisible(find.text('계획대로'), 300,
      scrollable: find.descendant(of: find.byKey(const Key('run-history-detail-scroll')),
        matching: find.byType(Scrollable)).first);
    await Scrollable.ensureVisible(tester.element(find.byType(RunAnalysisPanel)),
      alignment: 0, duration: Duration.zero);
    await tester.pump(const Duration(milliseconds: 300));
    await save('05-analysis');

    final api = PaceOnBackendApi(PaceOnApiClient(
      baseUri: Uri.parse('https://store-fixture.invalid'),
      tokenProvider: const StaticApiTokenProvider('offline-fixture'),
      transport: StoreRankingTransport()));
    await render(AdaptiveShell(index: 0, homeStyle: true,
      onDestinationSelected: (_) {}, child: RankingScreen(api: api)));
    expect(find.text('나의페이스'), findsWidgets);
    await save('06-ranking');
    await tester.pumpWidget(const SizedBox.shrink());
  }, skip: !enabled);
}
