import 'dart:async';
import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/l10n/app_strings.dart';
import 'package:pacepet_flutter/models/run_route_geometry.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/services/running_audio_settings.dart';
import 'package:pacepet_flutter/services/wear_sync_service.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/running/audio_interval_card.dart';
import 'package:pacepet_flutter/widgets/running/run_route_card.dart';

import 'running_test.dart'
    show MemoryRunStore, FakeRunningWatch, MemorySensorConsentRepository;

class MemoryAudioSettings implements RunningAudioSettings {
  int value = 1000, begins = 0, stops = 0, saves = 0;
  bool fail = false;
  Completer<void>? saveGate;
  Completer<void>? beginGate;
  final begunIds = <String>[];
  @override
  Future<int> load() async => value;
  @override
  Future<void> save(int meters) async {
    saves++;
    await saveGate?.future;
    if (fail) throw StateError('full');
    value = meters;
  }

  @override
  Future<bool> preview(int meters) async => true;
  @override
  Future<void> begin(String sessionId, {double? goalMeters}) async {
    begins++;
    begunIds.add(sessionId);
    await beginGate?.future;
  }

  @override
  Future<void> stop() async {
    stops++;
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  testWidgets('long preparation re-arms audio before the scheduled start', (
    tester,
  ) async {
    final audio = MemoryAudioSettings();
    final store = MemoryRunStore();
    final watch = FakeRunningWatch();
    final controller = RunningController(
      watch: watch,
      store: store,
      audioSettings: audio,
      consentRepository: store.consentRepository,
    );
    try {
      await controller.setConsent(true);
      await controller.start();
      final id = controller.sessionId!;
      await tester.pump(const Duration(seconds: 121));
      audio.beginGate = Completer<void>();
      watch.stream.add(WearStateEvent(sessionId: id, state: 'prepared'));
      await tester.pump();
      expect(audio.begunIds, [id, id]);
      expect(watch.starts, 0);
      audio.beginGate!.complete();
      await tester.pump();
      expect(watch.starts, 1);
      watch.stream.add(WearStateEvent(sessionId: id, state: 'prepared'));
      await tester.pump();
      expect(audio.begins, 2);
      expect(watch.starts, 1);
    } finally {
      controller.dispose();
      await watch.stream.close();
    }
  });

  test(
    'opening history cannot overwrite the session listening snapshot',
    () async {
      final audio = MemoryAudioSettings()..value = 5000;
      final store = MemoryRunStore();
      await store.save({
        'sessionId': 'old',
        'phase': 'ended',
        'goal': const RunningGoal().toJson(),
        'audioIntervalMeters': 2000,
      });
      final watch = FakeRunningWatch()
        ..finalResult = const WearStoredRunResult(
          sessionId: 'old',
          distanceMeters: 0,
          activeDurationSeconds: 1,
          isFinal: true,
        );
      final controller = RunningController(
        watch: watch,
        store: store,
        audioSettings: audio,
        consentRepository: store.consentRepository,
      );
      addTearDown(controller.dispose);
      addTearDown(watch.stream.close);
      await controller.initialize(restoreId: 'old');
      expect(controller.audioIntervalMeters, 5000);
      expect(store.documents['old']!['audioIntervalMeters'], 2000);
      expect(store.documents['old']!['settings_snapshot'], {
        'ttsEnabled': true,
        'ttsIntervalKm': 2,
      });
    },
  );
  test(
    'distance preference persists independently of goal and new runs',
    () async {
      final audio = MemoryAudioSettings();
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final controller = RunningController(
        watch: watch,
        store: store,
        audioSettings: audio,
        consentRepository: store.consentRepository,
      );
      addTearDown(controller.dispose);
      addTearDown(watch.stream.close);
      await controller.initialize();
      expect(controller.audioIntervalMeters, 1000);
      expect(await controller.setAudioInterval(3000), isTrue);
      await controller.setGoal(const RunningGoal(minutes: 45));
      await controller.newRun();
      expect(controller.audioIntervalMeters, 3000);
      final restored = RunningController(
        watch: watch,
        store: store,
        audioSettings: audio,
        consentRepository: store.consentRepository,
      );
      addTearDown(restored.dispose);
      await restored.initialize();
      expect(restored.audioIntervalMeters, 3000);
    },
  );
  test(
    'reject unsupported and active-run changes; failed save preserves setting',
    () async {
      final audio = MemoryAudioSettings();
      final watch = FakeRunningWatch();
      final controller = RunningController(
        watch: watch,
        store: MemoryRunStore(),
        audioSettings: audio,
      );
      addTearDown(controller.dispose);
      addTearDown(watch.stream.close);
      expect(await controller.setAudioInterval(500), isFalse);
      audio.fail = true;
      expect(await controller.setAudioInterval(2000), isFalse);
      expect(controller.audioIntervalMeters, 1000);
      audio.fail = false;
      controller.phase = RunPhase.running;
      expect(await controller.setAudioInterval(0), isFalse);
    },
  );
  test(
    'start waits for preference commit and freezes settings snapshot',
    () async {
      final audio = MemoryAudioSettings()..saveGate = Completer<void>();
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final controller = RunningController(
        watch: watch,
        store: store,
        audioSettings: audio,
        consentRepository: store.consentRepository,
      );
      addTearDown(controller.dispose);
      addTearDown(watch.stream.close);
      await controller.setConsent(true);
      final save = controller.setAudioInterval(2000);
      await Future<void>.delayed(Duration.zero);
      await controller.start();
      expect(watch.preparations, 0);
      audio.saveGate!.complete();
      await save;
      await controller.start();
      expect(audio.begins, 1);
      expect(watch.preparations, 1);
      expect(store.documents[controller.sessionId]?['settings_snapshot'], {
        'ttsEnabled': true,
        'ttsIntervalKm': 2,
      });
    },
  );
  test('route breaks invalid coordinates and explicitly missing segments', () {
    final geometry = RunRouteGeometry(const [
      RunRoutePoint(37, 127, 1),
      RunRoutePoint(37.001, 127, 2),
      RunRoutePoint(37.002, 127, 3, breakBefore: true),
      RunRoutePoint(double.nan, 127, 4),
      RunRoutePoint(37.003, 127, 5),
    ]);
    expect(geometry.points.length, 4);
    expect(geometry.segments.map((segment) => segment.length), [2, 1, 1]);
  });
  test(
    'map bounds fit nearby dateline coordinates without spanning the globe',
    () {
      final geometry = RunRouteGeometry(const [
        RunRoutePoint(0, 179.99, 1),
        RunRoutePoint(.01, -179.99, 2),
      ]);
      expect(geometry.bounds!.southwest.longitude, greaterThan(179));
      expect(geometry.bounds!.northeast.longitude, lessThan(-179));
      expect(geometry.bounds!.contains(geometry.points.first), isTrue);
      expect(geometry.bounds!.contains(geometry.points.last), isTrue);
      expect(RunRouteGeometry(const []).bounds, isNull);
    },
  );
  test('single-point map bounds are finite', () {
    final geometry = RunRouteGeometry(const [RunRoutePoint(37, 127, 1)]);
    expect(geometry.bounds!.southwest, geometry.bounds!.northeast);
    expect(math.max(geometry.points.first.latitude, 0).isFinite, isTrue);
  });
  testWidgets('distance reminder wraps at narrow width and 200 percent text', (
    tester,
  ) async {
    final audio = MemoryAudioSettings();
    final watch = FakeRunningWatch();
    final controller = RunningController(
      watch: watch,
      store: MemoryRunStore(),
      audioSettings: audio,
      consentRepository: MemorySensorConsentRepository(),
    );
    addTearDown(controller.dispose);
    addTearDown(watch.stream.close);
    await tester.binding.setSurfaceSize(const Size(320, 640));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: Scaffold(
          body: MediaQuery(
            data: const MediaQueryData(textScaler: TextScaler.linear(2)),
            child: SingleChildScrollView(
              child: ListenableBuilder(
                listenable: controller,
                builder: (_, _) => AudioIntervalCard(controller: controller),
              ),
            ),
          ),
        ),
      ),
    );
    final slider = tester.getRect(find.byType(Slider));
    await tester.tapAt(Offset(slider.right - 24, slider.center.dy));
    await tester.pump();
    expect(controller.audioIntervalMeters, 5000);
    expect(tester.takeException(), isNull);
  });
  testWidgets('slider previews drag immediately and commits once on release', (
    tester,
  ) async {
    final audio = MemoryAudioSettings()..value = 2000;
    final watch = FakeRunningWatch();
    final controller = RunningController(
      watch: watch,
      store: MemoryRunStore(),
      audioSettings: audio,
      consentRepository: MemorySensorConsentRepository(),
    );
    addTearDown(controller.dispose);
    addTearDown(watch.stream.close);
    await controller.initialize();
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: Scaffold(
          body: ListenableBuilder(
            listenable: controller,
            builder: (_, _) => AudioIntervalCard(controller: controller),
          ),
        ),
      ),
    );
    expect(find.text('2km마다'), findsOneWidget);
    expect(tester.widget<Slider>(find.byType(Slider)).divisions, 3);
    final bounds = tester.getRect(find.byType(Slider));
    final gesture = await tester.startGesture(
      Offset(bounds.left + 24 + (bounds.width - 48) / 3, bounds.center.dy),
    );
    await gesture.moveTo(Offset(bounds.right - 24, bounds.center.dy));
    await tester.pump();
    expect(
      tester
          .widget<Text>(find.byKey(const ValueKey('audio-interval-value')))
          .data,
      '5km마다',
    );
    expect(audio.saves, 0);
    expect(controller.audioIntervalMeters, 2000);
    audio.saveGate = Completer<void>();
    await gesture.up();
    await tester.pump();
    expect(audio.saves, 1);
    expect(tester.widget<Slider>(find.byType(Slider)).onChanged, isNull);
    audio.saveGate!.complete();
    await tester.pumpAndSettle();
    expect(controller.audioIntervalMeters, 5000);
    expect(audio.saves, 1);
  });
  testWidgets('failed slider save restores 2km and off switch remembers it', (
    tester,
  ) async {
    final audio = MemoryAudioSettings()..value = 2000;
    final watch = FakeRunningWatch();
    final controller = RunningController(
      watch: watch,
      store: MemoryRunStore(),
      audioSettings: audio,
      consentRepository: MemorySensorConsentRepository(),
    );
    addTearDown(controller.dispose);
    addTearDown(watch.stream.close);
    await controller.initialize();
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: Scaffold(
          body: ListenableBuilder(
            listenable: controller,
            builder: (_, _) => AudioIntervalCard(controller: controller),
          ),
        ),
      ),
    );
    audio.fail = true;
    final bounds = tester.getRect(find.byType(Slider));
    await tester.tapAt(Offset(bounds.right - 24, bounds.center.dy));
    await tester.pumpAndSettle();
    expect(controller.audioIntervalMeters, 2000);
    expect(tester.widget<Slider>(find.byType(Slider)).value, 1);
    expect(find.text('2km마다'), findsOneWidget);
    expect(controller.message, AppStrings.audioSettingsFailed);
    audio.fail = false;
    await tester.tap(find.byType(Switch));
    await tester.pumpAndSettle();
    expect(controller.audioIntervalMeters, 0);
    expect(tester.widget<Slider>(find.byType(Slider)).onChanged, isNull);
    await tester.tap(find.byType(Switch));
    await tester.pumpAndSettle();
    expect(controller.audioIntervalMeters, 2000);
    expect(audio.value, 2000);
  });
  testWidgets('missing coordinates never invent a map or route', (
    tester,
  ) async {
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: RunRouteCard(
            points: const [],
            status: RunRouteStatus.gpsUnavailable,
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text(AppStrings.routeGpsUnavailable), findsOneWidget);
    expect(find.text(AppStrings.mapExpand), findsNothing);
  });
  testWidgets('without map configuration real coordinates still draw offline', (
    tester,
  ) async {
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: RunRouteCard(
            points: const [
              RunRoutePoint(37, 127, 1),
              RunRoutePoint(37.001, 127.001, 2),
            ],
            status: RunRouteStatus.ready,
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text(AppStrings.mapUnavailable), findsOneWidget);
    expect(find.text(AppStrings.mapExpand), findsNothing);
    expect(tester.takeException(), isNull);
  });
}
