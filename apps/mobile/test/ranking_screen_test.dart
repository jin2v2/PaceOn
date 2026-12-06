import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/l10n/app_strings.dart';
import 'package:pacepet_flutter/screens/ranking_screen.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';
import 'package:pacepet_flutter/services/paceon_backend_api.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';

class _Request {
  const _Request(this.uri);

  final Uri uri;
}

class _RankingTransport implements JsonApiTransport {
  final requests = <_Request>[];
  final responses = <FutureOr<ApiResponse>>[];

  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    requests.add(_Request(uri));
    return responses.removeAt(0);
  }
}

ApiResponse _rankingResponse({
  required int selectedTier,
  int myTier = 2,
  String nickname = '러너A',
  int distanceM = 1250,
  int pace = 272,
  int rank = 2,
  bool includeMe = true,
  bool emptyTop = false,
  String weekStart = '2026-09-13T15:00:00Z',
  String weekEnd = '2026-09-20T15:00:00Z',
}) {
  final entry = {
    'rank': rank,
    'nickname': nickname,
    'tier': selectedTier,
    'distance_m': distanceM,
    'best_1km_pace_s': pace,
    'is_me': includeMe,
  };
  return ApiResponse(
    statusCode: 200,
    body: {
      'data': {
        'week_start': weekStart,
        'week_end': weekEnd,
        'metric': 'DISTANCE',
        'selected_tier': selectedTier,
        'my_tier': myTier,
        'top': emptyTop ? <Object>[] : [entry],
        'me': includeMe ? entry : null,
        'neighbors': includeMe ? [entry] : <Object>[],
      },
    },
  );
}

void main() {
  late _RankingTransport transport;
  late PaceOnBackendApi api;

  setUp(() {
    transport = _RankingTransport();
    api = PaceOnBackendApi(
      PaceOnApiClient(
        baseUri: Uri.parse('https://api.paceon.test'),
        tokenProvider: const StaticApiTokenProvider('jwt'),
        transport: transport,
      ),
    );
  });

  Future<void> pumpScreen(
    WidgetTester tester, {
    double width = 390,
    double textScale = 1,
  }) async {
    await tester.binding.setSurfaceSize(Size(width, 844));
    tester.platformDispatcher.textScaleFactorTestValue = textScale;
    addTearDown(() => tester.binding.setSurfaceSize(null));
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: Scaffold(body: RankingScreen(api: api)),
      ),
    );
    await tester.pumpAndSettle();
  }

  testWidgets('loads my tier and switches to another tier', (tester) async {
    transport.responses.addAll([
      _rankingResponse(selectedTier: 2),
      _rankingResponse(
        selectedTier: 3,
        nickname: '러너B',
        distanceM: 15000,
        includeMe: false,
      ),
    ]);

    await pumpScreen(tester);

    expect(transport.requests.single.uri.queryParameters, {
      'metric': 'DISTANCE',
    });
    expect(find.text('러너A'), findsOneWidget);
    expect(find.text('1.25 km'), findsNWidgets(2));
    expect(find.text('내 순위'), findsOneWidget);
    expect(find.text('TOP 100'), findsOneWidget);
    expect(
      tester
          .getBottomRight(find.byKey(const ValueKey('ranking-my-summary')))
          .dy,
      lessThan(tester.getTopLeft(find.text('티어 선택')).dy),
    );
    expect(find.text('내 티어 2'), findsNothing);
    expect(find.text('T1'), findsOneWidget);
    expect(find.text('T2'), findsOneWidget);

    final selectorFrame = tester.widget<Container>(
      find.byKey(const ValueKey('ranking-tier-selector-frame')),
    );
    final frameDecoration = selectorFrame.decoration! as BoxDecoration;
    expect(frameDecoration.border, isNotNull);

    BoxDecoration? tierDecoration(int tier) =>
        tester
                .widget<Container>(
                  find.byKey(ValueKey('ranking-tier-token-$tier')),
                )
                .decoration
            as BoxDecoration?;

    expect(tierDecoration(1), isNull);
    expect(tierDecoration(2)?.color, HomeColors.primary);
    expect(tierDecoration(3), isNull);

    await tester.tap(find.byKey(const ValueKey('ranking-tier-3')));
    await tester.pumpAndSettle();

    expect(transport.requests.last.uri.queryParameters, {
      'metric': 'DISTANCE',
      'tier': '3',
    });
    expect(find.text('러너B'), findsOneWidget);
    expect(find.text('티어 2'), findsOneWidget);
    expect(find.text('내 순위'), findsOneWidget);
    expect(find.text('1.25 km'), findsOneWidget);
    expect(find.text('티어 3 랭킹 · 내 티어 2'), findsNothing);
    expect(find.text('TOP 100'), findsOneWidget);
    expect(find.text(AppStrings.rankingTierCriteria(3)), findsOneWidget);
    expect(tierDecoration(2), isNull);
    expect(tierDecoration(3)?.color, HomeColors.primary);
  });

  testWidgets('reloads the selected tier when metric changes', (tester) async {
    transport.responses.addAll([
      _rankingResponse(selectedTier: 2),
      _rankingResponse(selectedTier: 2, pace: 272),
    ]);

    await pumpScreen(tester);
    await tester.tap(find.text('최고 1km 페이스'));
    await tester.pumpAndSettle();

    expect(transport.requests.last.uri.queryParameters, {'metric': 'PACE'});
    expect(find.text('4분 32초/km'), findsNWidgets(2));
  });

  testWidgets('offers retry after a ranking request fails', (tester) async {
    transport.responses.addAll([
      const ApiResponse(
        statusCode: 500,
        body: {
          'error': {'code': 'INTERNAL_ERROR', 'message': 'failed'},
        },
      ),
      _rankingResponse(selectedTier: 2),
    ]);

    await pumpScreen(tester);
    expect(find.text('랭킹을 불러오지 못했어요.'), findsOneWidget);

    await tester.tap(find.text('다시 시도'));
    await tester.pumpAndSettle();

    expect(transport.requests, hasLength(2));
    expect(find.text('러너A'), findsOneWidget);
  });

  testWidgets('keeps full card widths without my rank or tier entries', (
    tester,
  ) async {
    transport.responses.addAll([
      _rankingResponse(selectedTier: 2, includeMe: false),
      _rankingResponse(selectedTier: 3, includeMe: false, emptyTop: true),
    ]);
    await pumpScreen(tester);
    final summary = find.byKey(const ValueKey('ranking-my-summary'));
    final selector = find.byKey(const ValueKey('ranking-tier-selector-frame'));
    expect(tester.getSize(summary).width, 346);
    expect(tester.getSize(summary).width, tester.getSize(selector).width);
    expect(find.text(AppStrings.noMyRanking), findsOneWidget);

    await tester.tap(find.byKey(const ValueKey('ranking-tier-3')));
    await tester.pumpAndSettle();
    expect(tester.getSize(summary).width, 346);
    expect(
      tester.getSize(find.byKey(const ValueKey('ranking-empty-card'))).width,
      346,
    );
    expect(find.text(AppStrings.noMyRanking), findsOneWidget);
    expect(find.text(AppStrings.rankingTierCriteria(3)), findsOneWidget);
  });

  testWidgets('loads my metric separately while browsing another tier', (
    tester,
  ) async {
    transport.responses.addAll([
      _rankingResponse(selectedTier: 2),
      _rankingResponse(selectedTier: 3, nickname: '다른 러너', includeMe: false),
      _rankingResponse(selectedTier: 2, pace: 250, rank: 1),
      _rankingResponse(
        selectedTier: 3,
        nickname: '다른 러너',
        includeMe: false,
        pace: 300,
      ),
    ]);
    await pumpScreen(tester);
    await tester.tap(find.byKey(const ValueKey('ranking-tier-3')));
    await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(ChoiceChip, '최고 1km 페이스'));
    await tester.pumpAndSettle();

    expect(transport.requests[2].uri.queryParameters, {'metric': 'PACE'});
    expect(transport.requests.last.uri.queryParameters, {
      'metric': 'PACE',
      'tier': '3',
    });
    expect(find.text('4분 10초/km'), findsOneWidget);
    expect(find.text('5분 00초/km'), findsOneWidget);
    expect(find.text('1.25 km'), findsNothing);
    expect(find.text('티어 2'), findsOneWidget);
    expect(find.text(AppStrings.rankingTierCriteria(3)), findsOneWidget);
  });

  testWidgets('clears the previous metric and ignores its late response', (
    tester,
  ) async {
    final delayedPace = Completer<ApiResponse>();
    transport.responses.addAll([
      _rankingResponse(selectedTier: 2),
      delayedPace.future,
      _rankingResponse(selectedTier: 2, distanceM: 8260, rank: 1),
    ]);
    await pumpScreen(tester);
    await tester.tap(find.widgetWithText(ChoiceChip, '최고 1km 페이스'));
    await tester.pump();
    expect(find.text('1.25 km'), findsNothing);

    await tester.tap(find.widgetWithText(ChoiceChip, '누적 거리'));
    await tester.pumpAndSettle();
    delayedPace.complete(_rankingResponse(selectedTier: 2, pace: 250));
    await tester.pumpAndSettle();
    expect(find.text('8.26 km'), findsNWidgets(2));
    expect(find.text('4분 10초/km'), findsNothing);
  });

  testWidgets('refreshes my rank and the selected tier together', (
    tester,
  ) async {
    transport.responses.addAll([
      _rankingResponse(selectedTier: 2),
      _rankingResponse(selectedTier: 3, includeMe: false, emptyTop: true),
      _rankingResponse(selectedTier: 2, includeMe: false, emptyTop: true),
      _rankingResponse(selectedTier: 3, includeMe: false, emptyTop: true),
    ]);
    await pumpScreen(tester);
    await tester.tap(find.byKey(const ValueKey('ranking-tier-3')));
    await tester.pumpAndSettle();
    final refresh = tester
        .state<RefreshIndicatorState>(find.byType(RefreshIndicator))
        .show();
    await tester.pumpAndSettle();
    await refresh;

    expect(transport.requests[2].uri.queryParameters, {'metric': 'DISTANCE'});
    expect(transport.requests.last.uri.queryParameters, {
      'metric': 'DISTANCE',
      'tier': '3',
    });
    expect(find.text(AppStrings.noMyRanking), findsOneWidget);
    expect(find.text('1.25 km'), findsNothing);
    expect(find.text(AppStrings.rankingTierCriteria(3)), findsOneWidget);
  });

  testWidgets('keeps my card during a tier request and after its failure', (
    tester,
  ) async {
    final delayedTier = Completer<ApiResponse>();
    transport.responses.addAll([
      _rankingResponse(selectedTier: 2),
      delayedTier.future,
    ]);
    await pumpScreen(tester);
    await tester.tap(find.byKey(const ValueKey('ranking-tier-3')));
    await tester.pump();
    expect(find.text('1.25 km'), findsOneWidget);
    delayedTier.complete(
      const ApiResponse(
        statusCode: 500,
        body: {
          'error': {'code': 'INTERNAL_ERROR', 'message': 'failed'},
        },
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text('1.25 km'), findsOneWidget);
    expect(find.text('랭킹을 불러오지 못했어요.'), findsOneWidget);
  });

  testWidgets('refreshes my snapshot when a tier request crosses the week', (
    tester,
  ) async {
    ApiResponse nextWeek({required int tier, bool includeMe = false}) =>
        _rankingResponse(
          selectedTier: tier,
          myTier: 1,
          distanceM: 8260,
          rank: 1,
          includeMe: includeMe,
          emptyTop: !includeMe,
          weekStart: '2026-09-20T15:00:00Z',
          weekEnd: '2026-09-27T15:00:00Z',
        );
    transport.responses.addAll([
      _rankingResponse(selectedTier: 2),
      nextWeek(tier: 3),
      nextWeek(tier: 1, includeMe: true),
      nextWeek(tier: 3),
    ]);
    await pumpScreen(tester);
    await tester.tap(find.byKey(const ValueKey('ranking-tier-3')));
    await tester.pumpAndSettle();
    expect(transport.requests, hasLength(4));
    expect(transport.requests[2].uri.queryParameters, {'metric': 'DISTANCE'});
    expect(find.text('티어 1'), findsOneWidget);
    expect(find.text('9.21 - 9.27'), findsOneWidget);
    expect(find.text('8.26 km'), findsOneWidget);
    expect(find.text('1.25 km'), findsNothing);
  });

  testWidgets('shows the selected tier criteria for all five tiers', (
    tester,
  ) async {
    const ranges = [
      '10km 미만',
      '10km 이상 20km 미만',
      '20km 이상 30km 미만',
      '30km 이상 40km 미만',
      '40km 이상',
    ];
    transport.responses.addAll([
      for (var tier = 1; tier <= 5; tier++)
        _rankingResponse(
          selectedTier: tier,
          myTier: 1,
          includeMe: tier == 1,
          emptyTop: tier != 1,
        ),
    ]);
    await pumpScreen(tester);
    for (var tier = 1; tier <= 5; tier++) {
      if (tier != 1) {
        await tester.tap(find.byKey(ValueKey('ranking-tier-$tier')));
        await tester.pumpAndSettle();
      }
      expect(
        find.text('티어 $tier 기본 기준: 지난주 일반 러닝 누적 거리 ${ranges[tier - 1]}'),
        findsOneWidget,
      );
      expect(find.text(AppStrings.rankingTierAssignmentHint), findsOneWidget);
      expect(find.text('TOP 100'), findsOneWidget);
      expect(find.text('티어 $tier TOP 100'), findsNothing);
    }
  });

  testWidgets('keeps the preparation notice when no ranking is ready', (
    tester,
  ) async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 400,
        body: {
          'error': {'code': 'RANKING_NOT_READY', 'message': 'not ready'},
        },
      ),
    );
    await pumpScreen(tester);
    expect(find.text(AppStrings.rankingPending), findsOneWidget);
    expect(find.text('다시 시도'), findsNothing);
  });

  testWidgets('fits a narrow phone with large text', (tester) async {
    transport.responses.add(_rankingResponse(selectedTier: 2));

    await pumpScreen(tester, width: 320, textScale: 1.5);

    expect(find.byKey(const ValueKey('ranking-tier-5')), findsOneWidget);
    await tester.ensureVisible(
      find.byKey(const ValueKey('ranking-tier-criteria')),
    );
    expect(find.text(AppStrings.rankingTierCriteria(2)), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
