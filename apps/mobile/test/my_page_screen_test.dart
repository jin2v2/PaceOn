import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/models/run_history_entry.dart';
import 'package:pacepet_flutter/screens/my_page_screen.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';
import 'package:pacepet_flutter/services/paceon_backend_api.dart';

class _ProfileOnlyTransport implements JsonApiTransport {
  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    if (uri.path == '/api/users/me') {
      return const ApiResponse(
        statusCode: 200,
        body: {
          'data': {'nickname': 'runner', 'profile_completed': true},
        },
      );
    }
    return const ApiResponse(
      statusCode: 404,
      body: {
        'error': {'code': 'NOT_FOUND'},
      },
    );
  }
}

class _BadgeTransport implements JsonApiTransport {
  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    if (uri.path == '/api/users/me') {
      return const ApiResponse(
        statusCode: 200,
        body: {
          'data': {'nickname': 'runner', 'profile_completed': true},
        },
      );
    }
    if (uri.path == '/api/runner-state') {
      return const ApiResponse(
        statusCode: 200,
        body: {
          'data': {
            'state': {'tier': 2},
          },
        },
      );
    }
    if (uri.path == '/api/badges') {
      return const ApiResponse(
        statusCode: 200,
        body: {
          'data': {
            'items': [
              {
                'badge_code': 'FIRST_RUN',
                'category': 'count',
                'name': '첫 러닝',
                'description': '첫 러닝을 완료하세요.',
                'criteria_type': 'run_count',
                'criteria_params': {'target': 1},
                'current_value': 1,
                'earned': true,
                'earned_at': '2026-09-01T00:00:00+09:00',
              },
              {
                'badge_code': 'DISTANCE_10K',
                'category': 'distance',
                'name': '10km 도전자',
                'description': '누적 10km를 달리세요.',
                'criteria_type': 'distance',
                'criteria_params': {'target': 10000},
                'current_value': 5000,
                'earned': false,
                'earned_at': null,
              },
            ],
          },
        },
      );
    }
    return const ApiResponse(statusCode: 404, body: {});
  }
}

class _RunnerTierTransport implements JsonApiTransport {
  const _RunnerTierTransport(this.tier);

  final String tier;

  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    if (uri.path == '/api/users/me') {
      return const ApiResponse(
        statusCode: 200,
        body: {
          'data': {'nickname': '테스트', 'profile_completed': true},
        },
      );
    }
    if (uri.path == '/api/runner-state') {
      return ApiResponse(
        statusCode: 200,
        body: {
          'data': {
            'state': {'tier': tier},
          },
        },
      );
    }
    if (uri.path == '/api/badges') {
      return const ApiResponse(
        statusCode: 200,
        body: {
          'data': {'items': <Map<String, dynamic>>[]},
        },
      );
    }
    return const ApiResponse(statusCode: 404, body: {});
  }
}

void main() {
  testWidgets('localizes runner model tier and supports large text', (
    tester,
  ) async {
    tester.platformDispatcher.textScaleFactorTestValue = 2;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    final api = PaceOnBackendApi(
      PaceOnApiClient(
        baseUri: Uri.parse('https://api.paceon.test'),
        tokenProvider: const StaticApiTokenProvider('token'),
        transport: const _RunnerTierTransport('beginner'),
      ),
    );

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: MyPageScreen(
            api: api,
            onOpenRunningHistory: () {},
            onOpenSettings: () {},
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('러너 티어 · 입문'), findsOneWidget);
    expect(find.textContaining('beginner'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('shows three recent runs and opens the selected record', (
    tester,
  ) async {
    final entries = List.generate(
      4,
      (index) => RunHistoryEntry(
        id: 'run-$index',
        source: RunHistorySource.paceOn,
        title: '러닝 ${index + 1}',
        startedAt: DateTime(2026, 9, 18 - index),
        distanceMeters: 5000,
        seconds: 1800,
      ),
    );
    RunHistoryEntry? selected;
    var openedAll = false;
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: MyPageScreen(
            recentHistoryLoader: () async => RunHistoryResult(entries),
            onOpenRecentHistory: (entry) => selected = entry,
            onOpenRunningHistory: () => openedAll = true,
            onOpenSettings: () {},
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.byKey(const ValueKey('recent-paceOn-run-0')), findsOneWidget);
    expect(find.byKey(const ValueKey('recent-paceOn-run-2')), findsOneWidget);
    expect(find.byKey(const ValueKey('recent-paceOn-run-3')), findsNothing);
    await tester.tap(find.byKey(const ValueKey('recent-paceOn-run-1')));
    expect(selected?.id, 'run-1');
    await tester.tap(find.text('더 보기'));
    expect(openedAll, isTrue);
  });

  testWidgets('profile remains visible when optional APIs are unavailable', (
    tester,
  ) async {
    final api = PaceOnBackendApi(
      PaceOnApiClient(
        baseUri: Uri.parse('https://api.paceon.test'),
        tokenProvider: const StaticApiTokenProvider('token'),
        transport: _ProfileOnlyTransport(),
      ),
    );

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: MyPageScreen(
            api: api,
            onOpenRunningHistory: () {},
            onOpenSettings: () {},
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('runner'), findsOneWidget);
    expect(find.text('내 정보를 불러오지 못했어요.'), findsNothing);
    expect(find.byType(CircleAvatar), findsNothing);
  });

  testWidgets('badge detail distinguishes earned and locked badges', (
    tester,
  ) async {
    final api = PaceOnBackendApi(
      PaceOnApiClient(
        baseUri: Uri.parse('https://api.paceon.test'),
        tokenProvider: const StaticApiTokenProvider('token'),
        transport: _BadgeTransport(),
      ),
    );

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: MyPageScreen(
            api: api,
            onOpenRunningHistory: () {},
            onOpenSettings: () {},
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('나의 뱃지 1/2'), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('my-badges-open')));
    await tester.pumpAndSettle();

    expect(find.text('1/2개 획득'), findsOneWidget);
    expect(
      find.byKey(const ValueKey('badge-earned-FIRST_RUN')),
      findsOneWidget,
    );
    expect(
      find.byKey(const ValueKey('badge-locked-DISTANCE_10K')),
      findsOneWidget,
    );
    expect(find.text('2026.09.01 획득'), findsOneWidget);
    expect(find.text('누적 10km를 달리세요.'), findsOneWidget);
    expect(find.text('첫 러닝을 완료하세요.'), findsNothing);
  });
}
