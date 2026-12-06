import 'package:flutter/material.dart';

import '../../controllers/running_controller.dart';
import '../../l10n/app_strings.dart';
import '../../l10n/run_report_strings.dart';
import '../../models/running_session.dart';
import '../../theme/home_theme.dart';
import '../../widgets/toki_animation.dart';
import '../../widgets/running/rpe_card.dart';
import '../../widgets/running/run_analysis_panel.dart';
import '../../widgets/running/run_components.dart';
import '../../widgets/running/run_report_charts.dart';
import '../../widgets/running/run_summary_card.dart';
import '../run_photo_editor.dart';

/// The immediate post-run flow owns the effort survey and completion action.
class RunCompletionScreen extends StatelessWidget {
  const RunCompletionScreen({super.key, required this.controller, this.onBack});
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
                    AppStrings.runEnded,
                    style: TextStyle(fontWeight: FontWeight.w700, fontSize: 24),
                  ),
                ),
              ],
            ),
          ),
          Expanded(
            child: SingleChildScrollView(
              key: const Key('run-completion-scroll'),
              padding: const EdgeInsets.fromLTRB(22, 14, 22, 20),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  RunRpePrompt(
                    key: ValueKey('rpe-prompt-${controller.sessionId}'),
                    controller: controller,
                  ),
                  const Center(child: TokiAnimation(isMoving: false, size: 90)),
                  const SizedBox(height: 12),
                  const Text(
                    AppStrings.runCelebration,
                    textAlign: TextAlign.center,
                    style: TextStyle(fontSize: 28, fontWeight: FontWeight.w700),
                  ),
                  const SizedBox(height: 22),
                  RunSummaryCard(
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
                  if (controller.report?.status == RunDelivery.ready)
                    RunAnalysisPanel(
                      controller: controller,
                      allowRpeInput: false,
                    ),
                  if (controller.rpe != null)
                    runNotice(AppStrings.rpeSaved(controller.rpe!))
                  else
                    TextButton(
                      onPressed: () => showRunRpeSheet(context, controller),
                      child: const Text(RunReportStrings.rpeAgain),
                    ),
                  const SizedBox(height: 14),
                  const SizedBox(height: 10),
                  const Text(
                    AppStrings.postRunStepsHint,
                    textAlign: TextAlign.center,
                    style: TextStyle(
                      fontSize: 12,
                      height: 1.5,
                      color: HomeColors.secondary,
                    ),
                  ),
                ],
              ),
            ),
          ),
          Padding(
            padding: const EdgeInsets.fromLTRB(22, 8, 22, 16),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                if (controller.persistenceFailed && controller.message != null)
                  runNotice(controller.message!),
                RunButton(
                  key: const Key('create-run-photo'),
                  label: controller.photoSaved
                      ? AppStrings.anotherPhoto
                      : AppStrings.captureRunPhoto,
                  icon: Icons.add_a_photo_outlined,
                  onPressed: controller.preparingNextRun
                      ? null
                      : () => RunPhotoEditor.open(context, controller),
                ),
                const SizedBox(height: 10),
                RunButton(
                  key: const Key('complete-run'),
                  secondary: true,
                  label: controller.preparingNextRun
                      ? AppStrings.completingRun
                      : AppStrings.completeRun,
                  onPressed: controller.preparingNextRun
                      ? null
                      : () async {
                          final completed = await controller.newRun();
                          if (!completed) return;
                          if (context.mounted) {
                            ScaffoldMessenger.of(context).showSnackBar(
                              const SnackBar(
                                content: Text(AppStrings.runCompleted),
                              ),
                            );
                          }
                          onBack?.call();
                        },
                ),
              ],
            ),
          ),
        ],
      ),
    ),
  );
}
