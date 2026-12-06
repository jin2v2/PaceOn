import 'package:flutter/material.dart';

import '../../models/imported_run.dart';
import '../../theme/home_theme.dart';
import '../../widgets/running/run_components.dart';

class ImportedRunDetailScreen extends StatelessWidget {
  const ImportedRunDetailScreen({super.key, required this.run});
  final ImportedRun run;
  @override
  Widget build(BuildContext context) => Scaffold(
    // PaceOn 러닝 상세와 제목이 같으면 분 단위 그래프가 없는 이유를 알 수 없다.
    appBar: AppBar(title: const Text('가져온 러닝 기록')),
    body: ListView(
      padding: const EdgeInsets.all(22),
      children: [
        Text(
          run.providerLabel,
          style: TextStyle(
            color: HomeColors.primary,
            fontWeight: FontWeight.w700,
          ),
        ),
        const SizedBox(height: 8),
        Text(
          run.displayTitle,
          style: Theme.of(context).textTheme.headlineSmall,
        ),
        const SizedBox(height: 8),
        Text(run.dateLabel),
        const SizedBox(height: 22),
        RunCard(
          child: Column(
            children: [
              _metric(
                '거리',
                run.distanceMeters == null
                    ? '—'
                    : '${(run.distanceMeters! / 1000).toStringAsFixed(2)} km',
              ),
              _metric(
                run.activeDurationMillis == null ? '경과 시간' : '운동 시간',
                run.durationLabel,
              ),
              _metric(
                '평균 심박',
                run.averageHeartRate == null
                    ? '—'
                    : '${run.averageHeartRate!.round()} bpm',
              ),
            ],
          ),
        ),
        const SizedBox(height: 16),
        Text(
          run.direct
              ? '삼성헬스 운동 세션이 제공한 운동 시간·거리·평균 심박이에요. 제공되지 않은 값은 —로 표시해요.'
              : '시작부터 종료까지의 경과 시간으로, 일시정지 시간이 포함될 수 있어요. 거리와 심박은 Samsung Health가 공유한 해당 시간대의 기록이에요. 제공되지 않은 값은 —로 표시해요.',
          style: TextStyle(color: HomeColors.secondary, height: 1.6),
        ),
        const SizedBox(height: 16),
        const Text(
          '가져온 기록은 기록 조회용으로 보관해요. PaceOn의 러닝 분석·랭킹·레벨에는 반영하지 않아요.',
          style: TextStyle(color: HomeColors.secondary, height: 1.6),
        ),
        const SizedBox(height: 16),
        const Text(
          'GPS 경로와 분 단위 페이스·심박 그래프는 이번 가져오기에 포함되지 않아요. '
          'PaceOn으로 직접 달린 기록에서는 러닝 상세 기록에서 볼 수 있어요.',
          style: TextStyle(color: HomeColors.secondary, height: 1.6),
        ),
        const SizedBox(height: 16),
        Text(
          '가져온 시각: ${run.importedAt.toLocal().toString().substring(0, 16)}',
          style: const TextStyle(color: HomeColors.secondary, fontSize: 12),
        ),
      ],
    ),
  );
  Widget _metric(String label, String value) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 12),
    child: Row(
      children: [
        Expanded(child: Text(label)),
        Text(
          value,
          style: const TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
        ),
      ],
    ),
  );
}
