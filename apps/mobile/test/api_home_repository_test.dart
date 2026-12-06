import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/models/home_data.dart';
import 'package:pacepet_flutter/services/api_home_repository.dart';
import 'package:pacepet_flutter/services/home_repository.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';
import 'package:pacepet_flutter/services/paceon_backend_api.dart';

class _FallbackHomeRepository implements HomeRepository {
  const _FallbackHomeRepository({this.nextTest});

  final InitialTest? nextTest;

  @override
  Future<HomeData> load() async => HomeData(
    localDate: DateTime(2026, 9, 20),
    weeklyDistanceKm: null,
    activityDates: const [],
    runner: null,
    nextTest: nextTest,
  );
}

class _HomeTransport implements JsonApiTransport {
  _HomeTransport({this.runnerState, this.testStatus, this.runs});

  final Map<String, dynamic>? runnerState;
  final Map<String, dynamic>? testStatus;
  List<Map<String, dynamic>>? runs;
  final paths = <String>[];

  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    paths.add(uri.path);
    return switch (uri.path) {
      '/api/runner-state' => ApiResponse(
        statusCode: 200,
        body: {
          'data': {'state': runnerState},
        },
      ),
      '/api/test-runs/status' => ApiResponse(
        statusCode: 200,
        body: {'data': testStatus},
      ),
      '/api/reports/weekly' => const ApiResponse(
        statusCode: 200,
        body: {
          'data': {
            'timezone': 'Asia/Seoul',
            'weeks': [
              {
                'week_start': '2026-09-14',
                'week_end': '2026-09-20',
                'run_count': 0,
                'distance_m': 0,
                'duration_s': 0,
                'avg_pace_sec_per_km': null,
              },
            ],
          },
        },
      ),
      '/api/runs' => ApiResponse(
        statusCode: 200,
        body: {
          'data': {
            'items':
                runs ??
                [
                  {
                    'run_id': 'pending-run',
                    'run_type': 'DAILY',
                    'report_status': 'PENDING',
                    'started_at': '2026-09-19T23:00:00Z',
                    'ended_at': '2026-09-19T23:30:00Z',
                    'created_at': '2026-09-19T22:59:00Z',
                  },
                ],
            'next_cursor': null,
          },
        },
      ),
      _ => const ApiResponse(statusCode: 404, body: null),
    };
  }
}

void main() {
  test('pending backend reports are shown as analysis in progress', () async {
    final transport = _HomeTransport();
    final backend = PaceOnBackendApi(
      PaceOnApiClient(
        baseUri: Uri.parse('https://api.paceon.test'),
        tokenProvider: const StaticApiTokenProvider('token'),
        transport: transport,
      ),
    );
    final repository = ApiHomeRepository(
      fallback: _FallbackHomeRepository(),
      api: backend,
    );

    final home = await repository.load();

    expect(home.reportStatus, HomeReportStatus.processing);
    expect(home.weeklyDistanceKm, 0);
    expect(home.ranOn(DateTime(2026, 9, 20)), isTrue);
    expect(transport.paths, contains('/api/test-runs/status'));
  });

  test('a due monthly retest is optional after the initial tests', () async {
    final transport = _HomeTransport(
      runnerState: {
        'next_test_due_at': '2026-09-20',
        'flags': ['retest_due'],
        'tier': 'intermediate',
      },
      testStatus: _status(
        'READY',
        r1: 'COMPLETED',
        r2: 'COMPLETED',
        r3: 'COMPLETED',
      ),
    );
    final repository = ApiHomeRepository(
      fallback: _FallbackHomeRepository(),
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: const StaticApiTokenProvider('token'),
          transport: transport,
        ),
      ),
    );

    final home = await repository.load();

    expect(home.nextTest, isNull);
    expect(home.pendingTest, InitialTest.retest12);
    expect(home.primaryDestination, HomeDestination.goalSetup);
  });

  test('the server next type controls the home test action', () async {
    final transport = _HomeTransport(
      runnerState: {'tier': 'beginner', 'flags': <String>[]},
      testStatus: _status(
        'IN_PROGRESS',
        r1: 'COMPLETED',
        r2: 'AVAILABLE',
        nextRunType: 'TEST_6MIN',
      ),
    );
    final repository = ApiHomeRepository(
      fallback: const _FallbackHomeRepository(nextTest: InitialTest.effort6),
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: const StaticApiTokenProvider('token'),
          transport: transport,
        ),
      ),
    );

    final home = await repository.load();

    expect(home.nextTest, InitialTest.effort6);
    expect(home.initialTestsInProgress, isTrue);
    expect(home.runner?.beginner, isTrue);
  });

  test('server-ready tests without a prescription reopen goal setup', () async {
    final repository = ApiHomeRepository(
      fallback: const _FallbackHomeRepository(nextTest: InitialTest.easy20),
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: const StaticApiTokenProvider('token'),
          transport: _HomeTransport(
            testStatus: _status(
              'READY',
              r1: 'COMPLETED',
              r2: 'COMPLETED',
              r3: 'COMPLETED',
            ),
          ),
        ),
      ),
    );

    final home = await repository.load();

    expect(home.nextTest, isNull);
    expect(home.initialTestsInProgress, isFalse);
    expect(home.prescription, isNull);
    expect(home.primaryDestination, HomeDestination.goalSetup);
  });

  test('a missing server verdict cannot unlock goal setup', () async {
    final home = await ApiHomeRepository(
      fallback: const _FallbackHomeRepository(),
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: const StaticApiTokenProvider('token'),
          transport: _HomeTransport(),
        ),
      ),
    ).load();

    expect(home.nextTest, isNull);
    expect(home.initialTestsInProgress, isTrue);
  });

  test('processing server state does not reopen a local test', () async {
    final transport = _HomeTransport(
      testStatus: _status('IN_PROGRESS', r1: 'PROCESSING'),
    );
    final repository = ApiHomeRepository(
      fallback: const _FallbackHomeRepository(nextTest: InitialTest.easy20),
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: const StaticApiTokenProvider('token'),
          transport: transport,
        ),
      ),
    );

    final home = await repository.load();

    expect(home.nextTest, isNull);
    expect(home.initialTestsInProgress, isTrue);
  });

  test('a failed report reopens only its matching processing test', () async {
    final transport = _HomeTransport(
      testStatus: {
        ..._status('IN_PROGRESS', r1: 'COMPLETED', r2: 'PROCESSING'),
        'tests': {
          'r1': {'status': 'COMPLETED', 'run_id': 'run-r1'},
          'r2': {
            'status': 'PROCESSING',
            'run_id': 'failed-r2',
            'report_status': 'FAILED',
          },
          'r3': {'status': 'LOCKED', 'run_id': null},
        },
      },
      runs: [
        {
          'run_id': 'failed-r2',
          'run_type': 'TEST_6MIN',
          'report_status': 'FAILED',
          'ended_at': '2026-09-24T09:00:00Z',
        },
      ],
    );
    final home = await ApiHomeRepository(
      fallback: const _FallbackHomeRepository(),
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: const StaticApiTokenProvider('token'),
          transport: transport,
        ),
      ),
    ).load();

    expect(home.reportStatus, HomeReportStatus.failed);
    expect(home.nextTest, InitialTest.effort6);
    expect(home.initialTestsInProgress, isTrue);

    transport.testStatus!['tests']['r2']['report_status'] = 'PROCESSING';
    transport.runs = [
      {
        'run_id': 'another-run',
        'run_type': 'DAILY',
        'report_status': 'FAILED',
        'ended_at': '2026-09-24T09:00:00Z',
      },
    ];
    final unrelated = await ApiHomeRepository(
      fallback: const _FallbackHomeRepository(),
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: const StaticApiTokenProvider('token'),
          transport: transport,
        ),
      ),
    ).load();
    expect(unrelated.nextTest, isNull);
  });

  test(
    'status metadata reopens a failed test missing from the run list',
    () async {
      final transport = _HomeTransport(
        testStatus: {
          ..._status('IN_PROGRESS', r1: 'PROCESSING'),
          'tests': {
            'r1': {
              'status': 'PROCESSING',
              'run_id': 'failed-r1',
              'report_status': 'FAILED',
            },
            'r2': {'status': 'LOCKED', 'run_id': null},
            'r3': {'status': 'LOCKED', 'run_id': null},
          },
        },
        runs: const [],
      );
      Future<HomeData> load() => ApiHomeRepository(
        fallback: const _FallbackHomeRepository(),
        api: PaceOnBackendApi(
          PaceOnApiClient(
            baseUri: Uri.parse('https://api.paceon.test'),
            tokenProvider: const StaticApiTokenProvider('token'),
            transport: transport,
          ),
        ),
      ).load();

      expect((await load()).nextTest, InitialTest.easy20);
      expect(transport.paths, isNot(contains('/api/runs/failed-r1/report')));
      expect(
        transport.paths.where((path) => path == '/api/test-runs/status'),
        hasLength(1),
      );

      transport.testStatus!['tests']['r1']['report_status'] = 'PROCESSING';
      expect((await load()).nextTest, isNull);
    },
  );

  test('an older failed run does not keep the home warning visible', () async {
    final transport = _HomeTransport(
      runs: [
        {
          'run_id': 'older-failure',
          'report_status': 'FAILED',
          'ended_at': '2026-09-20T09:00:00Z',
        },
        {
          'run_id': 'newer-ready',
          'report_status': 'READY',
          'ended_at': '2026-09-24T09:00:00Z',
        },
      ],
    );
    final home = await ApiHomeRepository(
      fallback: const _FallbackHomeRepository(),
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: const StaticApiTokenProvider('token'),
          transport: transport,
        ),
      ),
    ).load();

    expect(home.reportStatus, HomeReportStatus.none);
  });

  test('a day-old ready report can reopen a stalled test', () async {
    final transport = _HomeTransport(
      testStatus: {
        ..._status('IN_PROGRESS', r1: 'PROCESSING'),
        'tests': {
          'r1': {
            'status': 'PROCESSING',
            'run_id': 'ready-r1',
            'report_status': 'READY',
            'ended_at': DateTime.now()
                .subtract(const Duration(days: 2))
                .toUtc()
                .toIso8601String(),
          },
          'r2': {'status': 'LOCKED', 'run_id': null},
          'r3': {'status': 'LOCKED', 'run_id': null},
        },
      },
      runs: [
        {
          'run_id': 'ready-r1',
          'report_status': 'READY',
          'ended_at': DateTime.now()
              .subtract(const Duration(days: 2))
              .toUtc()
              .toIso8601String(),
        },
      ],
    );
    Future<HomeData> load() => ApiHomeRepository(
      fallback: const _FallbackHomeRepository(),
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: const StaticApiTokenProvider('token'),
          transport: transport,
        ),
      ),
    ).load();

    final retry = await load();
    expect(retry.nextTest, InitialTest.easy20);
    expect(retry.stalledTestRetry, isTrue);

    transport.testStatus!['tests']['r1']['ended_at'] = DateTime.now()
        .toUtc()
        .toIso8601String();
    transport.runs = [
      {
        'run_id': 'ready-r1',
        'report_status': 'READY',
        'ended_at': DateTime.now().toUtc().toIso8601String(),
      },
    ];
    expect((await load()).nextTest, isNull);
  });
}

Map<String, dynamic> _status(
  String initialization, {
  String r1 = 'LOCKED',
  String r2 = 'LOCKED',
  String r3 = 'LOCKED',
  String? nextRunType,
}) => {
  'initialization_status': initialization,
  'tests': {
    'r1': {'status': r1, 'run_id': r1 == 'LOCKED' ? null : 'run-r1'},
    'r2': {'status': r2, 'run_id': r2 == 'LOCKED' ? null : 'run-r2'},
    'r3': {'status': r3, 'run_id': r3 == 'LOCKED' ? null : 'run-r3'},
  },
  'next_run_type': nextRunType,
};
