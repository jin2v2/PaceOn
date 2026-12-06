import 'package:flutter/material.dart';

import '../models/run_result.dart';
import '../models/running_session.dart';
import '../l10n/run_report_strings.dart';
import '../theme/pace_theme.dart';
import '../widgets/pet_sprite.dart';
import '../controllers/running_controller.dart';
import '../widgets/running/latest_run_route_card.dart';
import '../l10n/app_strings.dart';
import '../theme/home_theme.dart';

class RecordsScreen extends StatelessWidget {
  const RecordsScreen({
    super.key,
    required this.completedRuns,
    this.latestRunResult,
    this.onOpenRunningHistory,
    this.runningController,
  });

  final int completedRuns;
  final RunResult? latestRunResult;
  final VoidCallback? onOpenRunningHistory;
  final RunningController? runningController;

  @override
  Widget build(BuildContext context) {
    return ListView(
      key: const PageStorageKey('records-scroll'),
      padding: const EdgeInsets.fromLTRB(20, 18, 20, 112),
      children: [
        if (onOpenRunningHistory != null)
          Padding(
            padding: const EdgeInsets.only(bottom: 12),
            child: FilledButton.icon(
              onPressed: onOpenRunningHistory,
              icon: const Icon(Icons.history),
              label: const Text(AppStrings.savedRunningRecords),
            ),
          ),
        Row(
          children: [
            Expanded(
              child: Text(
                '러닝 기록',
                style: Theme.of(context).textTheme.headlineLarge,
              ),
            ),
            IconButton(
              onPressed: () {},
              tooltip: '이전 주',
              icon: const Icon(Icons.chevron_left_rounded),
            ),
            Text('9월 1주', style: Theme.of(context).textTheme.titleMedium),
            IconButton(
              onPressed: () {},
              tooltip: '다음 주',
              icon: const Icon(Icons.chevron_right_rounded),
            ),
          ],
        ),
        const SizedBox(height: 18),
        if (runningController != null)
          Theme(
            data: buildHomeTheme(),
            child: LatestRunRouteCard(controller: runningController!),
          ),
        if (latestRunResult case final result?) ...[
          _LatestRunResultCard(result: result),
          const SizedBox(height: 18),
        ],
        _ActivityWeek(completedRuns: completedRuns),
        const SizedBox(height: 18),
        const _SplitCard(),
        const SizedBox(height: 12),
        const Row(
          children: [
            Expanded(
              child: _InsightCard(
                icon: Icons.timer_outlined,
                label: '목표 페이스 유지',
                value: '22분 18초',
                color: PaceColors.indigo,
              ),
            ),
            SizedBox(width: 10),
            Expanded(
              child: _InsightCard(
                icon: Icons.favorite_outline_rounded,
                label: '체감 난이도',
                value: '보통',
                color: PaceColors.tangerine,
              ),
            ),
          ],
        ),
        const SizedBox(height: 14),
        const _RabbitNote(),
      ],
    );
  }
}

class _LatestRunResultCard extends StatelessWidget {
  const _LatestRunResultCard({required this.result});

  final RunResult result;

  @override
  Widget build(BuildContext context) {
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(18),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text('최근 러닝 결과', style: Theme.of(context).textTheme.titleLarge),
            const SizedBox(height: 16),
            Row(
              children: [
                Expanded(
                  child: _ResultMetric(
                    label: '평균 페이스',
                    value: _formatPace(
                      result.resolvedAveragePaceMillisPerKilometer,
                    ),
                    unit: '/km',
                  ),
                ),
                Expanded(
                  child: _ResultMetric(
                    label: '달린 거리',
                    value: result.distanceKm.toStringAsFixed(2),
                    unit: 'km',
                  ),
                ),
              ],
            ),
            const SizedBox(height: 14),
            Row(
              children: [
                Expanded(
                  child: _ResultMetric(
                    label: RunReportStrings.activeTime,
                    value: runTime(result.seconds),
                    unit: '',
                  ),
                ),
                Expanded(
                  child: _ResultMetric(
                    label: '평균 심박',
                    value:
                        result.averageHeartRateBpm?.round().toString() ?? '—',
                    unit: 'bpm',
                  ),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _ResultMetric extends StatelessWidget {
  const _ResultMetric({
    required this.label,
    required this.value,
    required this.unit,
  });

  final String label;
  final String value;
  final String unit;

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(label, style: Theme.of(context).textTheme.bodyMedium),
        const SizedBox(height: 4),
        Text(
          unit.isEmpty ? value : '$value $unit',
          style: Theme.of(context).textTheme.titleLarge,
        ),
      ],
    );
  }
}

String _formatPace(double? paceMillisPerKilometer) {
  if (paceMillisPerKilometer == null || paceMillisPerKilometer <= 0) {
    return '—';
  }
  final totalSeconds = (paceMillisPerKilometer / 1000).round();
  final minutes = totalSeconds ~/ 60;
  final seconds = totalSeconds % 60;
  return '$minutes′${seconds.toString().padLeft(2, '0')}″';
}

class _ActivityWeek extends StatelessWidget {
  const _ActivityWeek({required this.completedRuns});

  final int completedRuns;

  @override
  Widget build(BuildContext context) {
    const days = ['월', '화', '수', '목', '금', '토', '일'];
    const types = ['5.0 km', '휴식', '5.0 km', '5.0 km', '휴식', '5.0 km', '회복'];
    return Row(
      mainAxisAlignment: MainAxisAlignment.spaceBetween,
      children: [
        for (var i = 0; i < days.length; i++)
          Expanded(
            child: Semantics(
              label: '${days[i]}요일 ${types[i]}',
              child: Column(
                children: [
                  Text(days[i], style: Theme.of(context).textTheme.labelLarge),
                  const SizedBox(height: 8),
                  Container(
                    width: 42,
                    height: 42,
                    decoration: BoxDecoration(
                      shape: BoxShape.circle,
                      color: types[i] == '휴식'
                          ? PaceColors.lavenderSoft
                          : types[i] == '회복'
                          ? PaceColors.mint.withValues(alpha: .2)
                          : PaceColors.indigo,
                    ),
                    child: Icon(
                      types[i] == '휴식'
                          ? Icons.bedtime_outlined
                          : types[i] == '회복'
                          ? Icons.eco_outlined
                          : Icons.directions_run_rounded,
                      color: types[i] == '5.0 km'
                          ? Colors.white
                          : PaceColors.text,
                      size: 20,
                    ),
                  ),
                  const SizedBox(height: 6),
                  FittedBox(
                    child: Text(
                      types[i],
                      style: Theme.of(context).textTheme.bodyMedium,
                    ),
                  ),
                ],
              ),
            ),
          ),
      ],
    );
  }
}

class _SplitCard extends StatelessWidget {
  const _SplitCard();

  @override
  Widget build(BuildContext context) {
    const previous = [.82, .78, .83, .79, .82];
    const current = [.72, .69, .70, .71, .72];
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(18),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(
                  child: Text(
                    '이번 주 리듬',
                    style: Theme.of(context).textTheme.titleLarge,
                  ),
                ),
                const _LegendDot(color: PaceColors.lavender, label: '지난주'),
                const SizedBox(width: 10),
                const _LegendDot(color: PaceColors.indigo, label: '이번주'),
              ],
            ),
            const SizedBox(height: 18),
            for (var i = 0; i < 5; i++) ...[
              _SplitRow(
                kilometer: i + 1,
                previous: previous[i],
                current: current[i],
              ),
              if (i < 4) const SizedBox(height: 14),
            ],
            const SizedBox(height: 18),
            Container(
              width: double.infinity,
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
              decoration: BoxDecoration(
                color: PaceColors.lavenderSoft,
                borderRadius: BorderRadius.circular(14),
              ),
              child: const Row(
                children: [
                  Icon(Icons.trending_up_rounded, color: PaceColors.indigo),
                  SizedBox(width: 8),
                  Text(
                    '후반 흔들림 -24%',
                    style: TextStyle(fontWeight: FontWeight.w900),
                  ),
                  Spacer(),
                  Text('목표 페이스 유지'),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _LegendDot extends StatelessWidget {
  const _LegendDot({required this.color, required this.label});

  final Color color;
  final String label;

  @override
  Widget build(BuildContext context) {
    return Row(
      children: [
        Container(
          width: 10,
          height: 10,
          decoration: BoxDecoration(color: color, shape: BoxShape.circle),
        ),
        const SizedBox(width: 4),
        Text(label, style: Theme.of(context).textTheme.bodyMedium),
      ],
    );
  }
}

class _SplitRow extends StatelessWidget {
  const _SplitRow({
    required this.kilometer,
    required this.previous,
    required this.current,
  });

  final int kilometer;
  final double previous;
  final double current;

  @override
  Widget build(BuildContext context) {
    return Semantics(
      label: '$kilometer 킬로미터, 이번 주가 지난주보다 안정적',
      child: Row(
        children: [
          SizedBox(
            width: 42,
            child: Text(
              '$kilometer km',
              style: Theme.of(context).textTheme.labelLarge,
            ),
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                FractionallySizedBox(
                  widthFactor: previous,
                  child: Container(
                    height: 7,
                    decoration: BoxDecoration(
                      color: PaceColors.lavender,
                      borderRadius: BorderRadius.circular(99),
                    ),
                  ),
                ),
                const SizedBox(height: 4),
                FractionallySizedBox(
                  widthFactor: current,
                  child: Container(
                    height: 9,
                    decoration: BoxDecoration(
                      color: PaceColors.indigo,
                      borderRadius: BorderRadius.circular(99),
                    ),
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(width: 8),
          Text(
            kilometer >= 4
                ? '-12초'
                : kilometer == 3
                ? '-3초'
                : '+1초',
            style: const TextStyle(
              color: PaceColors.indigo,
              fontWeight: FontWeight.w800,
            ),
          ),
        ],
      ),
    );
  }
}

class _InsightCard extends StatelessWidget {
  const _InsightCard({
    required this.icon,
    required this.label,
    required this.value,
    required this.color,
  });

  final IconData icon;
  final String label;
  final String value;
  final Color color;

  @override
  Widget build(BuildContext context) {
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Icon(icon, color: color),
            const SizedBox(height: 12),
            Text(label, style: Theme.of(context).textTheme.bodyMedium),
            const SizedBox(height: 2),
            Text(value, style: Theme.of(context).textTheme.titleLarge),
          ],
        ),
      ),
    );
  }
}

class _RabbitNote extends StatelessWidget {
  const _RabbitNote();

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.all(16),
      decoration: BoxDecoration(
        color: PaceColors.paper,
        borderRadius: BorderRadius.circular(22),
        boxShadow: [
          BoxShadow(
            color: Colors.black.withValues(alpha: .2),
            blurRadius: 20,
            offset: const Offset(0, 8),
          ),
          BoxShadow(
            color: Colors.white.withValues(alpha: .07),
            spreadRadius: .6,
          ),
        ],
      ),
      child: const Row(
        children: [
          PetSprite(pose: RabbitPose.standing, size: 96),
          SizedBox(width: 14),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  '모모의 한마디',
                  style: TextStyle(
                    fontWeight: FontWeight.w900,
                    color: PaceColors.indigo,
                  ),
                ),
                SizedBox(height: 6),
                Text(
                  '후반에도 안 느려졌네… 걱정했는데 정말 잘했어!',
                  style: TextStyle(fontWeight: FontWeight.w700, height: 1.5),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
