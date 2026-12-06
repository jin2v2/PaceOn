import 'package:flutter/material.dart';

import '../../controllers/running_controller.dart';
import '../../l10n/app_strings.dart';
import '../../models/running_session.dart';
import '../../theme/home_theme.dart';
import '../../widgets/running/run_analysis_panel.dart';
import '../../widgets/running/run_components.dart';
import '../../widgets/running/run_report_charts.dart';
import '../../widgets/running/run_route_card.dart';
import '../../widgets/running/run_summary_card.dart';

/// Saved-result browsing; no survey, completion or preparation controls.
class RunHistoryDetailScreen extends StatelessWidget {
  const RunHistoryDetailScreen({
    super.key,
    required this.controller,
    this.onBack,
  });
  final RunningController controller;
  final VoidCallback? onBack;

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: controller,
    builder: (context, _) => Material(
      color: HomeColors.background,
      child: Column(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(22, 12, 14, 4),
            child: Row(
              children: [
                if (onBack != null) BackButton(onPressed: onBack),
                const Expanded(
                  child: Text(
                    '러닝 상세 기록',
                    style: TextStyle(fontSize: 24, fontWeight: FontWeight.w700),
                  ),
                ),
              ],
            ),
          ),
          Expanded(
            child: SingleChildScrollView(
              key: const Key('run-history-detail-scroll'),
              padding: const EdgeInsets.fromLTRB(22, 14, 22, 24),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  RunSummaryCard(
                    title: '러닝 기록 요약',
                    photo: controller.photo,
                    report: controller.report,
                  ),
                  const SizedBox(height: 14),
                  RunFlowCharts(
                    report: controller.report,
                    liveSplits: controller.liveSplits,
                  ),
                  RunNewBadgeCard(
                    newBadges: controller.newBadges,
                    badgesLoading: controller.newBadgesLoading,
                    badgesFailed: controller.newBadgesFailed,
                    onRetryBadges: controller.retryNewBadges,
                  ),
                  const SizedBox(height: 14),
                  RunAnalysisPanel(
                    controller: controller,
                    allowRpeInput: false,
                  ),
                  const SizedBox(height: 22),
                  RunRouteCard(
                    points: controller.photo?.route ?? const [],
                    status: controller.routeStatus,
                    onRefresh:
                        controller.loadingFinal ||
                            controller.routeStatus == RunRouteStatus.unsupported
                        ? null
                        : controller.loadFinal,
                  ),
                  if (controller.rpe != null) ...[
                    const SizedBox(height: 22),
                    runNotice(AppStrings.rpeSaved(controller.rpe!)),
                  ],
                ],
              ),
            ),
          ),
        ],
      ),
    ),
  );
}
