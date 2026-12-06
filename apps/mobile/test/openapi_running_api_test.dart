import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/services/api_identifiers.dart';
import 'package:pacepet_flutter/services/openapi_running_api.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';

class RequestRecord {
  const RequestRecord({
    required this.method,
    required this.uri,
    required this.headers,
    required this.body,
  });
  final String method;
  final Uri uri;
  final Map<String, String> headers;
  final Object? body;
}

class FakeTransport implements JsonApiTransport {
  final requests = <RequestRecord>[];
  final responses = <ApiResponse>[];

  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    requests.add(
      RequestRecord(
        method: method,
        uri: uri,
        headers: Map.of(headers),
        body: body,
      ),
    );
    return responses.removeAt(0);
  }
}

void main() {
  const runId = 'ad78fbd1-ea09-4837-b7fe-aa9ab82bad3a';
  late FakeTransport transport;
  late OpenApiRunningApi api;

  setUp(() {
    transport = FakeTransport();
    api = OpenApiRunningApi(
      PaceOnApiClient(
        baseUri: Uri.parse('https://api.paceon.test'),
        tokenProvider: const StaticApiTokenProvider('access-token'),
        transport: transport,
      ),
    );
  });

  test('goal selection creates and maps a server prescription', () async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 201,
        body: {
          'data': {
            'prescription_id': 42,
            'requested_zone': 'Z3',
            'built_zone': 'Z2',
            'available_min': 30,
            'target_distance_m': 5000,
            'capped': false,
            'flags': <Object>[],
            'segments': [
              {
                'segment_no': 0,
                'segment_type': 'WU',
                'duration_s': 300,
                'target_pace_sec_per_km': 390,
              },
              {
                'segment_no': 1,
                'segment_type': 'E',
                'duration_s': 1500,
                'target_pace_sec_per_km': 300,
              },
            ],
            'created_at': '2026-09-16T00:00:00Z',
          },
        },
      ),
    );

    final result = await api.createPrescription(
      const RunningGoal(minutes: 30, zone: 'Z3'),
      idempotencyKey: runId,
    );

    expect(result.prescriptionId, '42');
    expect(result.zone, 'Z2');
    expect(result.distanceKm, 5);
    expect(result.paceSeconds, 360);
    expect(result.segments.map((segment) => segment.label), ['WU', 'E']);
    expect(transport.requests.single.body, {
      'requested_zone': 'Z3',
      'available_min': 30,
    });
  });

  test(
    'prescription detail is loaded from its authenticated endpoint',
    () async {
      transport.responses.add(
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'prescription_id': 42,
              'requested_zone': 'Z4',
              'built_zone': 'Z3',
              'available_min': 25,
              'target_distance_m': 4000,
              'capped': true,
              'flags': ['session_distance_capped'],
              'segments': [
                {
                  'segment_no': 0,
                  'segment_type': 'WU',
                  'duration_s': 300,
                  'target_pace_sec_per_km': 390,
                  'target_hr_bpm': 135,
                },
                {
                  'segment_no': 1,
                  'segment_type': 'JOG',
                  'duration_s': 1200,
                  'target_pace_sec_per_km': null,
                  'target_hr_bpm': 145,
                },
              ],
              'created_at': '2026-09-16T00:00:00Z',
            },
          },
        ),
      );

      final result = await api.prescription('42');

      expect(result.prescriptionId, '42');
      expect(result.requestedZone, 'Z4');
      expect(result.zone, 'Z3');
      expect(result.capped, isTrue);
      expect(result.flags, ['session_distance_capped']);
      expect(result.segments.first.targetHeartRate, 135);
      expect(result.segments.last.paceSeconds, isNull);
      expect(result.segments.last.targetHeartRate, 145);
      final request = transport.requests.single;
      expect(request.method, 'GET');
      expect(request.uri.path, '/api/prescriptions/42');
      expect(request.headers['Authorization'], 'Bearer access-token');
    },
  );

  test(
    'register follows RunCreateRequest and verifies the returned run id',
    () async {
      transport.responses.add(
        const ApiResponse(
          statusCode: 201,
          body: {
            'data': {
              'run_id': runId,
              'run_type': 'TEST_6MIN',
              'status': 'CREATED',
              'created_at': '2026-09-16T00:00:00Z',
            },
          },
        ),
      );

      final result = await api.register(runId, {
        'goal': {'test': 'effort6', 'prescriptionId': null},
      });

      expect(result, runId);
      final request = transport.requests.single;
      expect(request.method, 'POST');
      expect(request.uri.toString(), 'https://api.paceon.test/api/runs');
      expect(request.headers['Authorization'], 'Bearer access-token');
      expect(request.headers['Idempotency-Key'], runId);
      expect(request.body, {'run_id': runId, 'run_type': 'TEST_6MIN'});
    },
  );

  test('register never sends a DAILY run without a prescription', () async {
    await expectLater(
      api.register(runId, {
        'goal': {'isFree': true, 'prescriptionId': null},
      }),
      throwsFormatException,
    );

    expect(transport.requests, isEmpty);
  });

  test(
    'register recovers a lost response only for an owned existing run',
    () async {
      transport.responses.addAll([
        const ApiResponse(
          statusCode: 409,
          body: {
            'error': {'code': 'RUN_ID_DUPLICATE'},
          },
        ),
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'run_id': runId,
              'stream_end_received': false,
              'received_unique_sample_count': 0,
              'missing_ranges': <Object>[],
              'transfer_status': 'RECEIVING',
            },
          },
        ),
      ]);

      expect(
        await api.register(runId, const {
          'goal': <String, Object>{'prescriptionId': '301'},
        }),
        runId,
      );
      expect(transport.requests.map((request) => request.uri.path), [
        '/api/runs',
        '/api/runs/$runId/transfer-status',
      ]);
    },
  );

  test(
    'durable upload converts watch observations to v2 batch samples',
    () async {
      final chunkKey = '$runId:1-1';
      final batchId = batchUuid(runId, chunkKey);
      transport.responses.add(
        ApiResponse(
          statusCode: 201,
          body: {
            'data': {
              'clientRunId': runId,
              'batchId': batchId,
              'sequenceStart': 1,
              'sequenceEnd': 1,
              'sampleCount': 1,
              'durablyStored': true,
              'duplicate': false,
            },
          },
        ),
      );
      final packet = {
        'sequence': 1,
        'isFinal': true,
        'raw': {
          'state': 'ENDED',
          'observedAtEpochMs': 1789527601000,
          'heartRateBpm': [
            {'value': 151.2, 'epochMs': 1789527600900},
          ],
          'paceMillisPerKilometer': [
            {'value': 321000.0, 'epochMs': 1789527600800},
          ],
          'speedMetersPerSecond': [
            {'value': 3.1, 'epochMs': 1789527600800},
          ],
          'distanceTotal': {'meters': 1234.5, 'endEpochMs': 1789527601000},
          'locations': [
            {
              'latitude': 37.5,
              'longitude': 127.0,
              'epochMs': 1789527600950,
              'horizontalAccuracyMeters': 7.0,
            },
          ],
        },
      };

      final receipt = await api.uploadWithReceipt(runId, chunkKey, [packet]);

      expect(receipt.matches(runId, chunkKey, [packet]), isTrue);
      final request = transport.requests.single;
      expect(request.method, 'PUT');
      expect(
        request.uri.toString(),
        'https://api.paceon.test/api/runs/$runId/batches/$batchId',
      );
      expect(request.headers['Authorization'], 'Bearer access-token');
      final body = Map<String, dynamic>.from(request.body! as Map);
      expect(body['type'], 'RUN_METRICS_BATCH');
      expect(body['schemaVersion'], 2);
      final sample = Map<String, dynamic>.from(
        (body['samples'] as List).single as Map,
      );
      expect(sample['seq'], 1);
      expect(sample['state'], 'ENDED');
      expect((sample['heartRate'] as Map)['value'], 151);
      expect((sample['pace'] as Map)['secondsPerKm'], 321.0);
      expect((sample['location'] as Map)['horizontalAccuracyMeters'], 7.0);
    },
  );

  test('batch upload rejects a receipt without durability state', () async {
    final chunkKey = '$runId:1-1';
    final batchId = batchUuid(runId, chunkKey);
    transport.responses.add(
      ApiResponse(
        statusCode: 201,
        body: {
          'data': {
            'clientRunId': runId,
            'batchId': batchId,
            'sequenceStart': 1,
            'sequenceEnd': 1,
            'sampleCount': 1,
          },
        },
      ),
    );

    await expectLater(
      api.uploadWithReceipt(runId, chunkKey, [
        {
          'sequence': 1,
          'raw': {'state': 'RUNNING', 'observedAtEpochMs': 1789527601000},
        },
      ]),
      throwsFormatException,
    );
  });

  test('batch upload preserves an explicit false durability state', () async {
    final chunkKey = '$runId:1-1';
    final batchId = batchUuid(runId, chunkKey);
    transport.responses.add(
      ApiResponse(
        statusCode: 201,
        body: {
          'data': {
            'clientRunId': runId,
            'batchId': batchId,
            'sequenceStart': 1,
            'sequenceEnd': 1,
            'sampleCount': 1,
            'durablyStored': false,
          },
        },
      ),
    );
    final packet = {
      'sequence': 1,
      'raw': {'state': 'RUNNING', 'observedAtEpochMs': 1789527601000},
    };

    final receipt = await api.uploadWithReceipt(runId, chunkKey, [packet]);

    expect(receipt.durablyStored, false);
    expect(receipt.matches(runId, chunkKey, [packet]), false);
  });

  test('batch upload rejects a non-boolean durability state', () async {
    final chunkKey = '$runId:1-1';
    final batchId = batchUuid(runId, chunkKey);
    transport.responses.add(
      ApiResponse(
        statusCode: 201,
        body: {
          'data': {
            'clientRunId': runId,
            'batchId': batchId,
            'sequenceStart': 1,
            'sequenceEnd': 1,
            'sampleCount': 1,
            'durablyStored': 'true',
          },
        },
      ),
    );

    await expectLater(
      api.uploadWithReceipt(runId, chunkKey, [
        {
          'sequence': 1,
          'raw': {'state': 'RUNNING', 'observedAtEpochMs': 1789527601000},
        },
      ]),
      throwsFormatException,
    );
  });

  test('stream end carries the durable sample boundary', () async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 202,
        body: {
          'data': {
            'run_id': runId,
            'stream_end_received': true,
            'expected_sample_count': 12,
            'last_sequence': 12,
            'received_unique_sample_count': 12,
            'missing_ranges': <Object>[],
            'transfer_status': 'COMPLETE',
            'processing_started': true,
          },
        },
      ),
    );

    await api.end(runId, totalSampleCount: 12, lastSequence: 12);

    final request = transport.requests.single;
    expect(request.method, 'PUT');
    expect(request.uri.path, '/api/runs/$runId/stream-end');
    expect(request.headers['Authorization'], 'Bearer access-token');
    expect(request.body, {
      'type': 'RUN_METRICS_STREAM_ENDED',
      'schemaVersion': 2,
      'clientRunId': runId,
      'totalSampleCount': 12,
      'lastSequence': 12,
    });
  });

  test('stream end rejects an unacknowledged receipt', () async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 202,
        body: {
          'data': {'run_id': runId, 'stream_end_received': false},
        },
      ),
    );

    await expectLater(
      api.end(runId, totalSampleCount: 12, lastSequence: 12),
      throwsFormatException,
    );
  });

  test('stream end rejects a receipt without acknowledgement', () async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 202,
        body: {
          'data': {
            'run_id': runId,
            'expected_sample_count': 12,
            'last_sequence': 12,
          },
        },
      ),
    );

    await expectLater(
      api.end(runId, totalSampleCount: 12, lastSequence: 12),
      throwsFormatException,
    );
  });

  test('stream end rejects an inconsistent server receipt', () async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 202,
        body: {
          'data': {
            'run_id': runId,
            'stream_end_received': true,
            'expected_sample_count': 11,
            'last_sequence': 12,
            'missing_ranges': <Object>[],
            'transfer_status': 'COMPLETE',
            'processing_started': true,
          },
        },
      ),
    );

    await expectLater(
      api.end(runId, totalSampleCount: 12, lastSequence: 12),
      throwsFormatException,
    );
  });

  test('transfer status identifies missing server samples', () async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 200,
        body: {
          'data': {
            'run_id': runId,
            'stream_end_received': true,
            'expected_sample_count': 3,
            'last_sequence': 3,
            'received_unique_sample_count': 2,
            'missing_ranges': [
              {'from': 2, 'to': 2},
            ],
            'transfer_status': 'WAITING_FOR_SAMPLES',
          },
        },
      ),
    );

    final status = await api.transferStatus(runId);

    expect(transport.requests.single.method, 'GET');
    expect(
      transport.requests.single.uri.path,
      '/api/runs/$runId/transfer-status',
    );
    expect(status.complete, isFalse);
    expect(status.missingRanges.single, (from: 2, to: 2));
    expect(
      transport.requests.single.headers['Authorization'],
      'Bearer access-token',
    );
  });

  test('RPE uses the CR10 request contract', () async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 202,
        body: {
          'data': {'run_id': runId, 'rpe_cr10': 7},
        },
      ),
    );

    await api.rpe(runId, 7);

    final request = transport.requests.single;
    expect(request.method, 'PUT');
    expect(request.uri.path, '/api/runs/$runId/rpe');
    expect(request.headers['Authorization'], 'Bearer access-token');
    expect(request.body, {'rpe_cr10': 7});
  });

  test('RPE carries the reprocessing signal back to the caller', () async {
    transport.responses.addAll([
      const ApiResponse(
        statusCode: 202,
        body: {
          'data': {'run_id': runId, 'rpe_cr10': 7, 'reprocessing': true},
        },
      ),
      const ApiResponse(
        statusCode: 202,
        body: {
          'data': {'run_id': runId, 'rpe_cr10': 7, 'reprocessing': false},
        },
      ),
      // 서버가 말하지 않은 것을 기다리지는 않는다.
      const ApiResponse(
        statusCode: 202,
        body: {
          'data': {'run_id': runId, 'rpe_cr10': 7},
        },
      ),
    ]);

    expect((await api.rpe(runId, 7)).reprocessing, isTrue);
    expect((await api.rpe(runId, 7)).reprocessing, isFalse);
    expect((await api.rpe(runId, 7)).reprocessing, isFalse);
  });

  test('RPE rejects values outside the CR10 range before transport', () async {
    await expectLater(api.rpe(runId, -1), throwsRangeError);
    await expectLater(api.rpe(runId, 11), throwsRangeError);
    expect(transport.requests, isEmpty);
  });

  test('RPE rejects mismatched server receipts', () async {
    transport.responses.addAll([
      const ApiResponse(
        statusCode: 202,
        body: {
          'data': {'run_id': 'another-run', 'rpe_cr10': 7},
        },
      ),
      const ApiResponse(
        statusCode: 202,
        body: {
          'data': {'run_id': runId, 'rpe_cr10': 6},
        },
      ),
    ]);

    await expectLater(api.rpe(runId, 7), throwsFormatException);
    await expectLater(api.rpe(runId, 7), throwsFormatException);
    expect(transport.requests, hasLength(2));
  });

  test(
    'transfer status accepts the backend zero-based range contract',
    () async {
      transport.responses.add(
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'run_id': runId,
              'stream_end_received': true,
              'expected_sample_count': 3,
              'last_sequence': 2,
              'received_unique_sample_count': 2,
              'missing_ranges': [
                {'from': 0, 'to': 0},
              ],
              'transfer_status': 'WAITING_FOR_SAMPLES',
            },
          },
        ),
      );

      final status = await api.transferStatus(runId);

      expect(status.missingRanges.single, (from: 0, to: 0));
    },
  );

  test('transfer status rejects non-map and reversed missing ranges', () async {
    final invalidRanges = <Object>[
      7,
      <Object, Object>{1: 2},
      <String, Object>{'from': 3, 'to': 2},
    ];
    for (final invalidRange in invalidRanges) {
      transport.responses.add(
        ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'run_id': runId,
              'stream_end_received': true,
              'expected_sample_count': 3,
              'last_sequence': 3,
              'received_unique_sample_count': 2,
              'missing_ranges': [invalidRange],
              'transfer_status': 'WAITING_FOR_SAMPLES',
            },
          },
        ),
      );

      await expectLater(api.transferStatus(runId), throwsFormatException);
    }
  });

  test('new badges use the authenticated run endpoint', () async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 200,
        body: {
          'data': {
            'run_id': runId,
            'badges': [
              {
                'badge_code': 'FIRST_RUN',
                'name': '첫걸음',
                'category': 'RUN',
                'earned_at': '2026-09-18T01:02:03Z',
              },
            ],
          },
        },
      ),
    );

    final badges = await api.newBadges(runId);

    expect(badges.single['name'], '첫걸음');
    final request = transport.requests.single;
    expect(request.method, 'GET');
    expect(request.uri.path, '/api/runs/$runId/badges/new');
    expect(request.headers['Authorization'], 'Bearer access-token');
  });

  test(
    'phone events use a stable idempotency key and verify receipt',
    () async {
      transport.responses.add(
        const ApiResponse(
          statusCode: 201,
          body: {
            'data': {'run_id': runId, 'accepted_count': 2},
          },
        ),
      );
      final events = [
        {
          'occurred_at_ms': 1789527600000,
          'event_type': 'SEGMENT_START',
          'segment_no': 0,
        },
        {
          'occurred_at_ms': 1789527630000,
          'event_type': 'APP_BACKGROUND',
          'segment_no': null,
        },
      ];

      final receipt = await api.postPhoneEvents(
        runId,
        events,
        idempotencyKey: '$runId:events:0-1',
      );

      expect(receipt.runId, runId);
      expect(receipt.acceptedCount, 2);
      final request = transport.requests.single;
      expect(request.method, 'POST');
      expect(request.uri.path, '/api/runs/$runId/events');
      expect(request.headers['Idempotency-Key'], '$runId:events:0-1');
      expect(request.body, {'events': events});
    },
  );

  test(
    'report envelope is adapted to the existing analysis projection',
    () async {
      transport.responses.add(
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'run_id': runId,
              'run_type': 'DAILY',
              'report_status': 'READY',
              'result': {
                'distance_m': 5000.0,
                'elapsed_s': 1600,
                'duration_s': 1500,
                'avg_pace_sec_per_km': 305,
                'avg_hr_bpm': 162,
                'processed_at': '2026-09-16T00:30:00Z',
                'report': {
                  'verdict': {'label': '완료'},
                  'segments': <Object>[],
                  'splits': <Object>[],
                  'pauses': <Object>[],
                  'level': <String, Object>{},
                  'data_notes': <Object>[],
                  'rpe': <String, Object>{},
                },
              },
              'error': null,
            },
          },
        ),
      );

      final report = await api.report(runId);

      expect(report.status, RunDelivery.ready);
      expect(report.distanceMeters, 5000);
      expect(report.seconds, 1500);
      expect(report.averagePaceMillis, 305000);
      expect(report.averageHeartRate, 162);
      expect(report.verdictLabel, '완료');
    },
  );

  test('API errors preserve server code and trace id', () async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 409,
        body: {
          'error': {'code': 'IDEMPOTENCY_CONFLICT', 'message': 'conflict'},
          'trace_id': 'trace-1',
        },
      ),
    );

    await expectLater(
      api.register(runId, const {
        'goal': <String, Object>{'prescriptionId': '301'},
      }),
      throwsA(
        isA<PaceOnApiException>()
            .having((error) => error.code, 'code', 'IDEMPOTENCY_CONFLICT')
            .having((error) => error.traceId, 'traceId', 'trace-1'),
      ),
    );
  });
}
