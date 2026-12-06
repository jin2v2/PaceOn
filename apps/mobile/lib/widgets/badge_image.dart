import 'package:flutter/material.dart';

class BadgeAssets {
  const BadgeAssets._();

  static const byCode = <String, String>{
    'FIRST_RUN': 'assets/badge/onboarding/첫 러닝.png',
    'ONBOARDING_COMPLETE': 'assets/badge/onboarding/온보딩 완료.png',
    'FIRST_RECOMMENDED_RUN': 'assets/badge/onboarding/첫 추천 러닝.png',
    'DISTANCE_10': 'assets/badge/distance/10km.png',
    'DISTANCE_50': 'assets/badge/distance/50km.png',
    'DISTANCE_100': 'assets/badge/distance/100km.png',
    'DISTANCE_300': 'assets/badge/distance/300km.png',
    'DISTANCE_500': 'assets/badge/distance/500km.png',
    'DISTANCE_1000': 'assets/badge/distance/1000km.png',
    'LONG_RUN_5K': 'assets/badge/single-run/5km.png',
    'LONG_RUN_10K': 'assets/badge/single-run/10km.png',
    'LONG_RUN_HALF': 'assets/badge/single-run/21.1km(half).png',
    'STREAK_3DAY': 'assets/badge/habit/3일 연속.png',
    'STREAK_7DAY': 'assets/badge/habit/7일 연속.png',
    'HABIT_4WEEK': 'assets/badge/habit/4주 연속.png',
    'EARLY_BIRD': 'assets/badge/time-of-day/아침 러너.png',
    'NIGHT_RUNNER': 'assets/badge/time-of-day/밤 러너.png',
    'TIER_REACHED_2': 'assets/badge/tier/2티어.png',
    'TIER_REACHED_3': 'assets/badge/tier/3티어.png',
    'TIER_REACHED_4': 'assets/badge/tier/4티어.png',
    'TIER_REACHED_5': 'assets/badge/tier/5티어.png',
    'WEEKLY_RANK_1ST_DISTANCE': 'assets/badge/weekly-ranking/내 티어 거리 랭킹 1위.png',
    'WEEKLY_RANK_1ST_PACE': 'assets/badge/weekly-ranking/내 티어 페이스 랭킹 1위.png',
    'WEEKLY_RANK_TOP10_DISTANCE':
        'assets/badge/weekly-ranking/내 티어 거리 랭킹 top10.png',
    'WEEKLY_RANK_TOP10_PACE':
        'assets/badge/weekly-ranking/내 티어 페이스 랭킹 top10.png',
  };

  static String? pathFor(String? badgeCode) =>
      badgeCode == null ? null : byCode[badgeCode];
}

class BadgeImage extends StatelessWidget {
  const BadgeImage({
    super.key,
    required this.badgeCode,
    this.semanticLabel,
    this.size = 44,
  });

  final String? badgeCode;
  final String? semanticLabel;
  final double size;

  @override
  Widget build(BuildContext context) {
    final path = BadgeAssets.pathFor(badgeCode);
    if (path == null) return _fallback(context);
    return Image.asset(
      path,
      width: size,
      height: size,
      fit: BoxFit.contain,
      semanticLabel: semanticLabel,
      errorBuilder: (context, error, stackTrace) => _fallback(context),
    );
  }

  Widget _fallback(BuildContext context) => SizedBox.square(
    dimension: size,
    child: Icon(
      Icons.workspace_premium_outlined,
      size: size * 0.64,
      color: Theme.of(context).colorScheme.primary,
    ),
  );
}
