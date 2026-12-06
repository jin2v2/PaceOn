import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/widgets/badge_image.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('all backend badge codes map to unique bundled assets', () async {
    const expectedCodes = {
      'FIRST_RUN',
      'ONBOARDING_COMPLETE',
      'FIRST_RECOMMENDED_RUN',
      'DISTANCE_10',
      'DISTANCE_50',
      'DISTANCE_100',
      'DISTANCE_300',
      'DISTANCE_500',
      'DISTANCE_1000',
      'LONG_RUN_5K',
      'LONG_RUN_10K',
      'LONG_RUN_HALF',
      'STREAK_3DAY',
      'STREAK_7DAY',
      'HABIT_4WEEK',
      'EARLY_BIRD',
      'NIGHT_RUNNER',
      'TIER_REACHED_2',
      'TIER_REACHED_3',
      'TIER_REACHED_4',
      'TIER_REACHED_5',
      'WEEKLY_RANK_1ST_DISTANCE',
      'WEEKLY_RANK_1ST_PACE',
      'WEEKLY_RANK_TOP10_DISTANCE',
      'WEEKLY_RANK_TOP10_PACE',
    };

    expect(BadgeAssets.byCode.keys.toSet(), expectedCodes);
    expect(BadgeAssets.byCode.values.toSet(), hasLength(expectedCodes.length));
    for (final path in BadgeAssets.byCode.values) {
      expect((await rootBundle.load(path)).lengthInBytes, greaterThan(0));
    }
  });

  testWidgets('known badges render assets and unknown badges use an icon', (
    tester,
  ) async {
    await tester.pumpWidget(
      const MaterialApp(
        home: Row(
          children: [
            BadgeImage(badgeCode: 'FIRST_RUN'),
            BadgeImage(badgeCode: 'UNKNOWN_BADGE'),
          ],
        ),
      ),
    );
    await tester.pumpAndSettle();

    final image = tester.widget<Image>(find.byType(Image));
    expect(
      (image.image as AssetImage).assetName,
      BadgeAssets.pathFor('FIRST_RUN'),
    );
    expect(find.byIcon(Icons.workspace_premium_outlined), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
