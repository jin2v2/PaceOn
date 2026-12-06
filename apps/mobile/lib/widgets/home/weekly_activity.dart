import 'package:flutter/material.dart';

import '../../models/home_data.dart';
import '../../theme/home_theme.dart';
import '../../l10n/app_strings.dart';
import '../home_assets.dart';

class WeeklyActivity extends StatelessWidget {
  const WeeklyActivity({super.key, required this.data});
  final HomeData data;

  @override
  Widget build(BuildContext context) {
    const days = [
      AppStrings.monday,
      AppStrings.tuesday,
      AppStrings.wednesday,
      AppStrings.thursday,
      AppStrings.friday,
      AppStrings.saturday,
      AppStrings.sunday,
    ];
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Wrap(
          spacing: 8,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: [
            const Text(
              AppStrings.weeklyRunning,
              style: TextStyle(fontSize: 16, fontWeight: FontWeight.w600),
            ),
            Text(
              data.weeklyDistanceKm?.toStringAsFixed(1) ?? '—',
              style: homeNumber(40),
            ),
            const Text(
              'km',
              style: TextStyle(fontSize: 14, color: HomeColors.secondary),
            ),
          ],
        ),
        const SizedBox(height: 12),
        Row(
          children: [
            for (var i = 0; i < 7; i++)
              Expanded(
                child: Builder(
                  builder: (context) {
                    final date = data.weekStart.add(Duration(days: i));
                    final recorded = data.ranOn(date);
                    final today =
                        date.year == data.localDate.year &&
                        date.month == data.localDate.month &&
                        date.day == data.localDate.day;
                    final future = date.isAfter(data.localDate);
                    final unknown = data.weeklyDistanceKm == null;
                    return Semantics(
                      label: AppStrings.calendarDay(
                        date.month,
                        date.day,
                        days[i],
                        today,
                        recorded
                            ? AppStrings.dayHasRun
                            : unknown
                            ? AppStrings.checkingRecords
                            : future
                            ? AppStrings.futureDay
                            : AppStrings.dayWithoutRun,
                      ),
                      excludeSemantics: true,
                      child: Column(
                        children: [
                          Container(
                            width: 28,
                            height: 28,
                            alignment: Alignment.center,
                            decoration: BoxDecoration(
                              color: recorded
                                  ? HomeColors.softTeal
                                  : Colors.transparent,
                              shape: BoxShape.circle,
                            ),
                            child: recorded
                                ? const HomeAssetIcon('check', size: 16)
                                : Text(
                                    unknown ? '·' : '–',
                                    style: const TextStyle(
                                      color: HomeColors.secondary,
                                      fontSize: 16,
                                    ),
                                  ),
                          ),
                          const SizedBox(height: 4),
                          Text(
                            days[i],
                            style: TextStyle(
                              fontSize: 12,
                              height: 1.35,
                              fontWeight: today
                                  ? FontWeight.w700
                                  : FontWeight.w400,
                              color: HomeColors.secondary,
                            ),
                          ),
                        ],
                      ),
                    );
                  },
                ),
              ),
          ],
        ),
        if (data.localSource) ...[
          const SizedBox(height: 10),
          const Text(
            AppStrings.weeklyLocalSource,
            style: TextStyle(fontSize: 11, color: HomeColors.secondary),
          ),
        ],
      ],
    );
  }
}
