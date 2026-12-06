import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../../l10n/run_report_strings.dart';
import '../../models/analysis_report.dart';
import '../../models/running_session.dart';
import '../../theme/home_theme.dart';
import 'run_components.dart';

/// 러닝 직후 화면용 그래프 카드.
///
/// 서버 분석이 끝났으면 보정된 값으로(5초 시계열이 있으면 그것, 없는 예전
/// 리포트는 1분 스플릿), 아직이면 기기에서 접은 잠정값으로 같은 그래프를
/// 그린다. 업로드가 끝날 때까지 빈 자리를 보여 줄 이유가 없다. 보여 줄 값이
/// 아예 없으면 자리를 차지하지 않는다.
class RunFlowCharts extends StatelessWidget {
  const RunFlowCharts({
    super.key,
    required this.report,
    required this.liveSplits,
    this.bottomSpacing = 14,
  });
  final AnalysisReport? report;
  final List<ReportSplit> liveSplits;

  /// 그래프가 그려질 때만 적용되는 아래 여백.
  final double bottomSpacing;

  @override
  Widget build(BuildContext context) {
    final ready = report?.status == RunDelivery.ready ? report : null;
    final reportSeries = ready?.chartSeries ?? const <ReportChartPoint>[];
    final reportSplits = ready?.splits ?? const <ReportSplit>[];
    final Widget? chart = reportSeries.isNotEmpty || reportSplits.isNotEmpty
        ? RunReportCharts(
            splits: reportSplits,
            series: reportSeries,
            pauses: ready!.pauses,
          )
        : liveSplits.isEmpty
        ? null
        : RunReportCharts(splits: liveSplits, provisional: true);
    if (chart == null) return const SizedBox.shrink();
    return Padding(
      padding: EdgeInsets.only(bottom: bottomSpacing),
      child: chart,
    );
  }
}

/// 그래프가 그리는 점 하나. 1분 스플릿과 5초 시계열을 같은 초 단위 축에 올린다.
class ChartSample {
  const ChartSample(this.seconds, this.pace, this.heartRate);
  final int seconds;
  final double? pace, heartRate;
}

/// y축 라벨 칸의 폭. 두 패널과 시간축이 같은 폭을 비워야 세로선이 맞는다.
const chartGutterWidth = 40.0;

/// 페이스와 심박을 같은 시간축 위에 세로로 쌓아 보여준다.
///
/// 한 좌표계에 두 y축을 겹치지 않는다. 두 축의 정렬 지점이 임의로 정해져
/// 데이터에 없는 상관관계를 만들어 낸다. 대신 두 패널이 x 스케일과 눈금,
/// 하단 축을 공유해서 같은 시각을 세로로 따라 읽을 수 있게 한다.
class RunReportCharts extends StatefulWidget {
  const RunReportCharts({
    super.key,
    required this.splits,
    this.series = const [],
    this.pauses = const [],
    this.provisional = false,
  });

  final List<ReportSplit> splits;

  /// 서버가 준 5초 시계열. 있으면 그래프는 이것으로 그리고, 아래 분 단위
  /// 표는 [splits] 로 남긴다.
  final List<ReportChartPoint> series;
  final List<ReportPause> pauses;

  /// 기기에서 바로 접은 생값인지. 서버 분석이 끝나면 값이 바뀌므로 그 사실을
  /// 화면에 적어 둬야 한다.
  final bool provisional;

  @override
  State<RunReportCharts> createState() => _RunReportChartsState();

  /// 시계열의 점 간격. 이보다 멀리 떨어진 두 점은 선으로 잇지 않는다.
  static int _step(List<ReportChartPoint> series) {
    var step = 0;
    for (var i = 1; i < series.length; i++) {
      final gap = series[i].seconds - series[i - 1].seconds;
      if (step == 0 || gap < step) step = gap;
    }
    return step > 0 ? step : 5;
  }
}

class _RunReportChartsState extends State<RunReportCharts> {
  /// 누른 점의 인덱스. 두 패널이 같은 점을 가리킨다.
  int? _selected;

  void _select(List<ChartSample> samples, int lastSeconds, double fraction) {
    final index = chartNearestIndex(samples, fraction * lastSeconds);
    if (index != _selected) setState(() => _selected = index);
  }

  @override
  Widget build(BuildContext context) {
    final series = widget.series, splits = widget.splits;
    final pauses = widget.pauses;
    final fine = series.isNotEmpty;
    final samples = fine
        ? [for (final p in series) ChartSample(p.seconds, p.pace, p.heartRate)]
        : [
            for (final s in splits)
              ChartSample(s.minute * 60, s.pace, s.heartRate),
          ];
    final step = fine ? RunReportCharts._step(series) : 60;
    final lastSeconds = samples.isEmpty ? 0 : samples.last.seconds;
    // 부모가 다른 데이터로 다시 그리면 예전 인덱스는 버린다.
    final selected = _selected != null && _selected! < samples.length
        ? _selected
        : null;
    final ticks = chartTimeTicks(lastSeconds ~/ 60);
    final hint = widget.provisional
        ? RunReportStrings.chartProvisionalHint
        : fine
        ? RunReportStrings.chartSeriesHint
        : RunReportStrings.chartHint;
    return RunCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            fine ? RunReportStrings.chartsSeries : RunReportStrings.charts,
            style: const TextStyle(fontSize: 18, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 8),
          Text(
            hint,
            style: const TextStyle(
              color: HomeColors.secondary,
              fontSize: 12,
              height: 1.5,
            ),
          ),
          const SizedBox(height: 16),
          if (samples.isEmpty)
            const Text(RunReportStrings.chartEmpty)
          else ...[
            _SelectionBar(
              sample: selected == null ? null : samples[selected],
              fine: fine,
            ),
            const SizedBox(height: 16),
            for (final pace in const [true, false]) ...[
              if (!pace) const SizedBox(height: 18),
              _MetricPanel(
                samples: samples,
                pauses: pauses,
                ticks: ticks,
                lastSeconds: lastSeconds,
                step: step,
                smooth: fine,
                hint: hint,
                pace: pace,
                selected: selected,
                onSelect: (fraction) =>
                    _select(samples, lastSeconds, fraction),
              ),
            ],
            const SizedBox(height: 6),
            Padding(
              padding: const EdgeInsets.only(left: chartGutterWidth),
              child: _TimeAxis(ticks: ticks, lastSeconds: lastSeconds),
            ),
            const SizedBox(height: 4),
            const Align(
              alignment: Alignment.centerRight,
              child: Text(
                RunReportStrings.chartTimeAxis,
                style: TextStyle(fontSize: 11, color: HomeColors.secondary),
              ),
            ),
            if (splits.isNotEmpty)
              ExpansionTile(
                tilePadding: EdgeInsets.zero,
                title: const Text(RunReportStrings.chartDetails),
                children: [
                  for (final split in splits)
                    ListTile(
                      contentPadding: EdgeInsets.zero,
                      title: Text(RunReportStrings.minute(split.minute)),
                      subtitle: Text(
                        '${runPace(split.pace == null ? null : split.pace! * 1000)} /km · ${split.heartRate?.round() ?? '—'} bpm',
                      ),
                    ),
                ],
              ),
          ],
          for (final pause in pauses)
            Padding(
              padding: const EdgeInsets.only(top: 6),
              child: Text(
                RunReportStrings.pause(
                  runTime(pause.startSeconds.round()),
                  runTime(pause.duration),
                  pause.automatic,
                ),
                style: const TextStyle(
                  fontSize: 12,
                  color: HomeColors.secondary,
                ),
              ),
            ),
        ],
      ),
    );
  }
}

/// 누른 시점의 값을 보여 주는 표시줄. 손가락에 가리지 않도록 그래프 위
/// 고정 자리에 두고, 두 지표를 한 줄에 함께 적는다.
class _SelectionBar extends StatelessWidget {
  const _SelectionBar({required this.sample, required this.fine});
  final ChartSample? sample;
  final bool fine;

  @override
  Widget build(BuildContext context) {
    final sample = this.sample;
    return Semantics(
      liveRegion: true,
      child: Container(
        key: const Key('run-chart-selection'),
        width: double.infinity,
        constraints: const BoxConstraints(minHeight: 52),
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
        alignment: Alignment.centerLeft,
        decoration: BoxDecoration(
          color: HomeColors.lavender.withValues(alpha: .6),
          borderRadius: BorderRadius.circular(16),
        ),
        child: sample == null
            ? const Text(
                RunReportStrings.chartSelectHint,
                style: TextStyle(
                  fontSize: 13,
                  height: 1.45,
                  color: HomeColors.secondary,
                ),
              )
            : Row(
                children: [
                  Expanded(
                    // 1분 값은 그 분 전체의 평균이라 초를 붙이지 않는다.
                    child: Text(
                      fine
                          ? RunReportStrings.chartSelectedTime(sample.seconds)
                          : RunReportStrings.minute(sample.seconds ~/ 60),
                      style: const TextStyle(
                        fontSize: 14,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                  ),
                  _SelectionValue(
                    color: HomeColors.chartPace,
                    value: runPace(
                      sample.pace == null ? null : sample.pace! * 1000,
                    ),
                    unit: '/km',
                  ),
                  const SizedBox(width: 14),
                  _SelectionValue(
                    color: HomeColors.chartHeartRate,
                    value: sample.heartRate?.round().toString() ?? '—',
                    unit: 'bpm',
                  ),
                ],
              ),
      ),
    );
  }
}

class _SelectionValue extends StatelessWidget {
  const _SelectionValue({
    required this.color,
    required this.value,
    required this.unit,
  });
  final Color color;
  final String value, unit;

  @override
  Widget build(BuildContext context) => Row(
    mainAxisSize: MainAxisSize.min,
    children: [
      Container(
        width: 8,
        height: 8,
        decoration: BoxDecoration(color: color, shape: BoxShape.circle),
      ),
      const SizedBox(width: 5),
      Text(value, style: homeNumber(22)),
      const SizedBox(width: 3),
      Text(
        unit,
        style: const TextStyle(fontSize: 12, color: HomeColors.secondary),
      ),
    ],
  );
}

/// [target] 초에 가장 가까운 점의 인덱스. [samples] 는 시각순이고 비어 있지
/// 않다. 한가운데면 앞 점을 고른다.
int chartNearestIndex(List<ChartSample> samples, double target) {
  var lo = 0, hi = samples.length - 1;
  while (lo < hi) {
    final mid = (lo + hi) ~/ 2;
    if (samples[mid].seconds < target) {
      lo = mid + 1;
    } else {
      hi = mid;
    }
  }
  if (lo > 0 &&
      target - samples[lo - 1].seconds <= samples[lo].seconds - target) {
    return lo - 1;
  }
  return lo;
}

/// 두 패널이 공유하는 시간 눈금.
///
/// 눈금이 촘촘하면 모바일 폭에서 라벨이 겹친다. 최대 다섯 개로 두고 분 단위로
/// 떨어지는 값만 고른다.
List<int> chartTimeTicks(int lastMinute) {
  if (lastMinute <= 1) return [0, math.max(1, lastMinute)];
  final step = math.max(1, (lastMinute / 4).ceil());
  final ticks = <int>[];
  for (var minute = 0; minute < lastMinute; minute += step) {
    ticks.add(minute);
  }
  // 마지막 눈금은 항상 러닝의 끝이다. 직전 눈금과 붙으면 그것을 대신한다.
  if (ticks.length > 1 && lastMinute - ticks.last <= step / 2) {
    ticks.removeLast();
  }
  ticks.add(lastMinute);
  return ticks;
}

/// 활동 시간 [seconds] 의 x 위치(0~1).
double chartTimeFraction(num seconds, num lastSeconds) =>
    lastSeconds <= 0 ? 0 : (seconds / lastSeconds).clamp(0.0, 1.0).toDouble();

/// 가로 눈금선을 둘 값들. 범위는 최솟값~최댓값 그대로 두고, 그 안에서
/// 떨어지는 깔끔한 값(페이스 6′00″, 심박 150 등)에만 눈금을 둔다. 라벨이
/// 붙지 않는 눈금선은 무엇을 가리키는지 읽을 수 없다.
List<double> chartValueTicks(
  double min,
  double max, {
  required List<double> steps,
  required int maxCount,
}) {
  for (final step in steps) {
    final ticks = <double>[];
    for (var v = (min / step).ceil() * step; v <= max; v += step) {
      ticks.add(v);
    }
    if (ticks.isNotEmpty && ticks.length <= maxCount) return ticks;
  }
  return [min];
}

/// 값 [value] 의 y 위치. 페이스는 빠를수록(작을수록) 위, 심박은 높을수록 위.
double chartValueY(
  double value,
  double min,
  double max,
  double height, {
  required bool pace,
}) {
  final normalized = max == min
      ? .5
      : (value - min) / math.max(1.0, max - min);
  return 8 + (pace ? normalized : 1 - normalized) * (height - 16);
}

class _TimeAxis extends StatelessWidget {
  const _TimeAxis({required this.ticks, required this.lastSeconds});
  final List<int> ticks;
  final int lastSeconds;

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, constraints) => SizedBox(
      height: 18,
      width: double.infinity,
      child: Stack(
        children: [
          for (final tick in ticks)
            Positioned(
              // 눈금선과 같은 좌표계를 써야 라벨이 선 위에 온다.
              left:
                  (chartTimeFraction(tick * 60, lastSeconds) *
                          constraints.maxWidth)
                      .clamp(0.0, constraints.maxWidth),
              top: 0,
              child: FractionalTranslation(
                translation: Offset(
                  tick == ticks.first
                      ? 0
                      : tick == ticks.last
                      ? -1
                      : -.5,
                  0,
                ),
                child: Text(
                  RunReportStrings.minute(tick),
                  style: const TextStyle(
                    fontSize: 11,
                    color: HomeColors.secondary,
                  ),
                ),
              ),
            ),
        ],
      ),
    ),
  );
}

class _MetricPanel extends StatelessWidget {
  const _MetricPanel({
    required this.samples,
    required this.pauses,
    required this.ticks,
    required this.lastSeconds,
    required this.step,
    required this.smooth,
    required this.hint,
    required this.pace,
    required this.selected,
    required this.onSelect,
  });
  final List<ChartSample> samples;
  final List<ReportPause> pauses;
  final List<int> ticks;
  final int lastSeconds, step;
  final bool smooth, pace;
  final String hint;
  final int? selected;

  /// 누른 위치의 x 비율(0~1).
  final ValueChanged<double> onSelect;

  static const _height = 110.0;

  @override
  Widget build(BuildContext context) {
    final values = samples
        .map((s) => pace ? s.pace : s.heartRate)
        .whereType<double>()
        .toList();
    final min = values.isEmpty ? 0.0 : values.reduce(math.min);
    final max = values.isEmpty ? 1.0 : values.reduce(math.max);
    final valueTicks = pace
        ? chartValueTicks(
            min,
            max,
            steps: const [30, 60, 120, 300],
            maxCount: 4,
          )
        : chartValueTicks(min, max, steps: const [5, 10, 20, 50], maxCount: 5);
    String label(double value) =>
        pace ? runPace(value * 1000) : value.round().toString();
    final title = pace
        ? RunReportStrings.paceChart
        : RunReportStrings.heartRateChart;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            // 계열이 하나뿐인 패널이라 제목이 곧 범례다. 색 점으로 제목과
            // 선을 묶어 색만으로 구분하지 않게 한다.
            Container(
              width: 10,
              height: 10,
              decoration: BoxDecoration(
                color: pace ? HomeColors.chartPace : HomeColors.chartHeartRate,
                shape: BoxShape.circle,
              ),
            ),
            const SizedBox(width: 8),
            Text(title, style: const TextStyle(fontWeight: FontWeight.w700)),
            const SizedBox(width: 6),
            Expanded(
              // 페이스는 숫자가 작을수록 위에 있어 거꾸로 읽히기 쉽다.
              child: pace
                  ? const Text(
                      RunReportStrings.paceFasterUp,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        fontSize: 12,
                        color: HomeColors.secondary,
                      ),
                    )
                  : const SizedBox.shrink(),
            ),
            if (values.isNotEmpty)
              Text(
                '${label(min)} – ${label(max)}',
                style: const TextStyle(
                  fontSize: 12,
                  color: HomeColors.secondary,
                ),
              ),
          ],
        ),
        if (values.isEmpty)
          const Padding(
            padding: EdgeInsets.all(12),
            child: Text(RunReportStrings.chartEmpty),
          )
        else ...[
          const SizedBox(height: 8),
          SizedBox(
            height: _height,
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                SizedBox(
                  width: chartGutterWidth,
                  child: Stack(
                    children: [
                      for (final tick in valueTicks)
                        Positioned(
                          right: 6,
                          top:
                              chartValueY(tick, min, max, _height, pace: pace) -
                              7,
                          child: Text(
                            label(tick),
                            style: const TextStyle(
                              fontSize: 11,
                              height: 14 / 11,
                              color: HomeColors.secondary,
                            ),
                          ),
                        ),
                    ],
                  ),
                ),
                Expanded(
                  child: LayoutBuilder(
                    builder: (context, constraints) {
                      void pick(Offset position) => onSelect(
                        (position.dx / constraints.maxWidth)
                            .clamp(0.0, 1.0)
                            .toDouble(),
                      );
                      // 가로 드래그만 받아서 화면 세로 스크롤과 다투지 않는다.
                      return GestureDetector(
                        key: Key(pace ? 'run-chart-pace' : 'run-chart-hr'),
                        behavior: HitTestBehavior.opaque,
                        onTapDown: (details) => pick(details.localPosition),
                        onHorizontalDragStart: (details) =>
                            pick(details.localPosition),
                        onHorizontalDragUpdate: (details) =>
                            pick(details.localPosition),
                        child: Semantics(
                          label: '$title. $hint',
                          image: true,
                          child: CustomPaint(
                            painter: RunSplitChartPainter(
                              samples: samples,
                              pauses: pauses,
                              timeTicks: ticks,
                              valueTicks: valueTicks,
                              lastSeconds: lastSeconds,
                              step: step,
                              smooth: smooth,
                              pace: pace,
                              selected: selected,
                            ),
                          ),
                        ),
                      );
                    },
                  ),
                ),
              ],
            ),
          ),
        ],
      ],
    );
  }
}

/// 이어진 점들을 최솟값·최댓값을 넘지 않는 곡선(monotone cubic)으로 잇는다.
///
/// 일반 스플라인은 점 사이에서 없는 값까지 튀어나가서, 선 위치와 실제 값이
/// 어긋난다.
Path chartMonotonePath(List<Offset> points) {
  final path = Path()..moveTo(points.first.dx, points.first.dy);
  final n = points.length;
  if (n < 2) return path;
  final dx = [for (var i = 0; i < n - 1; i++) points[i + 1].dx - points[i].dx];
  final m = [
    for (var i = 0; i < n - 1; i++)
      dx[i] == 0 ? 0.0 : (points[i + 1].dy - points[i].dy) / dx[i],
  ];
  final t = List<double>.filled(n, 0);
  t[0] = m[0];
  t[n - 1] = m[n - 2];
  for (var i = 1; i < n - 1; i++) {
    t[i] = m[i - 1] * m[i] <= 0 ? 0.0 : (m[i - 1] + m[i]) / 2;
  }
  for (var i = 0; i < n - 1; i++) {
    if (m[i] == 0) {
      t[i] = 0;
      t[i + 1] = 0;
      continue;
    }
    final a = t[i] / m[i], b = t[i + 1] / m[i], s = a * a + b * b;
    if (s > 9) {
      final k = 3 / math.sqrt(s);
      t[i] = k * a * m[i];
      t[i + 1] = k * b * m[i];
    }
  }
  for (var i = 0; i < n - 1; i++) {
    final h = dx[i] / 3;
    path.cubicTo(
      points[i].dx + h,
      points[i].dy + t[i] * h,
      points[i + 1].dx - h,
      points[i + 1].dy - t[i + 1] * h,
      points[i + 1].dx,
      points[i + 1].dy,
    );
  }
  return path;
}

/// Missing points and null values interrupt the path instead of interpolation.
class RunSplitChartPainter extends CustomPainter {
  RunSplitChartPainter({
    required this.samples,
    required this.pace,
    required this.lastSeconds,
    required this.step,
    this.pauses = const [],
    this.timeTicks = const [],
    this.valueTicks = const [],
    this.smooth = false,
    this.selected,
  });
  final List<ChartSample> samples;
  final List<ReportPause> pauses;
  final List<int> timeTicks;
  final List<double> valueTicks;
  final int lastSeconds, step;

  /// 5초 시계열은 점 없이 곡선으로, 1분 스플릿은 점과 직선으로 그린다.
  /// 1분 값을 곡선으로 이으면 60초 사이의 모양을 지어내게 된다.
  final bool smooth;
  final bool pace;

  /// 누른 점의 [samples] 인덱스. 두 패널이 같은 세로선을 긋는다.
  final int? selected;

  @override
  void paint(Canvas canvas, Size size) {
    final values = samples
        .map((s) => pace ? s.pace : s.heartRate)
        .whereType<double>()
        .toList();
    if (values.isEmpty || lastSeconds <= 0) return;
    final min = values.reduce(math.min), max = values.reduce(math.max);
    final grid = Paint()
      ..color = HomeColors.lavender
      ..strokeWidth = 1;
    // 가로선은 왼쪽 라벨이 붙은 값에만 긋는다.
    for (final tick in valueTicks) {
      final y = chartValueY(tick, min, max, size.height, pace: pace);
      canvas.drawLine(Offset(0, y), Offset(size.width, y), grid);
    }
    // 두 패널이 같은 시각에 같은 세로선을 갖는다. 위아래를 따라 읽는 근거다.
    for (final tick in timeTicks) {
      final x = chartTimeFraction(tick * 60, lastSeconds) * size.width;
      canvas.drawLine(Offset(x, 4), Offset(x, size.height - 4), grid);
    }
    final color = pace ? HomeColors.chartPace : HomeColors.chartHeartRate;
    final dot = Paint()..color = color;
    final line = Paint()
      ..color = color
      ..style = PaintingStyle.stroke
      ..strokeWidth = smooth ? 2.25 : 2
      ..strokeCap = StrokeCap.round
      ..strokeJoin = StrokeJoin.round;
    // 값이 없거나 간격보다 멀리 떨어진 점에서 끊어 여러 조각으로 나눈다.
    final runs = <List<Offset>>[];
    var current = <Offset>[];
    int? previousSeconds;
    for (final sample in samples) {
      final value = pace ? sample.pace : sample.heartRate;
      if (value == null) {
        previousSeconds = null;
        continue;
      }
      if (previousSeconds == null || sample.seconds - previousSeconds > step) {
        current = <Offset>[];
        runs.add(current);
      }
      current.add(
        Offset(
          chartTimeFraction(sample.seconds, lastSeconds) * size.width,
          chartValueY(value, min, max, size.height, pace: pace),
        ),
      );
      previousSeconds = sample.seconds;
    }
    for (final run in runs) {
      if (smooth) {
        // 앞뒤가 끊긴 외딴 점은 선이 없으니 작은 점으로 남긴다.
        if (run.length == 1) {
          canvas.drawCircle(run.first, 2, dot);
        } else {
          canvas.drawPath(chartMonotonePath(run), line);
        }
        continue;
      }
      for (var i = 0; i < run.length; i++) {
        if (i > 0) canvas.drawLine(run[i - 1], run[i], line);
        canvas.drawCircle(run[i], 3, dot);
      }
    }
    // 일시정지는 눈금이 아니라 사건이라 파선으로 구분한다.
    final marker = Paint()
      ..color = HomeColors.muted
      ..strokeWidth = 1.5;
    for (final pause in pauses) {
      final x = chartTimeFraction(pause.startSeconds, lastSeconds) * size.width;
      for (var y = 0.0; y < size.height; y += 8) {
        canvas.drawLine(
          Offset(x, y),
          Offset(x, math.min(y + 4, size.height)),
          marker,
        );
      }
    }
    final index = selected;
    if (index != null && index < samples.length) {
      final sample = samples[index];
      final x = chartTimeFraction(sample.seconds, lastSeconds) * size.width;
      canvas.drawLine(
        Offset(x, 0),
        Offset(x, size.height),
        Paint()
          ..color = HomeColors.ink.withValues(alpha: .55)
          ..strokeWidth = 1.25,
      );
      final value = pace ? sample.pace : sample.heartRate;
      if (value != null) {
        final center = Offset(
          x,
          chartValueY(value, min, max, size.height, pace: pace),
        );
        canvas
          ..drawCircle(center, 4.5, Paint()..color = Colors.white)
          ..drawCircle(
            center,
            4.5,
            Paint()
              ..color = color
              ..style = PaintingStyle.stroke
              ..strokeWidth = 2.5,
          );
      }
    }
  }

  @override
  bool shouldRepaint(covariant RunSplitChartPainter oldDelegate) =>
      oldDelegate.samples != samples ||
      oldDelegate.pauses != pauses ||
      oldDelegate.timeTicks != timeTicks ||
      oldDelegate.valueTicks != valueTicks ||
      oldDelegate.lastSeconds != lastSeconds ||
      oldDelegate.step != step ||
      oldDelegate.smooth != smooth ||
      oldDelegate.pace != pace ||
      oldDelegate.selected != selected;
}
