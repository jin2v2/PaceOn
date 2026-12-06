import 'dart:async';

import 'package:flutter/material.dart';

import '../controllers/running_controller.dart';
import '../l10n/app_strings.dart';
import '../models/running_session.dart';
import '../theme/home_theme.dart';
import '../widgets/toki_animation.dart';
import 'run_photo_editor.dart';
import 'sensor_consent_dialog.dart';
import 'running/running_goal_sheet.dart';
import 'running/run_completion_screen.dart';
import 'running/run_history_detail_screen.dart';
import 'running/test_completion_screen.dart';
import 'running/running_history_sheet.dart';
import '../l10n/run_report_strings.dart';
import '../l10n/test_run_strings.dart';
import '../services/initial_test_progress.dart';
import '../widgets/running/run_components.dart';
import '../widgets/running/current_pace_metric.dart';
import '../widgets/running/audio_interval_card.dart';
import '../widgets/running/metronome_card.dart';
import '../services/running_metronome_settings.dart';
export 'running/running_history_sheet.dart';
export '../widgets/running/run_components.dart';

class RunningTab extends StatelessWidget {
  static bool _dialogOpen = false;
  const RunningTab({
    super.key,
    required this.controller,
    this.onBack,
    this.onHome,
  });
  final RunningController controller;
  final VoidCallback? onBack;
  final VoidCallback? onHome;
  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: controller,
    builder: (context, _) => controller.ended
        ? controller.viewingHistory
              ? RunHistoryDetailScreen(controller: controller, onBack: onBack)
              // 테스트는 측정이라 완료 화면을 공유하지 않는다.
              : switch (controller.goal.test) {
                  final test? => TestCompletionScreen(
                    controller: controller,
                    test: test,
                    onBack: onBack,
                    onHome: onHome,
                  ),
                  null => RunCompletionScreen(
                    controller: controller,
                    onBack: onBack,
                  ),
                }
        : PopScope(
            canPop: !controller.active,
            onPopInvokedWithResult: (didPop, _) {
              if (!didPop && controller.active) _leave(context);
            },
            child: Material(
              color: HomeColors.background,
              child: Column(
                children: [
                  Padding(
                    padding: const EdgeInsets.fromLTRB(22, 12, 14, 4),
                    child: Row(
                      children: [
                        if (onBack != null && !controller.active)
                          BackButton(onPressed: onBack),
                        Expanded(
                          child: Text(
                            controller.active
                                ? AppStrings.liveRunning
                                : AppStrings.running,
                            style: const TextStyle(
                              fontWeight: FontWeight.w700,
                              fontSize: 24,
                            ),
                          ),
                        ),
                        if (controller.phase == RunPhase.running ||
                            controller.phase == RunPhase.paused)
                          IconButton(
                            key: const Key('metronome-quick-toggle'),
                            tooltip: controller.metronome.enabled
                                ? AppStrings.metronomeDisable
                                : AppStrings.metronomeEnable,
                            onPressed: controller.savingMetronome
                                ? null
                                : () => controller.setMetronome(
                                    RunningMetronomeConfig(
                                      enabled: !controller.metronome.enabled,
                                      bpm: controller.metronome.bpm,
                                    ),
                                  ),
                            icon: Icon(
                              controller.metronome.enabled
                                  ? Icons.music_note_rounded
                                  : Icons.music_off_rounded,
                              color: HomeColors.primary,
                            ),
                          ),
                        if (controller.active)
                          Tooltip(
                            message: controller.connected
                                ? AppStrings.watchConnectedBadge
                                : AppStrings.watchDisconnectedBadge,
                            child: Icon(
                              controller.connected
                                  ? Icons.watch_outlined
                                  : Icons.watch_off_outlined,
                              key: Key(
                                controller.connected
                                    ? 'running-watch-connected'
                                    : 'running-watch-disconnected',
                              ),
                              color: controller.connected
                                  ? HomeColors.primary
                                  : Theme.of(context).colorScheme.error,
                            ),
                          ),
                      ],
                    ),
                  ),
                  Expanded(
                    child: ScrollConfiguration(
                      behavior: const RunScrollBehavior(),
                      child: SingleChildScrollView(
                        key: ValueKey(
                          '${controller.sessionId}-${controller.ended
                              ? 'ended'
                              : controller.active
                              ? 'active'
                              : 'ready'}',
                        ),
                        padding: const EdgeInsets.fromLTRB(22, 14, 22, 20),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.stretch,
                          children: controller.active
                              ? _active(context)
                              : _ready(context),
                        ),
                      ),
                    ),
                  ),
                  Padding(
                    padding: const EdgeInsets.fromLTRB(22, 8, 22, 16),
                    child: controller.active
                        ? _controls(context)
                        : RunButton(
                            label: controller.checking
                                ? AppStrings.checkingWatch
                                : controller.consent
                                ? AppStrings.startWithWatch
                                : AppStrings.consentAndPrepare,
                            icon: Icons.play_arrow_rounded,
                            onPressed:
                                !controller.checking &&
                                    !controller.savingGoal &&
                                    !controller.savingAudioSettings &&
                                    !controller.savingConsent
                                ? () => _start(context)
                                : null,
                          ),
                  ),
                ],
              ),
            ),
          ),
  );

  Future<void> _start(BuildContext context) async {
    if (controller.enforcePrescribedGoals &&
        controller.goal.test == null &&
        controller.goal.prescriptionId == null) {
      final saved = await showRunningGoal(context, controller);
      if (!context.mounted || saved != true) return;
    }
    if (!controller.consent) {
      final agreed = await SensorConsentDialog.show(context, controller);
      if (agreed != true) return;
    }
    if (!context.mounted) return;
    await controller.start();
  }

  List<Widget> _ready(BuildContext context) {
    final goal = controller.goal;
    return [
      if (controller.message != null) ...[
        KeyedSubtree(
          key: const Key('run-ready-message'),
          child: runNotice(controller.message!),
        ),
        const SizedBox(height: 12),
      ],
      Wrap(
        alignment: WrapAlignment.spaceBetween,
        crossAxisAlignment: WrapCrossAlignment.center,
        spacing: 12,
        children: [
          const RunBadge(AppStrings.todayRunBadge),
          TextButton(
            onPressed: () => showRunningGoal(context, controller),
            child: Text(
              // 테스트에서는 시트가 안내만 보여준다. 바꿀 수 없는 것을
              // "변경"이라 부르지 않는다.
              goal.test == null
                  ? AppStrings.changeGoal
                  : AppStrings.viewTestGuide,
            ),
          ),
        ],
      ),
      const SizedBox(height: 18),
      Text(
        goal.test == null
            ? AppStrings.runAtOwnRhythm
            // 재테스트는 초기 시퀀스에 없어 remainingCount 가 0이 된다.
            : goal.test!.isInitial
            ? AppStrings.remainingTests(goal.test!.remainingCount)
            : AppStrings.monthlyRetestNotice,
        style: const TextStyle(color: HomeColors.secondary, fontSize: 16),
      ),
      const SizedBox(height: 10),
      Text(
        goal.isFree
            ? AppStrings.freeRunTitle
            : goal.test?.label ?? AppStrings.durationInvitation(goal.minutes),
        style: const TextStyle(
          fontSize: 36,
          height: 1.22,
          fontWeight: FontWeight.w700,
          letterSpacing: -1.1,
        ),
      ),
      const SizedBox(height: 18),
      Row(
        crossAxisAlignment: CrossAxisAlignment.center,
        children: [
          Expanded(
            child: Text(
              goal.test == null
                  ? AppStrings.preRunEncouragement
                  : AppStrings.preTestEncouragement,
              style: const TextStyle(color: HomeColors.secondary, height: 1.65),
            ),
          ),
          const TokiAnimation(isMoving: false, size: 110),
        ],
      ),
      const SizedBox(height: 20),
      if (!goal.isFree)
        const Padding(
          padding: EdgeInsets.only(bottom: 12),
          child: Text(
            AppStrings.timedRunDescription,
            style: TextStyle(color: HomeColors.secondary),
          ),
        ),
      RunCard(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                const Icon(Icons.flag_outlined, color: HomeColors.primary),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    goal.test != null
                        ? AppStrings.currentTestGuide
                        : goal.prescriptionId != null
                        ? AppStrings.todayRunGoal
                        : AppStrings.selectedRunPlan,
                    style: const TextStyle(
                      fontWeight: FontWeight.w700,
                      fontSize: 16,
                    ),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 18),
            if (goal.isFree)
              const Text(AppStrings.freeRunDescription)
            else if (goal.test != null)
              Text(
                goal.test!.guide,
                style: const TextStyle(
                  height: 1.6,
                  color: HomeColors.secondary,
                ),
              )
            else
              Row(
                children: [
                  Expanded(
                    child: RunMetric(
                      goal.distanceKm?.toStringAsFixed(1) ??
                          AppStrings.intensityLabel(goal.zone),
                      goal.distanceKm != null
                          ? AppStrings.targetDistanceKm
                          : AppStrings.selectedIntensity,
                    ),
                  ),
                  Expanded(
                    child: RunMetric(
                      goal.paceSeconds == null
                          ? AppStrings.freeRun
                          : runPace(goal.paceSeconds! * 1000),
                      goal.paceSeconds == null
                          ? AppStrings.ownPace
                          : AppStrings.targetPace,
                    ),
                  ),
                ],
              ),
            if (!goal.isFree &&
                goal.prescriptionId == null &&
                goal.test == null)
              const Padding(
                padding: EdgeInsets.only(top: 16),
                child: Text(
                  AppStrings.localGoalExplanation,
                  style: TextStyle(color: HomeColors.secondary, height: 1.5),
                ),
              ),
            for (final s in goal.segments)
              ListTile(
                contentPadding: EdgeInsets.zero,
                title: Text(AppStrings.segmentLabel(s.label)),
                trailing: Text(
                  '${runTime(s.seconds)} · ${runPace(s.paceSeconds == null ? null : s.paceSeconds! * 1000)}',
                ),
              ),
          ],
        ),
      ),
      const SizedBox(height: 12),
      AudioIntervalCard(controller: controller),
      const SizedBox(height: 12),
      MetronomeCard(controller: controller),
      const SizedBox(height: 12),
      if (!controller.goal.isFree)
        RunCard(
          color: HomeColors.lavender,
          child: Row(
            children: [
              Icon(
                controller.connected
                    ? Icons.watch_rounded
                    : Icons.watch_off_outlined,
                color: HomeColors.primary,
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      controller.connected
                          ? AppStrings.watchConnected
                          : AppStrings.watchConnectRequired,
                      style: const TextStyle(fontWeight: FontWeight.w700),
                    ),
                    const SizedBox(height: 4),
                    const Text(
                      AppStrings.openWatchApp,
                      style: TextStyle(
                        fontSize: 12,
                        color: HomeColors.secondary,
                      ),
                    ),
                  ],
                ),
              ),
              IconButton(
                tooltip: AppStrings.refreshWatchConnection,
                onPressed: controller.checking ? null : controller.checkWatch,
                icon: const Icon(Icons.refresh),
              ),
            ],
          ),
        ),
      const SizedBox(height: 8),
      ListTile(
        contentPadding: EdgeInsets.zero,
        leading: Icon(
          controller.consent
              ? Icons.verified_user_outlined
              : Icons.privacy_tip_outlined,
          color: HomeColors.primary,
        ),
        onTap: () => SensorConsentDialog.show(context, controller),
        title: Text(
          controller.consent
              ? AppStrings.consentAccepted
              : AppStrings.consentRequired,
          style: TextStyle(fontSize: 13),
        ),
        subtitle: const Text(
          AppStrings.consentManage,
          style: TextStyle(fontSize: 11, height: 1.5),
        ),
      ),
      if (controller.history.any((d) => d['phase'] == 'ended'))
        TextButton.icon(
          onPressed: () => showRunningHistory(context, controller),
          icon: const Icon(Icons.history),
          label: const Text(AppStrings.openSavedRuns),
        ),
    ];
  }

  List<Widget> _active(BuildContext context) {
    final metrics = controller.metrics;
    if ([
      RunPhase.preparing,
      RunPhase.cancelling,
      RunPhase.starting,
    ].contains(controller.phase)) {
      final counting = controller.phase == RunPhase.starting;
      return [
        const SizedBox(height: 32),
        if (!counting)
          const Center(
            child: Padding(
              padding: EdgeInsets.all(24),
              child: CircularProgressIndicator(),
            ),
          ),
        Center(
          child: Text(
            counting
                ? controller.countdown?.toString() ?? AppStrings.go
                : controller.phase == RunPhase.cancelling
                ? AppStrings.cancellingPreparation
                : AppStrings.preparingWatch,
            key: const Key('run-countdown'),
            textAlign: TextAlign.center,
            style: counting
                ? homeNumber(controller.countdown == null ? 64 : 120)
                : const TextStyle(fontSize: 26, fontWeight: FontWeight.w700),
          ),
        ),
        const SizedBox(height: 24),
        Center(
          child: Text(
            counting
                ? AppStrings.countdownReady
                : AppStrings.preparingWatchDetail,
            textAlign: TextAlign.center,
          ),
        ),
        const SizedBox(height: 28),
        const Center(child: TokiAnimation(isMoving: false, size: 150)),
        if (controller.message != null) runNotice(controller.message!),
      ];
    }
    final progress = (controller.seconds / (controller.goal.minutes * 60))
        .clamp(0.0, 1.0);
    return [
      Row(
        children: [
          RunBadge(
            controller.phase == RunPhase.paused
                ? AppStrings.pausedBadge
                : controller.pending
                ? AppStrings.syncingBadge
                : AppStrings.liveBadge,
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Text(
              controller.goal.title,
              textAlign: TextAlign.end,
              style: const TextStyle(color: HomeColors.secondary, fontSize: 12),
            ),
          ),
        ],
      ),
      const SizedBox(height: 26),
      if (controller.phase == RunPhase.ending) ...[
        RunButton(
          label: AppStrings.photoWhileWaiting,
          icon: Icons.add_a_photo_outlined,
          onPressed: () => RunPhotoEditor.open(context, controller),
        ),
        const SizedBox(height: 18),
      ],
      const Center(
        child: Text(
          AppStrings.runDistance,
          style: TextStyle(color: HomeColors.secondary),
        ),
      ),
      Center(
        child: Text(
          (controller.distance / 1000).toStringAsFixed(2),
          style: homeNumber(104),
        ),
      ),
      const Center(
        child: Text(
          'km',
          style: TextStyle(color: HomeColors.secondary, fontSize: 18),
        ),
      ),
      const SizedBox(height: 26),
      RunCard(
        child: Row(
          children: [
            Expanded(
              child: RunMetric(
                runTime(controller.seconds),
                AppStrings.runDuration,
              ),
            ),
            const SizedBox(width: 14),
            Expanded(child: CurrentPaceMetric(metrics: metrics)),
          ],
        ),
      ),
      const SizedBox(height: 12),
      Row(
        children: [
          Expanded(
            child: RunCard(
              child: RunMetric(
                metrics?.heartRateBpm?.round().toString() ?? '—',
                AppStrings.heartRateBpm,
                icon: Icons.favorite_outline,
              ),
            ),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: RunCard(
              child: RunMetric(
                metrics?.stepsPerMinute?.toString() ?? '—',
                AppStrings.cadenceSpm,
                icon: Icons.graphic_eq,
              ),
            ),
          ),
        ],
      ),
      const SizedBox(height: 16),
      if (!controller.goal.isFree)
        RunCard(
          color: HomeColors.lavender,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  const Expanded(
                    child: Text(
                      AppStrings.runProgressTitle,
                      style: TextStyle(fontWeight: FontWeight.w700),
                    ),
                  ),
                  TokiAnimation(
                    isMoving:
                        controller.phase == RunPhase.running &&
                        (metrics?.isMoving ?? false),
                    size: 66,
                  ),
                ],
              ),
              const SizedBox(height: 8),
              LinearProgressIndicator(
                value: progress,
                borderRadius: BorderRadius.circular(8),
                minHeight: 6,
              ),
              const SizedBox(height: 10),
              Text(
                AppStrings.progress(
                  controller.goal.minutes,
                  runTime(controller.seconds),
                ),
                style: const TextStyle(
                  color: HomeColors.secondary,
                  fontSize: 12,
                ),
              ),
            ],
          ),
        ),
      if (controller.goal.segments.isNotEmpty) _segment(controller),
      if (controller.stale) runNotice(AppStrings.metricsStale),
      if (controller.message != null) runNotice(controller.message!),
      const SizedBox(height: 16),
      MetronomeCard(controller: controller),
    ];
  }

  Widget _segment(RunningController controller) {
    var remaining = controller.seconds;
    for (final s in controller.goal.segments) {
      if (remaining < s.seconds) {
        return runNotice(
          AppStrings.segmentTarget(
            s.label,
            runPace(s.paceSeconds == null ? null : s.paceSeconds! * 1000),
          ),
        );
      }
      remaining -= s.seconds;
    }
    return runNotice(AppStrings.segmentsCompleted);
  }

  Widget _controls(BuildContext context) {
    if ([
      RunPhase.preparing,
      RunPhase.starting,
      RunPhase.cancelling,
    ].contains(controller.phase)) {
      return RunButton(
        label: AppStrings.cancelPreparation,
        secondary: true,
        onPressed:
            controller.phase == RunPhase.cancelling &&
                controller.message == AppStrings.cancellingPreparation
            ? null
            : controller.cancelPreparation,
      );
    }
    if (controller.pending) {
      return Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          RunButton(
            label: controller.phase == RunPhase.ending
                ? AppStrings.waitingForFinal
                : AppStrings.waitingForWatch,
            onPressed: null,
          ),
          if (controller.message != null)
            TextButton(
              onPressed: () => _finish(context),
              child: const Text(AppStrings.retryEnd),
            ),
        ],
      );
    }
    if (controller.phase == RunPhase.paused) {
      final test = controller.goal.test;
      return Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          if (test != null)
            Padding(
              padding: const EdgeInsets.only(bottom: 12),
              child: Text(
                TestRunStrings.pausedHint(test),
                key: const Key('test-paused-hint'),
                textAlign: TextAlign.center,
                style: const TextStyle(color: HomeColors.secondary),
              ),
            ),
          Row(
            children: [
              Expanded(
                child: RunButton(
                  label: AppStrings.resumeRun,
                  icon: Icons.play_arrow_rounded,
                  onPressed: controller.resume,
                ),
              ),
              const SizedBox(width: 10),
              Expanded(
                child: RunButton(
                  label: AppStrings.end,
                  icon: Icons.stop_rounded,
                  secondary: true,
                  onPressed: () => _finish(context),
                ),
              ),
            ],
          ),
        ],
      );
    }
    return RunButton(
      label: AppStrings.pause,
      icon: Icons.pause_rounded,
      onPressed: controller.pause,
    );
  }

  Future<void> _finish(BuildContext context) async {
    if (_dialogOpen) return;
    _dialogOpen = true;
    try {
      // 테스트 도중이고 목표 시간을 아직 못 채웠다면 여기가 되돌릴 수 있는
      // 마지막 지점이다. 사진 이야기 대신 무엇을 잃는지 알려야 한다.
      final test = controller.goal.test;
      final shortOfTarget =
          test != null && controller.seconds < initialTestMinutes(test) * 60;
      final yes = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: Text(
            shortOfTarget
                ? TestRunStrings.finishQuestion
                : AppStrings.finishRunQuestion,
          ),
          content: Text(
            shortOfTarget
                ? TestRunStrings.finishWarning(initialTestMinutes(test))
                : AppStrings.finishRunDescription,
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text(AppStrings.cancel),
            ),
            FilledButton(
              key: const Key('confirm-finish-run'),
              onPressed: () => Navigator.pop(ctx, true),
              child: Text(
                shortOfTarget
                    ? TestRunStrings.finishAnyway
                    : RunReportStrings.saveAndEnd,
              ),
            ),
          ],
        ),
      );
      if (yes == true) unawaited(controller.finish());
    } finally {
      _dialogOpen = false;
    }
  }

  Future<void> _leave(BuildContext context) async {
    if (_dialogOpen) return;
    _dialogOpen = true;
    try {
      await showDialog<void>(
        context: context,
        builder: (dialogContext) => ListenableBuilder(
          listenable: controller,
          builder: (_, _) {
            final preparing = [
              RunPhase.preparing,
              RunPhase.starting,
            ].contains(controller.phase);
            return AlertDialog(
              title: Text(
                preparing
                    ? AppStrings.cancelPreparationQuestion
                    : AppStrings.runInProgress,
              ),
              content: Text(
                preparing
                    ? AppStrings.cancelPreparationDescription
                    : AppStrings.leaveRunDescription,
              ),
              actions: [
                TextButton(
                  onPressed: () => Navigator.pop(dialogContext),
                  child: const Text(AppStrings.close),
                ),
                if (preparing)
                  FilledButton(
                    onPressed: () {
                      Navigator.pop(dialogContext);
                      unawaited(controller.cancelPreparation());
                    },
                    child: const Text(AppStrings.cancelPreparation),
                  ),
              ],
            );
          },
        ),
      );
    } finally {
      _dialogOpen = false;
    }
  }
}
