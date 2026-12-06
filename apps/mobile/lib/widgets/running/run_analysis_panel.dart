import 'dart:async';

import 'package:flutter/material.dart';

import '../../controllers/running_controller.dart';
import '../../l10n/app_strings.dart';
import '../../l10n/run_report_strings.dart';
import '../../models/running_session.dart';
import '../../theme/home_theme.dart';
import 'run_ai_comment_card.dart';
import 'run_analysis_content.dart';
import 'run_components.dart';
import 'rpe_card.dart';

class RunAnalysisPanel extends StatefulWidget {
  const RunAnalysisPanel({
    super.key,
    required this.controller,
    this.allowRpeInput = true,
  });
  final RunningController controller;
  final bool allowRpeInput;
  @override
  State<RunAnalysisPanel> createState() => _RunAnalysisPanelState();
}

class _RunAnalysisPanelState extends State<RunAnalysisPanel> {
  Timer? _delay;
  bool _delayed = false;
  bool get _waiting => [
    RunDelivery.local,
    RunDelivery.uploading,
    RunDelivery.processing,
  ].contains(widget.controller.delivery);
  void _updateTimer() {
    if (_waiting) {
      _delay ??= Timer(const Duration(seconds: 30), () {
        if (mounted) setState(() => _delayed = true);
      });
    } else {
      _delay?.cancel();
      _delay = null;
      _delayed = false;
    }
  }

  @override
  void initState() {
    super.initState();
    _updateTimer();
  }

  @override
  void didUpdateWidget(covariant RunAnalysisPanel oldWidget) {
    super.didUpdateWidget(oldWidget);
    _updateTimer();
  }

  @override
  void dispose() {
    _delay?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final controller = widget.controller;
    final report = controller.report;
    final available = report?.status == RunDelivery.ready;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (!available || controller.delivery != RunDelivery.ready)
          RunCard(
            color: HomeColors.lavender,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  _delayed
                      ? RunReportStrings.delayed
                      : switch (controller.delivery) {
                          RunDelivery.local => AppStrings.recordLocal,
                          RunDelivery.unavailable =>
                            AppStrings.analysisUnavailable,
                          RunDelivery.uploading =>
                            available
                                ? RunReportStrings.checking
                                : AppStrings.uploadingRaw,
                          RunDelivery.processing =>
                            AppStrings.analysisProcessing,
                          RunDelivery.ready => AppStrings.analysisReady,
                          RunDelivery.failed => AppStrings.analysisFailed,
                        },
                  style: const TextStyle(
                    fontWeight: FontWeight.w700,
                    fontSize: 16,
                  ),
                ),
                const SizedBox(height: 8),
                Text(
                  available
                      ? RunReportStrings.retained
                      : _delayed
                      ? RunReportStrings.delayedHint
                      : controller.delivery == RunDelivery.unavailable
                      ? AppStrings.analysisUnavailableHint
                      : AppStrings.recordPreservedHint,
                  style: const TextStyle(
                    color: HomeColors.secondary,
                    height: 1.5,
                    fontSize: 13,
                  ),
                ),
                if (_waiting && !available)
                  const Padding(
                    padding: EdgeInsets.only(top: 18),
                    child: ExcludeSemantics(
                      child: Column(
                        children: [
                          _SkeletonLine(width: .8),
                          SizedBox(height: 10),
                          _SkeletonLine(width: 1),
                          SizedBox(height: 10),
                          _SkeletonLine(width: .6),
                        ],
                      ),
                    ),
                  ),
                if (controller.delivery == RunDelivery.failed)
                  TextButton(
                    onPressed: controller.sync,
                    child: const Text(AppStrings.checkAgain),
                  ),
              ],
            ),
          ),
        if (available) ...[
          if (controller.delivery != RunDelivery.ready)
            const SizedBox(height: 14),
          RunAnalysisContent(report: report!),
          RunAiCommentCard(
            comment: controller.aiComment,
            loading: controller.aiCommentLoading,
            failed: controller.aiCommentFailed,
            pollExhausted: controller.aiCommentPollExhausted,
            onRetry: controller.retryAiComment,
          ),
          if (widget.allowRpeInput &&
              !controller.viewingHistory &&
              report.rpeAsked &&
              controller.rpe == null) ...[
            const Text(RunReportStrings.rpeUpdateHint),
            TextButton(
              onPressed: () => showRunRpeSheet(context, controller),
              child: const Text(RunReportStrings.rpeAgain),
            ),
          ],
        ],
      ],
    );
  }
}

class _SkeletonLine extends StatelessWidget {
  const _SkeletonLine({required this.width});
  final double width;
  @override
  Widget build(BuildContext context) => Align(
    alignment: Alignment.centerLeft,
    child: FractionallySizedBox(
      widthFactor: width,
      child: Container(
        height: 12,
        decoration: BoxDecoration(
          color: HomeColors.primary.withValues(alpha: .10),
          borderRadius: BorderRadius.circular(6),
        ),
      ),
    ),
  );
}
