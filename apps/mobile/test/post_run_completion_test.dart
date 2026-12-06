import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/screens/running_tab.dart';
import 'package:pacepet_flutter/services/running_repository.dart';
import 'package:pacepet_flutter/services/wear_sync_service.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';

import 'running_test.dart'
    show MemoryRunStore, FakeRunningWatch, FakeRunningApi, metric;

class CompletionStore extends MemoryRunStore {
  bool failDraft = false;
  @override
  Future<void> save(Map<String, dynamic> document) async {
    if (failDraft && document['sessionId'] == null) throw StateError('full');
    await super.save(document);
  }

  // Match the native latest-document ordering, not insertion order.
  @override
  Future<Map<String, dynamic>?> load() async {
    final sorted = (await all())
      ..sort(
        (a, b) =>
            (b['viewedAt'] as int? ?? 0).compareTo(a['viewedAt'] as int? ?? 0),
      );
    return sorted.firstOrNull;
  }
}

class DelayedRegistrationApi extends FakeRunningApi {
  final registration = Completer<String>();
  @override
  Future<String> register(String id, Map<String, dynamic> metadata) =>
      registration.future;
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  late CompletionStore store;
  late FakeRunningWatch watch;
  late RunningController c;

  setUp(() async {
    store = CompletionStore();
    watch = FakeRunningWatch();
    c = RunningController(
      store: store,
      watch: watch,
      consentRepository: store.consentRepository,
    );
    await c.setConsent(true);
    await c.setGoal(const RunningGoal(prescriptionId: '17'));
    await c.start();
    store.documents.clear();
    watch.preparations = 0;
    c
      ..sessionId = 'finished'
      ..phase = RunPhase.ended
      ..startedAt = 1000
      ..countdown = 3
      ..goal = const RunningGoal(minutes: 60)
      ..delivery = RunDelivery.processing
      ..metrics = metric('finished', 10)
      ..photo = RunPhotoSnapshot(
        sessionId: 'finished',
        seconds: 420,
        distanceMeters: 1234,
      );
    store.packets = [
      {'sequence': 1, 'isFinal': true, 'raw': <String, dynamic>{}},
    ];
  });
  tearDown(() async {
    c.dispose();
    await watch.stream.close();
  });

  void expectReady() {
    expect(c.phase, RunPhase.ready);
    expect(c.sessionId, isNull);
    expect(c.serverId, isNull);
    expect(c.metrics, isNull);
    expect(c.photo, isNull);
    expect(c.report, isNull);
    expect(c.rpe, isNull);
    expect(c.rpeAnswered, false);
    expect(c.photoSaved, false);
    expect(c.consent, true);
    expect(c.startedAt, isNull);
    expect(c.countdown, isNull);
    expect(c.delivery, RunDelivery.local);
    expect(c.goal.minutes, const RunningGoal().minutes);
    expect(watch.starts, 0);
    expect(store.documents['draft']!['phase'], 'ready');
    expect(store.documents['finished']!['phase'], 'ended');
    expect(store.documents['finished']!['postRunCompleted'], true);
    expect(store.packets, hasLength(1));
    expect(c.history.any((d) => d['sessionId'] == 'finished'), true);
  }

  test(
    'RPE then photo waits for editor exit, resets UI and preserves record',
    () async {
      await c.answerRpe(4);
      expect(c.ended, true);
      expect(await c.markPhotoSaved('finished'), true);
      expect(c.ended, true);
      expect(await c.completePostRunIfReady('finished'), true);
      expectReady();
      expect(store.documents['finished']!['rpe'], 4);
      expect(store.documents['finished']!['photoSaved'], true);
      expect(store.documents['finished']!['consent'], true);
      expect((await store.load())!['sessionId'], isNull);
    },
  );

  test('RPE answer is delivered through the configured running API', () async {
    final api = FakeRunningApi();
    c.dispose();
    c = RunningController(
      store: store,
      watch: watch,
      api: api,
      consentRepository: store.consentRepository,
    );
    await c.setConsent(true);
    await c.setGoal(const RunningGoal(prescriptionId: '17'));
    await c.start();
    final id = c.sessionId!;
    c
      ..phase = RunPhase.ended
      ..startedAt = 1000
      ..metrics = metric(id, 10)
      ..photo = RunPhotoSnapshot(
        sessionId: id,
        seconds: 420,
        distanceMeters: 1234,
      );
    store.packets = [
      {'sequence': 1, 'isFinal': true, 'raw': <String, dynamic>{}},
    ];

    expect(await c.answerRpe(7), true);
    for (var attempt = 0; attempt < 20 && api.rpes.isEmpty; attempt++) {
      await Future<void>.delayed(Duration.zero);
    }

    expect(api.rpes, [7]);
  });

  test('final run upload sends the stream-end contract', () async {
    final api = FakeRunningApi();
    c.dispose();
    c = RunningController(
      store: store,
      watch: watch,
      api: api,
      consentRepository: store.consentRepository,
    );
    await c.setConsent(true);
    await c.setGoal(const RunningGoal(prescriptionId: '17'));
    await c.start();
    final id = c.sessionId!;
    watch.stream.add(WearStateEvent(sessionId: id, state: 'running'));
    store.packets = [
      {
        'sequence': 1,
        'isFinal': true,
        'raw': <String, dynamic>{'state': 'ENDED'},
      },
    ];
    watch.finalResult = WearStoredRunResult(
      sessionId: id,
      distanceMeters: 100,
      activeDurationSeconds: 60,
      isFinal: true,
    );

    await c.finish();
    await c.loadFinal();
    for (var attempt = 0; attempt < 20 && api.endings == 0; attempt++) {
      await Future<void>.delayed(Duration.zero);
    }

    expect(api.endings, 1);
    expect(api.endedSampleCount, 1);
    expect(api.endedLastSequence, 1);
    expect(store.documents[id]!['endSent'], true);
  });

  test(
    'photo then RPE completes without waiting for server analysis',
    () async {
      await c.markPhotoSaved('finished');
      expect(await c.completePostRunIfReady('finished'), false);
      await c.answerRpe(0);
      expectReady();
      expect(store.documents['finished']!['rpe'], 0);
    },
  );

  test(
    'explicit RPE skip plus photo completes without inventing a score',
    () async {
      await c.markPhotoSaved('finished');
      await c.answerRpe(null);
      expectReady();
      expect(store.documents['finished']!['rpeAnswered'], true);
      expect(store.documents['finished']!['rpe'], isNull);
    },
  );

  test(
    'legacy saved run can finish without another photo or RPE answer',
    () async {
      await c.answerRpe(6);
      expect(await c.newRun(), true);
      expectReady();
      expect(store.documents['finished']!['rpe'], 6);
      expect(store.documents['finished']!['photoSaved'], false);
    },
  );

  test('manual completion also preserves unanswered RPE', () async {
    await c.newRun();
    expectReady();
    expect(store.documents['finished']!['rpeAnswered'], false);
  });

  test(
    'failed RPE persistence does not dismiss the survey or complete',
    () async {
      await c.markPhotoSaved('finished');
      store.fail = true;
      await c.answerRpe(4);
      expect(c.ended, true);
      expect(c.rpeAnswered, false);
      expect(c.persistenceFailed, true);
    },
  );

  test(
    'failed archive leaves the current record visible and retryable',
    () async {
      store.fail = true;
      expect(await c.newRun(), false);
      expect(c.sessionId, 'finished');
      expect(c.photo, isNotNull);
      expect(c.preparingNextRun, false);
      store.fail = false;
      expect(await c.newRun(), true);
      expectReady();
    },
  );

  test(
    'failed draft retains UI; restart recovers the durable completed marker',
    () async {
      store.failDraft = true;
      expect(await c.newRun(), false);
      expect(c.sessionId, 'finished');
      expect(c.photo, isNotNull);
      expect(store.documents['finished']!['postRunCompleted'], true);
      store.failDraft = false;
      c.dispose();
      c = RunningController(
        store: store,
        watch: watch,
        consentRepository: store.consentRepository,
      );
      await c.initialize();
      expectReady();
    },
  );

  test(
    'restart after RPE and photo saved finishes interrupted editor flow',
    () async {
      await c.answerRpe(5);
      await c.markPhotoSaved('finished');
      c.dispose();
      c = RunningController(
        store: store,
        watch: watch,
        consentRepository: store.consentRepository,
      );
      await c.initialize();
      expectReady();
    },
  );

  test(
    'completed history remains readable without automatic dismissal',
    () async {
      await c.answerRpe(5);
      await c.markPhotoSaved('finished');
      await c.newRun();
      await c.openHistory('finished');
      expect(c.viewingHistory, true);
      expect(c.ended, true);
      expect(c.rpe, 5);
      expect(c.photoSaved, true);
      expect(await c.completePostRunIfReady('finished'), false);
      await c.answerRpe(6);
      expect(c.ended, true);
      await c.newRun();
      expectReady();
    },
  );

  test('double completion and late foreign photo callbacks cannot clear another run', () async {
    final outcomes = await Future.wait([c.newRun(), c.newRun()]);
    expect(outcomes.where((done) => done), hasLength(1));
    expectReady();
    await c.setConsent(true);
    await c.start();
    final id = c.sessionId;
    expect(await c.markPhotoSaved('finished'), false);
    expect(await c.completePostRunIfReady('finished'), false);
    expect(await c.newRun(), false);
    expect(c.sessionId, id);
    expect(c.photoSaved, false);
  });

  test(
    'late raw read and watch events cannot resurrect a completed run',
    () async {
      watch.finalResult = const WearStoredRunResult(
        sessionId: 'finished',
        distanceMeters: 1234,
        activeDurationSeconds: 420,
        isFinal: true,
      );
      store.delayedRaw = Completer<List<Map<String, dynamic>>>();
      final loading = c.loadFinal();
      await Future<void>.delayed(Duration.zero);
      await c.newRun();
      store.delayedRaw!.complete(store.packets);
      await loading;
      watch.stream.add(metric('finished', 99, finalPacket: true));
      watch.stream.add(WearStateEvent(sessionId: 'finished', state: 'ended'));
      await Future<void>.delayed(Duration.zero);
      expectReady();
    },
  );

  test('late upload preserves completion, RPE and ready pointer; raw upload continues', () async {
    await c.answerRpe(4);
    final api = DelayedRegistrationApi();
    final uploading = RunningUploader(
      api,
      store,
    ).deliver((await store.all()).single);
    await c.markPhotoSaved('finished');
    await c.newRun();
    final viewedAt = store.documents['finished']!['viewedAt'];
    api.registration.complete('server-finished');
    await uploading;
    expectReady();
    final archive = store.documents['finished']!;
    expect(archive['photoSaved'], true);
    expect(archive['rpe'], 4);
    expect(archive['viewedAt'], viewedAt);
    expect(archive['endSent'], true);
    expect(api.chunks, ['finished:1-1']);
    expect(api.rpes, [4]);
    expect((await store.load())!['sessionId'], isNull);
  });

  testWidgets(
    'completion action stays visible and new preparation starts at top',
    (tester) async {
      c.rpeAnswered = true;
      await tester.binding.setSurfaceSize(const Size(320, 640));
      addTearDown(() => tester.binding.setSurfaceSize(null));
      await tester.pumpWidget(
        MaterialApp(
          theme: buildHomeTheme(),
          home: Scaffold(
            body: MediaQuery(
              data: const MediaQueryData(textScaler: TextScaler.linear(2)),
              child: RunningTab(controller: c),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      final complete = find.byKey(const Key('complete-run'));
      expect(complete.hitTestable(), findsOneWidget);
      final photo = find.byKey(const Key('create-run-photo'));
      expect(photo.hitTestable(), findsOneWidget);
      expect(
        tester.getRect(photo).bottom,
        lessThan(tester.getRect(complete).top),
      );
      expect(tester.getRect(complete).bottom, lessThanOrEqualTo(640));

      await tester.drag(
        find.byType(SingleChildScrollView),
        const Offset(0, -2000),
      );
      await tester.pumpAndSettle();
      expect(complete.hitTestable(), findsOneWidget);
      await tester.runAsync(() async {
        await tester.tap(complete);
        await Future<void>.delayed(Duration.zero);
      });
      await tester.pumpAndSettle();
      expect(find.text('오늘은 내 리듬으로').hitTestable(), findsOneWidget);
      expect(find.text('러닝을 마쳤어요'), findsNothing);
      expect(
        tester
            .state<ScrollableState>(find.byType(Scrollable).first)
            .position
            .pixels,
        0,
      );
      expectReady();
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets(
    'completion action closes the routed result after durable reset',
    (tester) async {
      c.rpeAnswered = true;
      var closed = 0;
      await tester.pumpWidget(
        MaterialApp(
          theme: buildHomeTheme(),
          home: Scaffold(
            body: RunningTab(
              controller: c,
              onBack: () {
                closed++;
              },
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      await tester.runAsync(() async {
        await tester.tap(find.byKey(const Key('complete-run')));
        for (var attempt = 0; attempt < 20 && closed == 0; attempt++) {
          await Future<void>.delayed(Duration.zero);
        }
      });
      await tester.pumpAndSettle();

      expectReady();
      expect(closed, 1);
    },
  );
}
