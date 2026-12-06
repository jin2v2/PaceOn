import 'dart:async';
import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/l10n/app_strings.dart';
import 'package:pacepet_flutter/models/home_data.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/screens/running_tab.dart';
import 'package:pacepet_flutter/screens/sensor_consent_dialog.dart';
import 'package:pacepet_flutter/screens/run_photo_editor.dart';
import 'package:pacepet_flutter/services/local_home_repository.dart';
import 'package:pacepet_flutter/services/running_repository.dart';
import 'package:pacepet_flutter/services/sensor_consent_repository.dart';
import 'package:pacepet_flutter/services/wear_sync_service.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/run_photo/run_sticker_view.dart';

import 'running_test.dart'
    show MemoryRunStore, FakeRunningWatch, FakeRunningApi;

class StoredResultWatch extends FakeRunningWatch {
  final results = <String, WearStoredRunResult>{};
  @override
  Future<WearStoredRunResult?> result(String id) async => results[id];
}

class DeferredUploadApi extends FakeRunningApi {
  final uploaded = Completer<void>();
  final acknowledge = Completer<void>();
  @override
  Future<void> upload(
    String serverId,
    String chunkId,
    List<Map<String, dynamic>> raw,
  ) async {
    chunks.add(chunkId);
    uploaded.complete();
    await acknowledge.future;
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  testWidgets(
    'corner handle scales and rotates without moving the sticker center',
    (tester) async {
      final sticker = RunSticker(RunStickerKind.distance);
      Widget canvas(bool editable) => MaterialApp(
        home: StatefulBuilder(
          builder: (_, refresh) => Center(
            child: SizedBox(
              width: 300,
              height: 500,
              child: Stack(
                children: [
                  RunStickerView(
                    sticker: sticker,
                    index: 0,
                    canvasSize: const Size(300, 500),
                    selected: true,
                    editable: editable,
                    onSelected: () {},
                    onChanged: () => refresh(() {}),
                    child: const Text('1.23'),
                  ),
                ],
              ),
            ),
          ),
        ),
      );
      await tester.pumpWidget(canvas(true));
      final handle = find.byKey(const ValueKey('sticker-transform-0'));
      expect(handle, findsOneWidget);
      await tester.drag(handle, const Offset(65, -50));
      await tester.pump();
      expect(sticker.scale, greaterThan(1));
      expect(sticker.rotation, lessThan(-.2));
      expect(sticker.x, .5);
      expect(sticker.y, .4);
      await tester.pumpWidget(canvas(false));
      expect(handle, findsNothing);
      expect(tester.takeException(), isNull);
    },
  );
  testWidgets('two-finger gesture changes sticker scale and angle together', (
    tester,
  ) async {
    final sticker = RunSticker(RunStickerKind.distance);
    await tester.pumpWidget(
      MaterialApp(
        home: StatefulBuilder(
          builder: (_, refresh) => Center(
            child: SizedBox(
              width: 300,
              height: 500,
              child: Stack(
                children: [
                  RunStickerView(
                    sticker: sticker,
                    index: 0,
                    canvasSize: const Size(300, 500),
                    selected: true,
                    editable: true,
                    onSelected: () {},
                    onChanged: () => refresh(() {}),
                    child: const Text('1.23'),
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
    final center = tester.getCenter(find.byKey(const ValueKey('sticker-0')));
    final left = await tester.createGesture(pointer: 1);
    final right = await tester.createGesture(pointer: 2);
    await left.down(center - const Offset(35, 0));
    await right.down(center + const Offset(35, 0));
    await left.moveTo(center - const Offset(50, 20));
    await right.moveTo(center + const Offset(50, 20));
    await tester.pump();
    await left.moveTo(center - const Offset(75, 45));
    await right.moveTo(center + const Offset(75, 45));
    await tester.pump();
    expect(sticker.scale, greaterThan(1));
    expect(sticker.rotation.abs(), greaterThan(.1));
    await left.up();
    await right.up();
    expect(tester.takeException(), isNull);
  });
  test(
    'revocation during in-flight upload keeps its ACK but stops end/report',
    () async {
      final store = MemoryRunStore();
      final api = DeferredUploadApi();
      var permitted = true;
      store.packets = [
        {'sequence': 1, 'isFinal': true, 'raw': <String, dynamic>{}},
      ];
      final document = <String, dynamic>{
        'sessionId': 'in-flight',
        'goal': const RunningGoal().toJson(),
      };
      final pending = RunningUploader(
        api,
        store,
        canUpload: () => permitted,
      ).deliver(document);
      final rejected = expectLater(pending, throwsStateError);
      await api.uploaded.future;
      permitted = false;
      api.acknowledge.complete();
      await rejected;
      expect(api.endings, 0);
      expect(document['acked'], ['in-flight:1-1']);
      expect((await store.all()).single['acked'], ['in-flight:1-1']);
    },
  );
  late MemoryRunStore store;
  late StoredResultWatch watch;
  late RunningController controller;
  var now = DateTime(2026, 9, 16, 12);
  setUp(() {
    now = DateTime(2026, 9, 16, 12);
    store = MemoryRunStore();
    watch = StoredResultWatch();
    controller = RunningController(
      store: store,
      watch: watch,
      consentRepository: store.consentRepository,
      clock: () => now,
    );
  });
  tearDown(() async {
    controller.dispose();
    await watch.stream.close();
  });
  Future<void> settle() async {
    for (var i = 0; i < 20; i++) {
      await Future<void>.delayed(Duration.zero);
    }
  }

  Future<void> prepare() async {
    await controller.setConsent(true);
    await controller.start();
  }

  void state(String value, {String? id}) => watch.stream.add(
    WearStateEvent(sessionId: id ?? controller.sessionId!, state: value),
  );

  test('one consent survives completion and app restart; obsolete consent does not', () async {
    await prepare();
    controller.phase = RunPhase.ended;
    await controller.newRun();
    expect(controller.consent, true);
    controller.dispose();
    controller = RunningController(
      store: store,
      watch: watch,
      consentRepository: store.consentRepository,
    );
    await controller.initialize();
    expect(controller.consent, true);
    expect(controller.phase, RunPhase.ready);
    store.consentRepository.value = const SensorConsent(
      version: 0,
      acceptedAt: 1,
    );
    controller.dispose();
    controller = RunningController(
      store: store,
      watch: watch,
      consentRepository: store.consentRepository,
    );
    await controller.initialize();
    expect(controller.consent, false);
  });

  test('failed consent persistence never enables collection', () async {
    store.consentRepository.fail = true;
    expect(await controller.setConsent(true), false);
    await controller.start();
    expect(controller.consent, false);
    expect(watch.preparations, 0);
    expect(watch.starts, 0);
  });

  test(
    'explicit revocation survives restart and stops future preparations',
    () async {
      await controller.setConsent(true);
      await controller.setConsent(false);
      await controller.start();
      expect(watch.preparations, 0);
      expect(await store.consentRepository.load(), isNull);
    },
  );

  test(
    'legacy per-run consent is not silently upgraded to recurring consent',
    () async {
      await store.save({
        'sessionId': null,
        'phase': 'ready',
        'goal': const RunningGoal().toJson(),
        'consent': true,
      });
      await controller.initialize();
      expect(controller.consent, false);
    },
  );

  test(
    'countdown waits for preparation AND exact schedule acknowledgement',
    () async {
      await prepare();
      expect(controller.phase, RunPhase.preparing);
      expect(controller.countdown, isNull);
      expect(watch.starts, 0);
      state('prepared', id: 'foreign');
      await settle();
      expect(watch.starts, 0);
      state('prepared');
      state('prepared');
      await settle();
      expect(watch.starts, 1);
      expect(controller.countdown, isNull);
      state('scheduled:${watch.scheduledAt! + 1}');
      expect(controller.phase, RunPhase.preparing);
      state('scheduled:${watch.scheduledAt}');
      expect(controller.phase, RunPhase.starting);
      expect(controller.countdown, 3);
      state('running');
      expect(controller.phase, RunPhase.running);
      expect(controller.countdown, isNull);
    },
  );

  test(
    'late schedule is cancelled instead of skipping the countdown',
    () async {
      await prepare();
      state('prepared');
      await settle();
      now = now.add(const Duration(seconds: 20));
      state('scheduled:${watch.scheduledAt}');
      await settle();
      expect(controller.phase, RunPhase.cancelling);
      expect(watch.cancellations, 1);
      expect(controller.countdown, isNull);
    },
  );

  test('50 start taps and 50 cancel taps issue one command each', () async {
    await controller.setGoal(
      const RunningGoal(minutes: 45, zone: 'Z3', isFree: true),
    );
    await controller.setConsent(true);
    await Future.wait(List.generate(50, (_) => controller.start()));
    expect(watch.preparations, 1);
    expect(watch.starts, 0);
    await Future.wait(List.generate(50, (_) => controller.cancelPreparation()));
    expect(watch.cancellations, 1);
    final abandonedId = controller.sessionId!;
    state('cancelled');
    await settle();
    expect(controller.phase, RunPhase.ready);
    expect(controller.consent, true);
    expect(controller.goal.minutes, 45);
    expect(controller.goal.zone, 'Z3');
    expect(controller.goal.isFree, true);
    expect(controller.goalConfigured, true);
    expect((await store.load())!['goalConfigured'], true);
    state('prepared', id: abandonedId);
    state('running', id: abandonedId);
    await settle();
    expect(watch.starts, 0);
    expect(controller.phase, RunPhase.ready);
  });

  test(
    'cancellation racing real ACTIVE data never discards a running session',
    () async {
      await prepare();
      await controller.cancelPreparation();
      watch.stream.add(
        WearMetricsEvent(
          sessionId: controller.sessionId!,
          sequence: 1,
          displayAtEpochMs: 0,
          distanceMeters: 0,
          activeDurationSeconds: 0,
          isMoving: false,
          isFinal: false,
          exerciseState: 'ACTIVE',
        ),
      );
      state('cancelled');
      await settle();
      expect(controller.phase, RunPhase.running);
      expect(controller.sessionId, isNotNull);
    },
  );

  test('failed goal storage retains the previous choice', () async {
    store.fail = true;
    expect(await controller.setGoal(const RunningGoal(minutes: 80)), false);
    expect(controller.goal.minutes, 30);
    expect(controller.goalConfigured, false);
  });

  test('restored paused run shows its cached observations without synthesizing raw data', () async {
    await store.save({
      'sessionId': 'paused',
      'phase': 'paused',
      'goal': const RunningGoal().toJson(),
    });
    watch.results['paused'] = const WearStoredRunResult(
      sessionId: 'paused',
      distanceMeters: 432,
      activeDurationSeconds: 90,
      isFinal: false,
    );
    await controller.initialize();
    expect(controller.phase, RunPhase.paused);
    expect(controller.seconds, 90);
    expect(controller.distance, 432);
    expect(controller.metrics, isNull);
    expect(store.packets, isEmpty);
  });

  test(
    'revoked consent prevents upload until explicitly granted again',
    () async {
      final api = FakeRunningApi();
      var permitted = false;
      final document = <String, dynamic>{
        'sessionId': 'test',
        'goal': const RunningGoal().toJson(),
      };
      await expectLater(
        RunningUploader(
          api,
          store,
          canUpload: () => permitted,
        ).deliver(document),
        throwsStateError,
      );
      expect(api.chunks, isEmpty);
      expect(api.endings, 0);
      permitted = true;
      store.packets = [
        {'sequence': 1, 'isFinal': true, 'raw': <String, dynamic>{}},
      ];
      await RunningUploader(
        api,
        store,
        canUpload: () => permitted,
      ).deliver(document);
      expect(api.endings, 1);
    },
  );

  test(
    'home aggregates actual completed records within the current local week',
    () async {
      for (final entry in [
        ('mon', DateTime(2026, 9, 14), 1200.0),
        ('today', now, 800.0),
        ('old', DateTime(2026, 9, 13), 9000.0),
      ]) {
        await store.save({
          'sessionId': entry.$1,
          'phase': 'ended',
          'startedAt': entry.$2.millisecondsSinceEpoch,
        });
        watch.results[entry.$1] = WearStoredRunResult(
          sessionId: entry.$1,
          distanceMeters: entry.$3,
          activeDurationSeconds: 60,
          isFinal: true,
        );
      }
      final home = await LocalHomeRepository(
        store: store,
        watch: watch,
        clock: () => now,
      ).load();
      expect(home.weeklyDistanceKm, 2);
      expect(home.activityDates, hasLength(2));
      expect(home.runner, isNull);
      expect(home.prescription, isNull);
      expect(home.nextTest, InitialTest.easy20);
    },
  );

  test(
    'home distinguishes missing observations from real zero distance',
    () async {
      await store.save({
        'sessionId': 'waiting',
        'phase': 'ended',
        'startedAt': now.millisecondsSinceEpoch,
      });
      final repository = LocalHomeRepository(
        store: store,
        watch: watch,
        clock: () => now,
      );
      expect((await repository.load()).weeklyDistanceKm, isNull);
      watch.results['waiting'] = const WearStoredRunResult(
        sessionId: 'waiting',
        distanceMeters: 0,
        activeDurationSeconds: 60,
        isFinal: true,
      );
      expect((await repository.load()).weeklyDistanceKm, 0);
    },
  );

  test('home ignores a legacy unprescribed saved goal', () async {
    await store.save({
      'sessionId': null,
      'phase': 'ready',
      'goal': const RunningGoal(minutes: 45).toJson(),
      'goalConfigured': true,
      'goalDate': '2026-09-16',
    });
    final repository = LocalHomeRepository(
      store: store,
      watch: watch,
      clock: () => now,
    );
    expect((await repository.load()).prescription, isNull);
    now = now.add(const Duration(days: 1));
    expect((await repository.load()).prescription, isNull);
  });

  test('home never invents missing saved prescription values', () async {
    await store.save({
      'sessionId': null,
      'phase': 'ready',
      'goal': {'prescriptionId': '17'},
      'goalConfigured': true,
      'goalDate': '2026-09-16',
    });

    final home = await LocalHomeRepository(
      store: store,
      watch: watch,
      clock: () => now,
    ).load();

    expect(home.prescription, isNull);
  });

  test(
    'sticker transform bounds reject NaN and tolerate repeated large rotation',
    () {
      final sticker = RunSticker(RunStickerKind.distance);
      for (var i = 0; i < 1000; i++) {
        sticker.transform(
          centerX: i.toDouble(),
          centerY: -i.toDouble(),
          size: i.toDouble(),
          angle: i * math.pi,
        );
      }
      expect(sticker.scale, RunSticker.maximumScale);
      expect(sticker.x, inInclusiveRange(.05, .95));
      expect(sticker.y, inInclusiveRange(.05, .95));
      expect(sticker.rotation, inInclusiveRange(-math.pi, math.pi));
      sticker.transform(size: double.nan, angle: double.infinity);
      expect(sticker.scale.isFinite && sticker.rotation.isFinite, true);
      sticker.resetTransform();
      expect(sticker.scale, 1);
      expect(sticker.rotation, 0);
    },
  );

  testWidgets('consent dialog deduplicates taps, cancellation is not consent', (
    tester,
  ) async {
    await tester.pumpWidget(
      MaterialApp(
        home: Builder(
          builder: (context) => Scaffold(
            body: TextButton(
              onPressed: () => SensorConsentDialog.show(context, controller),
              child: const Text('open'),
            ),
          ),
        ),
      ),
    );
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    expect(find.text(AppStrings.consentTitle), findsOneWidget);
    await tester.tap(find.text(AppStrings.cancel));
    await tester.pumpAndSettle();
    expect(controller.consent, false);
    expect(watch.preparations, 0);
  });

  for (final size in [const Size(320, 640), const Size(740, 320)]) {
    for (final phase in [RunPhase.ready, RunPhase.preparing, RunPhase.ended]) {
      testWidgets(
        'large text ${size.width}x${size.height} ${phase.name} has no overflow',
        (tester) async {
          await tester.binding.setSurfaceSize(size);
          addTearDown(() => tester.binding.setSurfaceSize(null));
          controller.phase = phase;
          await tester.pumpWidget(
            MaterialApp(
              theme: buildHomeTheme(),
              home: Scaffold(
                body: MediaQuery(
                  data: const MediaQueryData(textScaler: TextScaler.linear(2)),
                  child: RunningTab(controller: controller),
                ),
              ),
            ),
          );
          await tester.pump();
          expect(tester.takeException(), isNull);
          await tester.pumpWidget(const SizedBox.shrink());
        },
      );
    }
    testWidgets(
      'photo editor ${size.width}x${size.height} accommodates large text',
      (tester) async {
        await tester.binding.setSurfaceSize(size);
        addTearDown(() => tester.binding.setSurfaceSize(null));
        await tester.pumpWidget(
          MaterialApp(
            home: MediaQuery(
              data: const MediaQueryData(textScaler: TextScaler.linear(2)),
              child: RunPhotoEditor(
                controller: controller,
                photoPath: '/fixture.jpg',
              ),
            ),
          ),
        );
        await tester.pump();
        expect(tester.takeException(), isNull);
        await tester.pumpWidget(const SizedBox.shrink());
      },
    );
  }
}
