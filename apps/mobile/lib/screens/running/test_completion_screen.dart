import 'package:flutter/material.dart';

import '../../controllers/running_controller.dart';
import '../../l10n/app_strings.dart';
import '../../l10n/test_run_strings.dart';
import '../../models/home_data.dart';
import '../../models/running_session.dart';
import '../../services/initial_test_progress.dart';
import '../../services/test_run_outcome.dart';
import '../../theme/home_theme.dart';
import '../../widgets/running/rpe_card.dart';
import '../../widgets/running/run_ai_comment_card.dart';
import '../../widgets/running/run_components.dart';
import '../../widgets/running/run_report_charts.dart';
import '../../widgets/running/run_summary_card.dart';
import '../../widgets/toki_animation.dart';

/// 테스트 러닝이 끝난 뒤의 화면.
///
/// 일반 러닝 완료 화면과 분리한 이유는 테스트가 측정이기 때문이다. 저쪽은
/// 축하와 사진이 기본인데, 목표 시간을 못 채워 기록되지 않은 사용자에게는
/// 전부 어긋난다. 여기서 사용자가 알아야 할 것은 하나다 — 이 테스트가
/// 인정됐는가, 아니면 다시 뛰어야 하는가.
class TestCompletionScreen extends StatelessWidget {
  const TestCompletionScreen({
    super.key,
    required this.controller,
    required this.test,
    this.onBack,
    this.onHome,
  });

  final RunningController controller;
  final InitialTest test;
  final VoidCallback? onBack;
  final VoidCallback? onHome;

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: controller,
    builder: (context, _) {
      final outcome = testRunOutcome(
        test: test,
        activeSeconds: controller.seconds > 0 ? controller.seconds : null,
        serverState: controller.testStatus?.stepOf(test).state,
        reportFailed:
            controller.report?.status == RunDelivery.failed &&
            controller.report?.runId == controller.serverId &&
            controller.testStatus?.stepOf(test).runId == controller.serverId,
      );
      return Material(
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
                      TestRunStrings.header,
                      style: TextStyle(
                        fontWeight: FontWeight.w700,
                        fontSize: 24,
                      ),
                    ),
                  ),
                ],
              ),
            ),
            Expanded(
              child: SingleChildScrollView(
                key: const Key('test-completion-scroll'),
                padding: const EdgeInsets.fromLTRB(22, 14, 22, 20),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: _body(outcome),
                ),
              ),
            ),
            Padding(
              padding: const EdgeInsets.fromLTRB(22, 8, 22, 16),
              child: _actions(context, outcome),
            ),
          ],
        ),
      );
    },
  );

  List<Widget> _body(TestRunOutcome outcome) => [
    // 미달은 축하할 일이 아니다. 움직이지 않는 토키로 톤을 낮춘다.
    Center(
      child: TokiAnimation(isMoving: outcome == TestRunOutcome.valid, size: 96),
    ),
    const SizedBox(height: 16),
    _Verdict(outcome: outcome, test: test, controller: controller),
    const SizedBox(height: 16),
    RunSummaryCard(
      title: test.label,
      photo: controller.photo,
      report: controller.report,
    ),
    const SizedBox(height: 14),
    // 기록되지 않은 테스트에 해설과 체감 강도를 물을 이유가 없다.
    if (!outcome.needsRetry) ...[
      RunFlowCharts(
        report: controller.report,
        liveSplits: controller.liveSplits,
      ),
      RunAiCommentCard(
        comment: controller.aiComment,
        loading: controller.aiCommentLoading,
        failed: controller.aiCommentFailed,
        pollExhausted: controller.aiCommentPollExhausted,
        onRetry: controller.retryAiComment,
      ),
      if (controller.rpe == null)
        RunRpePrompt(
          key: ValueKey('test-rpe-${controller.sessionId}'),
          controller: controller,
        )
      else
        runNotice(AppStrings.rpeSaved(controller.rpe!)),
    ],
    const SizedBox(height: 6),
    const Text(
      TestRunStrings.resultHint,
      textAlign: TextAlign.center,
      style: TextStyle(fontSize: 12, height: 1.5, color: HomeColors.secondary),
    ),
  ];

  Widget _actions(BuildContext context, TestRunOutcome outcome) => Column(
    mainAxisSize: MainAxisSize.min,
    children: [
      if (controller.persistenceFailed && controller.message != null)
        runNotice(controller.message!),
      if (outcome == TestRunOutcome.awaiting)
        RunButton(
          key: const Key('test-refresh-status'),
          label: controller.testStatusLoading
              ? TestRunStrings.awaitingChecking
              : TestRunStrings.awaitingRetry,
          icon: Icons.refresh_rounded,
          onPressed: controller.testStatusLoading
              ? null
              : () => controller.refreshTestStatus(force: true),
        )
      else
        RunButton(
          key: const Key('test-completion-primary'),
          label: outcome.needsRetry
              ? TestRunStrings.retry
              : TestRunStrings.nextTest,
          icon: outcome.needsRetry ? Icons.refresh_rounded : Icons.flag_rounded,
          onPressed: controller.preparingNextRun
              ? null
              : () => _leave(context, goHome: false),
        ),
      const SizedBox(height: 10),
      TextButton(
        key: const Key('test-completion-home'),
        onPressed: controller.preparingNextRun
            ? null
            : () => _leave(context, goHome: true),
        child: const Text(TestRunStrings.goHome),
      ),
    ],
  );

  /// 먼저 세션을 안전하게 보관한 뒤, 기본 동작은 테스트 목록으로 돌아가고
  /// 보조 동작은 테스트 흐름까지 닫아 실제 홈으로 돌아간다.
  Future<void> _leave(BuildContext context, {required bool goHome}) async {
    if (!await controller.newRun()) return;
    if (!context.mounted) return;
    (goHome ? onHome ?? onBack : onBack)?.call();
  }
}

class _Verdict extends StatelessWidget {
  const _Verdict({
    required this.outcome,
    required this.test,
    required this.controller,
  });

  final TestRunOutcome outcome;
  final InitialTest test;
  final RunningController controller;

  @override
  Widget build(BuildContext context) {
    final target = initialTestMinutes(test) * 60;
    final recorded = controller.testStatus?.completedCount;
    final total = InitialTest.initialSequence.length;
    final (title, body) = switch (outcome) {
      TestRunOutcome.valid => (
        TestRunStrings.validTitle,
        recorded != null && recorded >= total
            ? TestRunStrings.validBodyLast
            : TestRunStrings.validBody(recorded ?? 0, total),
      ),
      TestRunOutcome.awaiting => (
        TestRunStrings.awaitingTitle,
        TestRunStrings.awaitingBody,
      ),
      TestRunOutcome.tooShort => (
        TestRunStrings.shortTitle,
        TestRunStrings.shortBody(initialTestMinutes(test)),
      ),
      TestRunOutcome.invalid => (
        TestRunStrings.invalidTitle,
        TestRunStrings.invalidBody(test),
      ),
      TestRunOutcome.analysisFailed => (
        TestRunStrings.analysisFailedTitle,
        TestRunStrings.analysisFailedBody,
      ),
    };
    return RunCard(
      key: Key('test-verdict-${outcome.name}'),
      color: outcome.needsRetry ? Colors.white : HomeColors.lavender,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(
                switch (outcome) {
                  TestRunOutcome.valid => Icons.check_circle_rounded,
                  TestRunOutcome.awaiting => Icons.hourglass_top_rounded,
                  _ => Icons.replay_circle_filled_rounded,
                },
                color: outcome.needsRetry
                    ? Theme.of(context).colorScheme.error
                    : HomeColors.primary,
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Text(
                  title,
                  style: const TextStyle(
                    fontSize: 20,
                    fontWeight: FontWeight.w700,
                    height: 1.4,
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 12),
          Text(body, style: const TextStyle(height: 1.7)),
          // 미달일 때만 숫자를 보여준다. 얼마나 모자랐는지가 다시 뛸 판단 재료다.
          if (outcome == TestRunOutcome.tooShort) ...[
            const SizedBox(height: 12),
            Text(
              TestRunStrings.shortMeasured(
                runTime(target),
                runTime(controller.seconds),
              ),
              style: const TextStyle(
                fontWeight: FontWeight.w700,
                color: HomeColors.secondary,
              ),
            ),
          ],
          if (outcome == TestRunOutcome.awaiting &&
              controller.testStatusFailed) ...[
            const SizedBox(height: 12),
            const Text(
              AppStrings.analysisUnavailableHint,
              style: TextStyle(
                fontSize: 13,
                height: 1.5,
                color: HomeColors.secondary,
              ),
            ),
          ],
        ],
      ),
    );
  }
}
