import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/l10n/test_run_strings.dart';
import 'package:pacepet_flutter/models/analysis_report.dart';
import 'package:pacepet_flutter/models/home_data.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/models/test_run_status.dart';
import 'package:pacepet_flutter/screens/initial_test_screen.dart';
import 'package:pacepet_flutter/screens/running/test_completion_screen.dart';
import 'package:pacepet_flutter/services/initial_test_progress.dart';
import 'package:pacepet_flutter/services/running_api.dart';
import 'package:pacepet_flutter/services/test_run_outcome.dart';
import 'package:pacepet_flutter/services/wear_sync_service.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/running/rpe_card.dart';
import 'package:pacepet_flutter/widgets/running/run_ai_comment_card.dart';

import 'running_test.dart'
    show FakeRunningApi, FakeRunningWatch, MemoryRunStore;
import 'widget_test.dart' show stubNativeChannels;
import 'support/completed_onboarding_repository.dart';

Map<String, dynamic> _payload({
  String initialization = 'IN_PROGRESS',
  String r1 = 'COMPLETED',
  String r2 = 'AVAILABLE',
  String r3 = 'LOCKED',
  Object? next = 'TEST_6MIN',
  Object? retestDueAt,
}) => {
  'initialization_status': initialization,
  'tests': {
    'r1': {'status': r1, 'run_id': 'run-1'},
    'r2': {'status': r2, 'run_id': null},
    'r3': {'status': r3, 'run_id': null},
  },
  'next_run_type': next,
  'retest_due_at': retestDueAt,
};

class _StatusApi extends FakeRunningApi implements RunningTestStatusApi {
  int calls = 0;
  int reportCalls = 0;
  bool fail = false;
  RunDelivery reportStatus = RunDelivery.ready;
  Completer<TestRunStatus>? pendingStatus;
  Map<String, dynamic> payload = _payload();

  @override
  Future<AnalysisReport> report(String id) async {
    reportCalls++;
    return AnalysisReport(
      status: reportStatus,
      runId: id,
      payload: const {'summary': <String, Object>{}},
    );
  }

  @override
  Future<TestRunStatus> testRunStatus() async {
    calls++;
    if (fail) throw StateError('offline');
    final pending = pendingStatus;
    if (pending != null) {
      pendingStatus = null;
      return pending.future;
    }
    return TestRunStatus.fromApi(payload);
  }
}

class _ResultsWatch extends FakeRunningWatch {
  _ResultsWatch(this.results);

  final Map<String, int> results;

  @override
  Future<WearStoredRunResult?> result(String id) async {
    final seconds = results[id];
    return seconds == null
        ? null
        : WearStoredRunResult(
            sessionId: id,
            distanceMeters: 1000,
            activeDurationSeconds: seconds,
            isFinal: true,
          );
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('pause guidance names the 30s stop rule', () {
    expect(
      TestRunStrings.startGuide(InitialTest.easy20),
      allOf(contains('30초'), contains('시간 제한이 없고')),
    );
    expect(TestRunStrings.startGuide(InitialTest.retest12), contains('30초'));
    expect(TestRunStrings.pausedHint(InitialTest.effort12), contains('30초'));
    expect(
      TestRunStrings.pausedHint(InitialTest.easy20),
      isNot(contains('30초')),
    );
  });

  group('TestRunStatus parsing', () {
    test('maps steps, next test and completion count', () {
      final status = TestRunStatus.fromApi(_payload());

      expect(status.initialization, TestInitializationState.inProgress);
      expect(status.stepOf(InitialTest.easy20).completed, isTrue);
      expect(status.stepOf(InitialTest.easy20).runId, 'run-1');
      expect(status.stepOf(InitialTest.effort6).state, TestStepState.available);
      expect(status.completedCount, 1);
      expect(status.nextTest, InitialTest.effort6);
      expect(status.initialSequenceDone, isFalse);
    });

    test('separates analysis-pending from invalid', () {
      final pending = TestRunStatus.fromApi(
        _payload(r2: 'PROCESSING', next: null),
      );
      expect(pending.waitingTest, InitialTest.effort6);
      expect(pending.invalidTest, isNull);

      final invalid = TestRunStatus.fromApi(_payload(r2: 'INVALID'));
      expect(invalid.invalidTest, InitialTest.effort6);
      expect(invalid.waitingTest, isNull);
    });

    test('retries only the exact first stalled test after a full day', () {
      final now = DateTime.utc(2026, 9, 24, 15);
      final status = TestRunStatus.fromApi({
        ..._payload(r1: 'PROCESSING', r2: 'PROCESSING', next: null),
        'tests': {
          'r1': {
            'status': 'PROCESSING',
            'run_id': 'ready-r1',
            'report_status': 'READY',
            'ended_at': now
                .subtract(const Duration(hours: 42))
                .toIso8601String(),
          },
          'r2': {
            'status': 'PROCESSING',
            'run_id': 'ready-r2',
            'report_status': 'READY',
            'ended_at': now
                .subtract(const Duration(hours: 42))
                .toIso8601String(),
          },
          'r3': {'status': 'LOCKED', 'run_id': null},
        },
      });
      expect(status.retryableTest(now: now), (InitialTest.easy20, true));
      final recent = TestRunStatus.fromApi({
        ..._payload(r1: 'PROCESSING', next: null),
        'tests': {
          'r1': {
            'status': 'PROCESSING',
            'run_id': 'ready-r1',
            'report_status': 'READY',
            'ended_at': now
                .subtract(const Duration(hours: 23))
                .toIso8601String(),
          },
          'r2': {'status': 'LOCKED', 'run_id': null},
          'r3': {'status': 'LOCKED', 'run_id': null},
        },
      });
      expect(recent.retryableTest(now: now), (null, false));
    });

    test('reads the retest branch', () {
      final status = TestRunStatus.fromApi(
        _payload(
          initialization: 'READY',
          r2: 'COMPLETED',
          r3: 'COMPLETED',
          next: 'RETEST_12MIN',
          retestDueAt: '2026-10-01',
        ),
      );
      expect(status.initialSequenceDone, isTrue);
      expect(status.completedCount, 3);
      expect(status.nextTest, InitialTest.retest12);
      expect(status.retestDueAt, DateTime.parse('2026-10-01'));
    });

    test(
      'uses the server readiness and next type without inventing a test',
      () {
        final status = TestRunStatus.fromApi(
          _payload(
            initialization: 'READY',
            r2: 'LOCKED',
            r3: 'LOCKED',
            next: null,
          ),
        );

        expect(status.initialSequenceDone, isTrue);
        expect(status.requiredInitialTest, isNull);
      },
    );

    test('rejects unknown values instead of guessing', () {
      expect(
        () => TestRunStatus.fromApi(_payload(initialization: 'MAYBE')),
        throwsFormatException,
      );
      expect(
        () => TestRunStatus.fromApi(_payload(r1: 'DONE')),
        throwsFormatException,
      );
      expect(
        () => TestRunStatus.fromApi(_payload(next: 'TEST_9MIN')),
        throwsFormatException,
      );
      expect(
        () => TestRunStatus.fromApi({'initialization_status': 'READY'}),
        throwsFormatException,
      );
    });
  });

  group('InitialTestProgress', () {
    Future<InitialTestProgress> load(_StatusApi? api) async {
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      addTearDown(watch.stream.close);
      return InitialTestProgress.load(store, watch, api: api);
    }

    test('server judgement wins over the local watch count', () async {
      final api = _StatusApi()
        ..payload = _payload(r2: 'COMPLETED', next: 'TEST_12MIN');
      final progress = await load(api);

      expect(api.calls, 1);
      expect(progress.recorded, 2);
      expect(progress.next, InitialTest.effort12);
      expect(progress.server, isNotNull);
    });

    test(
      'a failed report for the waiting run permits the same test again',
      () async {
        final api = _StatusApi()
          ..payload = {
            ..._payload(r2: 'PROCESSING', next: null),
            'tests': {
              'r1': {'status': 'COMPLETED', 'run_id': 'run-1'},
              'r2': {
                'status': 'PROCESSING',
                'run_id': 'failed-r2',
                'report_status': 'FAILED',
              },
              'r3': {'status': 'LOCKED', 'run_id': null},
            },
          };
        final progress = await load(api);

        expect(api.calls, 1);
        expect(api.reportCalls, 0);
        expect(progress.retryTest, InitialTest.effort6);
        expect(progress.next, InitialTest.effort6);
        expect(progress.waitingForAnalysis, isNull);

        api.payload['tests']['r2']['report_status'] = 'PROCESSING';
        final stillWaiting = await load(api);
        expect(stillWaiting.retryTest, isNull);
        expect(stillWaiting.waitingForAnalysis, InitialTest.effort6);
      },
    );

    test('a stale ready report permits a repeat on the test screen', () async {
      final api = _StatusApi()
        ..payload = {
          ..._payload(r1: 'PROCESSING', next: null),
          'tests': {
            'r1': {
              'status': 'PROCESSING',
              'run_id': 'ready-r1',
              'report_status': 'READY',
              'ended_at': DateTime.now()
                  .subtract(const Duration(days: 2))
                  .toIso8601String(),
            },
            'r2': {'status': 'LOCKED', 'run_id': null},
            'r3': {'status': 'LOCKED', 'run_id': null},
          },
        };
      final progress = await load(api);

      expect(progress.next, InitialTest.easy20);
      expect(progress.stalledTestRetry, isTrue);
      expect(progress.waitingForAnalysis, isNull);

      api.payload['tests']['r1']['ended_at'] = DateTime.now().toIso8601String();
      final stillWaiting = await load(api);
      expect(stillWaiting.next, isNull);
      expect(stillWaiting.waitingForAnalysis, InitialTest.easy20);
    });

    test('server verdict wins over a locally short observation', () async {
      final store = MemoryRunStore();
      final watch = FakeRunningWatch()
        ..finalResult = const WearStoredRunResult(
          sessionId: 'local-r1',
          distanceMeters: 100,
          activeDurationSeconds: 120,
          isFinal: true,
        );
      addTearDown(watch.stream.close);
      await store.save({
        'sessionId': 'local-r1',
        'serverId': 'run-1',
        'phase': 'ended',
        'startedAt': DateTime(2026, 9, 22).millisecondsSinceEpoch,
        'goal': {'test': InitialTest.easy20.name},
      });
      final api = _StatusApi()
        ..payload = _payload(
          initialization: 'IN_PROGRESS',
          r2: 'AVAILABLE',
          r3: 'LOCKED',
          next: 'TEST_6MIN',
        );

      final progress = await InitialTestProgress.load(store, watch, api: api);

      expect(progress.recorded, 1);
      expect(progress.next, InitialTest.effort6);
      expect(progress.invalid, isNull);
      expect(
        progress.server?.initialization,
        TestInitializationState.inProgress,
      );
    });

    test('a pending analysis is surfaced, not counted', () async {
      final api = _StatusApi()
        ..payload = _payload(r2: 'PROCESSING', next: null);
      final progress = await load(api);

      expect(progress.recorded, 1);
      expect(progress.waitingForAnalysis, InitialTest.effort6);
      expect(progress.next, isNull);
      expect(progress.initialSequenceDone, isFalse);
    });

    test(
      'a legacy beginner-ready response does not fabricate another test',
      () async {
        final api = _StatusApi()
          ..payload = _payload(
            initialization: 'BEGINNER_READY',
            r2: 'LOCKED',
            r3: 'LOCKED',
            next: null,
          );
        final progress = await load(api);

        expect(progress.recorded, 1);
        expect(progress.initialSequenceDone, isFalse);
        expect(progress.next, isNull);
      },
    );

    test('an invalid step is surfaced and re-offered', () async {
      final api = _StatusApi()..payload = _payload(r2: 'INVALID');
      final progress = await load(api);

      expect(progress.invalid, InitialTest.effort6);
      expect(progress.next, InitialTest.effort6);
    });

    test('a retest next type is not an initial step', () async {
      final api = _StatusApi()
        ..payload = _payload(
          initialization: 'READY',
          r2: 'COMPLETED',
          r3: 'COMPLETED',
          next: 'RETEST_12MIN',
        );
      final progress = await load(api);

      expect(progress.recorded, 3);
      expect(progress.next, isNull);
      expect(progress.server?.nextTest, InitialTest.retest12);
    });

    test('three completed steps still wait for server readiness', () async {
      final api = _StatusApi()
        ..payload = _payload(
          initialization: 'IN_PROGRESS',
          r2: 'COMPLETED',
          r3: 'COMPLETED',
          next: null,
        );
      final progress = await load(api);

      expect(progress.recorded, 3);
      expect(progress.awaitingServerVerdict, isTrue);
      expect(progress.initialSequenceDone, isFalse);
    });

    test('falls back to the local count when the server fails', () async {
      final api = _StatusApi()..fail = true;
      final progress = await load(api);

      expect(api.calls, 1);
      expect(progress.server, isNull);
      expect(progress.recorded, 0);
      expect(progress.next, InitialTest.easy20);
      expect(progress.serverStatusUnavailable, isTrue);
    });

    test(
      '11:59 is locally recorded but never grants server readiness',
      () async {
        final store = MemoryRunStore();
        final watch = _ResultsWatch({'r1': 1200, 'r2': 360, 'r3': 719});
        addTearDown(watch.stream.close);
        for (final (index, test) in InitialTest.initialSequence.indexed) {
          await store.save({
            'sessionId': 'r${index + 1}',
            'phase': 'ended',
            'startedAt': DateTime(2026, 9, 20 + index).millisecondsSinceEpoch,
            'goal': {'test': test.name},
          });
        }

        final offline = await InitialTestProgress.load(store, watch);
        expect(offline.recorded, 3);
        expect(offline.initialSequenceDone, isTrue);

        final api = _StatusApi()..fail = true;
        final unconfirmed = await InitialTestProgress.load(
          store,
          watch,
          api: api,
        );
        expect(unconfirmed.recorded, 3);
        expect(unconfirmed.awaitingServerVerdict, isTrue);
        expect(unconfirmed.initialSequenceDone, isFalse);
        expect(unconfirmed.next, isNull);

        watch.results['r3'] = 704;
        final tooShort = await InitialTestProgress.load(store, watch, api: api);
        expect(tooShort.recorded, 2);
        expect(tooShort.next, InitialTest.effort12);
      },
    );

    test('an unconfigured api is never called', () async {
      final api = _StatusApi()..configured = false;
      final progress = await load(api);

      expect(api.calls, 0);
      expect(progress.server, isNull);
      expect(progress.next, InitialTest.easy20);
    });
  });

  group('testRunOutcome', () {
    test('a completed server verdict wins over a short device duration', () {
      expect(
        testRunOutcome(
          test: InitialTest.effort6,
          activeSeconds: 200,
          serverState: TestStepState.completed,
        ),
        TestRunOutcome.valid,
      );
      expect(
        testRunOutcome(
          test: InitialTest.effort6,
          activeSeconds: 400,
          serverState: TestStepState.invalid,
        ),
        TestRunOutcome.invalid,
      );
    });

    test(
      'device duration is used only before a server verdict is available',
      () {
        expect(
          testRunOutcome(
            test: InitialTest.effort6,
            activeSeconds: 359,
            serverState: TestStepState.processing,
          ),
          TestRunOutcome.awaiting,
        );
        expect(
          testRunOutcome(test: InitialTest.effort12, activeSeconds: 700),
          TestRunOutcome.tooShort,
        );
      },
    );

    test('meeting the target waits for the verdict', () {
      expect(
        testRunOutcome(test: InitialTest.effort6, activeSeconds: 360),
        TestRunOutcome.awaiting,
      );
      expect(
        testRunOutcome(test: InitialTest.easy20, activeSeconds: null),
        TestRunOutcome.awaiting,
      );
    });

    test('11:59 waits for the 12-minute server verdict', () {
      expect(
        testRunOutcome(test: InitialTest.effort12, activeSeconds: 719),
        TestRunOutcome.awaiting,
      );
      expect(
        testRunOutcome(test: InitialTest.effort12, activeSeconds: 704),
        TestRunOutcome.tooShort,
      );
    });

    test('a failed report permits retry while test status is processing', () {
      expect(
        testRunOutcome(
          test: InitialTest.effort6,
          activeSeconds: 400,
          serverState: TestStepState.processing,
          reportFailed: true,
        ),
        TestRunOutcome.analysisFailed,
      );
      expect(
        testRunOutcome(
          test: InitialTest.effort6,
          activeSeconds: 400,
          serverState: TestStepState.completed,
          reportFailed: true,
        ),
        TestRunOutcome.valid,
      );
      expect(TestRunOutcome.tooShort.needsRetry, isTrue);
      expect(TestRunOutcome.invalid.needsRetry, isTrue);
      expect(TestRunOutcome.analysisFailed.needsRetry, isTrue);
      expect(TestRunOutcome.valid.needsRetry, isFalse);
      expect(TestRunOutcome.awaiting.needsRetry, isFalse);
    });
  });

  group('TestCompletionScreen', () {
    Future<RunningController> open(
      WidgetTester tester, {
      required InitialTest test,
      required int seconds,
      TestRunStatus? status,
      AnalysisReport? report,
      VoidCallback? onBack,
      VoidCallback? onHome,
    }) async {
      stubNativeChannels(tester);
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final api = _StatusApi();
      final controller =
          RunningController(
              store: store,
              watch: watch,
              api: api,
              consentRepository: store.consentRepository,
            )
            ..sessionId = 'run-t'
            ..serverId = 'run-t'
            ..phase = RunPhase.ended
            ..delivery = RunDelivery.ready
            ..goal = RunningGoal(test: test)
            // 응답을 마친 상태로 둔다. RunRpePrompt 가 첫 프레임에 시트를 열어
            // 검증 대상 카드를 가리는 것을 막는다.
            ..rpeAnswered = true
            ..testStatus = status
            ..report = report
            ..photo = RunPhotoSnapshot(
              sessionId: 'run-t',
              seconds: seconds,
              distanceMeters: 1200,
            );
      addTearDown(() async {
        controller.dispose();
        await watch.stream.close();
      });
      await tester.pumpWidget(
        MaterialApp(
          theme: buildHomeTheme(),
          home: TestCompletionScreen(
            controller: controller,
            test: test,
            onBack: onBack,
            onHome: onHome,
          ),
        ),
      );
      await tester.pump();
      return controller;
    }

    testWidgets('next and home leave through distinct routes', (tester) async {
      var backCalls = 0;
      var homeCalls = 0;
      await open(
        tester,
        test: InitialTest.effort6,
        seconds: 400,
        status: TestRunStatus.fromApi(_payload(r2: 'COMPLETED')),
        onBack: () => backCalls++,
        onHome: () => homeCalls++,
      );

      await tester.tap(find.byKey(const Key('test-completion-home')));
      await tester.pumpAndSettle();

      expect(backCalls, 0);
      expect(homeCalls, 1);
    });

    testWidgets('a forced refresh queues behind an in-flight request', (
      tester,
    ) async {
      stubNativeChannels(tester);
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final pending = Completer<TestRunStatus>();
      final api = _StatusApi()..pendingStatus = pending;
      final controller = RunningController(
        store: store,
        watch: watch,
        api: api,
        consentRepository: store.consentRepository,
      )..goal = const RunningGoal(test: InitialTest.effort6);
      addTearDown(() async {
        controller.dispose();
        await watch.stream.close();
      });

      final first = controller.refreshTestStatus(force: true);
      expect(api.calls, 1);
      expect(controller.testStatusLoading, isTrue);

      await controller.refreshTestStatus(force: true);
      expect(api.calls, 1);

      pending.complete(TestRunStatus.fromApi(_payload()));
      await first;
      await tester.pump();

      expect(api.calls, 2);
      expect(controller.testStatusLoading, isFalse);
    });

    testWidgets('a short test says it was not recorded and offers a retry', (
      tester,
    ) async {
      await open(tester, test: InitialTest.effort6, seconds: 200);

      expect(find.byKey(const Key('test-verdict-tooShort')), findsOneWidget);
      expect(find.text(TestRunStrings.shortTitle), findsOneWidget);
      // 목표와 실제를 나란히 보여줘야 다시 뛸 판단이 선다.
      expect(
        find.text(TestRunStrings.shortMeasured('06:00', '03:20')),
        findsOneWidget,
      );
      expect(find.text(TestRunStrings.retry), findsOneWidget);
      // 기록되지 않은 테스트에 해설과 체감 강도를 묻지 않는다.
      expect(find.byType(RunRpePrompt), findsNothing);
      expect(find.byType(RunAiCommentCard), findsNothing);
    });

    testWidgets('meeting the target shows waiting, not a failure', (
      tester,
    ) async {
      await open(
        tester,
        test: InitialTest.effort6,
        seconds: 400,
        status: TestRunStatus.fromApi(_payload(r2: 'PROCESSING', next: null)),
      );

      expect(find.byKey(const Key('test-verdict-awaiting')), findsOneWidget);
      expect(find.byKey(const Key('test-refresh-status')), findsOneWidget);
      expect(find.text(TestRunStrings.shortTitle), findsNothing);
      expect(find.text(TestRunStrings.retry), findsNothing);
    });

    testWidgets('failed report for this test offers another attempt', (
      tester,
    ) async {
      await open(
        tester,
        test: InitialTest.effort6,
        seconds: 400,
        status: TestRunStatus.fromApi({
          ..._payload(r2: 'PROCESSING', next: null),
          'tests': {
            'r1': {'status': 'COMPLETED', 'run_id': 'run-1'},
            'r2': {'status': 'PROCESSING', 'run_id': 'run-t'},
            'r3': {'status': 'LOCKED', 'run_id': null},
          },
        }),
        report: const AnalysisReport(
          status: RunDelivery.failed,
          runId: 'run-t',
        ),
      );

      expect(
        find.byKey(const Key('test-verdict-analysisFailed')),
        findsOneWidget,
      );
      expect(find.text(TestRunStrings.retry), findsOneWidget);
      expect(find.byKey(const Key('test-refresh-status')), findsNothing);
    });

    testWidgets('a completed verdict counts progress', (tester) async {
      await open(
        tester,
        test: InitialTest.effort6,
        seconds: 400,
        status: TestRunStatus.fromApi(_payload(r2: 'COMPLETED')),
      );

      expect(find.byKey(const Key('test-verdict-valid')), findsOneWidget);
      expect(find.text(TestRunStrings.validBody(2, 3)), findsOneWidget);
      expect(find.text(TestRunStrings.nextTest), findsOneWidget);
      expect(find.byType(RunAiCommentCard), findsOneWidget);
    });

    testWidgets('an invalid verdict differs from a short run', (tester) async {
      await open(
        tester,
        test: InitialTest.effort6,
        seconds: 400,
        status: TestRunStatus.fromApi(_payload(r2: 'INVALID')),
      );

      expect(find.byKey(const Key('test-verdict-invalid')), findsOneWidget);
      expect(
        find.text(TestRunStrings.invalidBody(InitialTest.effort6)),
        findsOneWidget,
      );
      expect(find.text(TestRunStrings.retry), findsOneWidget);
      // 시간을 채웠으니 미달 수치를 붙이지 않는다.
      expect(find.textContaining('목표 06:00'), findsNothing);
    });

    testWidgets('invalid message names the 20-minute button exception', (
      tester,
    ) async {
      await open(
        tester,
        test: InitialTest.easy20,
        seconds: 1200,
        status: TestRunStatus.fromApi(
          _payload(r1: 'INVALID', next: 'TEST_EASY20'),
        ),
      );

      expect(
        find.text(TestRunStrings.invalidBody(InitialTest.easy20)),
        findsOneWidget,
      );
    });

    testWidgets('the waiting state can ask the server again', (tester) async {
      final controller = await open(
        tester,
        test: InitialTest.effort6,
        seconds: 400,
        status: TestRunStatus.fromApi(_payload(r2: 'PROCESSING', next: null)),
      );
      (controller.api as _StatusApi).payload = _payload(r2: 'COMPLETED');

      await tester.tap(find.byKey(const Key('test-refresh-status')));
      await tester.pumpAndSettle();

      expect((controller.api as _StatusApi).calls, 1);
      expect(find.byKey(const Key('test-verdict-valid')), findsOneWidget);
    });
  });

  group('InitialTestScreen server states', () {
    Future<void> openGuide(
      WidgetTester tester,
      Map<String, dynamic> payload,
    ) async {
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final api = _StatusApi()..payload = payload;
      final controller = RunningController(
        store: store,
        watch: watch,
        api: api,
        consentRepository: store.consentRepository,
      );
      addTearDown(() async {
        controller.dispose();
        await watch.stream.close();
      });
      await tester.pumpWidget(
        MaterialApp(
          theme: buildHomeTheme(),
          home: InitialTestScreen(
            running: controller,
            repository: CompletedOnboardingRepository(),
            onStart: (_) async {},
          ),
        ),
      );
      await tester.pumpAndSettle();
    }

    testWidgets('processing is not mistaken for all tests complete', (
      tester,
    ) async {
      await openGuide(tester, _payload(r2: 'PROCESSING', next: null));

      expect(find.text('테스트 결과를\n분석하고 있어요'), findsOneWidget);
      expect(find.text('결과 다시 확인'), findsOneWidget);
      expect(find.text('세 번의 테스트를\n기록했어요'), findsNothing);
    });

    testWidgets('a failed analysis shows the retry test instead of waiting', (
      tester,
    ) async {
      await openGuide(tester, {
        ..._payload(r2: 'PROCESSING', next: null),
        'tests': {
          'r1': {'status': 'COMPLETED', 'run_id': 'run-1'},
          'r2': {
            'status': 'PROCESSING',
            'run_id': 'failed-r2',
            'report_status': 'FAILED',
          },
          'r3': {'status': 'LOCKED', 'run_id': null},
        },
      });

      expect(
        find.byKey(const Key('test-analysis-failed-retry')),
        findsOneWidget,
      );
      expect(find.byKey(const Key('test-analysis-pending')), findsNothing);
    });

    testWidgets('server-offered second test remains available', (tester) async {
      await openGuide(
        tester,
        _payload(
          initialization: 'IN_PROGRESS',
          r2: 'AVAILABLE',
          r3: 'LOCKED',
          next: 'TEST_6MIN',
        ),
      );

      expect(find.text('초기 테스트 · 1/3회 기록'), findsOneWidget);
      expect(find.text('오늘은 6분 테스트를\n알아볼까요?'), findsOneWidget);
      expect(find.text('이 테스트 준비하기'), findsOneWidget);
      expect(find.text('다음 테스트는 원하는 때에 이어가요'), findsOneWidget);
      expect(find.text('세 번의 테스트를\n기록했어요'), findsNothing);
    });
  });
}
