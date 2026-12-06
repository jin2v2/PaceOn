import 'dart:async';

import 'package:flutter/material.dart';

import '../../controllers/running_controller.dart';
import '../../l10n/app_strings.dart';
import '../../models/running_session.dart';
import '../../theme/home_theme.dart';
import '../../widgets/running/run_components.dart';

class PrescriptionDetailScreen extends StatefulWidget {
  const PrescriptionDetailScreen({
    super.key,
    required this.controller,
    this.onBack,
  });

  final RunningController controller;
  final VoidCallback? onBack;

  @override
  State<PrescriptionDetailScreen> createState() =>
      _PrescriptionDetailScreenState();
}

class _PrescriptionDetailScreenState extends State<PrescriptionDetailScreen> {
  bool _loading = true;
  bool _failed = false;

  @override
  void initState() {
    super.initState();
    unawaited(_load());
  }

  Future<void> _load() async {
    if (mounted) {
      setState(() {
        _loading = true;
        _failed = false;
      });
    }
    final loaded = await widget.controller.loadPrescriptionDetails();
    if (!mounted) return;
    setState(() {
      _loading = false;
      _failed = !loaded;
    });
  }

  void _prepare() => Navigator.of(context).pop(true);

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: widget.controller,
    builder: (context, _) {
      final goal = widget.controller.goal;
      return Scaffold(
        backgroundColor: HomeColors.background,
        appBar: AppBar(
          backgroundColor: HomeColors.background,
          surfaceTintColor: Colors.transparent,
          leading: BackButton(
            onPressed: widget.onBack ?? () => Navigator.of(context).pop(false),
          ),
          title: const Text(
            AppStrings.prescriptionDetails,
            style: TextStyle(fontWeight: FontWeight.w700),
          ),
        ),
        body: SafeArea(
          top: false,
          child: Column(
            children: [
              if (_loading) const LinearProgressIndicator(minHeight: 2),
              Expanded(
                child: ScrollConfiguration(
                  behavior: const RunScrollBehavior(),
                  child: ListView(
                    key: const Key('prescription-detail-scroll'),
                    padding: const EdgeInsets.fromLTRB(22, 16, 22, 24),
                    children: [
                      const RunBadge(AppStrings.prescribedRunTitle),
                      const SizedBox(height: 18),
                      const Text(
                        AppStrings.prescriptionReady,
                        style: TextStyle(
                          fontSize: 30,
                          height: 1.25,
                          fontWeight: FontWeight.w700,
                          letterSpacing: -.7,
                        ),
                      ),
                      const SizedBox(height: 10),
                      const Text(
                        AppStrings.prescriptionReadyDescription,
                        style: TextStyle(
                          color: HomeColors.secondary,
                          height: 1.6,
                        ),
                      ),
                      const SizedBox(height: 22),
                      _SummaryCard(goal: goal),
                      if (_failed) ...[
                        const SizedBox(height: 12),
                        RunCard(
                          color: const Color(0xFFFFF2F0),
                          child: Row(
                            children: [
                              Icon(
                                Icons.error_outline_rounded,
                                color: Theme.of(context).colorScheme.error,
                              ),
                              const SizedBox(width: 12),
                              Expanded(
                                child: Text(
                                  widget.controller.message ??
                                      AppStrings.prescriptionLoadFailed,
                                  style: const TextStyle(height: 1.5),
                                ),
                              ),
                              TextButton(
                                onPressed: _loading ? null : _load,
                                child: const Text(AppStrings.prescriptionRetry),
                              ),
                            ],
                          ),
                        ),
                      ],
                      if (_adjustments(goal).isNotEmpty) ...[
                        const SizedBox(height: 12),
                        _AdjustmentCard(messages: _adjustments(goal)),
                      ],
                      const SizedBox(height: 26),
                      const Text(
                        AppStrings.prescriptionPlan,
                        style: TextStyle(
                          fontSize: 21,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                      const SizedBox(height: 12),
                      if (goal.segments.isEmpty)
                        RunCard(
                          child: Text(
                            _loading
                                ? '구간 정보를 불러오고 있어요.'
                                : AppStrings.prescriptionLoadFailed,
                            textAlign: TextAlign.center,
                            style: const TextStyle(
                              color: HomeColors.secondary,
                              height: 1.5,
                            ),
                          ),
                        )
                      else
                        RunCard(
                          child: Column(
                            children: [
                              for (final (index, segment)
                                  in goal.segments.indexed) ...[
                                _SegmentRow(index: index, segment: segment),
                                if (index != goal.segments.length - 1)
                                  const Divider(
                                    height: 28,
                                    color: HomeColors.lavender,
                                  ),
                              ],
                            ],
                          ),
                        ),
                    ],
                  ),
                ),
              ),
              Container(
                padding: const EdgeInsets.fromLTRB(22, 12, 22, 16),
                decoration: const BoxDecoration(
                  color: HomeColors.background,
                  border: Border(top: BorderSide(color: HomeColors.lavender)),
                ),
                child: RunButton(
                  label: AppStrings.prepareRun,
                  icon: Icons.arrow_forward_rounded,
                  onPressed: !_loading && !_failed && goal.segments.isNotEmpty
                      ? _prepare
                      : null,
                ),
              ),
            ],
          ),
        ),
      );
    },
  );
}

class _SummaryCard extends StatelessWidget {
  const _SummaryCard({required this.goal});

  final RunningGoal goal;

  @override
  Widget build(BuildContext context) {
    final requested = goal.requestedZone ?? goal.zone;
    return RunCard(
      color: HomeColors.lavender,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Expanded(
                child: _SummaryValue(
                  label: AppStrings.prescriptionRequested,
                  value: AppStrings.intensityLabel(requested),
                ),
              ),
              const Icon(
                Icons.arrow_forward_rounded,
                color: HomeColors.primary,
              ),
              const SizedBox(width: 12),
              Expanded(
                child: _SummaryValue(
                  label: AppStrings.prescriptionApplied,
                  value: AppStrings.intensityLabel(goal.zone),
                ),
              ),
            ],
          ),
          const Divider(height: 30, color: Colors.white),
          Row(
            children: [
              Expanded(
                child: RunMetric(
                  AppStrings.minutes(goal.minutes),
                  AppStrings.goalDuration,
                ),
              ),
              Expanded(
                child: RunMetric(
                  goal.distanceKm?.toStringAsFixed(1) ?? '—',
                  AppStrings.targetDistanceKm,
                ),
              ),
              Expanded(
                child: RunMetric(
                  runPace(
                    goal.paceSeconds == null ? null : goal.paceSeconds! * 1000,
                  ),
                  AppStrings.targetPace,
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }
}

class _SummaryValue extends StatelessWidget {
  const _SummaryValue({required this.label, required this.value});

  final String label;
  final String value;

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Text(
        label,
        style: const TextStyle(
          color: HomeColors.primary,
          fontWeight: FontWeight.w700,
          fontSize: 12,
        ),
      ),
      const SizedBox(height: 5),
      Text(
        value,
        style: const TextStyle(fontSize: 17, fontWeight: FontWeight.w700),
      ),
    ],
  );
}

class _AdjustmentCard extends StatelessWidget {
  const _AdjustmentCard({required this.messages});

  final List<String> messages;

  @override
  Widget build(BuildContext context) => RunCard(
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const Row(
          children: [
            Icon(Icons.tune_rounded, color: HomeColors.primary),
            SizedBox(width: 8),
            Text(
              AppStrings.prescriptionAdjustment,
              style: TextStyle(fontWeight: FontWeight.w700),
            ),
          ],
        ),
        const SizedBox(height: 12),
        for (final message in messages)
          Padding(
            padding: const EdgeInsets.only(bottom: 6),
            child: Text(
              '• $message',
              style: const TextStyle(color: HomeColors.secondary, height: 1.5),
            ),
          ),
      ],
    ),
  );
}

class _SegmentRow extends StatelessWidget {
  const _SegmentRow({required this.index, required this.segment});

  final int index;
  final RunningSegment segment;

  @override
  Widget build(BuildContext context) => Row(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Container(
        width: 34,
        height: 34,
        alignment: Alignment.center,
        decoration: const BoxDecoration(
          color: HomeColors.lavender,
          shape: BoxShape.circle,
        ),
        child: Text(
          '${index + 1}',
          style: const TextStyle(
            color: HomeColors.primary,
            fontWeight: FontWeight.w700,
          ),
        ),
      ),
      const SizedBox(width: 12),
      Expanded(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              AppStrings.segmentLabel(segment.label),
              style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w700),
            ),
            const SizedBox(height: 7),
            Wrap(
              spacing: 12,
              runSpacing: 6,
              children: [
                _SegmentMetric(
                  icon: Icons.schedule_rounded,
                  value: runTime(segment.seconds),
                ),
                _SegmentMetric(
                  icon: Icons.speed_rounded,
                  value: segment.paceSeconds == null
                      ? AppStrings.freePace
                      : '${runPace(segment.paceSeconds! * 1000)} /km',
                ),
                if (segment.targetHeartRate case final heartRate?)
                  _SegmentMetric(
                    icon: Icons.favorite_outline_rounded,
                    value: '$heartRate bpm',
                  ),
              ],
            ),
          ],
        ),
      ),
    ],
  );
}

class _SegmentMetric extends StatelessWidget {
  const _SegmentMetric({required this.icon, required this.value});

  final IconData icon;
  final String value;

  @override
  Widget build(BuildContext context) => Row(
    mainAxisSize: MainAxisSize.min,
    children: [
      Icon(icon, size: 16, color: HomeColors.secondary),
      const SizedBox(width: 4),
      Text(
        value,
        style: const TextStyle(color: HomeColors.secondary, fontSize: 13),
      ),
    ],
  );
}

List<String> _adjustments(RunningGoal goal) {
  final messages = <String>[
    if (goal.capped || goal.flags.contains('session_distance_capped'))
      AppStrings.distanceCapped,
    if ((goal.requestedZone ?? goal.zone) != goal.zone)
      '선택한 시간과 현재 상태에 맞춰 운동 강도를 조정했어요.',
    if (goal.flags.contains('time_unfilled')) AppStrings.timeUnfilled,
    if (goal.flags.contains('weekly_increase_gt_20pct'))
      AppStrings.weeklyIncreaseWarning,
  ];
  return messages.toSet().toList(growable: false);
}
