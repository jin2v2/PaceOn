import 'package:flutter/material.dart';

import '../../l10n/app_strings.dart';
import '../../l10n/run_report_strings.dart';
import '../../models/analysis_report.dart';
import '../../models/running_session.dart';
import '../../theme/home_theme.dart';
import '../badge_image.dart';
import 'run_components.dart';

class RunSummaryCard extends StatelessWidget {
  const RunSummaryCard({
    super.key,
    this.photo,
    this.report,
    this.title = RunReportStrings.summary,
  });
  final String title;
  final RunPhotoSnapshot? photo;
  final AnalysisReport? report;

  @override
  Widget build(BuildContext context) {
    final confirmed = report?.status == RunDelivery.ready;
    final distance = confirmed ? report?.distanceMeters : photo?.distanceMeters;
    final seconds = confirmed ? report?.seconds : photo?.seconds;
    final measuredPace = confirmed
        ? report?.averagePaceMillis
        : photo?.paceMillis;
    final pace =
        measuredPace != null && measuredPace.isFinite && measuredPace > 0
        ? measuredPace
        : !confirmed &&
              distance != null &&
              distance > 0 &&
              seconds != null &&
              seconds > 0
        ? seconds * 1000000 / distance
        : null;
    final hr = confirmed ? report?.averageHeartRate : photo?.heartRate;
    final watchDistance = photo?.isWatchMeasurement == true
        ? photo?.distanceMeters
        : null;
    final distanceDifference = watchDistance == null || distance == null
        ? null
        : (watchDistance - distance).abs();
    final distanceMismatch =
        confirmed &&
        watchDistance != null &&
        watchDistance.isFinite &&
        watchDistance >= 200 &&
        distance != null &&
        distance.isFinite &&
        distance >= 0 &&
        distanceDifference != null &&
        distanceDifference >= 200 &&
        distanceDifference >= watchDistance * .5;
    final showDistanceComparison =
        confirmed &&
        watchDistance != null &&
        watchDistance.isFinite &&
        watchDistance > 0 &&
        distance != null &&
        distance.isFinite &&
        distance >= 0 &&
        distanceDifference != null;
    return RunCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            title,
            style: const TextStyle(fontSize: 18, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 6),
          Text(
            confirmed
                ? RunReportStrings.confirmedSummary
                : RunReportStrings.watchSummary,
            style: const TextStyle(color: HomeColors.secondary, fontSize: 12),
          ),
          const SizedBox(height: 20),
          Row(
            children: [
              Expanded(
                child: RunMetric(
                  distance == null || !distance.isFinite || distance < 0
                      ? '—'
                      : (distance / 1000).toStringAsFixed(2),
                  AppStrings.runDistanceKm,
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: RunMetric(
                  seconds == null ? '—' : runTime(seconds),
                  RunReportStrings.activeTime,
                ),
              ),
            ],
          ),
          const SizedBox(height: 20),
          Row(
            children: [
              Expanded(child: RunMetric(runPace(pace), AppStrings.averagePace)),
              const SizedBox(width: 12),
              Expanded(
                child: RunMetric(
                  hr != null && hr.isFinite && hr > 0
                      ? hr.round().toString()
                      : '—',
                  RunReportStrings.averageHeartRate,
                ),
              ),
            ],
          ),
          if (showDistanceComparison) ...[
            const SizedBox(height: 16),
            Text(
              RunReportStrings.distanceComparison(
                (watchDistance / 1000).toStringAsFixed(2),
                (distance / 1000).toStringAsFixed(2),
                (distanceDifference / watchDistance * 100).toStringAsFixed(1),
              ),
              key: const Key('run-distance-comparison'),
              style: const TextStyle(
                color: HomeColors.secondary,
                fontSize: 13,
                height: 1.5,
              ),
            ),
          ],
          if (distanceMismatch) ...[
            const SizedBox(height: 16),
            Text(
              RunReportStrings.distanceMismatch(
                (watchDistance / 1000).toStringAsFixed(2),
                (distance / 1000).toStringAsFixed(2),
              ),
              key: const Key('run-distance-mismatch'),
              style: TextStyle(
                color: Theme.of(context).colorScheme.error,
                fontSize: 13,
                height: 1.5,
              ),
            ),
          ],
        ],
      ),
    );
  }
}

/// 이번 러닝으로 새로 받은 뱃지.
///
/// 받은 것도 없고 확인 중도 아니면 아무것도 그리지 않는다. 빈 카드는 무언가
/// 빠진 것처럼 보인다.
class RunNewBadgeCard extends StatelessWidget {
  const RunNewBadgeCard({
    super.key,
    this.newBadges = const [],
    this.badgesLoading = false,
    this.badgesFailed = false,
    this.onRetryBadges,
  });
  final List<Map<String, dynamic>> newBadges;
  final bool badgesLoading;
  final bool badgesFailed;
  final VoidCallback? onRetryBadges;
  @override
  Widget build(BuildContext context) {
    if (!badgesLoading && !badgesFailed && newBadges.isEmpty) {
      return const SizedBox.shrink();
    }
    return RunCard(
      color: HomeColors.lavender,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          if (badgesLoading) ...[
            const Row(
              children: [
                SizedBox.square(
                  dimension: 18,
                  child: CircularProgressIndicator(strokeWidth: 2),
                ),
                SizedBox(width: 10),
                Expanded(child: Text(RunReportStrings.newBadgesChecking)),
              ],
            ),
          ] else if (badgesFailed) ...[
            Row(
              children: [
                const Expanded(child: Text(RunReportStrings.newBadgesFailed)),
                TextButton(
                  key: const Key('retry-new-badges'),
                  onPressed: onRetryBadges,
                  child: const Text(RunReportStrings.retry),
                ),
              ],
            ),
          ] else ...[
            const Text(
              RunReportStrings.newBadgesTitle,
              style: TextStyle(fontWeight: FontWeight.w700),
            ),
            const SizedBox(height: 10),
            for (final badge in newBadges)
              Padding(
                padding: const EdgeInsets.only(bottom: 8),
                child: Row(
                  key: ValueKey('new-badge-${badge['badge_code']}'),
                  children: [
                    BadgeImage(
                      badgeCode: badge['badge_code'] as String?,
                      semanticLabel: badge['name'] as String?,
                      size: 52,
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Text(
                        badge['name'] as String? ?? '',
                        style: const TextStyle(fontWeight: FontWeight.w600),
                      ),
                    ),
                  ],
                ),
              ),
          ],
        ],
      ),
    );
  }
}
