import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/screens/ranking_screen.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';
import 'package:pacepet_flutter/services/paceon_backend_api.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/adaptive_shell.dart';

Map<String, Object?> _entry({
  int rank = 1,
  String nickname = '러너A',
  int tier = 1,
  int distance = 8260,
  int pace = 272,
  bool isMe = false,
}) => {
  'rank': rank,
  'nickname': nickname,
  'tier': tier,
  'distance_m': distance,
  'best_1km_pace_s': pace,
  'is_me': isMe,
};

class _VisualRankingTransport implements JsonApiTransport {
  const _VisualRankingTransport({
    this.noMyRank = false,
    this.emptyTier = false,
  });

  final bool noMyRank;
  final bool emptyTier;

  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    final tier = int.tryParse(uri.queryParameters['tier'] ?? '') ?? 1;
    final mine = _entry(isMe: true);
    final top = tier == 1 && !noMyRank
        ? [mine]
        : [
            _entry(nickname: 'Rank01', tier: tier, distance: 15000, pace: 250),
            _entry(rank: 2, nickname: 'Rank02', tier: tier, distance: 12000),
          ];
    return ApiResponse(
      statusCode: 200,
      body: {
        'data': {
          'week_start': '2026-09-20T15:00:00Z',
          'week_end': '2026-09-27T15:00:00Z',
          'metric': uri.queryParameters['metric'],
          'selected_tier': tier,
          'my_tier': 1,
          'top': emptyTier && tier == 5 ? <Object>[] : top,
          'me': tier == 1 && !noMyRank ? mine : null,
          'neighbors': <Object>[],
        },
      },
    );
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUpAll(() async {
    await (FontLoader('Pretendard')
          ..addFont(rootBundle.load('assets/fonts/Pretendard-Regular.otf'))
          ..addFont(rootBundle.load('assets/fonts/Pretendard-SemiBold.otf'))
          ..addFont(rootBundle.load('assets/fonts/Pretendard-Bold.otf')))
        .load();
    await (FontLoader('BarlowCondensed')..addFont(
          rootBundle.load('assets/fonts/BarlowCondensed-SemiBold.ttf'),
        ))
        .load();
    await (FontLoader(
      'MaterialIcons',
    )..addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'))).load();
  });

  Future<void> pumpScreen(
    WidgetTester tester, {
    bool noMyRank = false,
    bool emptyTier = false,
    double width = 390,
    double textScale = 1,
  }) async {
    await tester.binding.setSurfaceSize(Size(width, 844));
    tester.platformDispatcher.textScaleFactorTestValue = textScale;
    addTearDown(() => tester.binding.setSurfaceSize(null));
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    final api = PaceOnBackendApi(
      PaceOnApiClient(
        baseUri: Uri.parse('https://api.paceon.test'),
        tokenProvider: const StaticApiTokenProvider('test'),
        transport: _VisualRankingTransport(
          noMyRank: noMyRank,
          emptyTier: emptyTier,
        ),
      ),
    );
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: AdaptiveShell(
          index: 0,
          onDestinationSelected: (_) {},
          homeStyle: true,
          child: RankingScreen(api: api),
        ),
      ),
    );
    await tester.pumpAndSettle();
  }

  testWidgets('ranking my rank visual', (tester) async {
    await pumpScreen(tester);
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/ranking_my_rank.png'),
    );
  });

  testWidgets('ranking other tier visual', (tester) async {
    await pumpScreen(tester);
    await tester.tap(find.byKey(const ValueKey('ranking-tier-2')));
    await tester.pumpAndSettle();
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/ranking_other_tier.png'),
    );
  });

  testWidgets('ranking no my rank visual', (tester) async {
    await pumpScreen(tester, noMyRank: true);
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/ranking_no_my_rank.png'),
    );
  });

  testWidgets('ranking empty tier visual', (tester) async {
    await pumpScreen(tester, emptyTier: true);
    await tester.tap(find.byKey(const ValueKey('ranking-tier-5')));
    await tester.pumpAndSettle();
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/ranking_empty_tier.png'),
    );
  });

  testWidgets('ranking other tier pace visual', (tester) async {
    await pumpScreen(tester);
    await tester.tap(find.byKey(const ValueKey('ranking-tier-2')));
    await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(ChoiceChip, '최고 1km 페이스'));
    await tester.pumpAndSettle();
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/ranking_other_tier_pace.png'),
    );
  });

  testWidgets('ranking large text visual', (tester) async {
    await pumpScreen(tester, width: 320, textScale: 1.5, noMyRank: true);
    await tester.ensureVisible(
      find.byKey(const ValueKey('ranking-tier-criteria')),
    );
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/ranking_criteria_large.png'),
    );
  });
}
