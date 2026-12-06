import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/models/weekly_ranking.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';
import 'package:pacepet_flutter/services/paceon_backend_api.dart';
import 'package:pacepet_flutter/services/ranking_repository.dart';

class _Transport implements JsonApiTransport {
  final responses = <ApiResponse>[];
  final uris = <Uri>[];

  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    uris.add(uri);
    return responses.isEmpty
        ? const ApiResponse(statusCode: 500, body: null)
        : responses.removeAt(0);
  }
}

Map<String, Object?> _entry(
  int rank,
  String nickname, {
  int distance = 12000,
  Object? pace = 300,
  bool isMe = false,
}) => {
  'rank': rank,
  'nickname': nickname,
  'tier': 2,
  'distance_m': distance,
  'best_1km_pace_s': pace,
  'is_me': isMe,
};

Map<String, Object?> _payload({
  String metric = 'DISTANCE',
  List<Map<String, Object?>>? top,
  Object? me,
  List<Map<String, Object?>>? neighbors,
}) => {
  'week_start': '2026-09-21T00:00:00+09:00',
  'week_end': '2026-09-28T00:00:00+09:00',
  'metric': metric,
  'selected_tier': 2,
  'my_tier': 2,
  'top': top ?? [_entry(1, '가장빠른토끼')],
  'me': me,
  'neighbors': neighbors ?? const [],
};

PaceOnBackendApi _api(_Transport transport, {String host = 'api.test'}) =>
    PaceOnBackendApi(
      PaceOnApiClient(
        baseUri: host.isEmpty ? Uri() : Uri.parse('https://$host/'),
        tokenProvider: const StaticApiTokenProvider('jwt'),
        transport: transport,
      ),
    );

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('WeeklyRanking parsing', () {
    test('reads the board and marks my row', () {
      final ranking = WeeklyRanking.fromApi(
        Map<String, dynamic>.from(
          _payload(
            top: [_entry(1, '토끼'), _entry(2, '나', isMe: true)],
            me: _entry(2, '나', isMe: true),
          ),
        ),
      );

      expect(ranking.metric, RankingMetric.distance);
      expect(ranking.selectedTier, 2);
      expect(ranking.top.length, 2);
      expect(ranking.me?.isMe, isTrue);
      expect(ranking.meInTop, isTrue);
      expect(ranking.empty, isFalse);
      expect(ranking.weekStart?.isBefore(ranking.weekEnd!), isTrue);
    });

    test('a missing pace stays missing instead of becoming zero', () {
      final ranking = WeeklyRanking.fromApi(
        Map<String, dynamic>.from(
          _payload(metric: 'PACE', top: [_entry(1, '토끼', pace: null)]),
        ),
      );
      expect(ranking.metric, RankingMetric.pace);
      expect(ranking.top.single.best1kmPaceSeconds, isNull);
    });

    test('an empty week is not an error', () {
      final ranking = WeeklyRanking.fromApi(
        Map<String, dynamic>.from(_payload(top: const [])),
      );
      expect(ranking.empty, isTrue);
      expect(ranking.me, isNull);
    });

    test('rejects unknown metrics, bad tiers and malformed rows', () {
      expect(
        () => WeeklyRanking.fromApi(
          Map<String, dynamic>.from(_payload(metric: 'STEPS')),
        ),
        throwsFormatException,
      );
      expect(
        () => WeeklyRanking.fromApi({..._payload(), 'selected_tier': 9}),
        throwsFormatException,
      );
      expect(
        () => WeeklyRanking.fromApi(
          Map<String, dynamic>.from(_payload(top: [_entry(0, '토끼')])),
        ),
        throwsFormatException,
      );
      expect(
        () => WeeklyRanking.fromApi(
          Map<String, dynamic>.from(_payload(top: [_entry(1, '토끼', pace: 0)])),
        ),
        throwsFormatException,
      );
    });
  });

  group('RankingRepository', () {
    test('separates "not ready yet" from a real failure', () async {
      final transport = _Transport()
        ..responses.add(
          const ApiResponse(
            statusCode: 503,
            body: {
              'error': {'code': 'RANKING_NOT_READY', 'message': '준비 중'},
            },
          ),
        );
      final load = await RankingRepository(_api(transport)).load();
      expect(load.state, RankingLoadState.notReady);

      final failing = _Transport()
        ..responses.add(
          const ApiResponse(
            statusCode: 500,
            body: {
              'error': {'code': 'INTERNAL', 'message': '오류'},
            },
          ),
        );
      final failed = await RankingRepository(_api(failing)).load();
      expect(failed.state, RankingLoadState.failed);
    });

    test('sends the selected metric and returns the board', () async {
      final transport = _Transport()
        ..responses.add(
          ApiResponse(
            statusCode: 200,
            body: {'data': _payload(metric: 'PACE')},
          ),
        );
      final load = await RankingRepository(_api(transport))
          .load(metric: RankingMetric.pace);

      expect(load.state, RankingLoadState.ready);
      expect(load.ranking?.metric, RankingMetric.pace);
      expect(transport.uris.single.queryParameters['metric'], 'PACE');
    });

    test('an unconfigured api is never called', () async {
      final transport = _Transport();
      final load = await RankingRepository(_api(transport, host: '')).load();
      expect(load.state, RankingLoadState.unconfigured);
      expect(transport.uris, isEmpty);
    });
  });
}
