import 'dart:async';
import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/models/home_data.dart';
import 'package:pacepet_flutter/models/run_history_entry.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/screens/running_tab.dart';
import 'package:pacepet_flutter/screens/run_photo_editor.dart';
import 'package:pacepet_flutter/services/api_identifiers.dart';
import 'package:pacepet_flutter/services/running_repository.dart';
import 'package:pacepet_flutter/services/run_raw_retention.dart';
import 'package:pacepet_flutter/services/sensor_consent_repository.dart';
import 'package:pacepet_flutter/services/wear_sync_service.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';

class MemoryRunStore implements RunningStore {
  final consentRepository = MemorySensorConsentRepository();
  final documents = <String, Map<String, dynamic>>{};
  List<Map<String, dynamic>> packets = [];
  bool fail = false;
  Completer<List<Map<String, dynamic>>>? delayedRaw;
  @override
  Future<Map<String, dynamic>?> load() async => documents.values.lastOrNull;
  @override
  Future<Map<String, dynamic>?> byId(String sessionId) async {
    final document = documents[sessionId];
    return document == null
        ? null
        : jsonDecode(jsonEncode(document)) as Map<String, dynamic>;
  }

  @override
  Future<List<Map<String, dynamic>>> all() async => documents.values
      .map((j) => jsonDecode(jsonEncode(j)) as Map<String, dynamic>)
      .toList();
  @override
  Future<void> save(Map<String, dynamic> j) async {
    if (fail) throw StateError('full');
    documents[j['sessionId'] as String? ?? 'draft'] =
        jsonDecode(jsonEncode(j)) as Map<String, dynamic>;
  }

  @override
  Future<List<Map<String, dynamic>>> raw(String id) async =>
      delayedRaw?.future ?? packets;
}

class MemorySensorConsentRepository implements SensorConsentRepository {
  SensorConsent? value;
  bool fail = false;
  @override
  Future<SensorConsent?> load() async => value;
  @override
  Future<void> save(SensorConsent? consent) async {
    if (fail) throw StateError('full');
    value = consent;
  }
}

class FakeRunningWatch implements RunningWatch {
  final stream = StreamController<WearSyncEvent>.broadcast(sync: true);
  bool available = true, sent = true;
  int connectionChecks = 0;
  int resultReads = 0;
  int starts = 0;
  int preparations = 0, cancellations = 0;
  int? scheduledAt;
  int? receivedLimit;
  WearStoredRunResult? finalResult;
  Completer<WatchConnectionInfo?>? delayedConnection;
  WatchConnectionInfo info = const WatchConnectionInfo(
    id: 'test-watch-id',
    name: '테스트 워치',
    isNearby: true,
  );
  @override
  Stream<WearSyncEvent> get events => stream.stream;
  @override
  Future<bool> connected() async => available;
  @override
  Future<WatchConnectionInfo?> connectionInfo() async {
    connectionChecks++;
    final delayed = delayedConnection;
    if (delayed != null) return delayed.future;
    return available ? info : null;
  }

  @override
  Future<bool> prepare(String id) async {
    preparations++;
    return sent;
  }

  @override
  Future<bool> cancelStart(String id) async {
    cancellations++;
    return sent;
  }

  @override
  Future<bool> start(String id, int at, {int limitSeconds = 0}) async {
    starts++;
    scheduledAt = at;
    receivedLimit = limitSeconds;
    return sent;
  }

  @override
  Future<bool> pause(String id) async => sent;
  @override
  Future<bool> resume(String id) async => sent;
  @override
  Future<bool> end(String id) async => sent;
  @override
  Future<WearStoredRunResult?> result(String id) async {
    resultReads++;
    return finalResult;
  }
}

class FakeRunningApi implements RunningApi {
  @override
  bool configured = true;
  final chunks = <String>[];
  final rpes = <int>[];

  /// 서버가 재처리를 발행했다고 답하게 한다.
  bool rpeReprocessing = false;
  int endings = 0;
  int? endedSampleCount, endedLastSequence;
  bool failUpload = false;
  @override
  Future<String> register(String localId, Map<String, dynamic> meta) async =>
      'server-$localId';
  @override
  Future<void> upload(
    String serverId,
    String chunkId,
    List<Map<String, dynamic>> raw,
  ) async {
    chunks.add(chunkId);
    if (failUpload) throw StateError('offline');
  }

  @override
  Future<void> end(
    String serverId, {
    required int totalSampleCount,
    required int lastSequence,
  }) async {
    endings++;
    endedSampleCount = totalSampleCount;
    endedLastSequence = lastSequence;
  }

  @override
  Future<RunRpeReceipt> rpe(String serverId, int value) async {
    rpes.add(value);
    return RunRpeReceipt(
      runId: serverId,
      value: value,
      reprocessing: rpeReprocessing,
    );
  }

  @override
  Future<AnalysisReport> report(String id) async =>
      const AnalysisReport(status: RunDelivery.processing);
}

class FakePrescriptionApi extends FakeRunningApi
    implements RunningPrescriptionApi {
  int calls = 0;

  @override
  Future<RunningGoal> createPrescription(
    RunningGoal requested, {
    required String idempotencyKey,
  }) async {
    calls++;
    expect(isUuid(idempotencyKey), isTrue);
    return RunningGoal(
      minutes: requested.minutes,
      zone: 'Z2',
      prescriptionId: '17',
      distanceKm: 4.2,
      paceSeconds: 360,
    );
  }
}

class FakeHistoryApi extends FakeRunningApi {
  @override
  Future<AnalysisReport> report(String id) async => AnalysisReport.fromJson({
    'run_id': id,
    'report_status': 'READY',
    'report_json': {
      'summary': {
        'distance_m': 5000,
        'duration_s': 1500,
        'avg_pace_sec_km': 305,
        'avg_hr': 162,
      },
    },
  });
}

class DeferredHistoryApi extends FakeRunningApi {
  final response = Completer<AnalysisReport>();
  int reportCalls = 0;

  @override
  Future<AnalysisReport> report(String id) {
    reportCalls++;
    return response.future;
  }
}

class FakeVerifiedRunningApi extends FakeRunningApi
    implements DurableRunningUpload, RunningTransferStatusApi {
  final statuses = <RunTransferStatus>[];
  int receiptCalls = 0;
  int statusCalls = 0;
  int reportRequests = 0;

  @override
  Future<RunChunkReceipt> uploadWithReceipt(
    String serverId,
    String chunkId,
    List<Map<String, dynamic>> raw,
  ) async {
    receiptCalls++;
    return RunChunkReceipt(
      runId: serverId,
      chunkId: chunkId,
      firstSequence: raw.first['sequence'] as int,
      lastSequence: raw.last['sequence'] as int,
      durablyStored: true,
    );
  }

  @override
  Future<RunTransferStatus> transferStatus(String serverId) async {
    statusCalls++;
    return statuses.removeAt(0);
  }

  @override
  Future<AnalysisReport> report(String id) async {
    reportRequests++;
    return super.report(id);
  }
}

WearMetricsEvent metric(
  String id,
  int sequence, {
  bool finalPacket = false,
  int seconds = 420,
}) => WearMetricsEvent(
  sessionId: id,
  sequence: sequence,
  displayAtEpochMs: 0,
  distanceMeters: 1234,
  activeDurationSeconds: seconds,
  isMoving: true,
  isFinal: finalPacket,
  paceMillisPerKilometer: 350000,
);

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  late MemoryRunStore store;
  late FakeRunningWatch watch;
  late RunningController c;
  setUp(() {
    store = MemoryRunStore();
    watch = FakeRunningWatch();
    c = RunningController(
      store: store,
      watch: watch,
      consentRepository: store.consentRepository,
    );
  });
  tearDown(() async {
    c.dispose();
    await watch.stream.close();
  });

  test('a new run requires explicit consent and a connected watch', () async {
    await c.start();
    expect(watch.preparations, 0);
    await c.setConsent(true);
    watch.available = false;
    await c.start();
    expect(watch.preparations, 0);
    expect(c.phase, RunPhase.ready);
  });
  test('storage failure prevents start rather than losing the run', () async {
    await c.setConsent(true);
    store.fail = true;
    await c.start();
    expect(watch.preparations, 0);
    expect(c.persistenceFailed, true);
  });

  test('configured goal run stores the prescription returned by API', () async {
    c.dispose();
    final api = FakePrescriptionApi();
    c = RunningController(
      store: store,
      watch: watch,
      api: api,
      prescriptionApiEnabled: true,
      consentRepository: store.consentRepository,
    );
    await c.initialize();

    expect(await c.setGoal(const RunningGoal(minutes: 30, zone: 'Z4')), isTrue);

    expect(api.calls, 1);
    expect(c.goal.prescriptionId, '17');
    expect(c.goal.zone, 'Z2');
    expect(c.goal.distanceKm, 4.2);
  });
  test('start, pause and resume wait for watch acknowledgement', () async {
    await c.setConsent(true);
    await c.start();
    expect(c.phase, RunPhase.preparing);
    watch.stream.add(WearStateEvent(sessionId: c.sessionId!, state: 'running'));
    expect(c.phase, RunPhase.running);
    await c.pause();
    expect(c.phase, RunPhase.pausing);
    watch.stream.add(WearStateEvent(sessionId: c.sessionId!, state: 'paused'));
    expect(c.phase, RunPhase.paused);
    await c.resume();
    expect(c.phase, RunPhase.resuming);
  });
  test(
    'watch preparation error returns the phone to a retryable state',
    () async {
      await c.setGoal(const RunningGoal(minutes: 20, zone: 'Z2', isFree: true));
      await c.setConsent(true);
      await c.start();
      final failedSessionId = c.sessionId!;

      watch.stream.add(
        WearStateEvent(
          sessionId: failedSessionId,
          state: 'error:다른 앱에서 운동을 기록하고 있어요.',
        ),
      );
      for (var i = 0; i < 10 && c.preparingNextRun; i++) {
        await Future<void>.delayed(Duration.zero);
      }

      expect(c.phase, RunPhase.ready);
      expect(c.sessionId, isNull);
      expect(c.goalConfigured, isTrue);
      expect(c.message, '워치에서 측정을 확인해 주세요. 다른 앱에서 운동을 기록하고 있어요.');
    },
  );
  testWidgets(
    'retryable preparation error is visible at the top of the ready screen',
    (tester) async {
      c.message = '삼성 헬스의 운동을 종료한 뒤 다시 시도해 주세요.';

      await tester.pumpWidget(
        MaterialApp(
          theme: buildHomeTheme(),
          home: Scaffold(body: RunningTab(controller: c)),
        ),
      );

      final notice = find.byKey(const Key('run-ready-message'));
      expect(notice, findsOneWidget);
      expect(tester.getTopLeft(notice).dy, lessThan(150));
      expect(find.textContaining('삼성 헬스의 운동을 종료'), findsOneWidget);
    },
  );
  testWidgets('prescription segment codes are explained before a run', (
    tester,
  ) async {
    c.goal = const RunningGoal(
      prescriptionId: '17',
      distanceKm: 2.7,
      segments: [RunningSegment('E', 1200, 446)],
    );
    c.goalConfigured = true;

    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: Scaffold(body: RunningTab(controller: c)),
      ),
    );

    expect(find.text('편안한 달리기'), findsOneWidget);
    expect(find.text('E'), findsNothing);
  });
  testWidgets('running header changes when the watch disconnects', (
    tester,
  ) async {
    c.phase = RunPhase.running;
    c.sessionId = 'active-run';
    c.connected = true;
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: Scaffold(body: RunningTab(controller: c)),
      ),
    );
    expect(find.byKey(const Key('running-watch-connected')), findsOneWidget);

    watch.available = false;
    await c.checkWatch();
    await tester.pump();

    expect(find.byKey(const Key('running-watch-connected')), findsNothing);
    expect(find.byKey(const Key('running-watch-disconnected')), findsOneWidget);
  });
  test('fresh metrics win over a delayed failed node lookup', () async {
    c.phase = RunPhase.running;
    c.sessionId = 'active-run';
    c.connected = true;
    final delayed = Completer<WatchConnectionInfo?>();
    watch.delayedConnection = delayed;

    final checking = c.checkWatch();
    expect(c.checking, true);
    watch.stream.add(metric('active-run', 1));
    delayed.complete(null);
    await checking;

    expect(c.connected, true);
    expect(c.checking, false);
  });
  test('fresh metrics suppress periodic watch node polling', () async {
    c.dispose();
    var now = DateTime(2026, 9, 19, 12);
    c = RunningController(
      store: store,
      watch: watch,
      consentRepository: store.consentRepository,
      clock: () => now,
    );
    c.phase = RunPhase.running;
    c.sessionId = 'active-run';
    watch.stream.add(metric('active-run', 1));

    now = now.add(const Duration(seconds: 6));
    expect(c.shouldPollWatchConnection(now), false);

    now = now.add(const Duration(seconds: 3));
    expect(c.shouldPollWatchConnection(now), true);
  });
  test('double start sends a single watch command', () async {
    await c.setConsent(true);
    await Future.wait([c.start(), c.start()]);
    expect(watch.preparations, 1);
  });
  test('failed command keeps confirmed state', () async {
    await c.setConsent(true);
    await c.start();
    watch.stream.add(WearStateEvent(sessionId: c.sessionId!, state: 'running'));
    watch.sent = false;
    await c.pause();
    expect(c.phase, RunPhase.running);
    expect(c.message, isNotNull);
  });
  test('phone lifecycle, segment and early-end events are persisted', () async {
    await c.setConsent(true);
    c.goal = const RunningGoal(
      minutes: 1,
      segments: [RunningSegment('WU', 30, 390), RunningSegment('E', 30, 330)],
    );
    await c.start();
    final id = c.sessionId!;
    watch.stream.add(WearStateEvent(sessionId: id, state: 'running'));
    watch.stream.add(metric(id, 1, seconds: 10));
    watch.stream.add(metric(id, 2, seconds: 35));
    c.lifecycle(false);
    c.lifecycle(false);
    c.lifecycle(true);
    c.lifecycle(true);
    await c.finish();
    await Future<void>.delayed(Duration.zero);

    final saved = (await store.byId(id))!;
    final types = (saved['phoneEvents'] as List)
        .whereType<Map>()
        .map((event) => event['event_type'])
        .toList();
    expect(
      types,
      containsAllInOrder([
        'SEGMENT_START',
        'SEGMENT_END',
        'SEGMENT_START',
        'APP_BACKGROUND',
        'APP_FOREGROUND',
        'USER_END_EARLY',
      ]),
    );
    expect(types.where((type) => type == 'APP_BACKGROUND'), hasLength(1));
    expect(types.where((type) => type == 'APP_FOREGROUND'), hasLength(1));
  });
  test(
    'failed preparation cancellation still releases the phone session',
    () async {
      await c.setConsent(true);
      await c.start();
      expect(c.phase, RunPhase.preparing);
      watch.sent = false;

      await c.cancelPreparation();

      expect(watch.cancellations, 1);
      expect(c.phase, RunPhase.ready);
      expect(c.sessionId, isNull);
    },
  );
  test(
    'watch cancellation acknowledgement releases the phone session',
    () async {
      await c.setConsent(true);
      await c.start();
      final id = c.sessionId!;

      final cancellation = c.cancelPreparation();
      await Future<void>.delayed(Duration.zero);
      watch.stream.add(WearStateEvent(sessionId: id, state: 'cancelled'));
      await cancellation;
      await Future<void>.delayed(Duration.zero);

      expect(c.phase, RunPhase.ready);
      expect(c.sessionId, isNull);
    },
  );
  test('missing cancellation acknowledgement cannot trap the phone', () async {
    c.dispose();
    c = RunningController(
      store: store,
      watch: watch,
      consentRepository: store.consentRepository,
      cancelAcknowledgementTimeout: Duration.zero,
    );
    await c.setConsent(true);
    await c.start();

    await c.cancelPreparation();
    expect(c.phase, RunPhase.cancelling);
    await Future<void>.delayed(Duration.zero);
    await Future<void>.delayed(Duration.zero);

    expect(c.phase, RunPhase.ready);
    expect(c.sessionId, isNull);
  });
  test(
    'foreign, duplicate and out of order samples do not replace live data',
    () async {
      await c.setConsent(true);
      await c.start();
      watch.stream.add(metric(c.sessionId!, 4));
      watch.stream.add(metric('another', 9));
      watch.stream.add(metric(c.sessionId!, 3));
      expect(c.metrics!.sequence, 4);
    },
  );
  test('a recovered final sample may reuse the last live sequence', () async {
    await c.setConsent(true);
    await c.start();
    final id = c.sessionId!;
    watch.stream.add(metric(id, 4));
    watch.finalResult = WearStoredRunResult(
      sessionId: id,
      distanceMeters: 1234,
      activeDurationSeconds: 420,
      isFinal: true,
    );

    watch.stream.add(metric(id, 4, finalPacket: true));
    await Future<void>.delayed(Duration.zero);
    await Future<void>.delayed(Duration.zero);

    expect(watch.resultReads, greaterThan(0));
    expect(c.ended, isTrue);
  });
  test(
    'a non-final stored observation never becomes a finished photo',
    () async {
      c.sessionId = 'a';
      c.phase = RunPhase.ending;
      watch.finalResult = const WearStoredRunResult(
        sessionId: 'a',
        distanceMeters: 100,
        activeDurationSeconds: 60,
        isFinal: false,
      );
      await c.loadFinal();
      expect(c.phase, RunPhase.ending);
      expect(c.photo, isNull);
    },
  );
  test('photo metrics unlock before a long route finishes loading', () async {
    c.sessionId = 'a';
    c.phase = RunPhase.ending;
    store.delayedRaw = Completer();
    watch.finalResult = const WearStoredRunResult(
      sessionId: 'a',
      distanceMeters: 100,
      activeDurationSeconds: 60,
      isFinal: true,
    );
    final loading = c.loadFinal();
    await Future<void>.delayed(Duration.zero);
    expect(c.ended, true);
    expect(c.photo!.distanceMeters, 100);
    store.delayedRaw!.complete([]);
    await loading;
  });
  test('unconfigured API does not invent an analysis result', () async {
    await c.setConsent(true);
    c.sessionId = 'a';
    c.phase = RunPhase.ended;
    c.photo = RunPhotoSnapshot(
      sessionId: 'a',
      seconds: 60,
      distanceMeters: 100,
    );
    await c.sync();
    expect(c.delivery, RunDelivery.unavailable);
    expect(c.report, isNull);
  });
  test(
    'server-only history opens its report without a local document',
    () async {
      c.dispose();
      c = RunningController(
        store: store,
        watch: watch,
        api: FakeHistoryApi(),
        consentRepository: store.consentRepository,
      );
      final entry = RunHistoryEntry(
        id: 'remote-run',
        source: RunHistorySource.paceOn,
        title: '일반 러닝',
        startedAt: DateTime.utc(2026, 9, 16),
        distanceMeters: 5000,
        seconds: 1500,
        paceMillis: 305000,
        heartRate: 162,
        reportStatus: 'READY',
        serverBacked: true,
      );

      await c.openHistory(entry.id, serverEntry: entry);

      expect(c.viewingHistory, isTrue);
      expect(c.phase, RunPhase.ended);
      expect(c.sessionId, entry.id);
      expect(c.serverId, entry.id);
      expect(c.photo?.distanceMeters, 5000);
      expect(c.photo?.isWatchMeasurement, isFalse);
      expect(c.routeStatus, RunRouteStatus.unsupported);
      expect(c.report?.status, RunDelivery.ready);
      expect(c.report?.averagePaceMillis, 305000);
      expect(store.documents, isEmpty);
    },
  );
  test(
    'closing history stops an in-flight report from restarting polling',
    () async {
      c.dispose();
      final api = DeferredHistoryApi();
      c = RunningController(
        store: store,
        watch: watch,
        api: api,
        consentRepository: store.consentRepository,
        historyPollInterval: const Duration(milliseconds: 1),
      );
      final entry = RunHistoryEntry(
        id: 'processing-run',
        source: RunHistorySource.paceOn,
        title: '일반 러닝',
        startedAt: DateTime.utc(2026, 9, 16),
        distanceMeters: 5000,
        seconds: 1500,
        reportStatus: 'PROCESSING',
        serverBacked: true,
      );

      final opening = c.openHistory(entry.id, serverEntry: entry);
      while (api.reportCalls == 0) {
        await Future<void>.delayed(Duration.zero);
      }
      c.closeHistory();
      api.response.complete(
        const AnalysisReport(status: RunDelivery.processing),
      );
      await opening;
      await Future<void>.delayed(const Duration(milliseconds: 20));

      expect(c.viewingHistory, isFalse);
      expect(api.reportCalls, 1);
    },
  );
  test('local history is enriched with missing server metrics', () async {
    c.dispose();
    c = RunningController(
      store: store,
      watch: watch,
      api: FakeHistoryApi(),
      consentRepository: store.consentRepository,
    );
    store.documents['local-server'] = {
      'sessionId': 'local-server',
      'phase': 'ended',
      'startedAt': DateTime.utc(2026, 9, 16).millisecondsSinceEpoch,
      'goal': <String, dynamic>{},
      'viewedAt': 1,
    };
    watch.finalResult = const WearStoredRunResult(
      sessionId: 'local-server',
      distanceMeters: 5000,
      activeDurationSeconds: 1500,
      isFinal: true,
    );
    final entry = RunHistoryEntry(
      id: 'local-server',
      source: RunHistorySource.paceOn,
      title: '일반 러닝',
      startedAt: DateTime.utc(2026, 9, 16),
      distanceMeters: 4800,
      seconds: 1500,
      paceMillis: 305000,
      heartRate: 162,
      reportStatus: 'READY',
      serverBacked: true,
    );

    await c.openHistory(entry.id, serverEntry: entry);

    expect(c.sessionId, entry.id);
    expect(c.serverId, entry.id);
    expect(c.photo?.paceMillis, 305000);
    expect(c.photo?.heartRate, 162);
    expect(c.photo?.distanceMeters, 5000);
    expect(c.photo?.isWatchMeasurement, isTrue);
  });
  test('RPE skip remains null; zero is an explicit valid answer', () async {
    c.sessionId = 'rpe-run';
    c.phase = RunPhase.ended;
    await c.answerRpe(null);
    expect(c.rpe, isNull);
    expect(c.rpeAnswered, true);
    await c.answerRpe(0);
    expect(c.rpe, 0);
    await c.answerRpe(11);
    expect(c.rpe, 0);
  });
  test('new sessions keep earlier pending documents addressable', () async {
    c.sessionId = 'old';
    c.phase = RunPhase.ended;
    await c.newRun();
    expect(store.documents.containsKey('old'), true);
    expect(store.documents.containsKey('draft'), true);
  });
  test(
    'uploader retries with identical chunk key and does not duplicate end',
    () async {
      final api = FakeRunningApi();
      final u = RunningUploader(api, store);
      final doc = <String, dynamic>{
        'sessionId': 'a',
        'goal': {},
        'consent': true,
        'rpe': null,
      };
      await store.save(doc);
      store.packets = [
        {
          'sequence': 1,
          'isFinal': true,
          'raw': {'state': 'ENDED'},
        },
      ];
      api.failUpload = true;
      await expectLater(u.deliver(doc), throwsStateError);
      api.failUpload = false;
      await u.deliver(doc);
      await u.deliver(doc);
      expect(api.chunks, ['a:1-1', 'a:1-1']);
      expect(api.endings, 1);
      expect(api.rpes, isEmpty);
    },
  );
  test(
    'missing server samples are resent before raw transfer is complete',
    () async {
      final api = FakeVerifiedRunningApi();
      api.statuses.addAll([
        const RunTransferStatus(
          complete: false,
          missingRanges: [(from: 1, to: 1)],
        ),
        const RunTransferStatus(complete: true, missingRanges: []),
      ]);
      final document = <String, dynamic>{'sessionId': 'a', 'goal': {}};
      await store.save(document);
      store.packets = [
        {
          'sequence': 1,
          'isFinal': true,
          'raw': {'state': 'ENDED'},
        },
      ];

      await RunningUploader(api, store).deliver(document);

      expect(api.receiptCalls, 2);
      expect(api.endings, 1);
      expect(
        (await store.byId('a'))?['rawTransfer'],
        containsPair('durable', true),
      );
    },
  );
  test('transient incomplete transfer is polled before report fetch', () async {
    final api = FakeVerifiedRunningApi();
    api.statuses.addAll(const [
      RunTransferStatus(complete: false, missingRanges: []),
      RunTransferStatus(complete: false, missingRanges: []),
      RunTransferStatus(complete: true, missingRanges: []),
    ]);
    final document = <String, dynamic>{'sessionId': 'a', 'goal': {}};
    await store.save(document);
    store.packets = [
      {
        'sequence': 1,
        'isFinal': true,
        'raw': {'state': 'ENDED'},
      },
    ];

    await RunningUploader(api, store).deliver(document);

    expect(api.statusCalls, 3);
    expect(api.reportRequests, 1);
  });
  test('persistently incomplete transfer blocks RPE and report', () async {
    final api = FakeVerifiedRunningApi();
    api.statuses.addAll(const [
      RunTransferStatus(complete: false, missingRanges: []),
      RunTransferStatus(complete: false, missingRanges: []),
      RunTransferStatus(complete: false, missingRanges: []),
    ]);
    final document = <String, dynamic>{'sessionId': 'a', 'goal': {}, 'rpe': 6};
    await store.save(document);
    store.packets = [
      {
        'sequence': 1,
        'isFinal': true,
        'raw': {'state': 'ENDED'},
      },
    ];

    await expectLater(
      RunningUploader(api, store).deliver(document),
      throwsStateError,
    );

    expect(api.statusCalls, 3);
    expect(api.rpes, isEmpty);
    expect(api.reportRequests, 0);
  });
  test('missing raw sequence blocks server end', () async {
    final api = FakeRunningApi();
    store.packets = [
      {'sequence': 2, 'isFinal': true, 'raw': {}},
    ];
    await expectLater(
      RunningUploader(api, store).deliver({'sessionId': 'a'}),
      throwsStateError,
    );
    expect(api.endings, 0);
  });
  test('integral double sequence is normalized before server end', () async {
    final api = FakeRunningApi();
    store.packets = [
      {
        'sequence': 1.0,
        'isFinal': true,
        'raw': <String, dynamic>{'state': 'ENDED'},
      },
    ];

    await RunningUploader(api, store).deliver({'sessionId': 'a'});

    expect(api.endedLastSequence, 1);
    expect(api.endings, 1);
  });
  test('route preview stays bounded and retains a gap and endpoint', () {
    final points = List.generate(
      5000,
      (i) =>
          RunRoutePoint(37 + i * .00001, 127, i * 1000, breakBefore: i == 501),
    );
    final small = routePreview(points);
    expect(small.length, lessThanOrEqualTo(800));
    expect(small.any((p) => p.breakBefore), true);
    expect(small.last.epochMs, points.last.epochMs);
  });
  test('test goals retain the correct duration', () {
    final h = HomeData(
      localDate: DateTime(2026),
      weeklyDistanceKm: null,
      activityDates: [],
      runner: null,
      nextTest: InitialTest.effort6,
    );
    expect(RunningGoal.fromHome(h).minutes, 6);
    expect(RunningGoal.fromHome(h).test!.remainingCount, 2);
  });

  testWidgets('paused guidance is shown only for the matching test', (
    tester,
  ) async {
    Future<void> showGoal(RunningGoal goal) async {
      c.goal = goal;
      c.phase = RunPhase.paused;
      c.sessionId = 'paused-test';
      await tester.pumpWidget(
        MaterialApp(
          theme: buildHomeTheme(),
          home: Scaffold(body: RunningTab(controller: c)),
        ),
      );
    }

    await showGoal(const RunningGoal(minutes: 20, test: InitialTest.easy20));
    expect(find.text('일시정지 중에는 시간이 멈춰요.'), findsOneWidget);

    await showGoal(const RunningGoal(minutes: 12, test: InitialTest.retest12));
    expect(find.text('30초 넘게 멈추면 테스트를 다시 해야 해요.'), findsOneWidget);

    await showGoal(const RunningGoal(minutes: 30));
    expect(find.byKey(const Key('test-paused-hint')), findsNothing);
  });

  for (final phase in [
    RunPhase.ready,
    RunPhase.running,
    RunPhase.paused,
    RunPhase.ended,
  ]) {
    testWidgets('$phase fits 320px and large system text', (tester) async {
      await tester.binding.setSurfaceSize(const Size(320, 700));
      addTearDown(() => tester.binding.setSurfaceSize(null));
      c.phase = phase;
      c.sessionId = 'a';
      c.photo = RunPhotoSnapshot(
        sessionId: 'a',
        seconds: 3720,
        distanceMeters: 8000,
      );
      await tester.pumpWidget(
        MaterialApp(
          theme: buildHomeTheme(),
          home: MediaQuery(
            data: const MediaQueryData(
              size: Size(320, 700),
              textScaler: TextScaler.linear(1.3),
            ),
            child: Scaffold(body: RunningTab(controller: c)),
          ),
        ),
      );
      await tester.pump(const Duration(milliseconds: 100));
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox.shrink());
    });
  }
  testWidgets('photo editor opens without API result or watch final', (
    tester,
  ) async {
    await tester.pumpWidget(
      MaterialApp(
        home: RunPhotoEditor(controller: c, photoPath: '/test-photo.jpg'),
      ),
    );
    expect(find.text('오늘의 러닝 꾸미기'), findsOneWidget);
    expect(find.text('다시 촬영'), findsOneWidget);
    expect(find.textContaining('사진은 먼저'), findsOneWidget);
  });
  testWidgets('camera cancellation does not open an empty editor', (
    tester,
  ) async {
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
      const MethodChannel('com.isixs.paceon/run-photo'),
      (_) async => null,
    );
    addTearDown(
      () => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
        const MethodChannel('com.isixs.paceon/run-photo'),
        null,
      ),
    );
    await tester.pumpWidget(
      MaterialApp(
        home: Builder(
          builder: (context) => Scaffold(
            body: TextButton(
              onPressed: () => RunPhotoEditor.open(context, c),
              child: const Text('러닝 사진 촬영'),
            ),
          ),
        ),
      ),
    );
    await tester.tap(find.text('러닝 사진 촬영'));
    await tester.pumpAndSettle();
    expect(find.textContaining('못했어요'), findsNothing);
    expect(find.byType(RunPhotoEditor), findsNothing);
    expect(find.text('러닝 사진 촬영'), findsOneWidget);
  });
}
