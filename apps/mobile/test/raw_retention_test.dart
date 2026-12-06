import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/services/run_phone_event_state.dart';
import 'package:pacepet_flutter/services/running_repository.dart';
import 'package:pacepet_flutter/services/run_raw_retention.dart';
import 'package:pacepet_flutter/services/run_route_repository.dart';

import 'running_test.dart' show FakeRunningApi, MemoryRunStore;

class DurableApi extends FakeRunningApi implements DurableRunningUpload {
  bool mismatched = false;
  bool durablyStored = true;
  @override
  Future<RunChunkReceipt> uploadWithReceipt(
    String serverId,
    String chunkId,
    List<Map<String, dynamic>> raw,
  ) async {
    await upload(serverId, chunkId, raw);
    return RunChunkReceipt(
      runId: mismatched ? 'wrong' : serverId,
      chunkId: chunkId,
      firstSequence: raw.first['sequence'] as int,
      lastSequence: raw.last['sequence'] as int,
      durablyStored: durablyStored,
    );
  }
}

class EventApi extends DurableApi implements RunningPhoneEventsApi {
  final eventRequests = <List<Map<String, dynamic>>>[];
  final idempotencyKeys = <String>[];

  @override
  Future<RunPhoneEventsReceipt> postPhoneEvents(
    String serverId,
    List<Map<String, dynamic>> events, {
    required String idempotencyKey,
  }) async {
    eventRequests.add(events);
    idempotencyKeys.add(idempotencyKey);
    return RunPhoneEventsReceipt(runId: serverId, acceptedCount: events.length);
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  late MemoryRunStore store;
  late Map<String, dynamic> document;
  setUp(() async {
    store = MemoryRunStore();
    store.packets = [
      for (var i = 1; i <= 31; i++)
        {
          'sequence': i,
          'isFinal': i == 31,
          'raw': {
            'locations': [
              {
                'latitude': 37 + i / 10000,
                'longitude': 127.0,
                'epochMs': i * 1000,
              },
            ],
          },
        },
    ];
    document = {
      'sessionId': 'retention',
      'goal': const RunningGoal().toJson(),
      'phase': 'ended',
      'postRunCompleted': true,
    };
    await store.save(document);
  });
  test('ordinary upload success does not authorize raw cleanup', () async {
    await RunningUploader(FakeRunningApi(), store).deliver(document);
    expect(store.documents['retention']!['rawTransfer'], isNull);
    expect(store.packets, hasLength(31));
  });
  test(
    'completed raw is projected locally before a backend is configured',
    () async {
      final route = await loadStoredRunRoute(store, 'retention');
      final saved = store.documents['retention']!;
      expect(route.points, hasLength(31));
      expect(cachedRunRoute(saved)!.points, hasLength(31));
      expect((saved['localArtifacts'] as Map)['finalSequence'], 31);
      expect(saved['rawTransfer'], isNull);
    },
  );
  test(
    'durable receipts cover every chunk and retain a standalone route',
    () async {
      final api = DurableApi();
      await RunningUploader(api, store).deliver(document);
      final saved = store.documents['retention']!;
      expect((saved['rawTransfer'] as Map)['finalSequence'], 31);
      expect(saved['durableAcked'], ['retention:1-30', 'retention:31-31']);
      expect(cachedRunRoute(saved)!.points, hasLength(31));
      expect(saved['endSent'], isTrue);
      expect(api.endings, 1);
    },
  );
  test('wrong server receipt prevents end and cleanup readiness', () async {
    await expectLater(
      RunningUploader(DurableApi()..mismatched = true, store).deliver(document),
      throwsStateError,
    );
    expect(store.documents['retention']!['rawTransfer'], isNull);
    expect(store.documents['retention']!['endSent'], isFalse);
    expect(store.packets, hasLength(31));
  });
  test('non-durable receipt leaves the batch retryable', () async {
    final api = DurableApi()..durablyStored = false;

    await expectLater(
      RunningUploader(api, store).deliver(document),
      throwsStateError,
    );
    var saved = store.documents['retention']!;
    expect(saved['acked'], isEmpty);
    expect(saved['durableAcked'], isEmpty);
    expect(saved['rawTransfer'], isNull);
    expect(saved['endSent'], isFalse);

    api.durablyStored = true;
    await RunningUploader(api, store).deliver(document);

    saved = store.documents['retention']!;
    expect(api.chunks, ['retention:1-30', 'retention:1-30', 'retention:31-31']);
    expect(saved['durableAcked'], ['retention:1-30', 'retention:31-31']);
    expect(saved['rawTransfer'], isNotNull);
    expect(saved['endSent'], isTrue);
  });
  test(
    'old ACKs need a durable receipt before cleanup can be enabled',
    () async {
      final api = DurableApi();
      await RunningUploader(FakeRunningApi(), store).deliver(document);
      await RunningUploader(api, store).deliver(document);
      expect(api.chunks, ['retention:1-30', 'retention:31-31']);
    },
  );
  test(
    'cleaned record still loads route and submits late RPE without reupload',
    () async {
      final api = DurableApi();
      await RunningUploader(api, store).deliver(document);
      final saved = store.documents['retention']!;
      // Simulated native transaction marker; native eligibility has separate tests.
      saved['rawCleanup'] = {'state': 'deleted', 'finalSequence': 31};
      saved['rpe'] = 6;
      await store.save(saved);
      store.packets = [];
      final before = api.chunks.length;
      await RunningUploader(api, store).deliver(saved);
      expect(api.chunks.length, before);
      expect(api.rpes, [6]);
      expect(
        (await loadStoredRunRoute(store, 'retention')).points,
        hasLength(31),
      );
    },
  );
  test(
    'new unexpected raw after sealing is retained, never silently skipped',
    () async {
      document['rawCleanup'] = {'state': 'deleted', 'finalSequence': 31};
      document['lateRawAfterCleanup'] = true;
      await store.save(document);
      await expectLater(
        RunningUploader(DurableApi(), store).deliver(document),
        throwsStateError,
      );
      expect(store.packets, hasLength(31));
    },
  );
  test(
    'phone events are uploaded once with a stable idempotency key',
    () async {
      final api = EventApi();
      document['phoneEvents'] = [
        {
          'occurred_at_ms': 1000,
          'event_type': 'SEGMENT_START',
          'segment_no': 0,
        },
        {
          'occurred_at_ms': 2000,
          'event_type': 'APP_BACKGROUND',
          'segment_no': null,
        },
      ];
      await store.save(document);

      await RunningUploader(api, store).deliver(document);
      await RunningUploader(api, store).deliver(document);

      expect(api.eventRequests, hasLength(1));
      expect(api.eventRequests.single, hasLength(2));
      expect(
        api.idempotencyKeys.single,
        phoneEventIdempotencyKey(
          'retention',
          document['phoneEvents'] as List<Map<String, dynamic>>,
        ),
      );
      final saved = store.documents['retention']!;
      expect(saved['phoneEventAcks'], hasLength(2));
      expect(saved['phoneEventsSent'], 2);
    },
  );
  test(
    'document merge sends only an earlier event inserted before legacy ACKs',
    () async {
      final api = EventApi();
      final acknowledged = [
        {
          'occurred_at_ms': 1000,
          'event_type': 'SEGMENT_START',
          'segment_no': 0,
        },
        {
          'occurred_at_ms': 2000,
          'event_type': 'APP_BACKGROUND',
          'segment_no': null,
        },
      ];
      document['phoneEvents'] = acknowledged;
      document['phoneEventsSent'] = 2;
      await store.save(document);

      final incoming = Map<String, dynamic>.from(document)
        ..remove('phoneEventsSent')
        ..['phoneEvents'] = [
          {
            'occurred_at_ms': 500,
            'event_type': 'APP_FOREGROUND',
            'segment_no': null,
          },
          ...acknowledged,
        ];

      await RunningUploader(api, store).deliver(incoming);

      expect(api.eventRequests, hasLength(1));
      expect(api.eventRequests.single, [
        {
          'occurred_at_ms': 500,
          'event_type': 'APP_FOREGROUND',
          'segment_no': null,
        },
      ]);
      final saved = store.documents['retention']!;
      expect(saved['phoneEventAcks'], hasLength(3));
      expect(saved['phoneEventsSent'], 3);
    },
  );
}
