import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/l10n/run_report_strings.dart';
import 'package:pacepet_flutter/services/running_repository.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/running/run_report_charts.dart';

import 'fixtures/run_report_fixture.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('chartTimeTicks', () {
    test('always starts at zero and ends at the last minute', () {
      for (final last in [2, 5, 7, 12, 31, 60, 137]) {
        final ticks = chartTimeTicks(last);
        expect(ticks.first, 0, reason: 'last=$last');
        expect(ticks.last, last, reason: 'last=$last');
        expect(ticks, orderedEquals(ticks.toList()..sort()));
      }
    });

    test('stays sparse enough for a phone width', () {
      // 라벨이 겹치지 않을 만큼만 둔다.
      for (final last in [5, 12, 31, 60, 137]) {
        expect(chartTimeTicks(last).length, lessThanOrEqualTo(6));
      }
    });

    test('never repeats a minute', () {
      for (final last in [1, 2, 3, 4, 5, 9, 13, 44]) {
        final ticks = chartTimeTicks(last);
        expect(ticks.toSet().length, ticks.length, reason: 'last=$last');
      }
    });

    test('a one minute run still has two ends', () {
      expect(chartTimeTicks(1), [0, 1]);
      expect(chartTimeTicks(0), [0, 1]);
    });
  });

  group('chartTimeFraction', () {
    test('maps the run onto zero to one', () {
      expect(chartTimeFraction(0, 600), 0);
      expect(chartTimeFraction(300, 600), .5);
      expect(chartTimeFraction(600, 600), 1);
    });

    test('clamps instead of drawing outside the plot', () {
      expect(chartTimeFraction(1200, 600), 1);
      expect(chartTimeFraction(-30, 600), 0);
      expect(chartTimeFraction(300, 0), 0);
    });
  });

  group('chartValueTicks', () {
    test('labels round paces inside the measured range only', () {
      // 5′51″ – 10′55″ → 6′00″, 8′00″, 10′00″
      expect(
        chartValueTicks(
          351,
          655,
          steps: const [30, 60, 120, 300],
          maxCount: 4,
        ),
        [360, 480, 600],
      );
    });

    test('labels heart rate every ten beats when it fits', () {
      expect(
        chartValueTicks(125, 171, steps: const [5, 10, 20, 50], maxCount: 5),
        [130, 140, 150, 160, 170],
      );
    });

    test('a flat line still gets one label', () {
      expect(
        chartValueTicks(151, 151, steps: const [5, 10], maxCount: 5),
        [151],
      );
    });
  });

  group('chartValueY', () {
    test('faster pace sits higher and higher heart rate sits higher', () {
      expect(
        chartValueY(300, 300, 600, 110, pace: true),
        lessThan(chartValueY(600, 300, 600, 110, pace: true)),
      );
      expect(
        chartValueY(170, 120, 170, 110, pace: false),
        lessThan(chartValueY(120, 120, 170, 110, pace: false)),
      );
    });
  });

  group('chartMonotonePath', () {
    test('never leaves the band of its points', () {
      // 급격한 꺾임에서도 곡선이 점 범위 밖으로 튀지 않는다.
      const points = [
        Offset(0, 50),
        Offset(10, 10),
        Offset(20, 90),
        Offset(30, 90),
        Offset(40, 20),
      ];
      final bounds = chartMonotonePath(points).getBounds();
      expect(bounds.top, greaterThanOrEqualTo(10 - 1e-6));
      expect(bounds.bottom, lessThanOrEqualTo(90 + 1e-6));
    });
  });

  group('chartNearestIndex', () {
    const samples = [
      ChartSample(5, null, null),
      ChartSample(10, null, null),
      ChartSample(15, null, null),
    ];

    test('picks the closest point and the earlier one on a tie', () {
      expect(chartNearestIndex(samples, 0), 0);
      expect(chartNearestIndex(samples, 11), 1);
      expect(chartNearestIndex(samples, 12.5), 1);
      expect(chartNearestIndex(samples, 14), 2);
      expect(chartNearestIndex(samples, 99), 2);
    });
  });

  group('RunReportCharts', () {
    Future<void> pump(WidgetTester tester, AnalysisReport report) async {
      await tester.pumpWidget(
        MaterialApp(
          theme: buildHomeTheme(),
          home: Scaffold(
            body: SingleChildScrollView(
              child: RunReportCharts(
                splits: report.splits,
                series: report.chartSeries,
                pauses: report.pauses,
              ),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
    }

    testWidgets('both measures share one time axis', (tester) async {
      await pump(tester, AnalysisReport.fromJson(reportFixture()));

      expect(find.text(RunReportStrings.paceChart), findsOneWidget);
      expect(find.text(RunReportStrings.heartRateChart), findsOneWidget);
      // 두 패널이 축을 공유하므로 시간 라벨 묶음은 하나뿐이다.
      expect(find.text(RunReportStrings.minute(0)), findsOneWidget);
      // 두 개의 그림, 하나의 축.
      expect(find.byType(CustomPaint), findsWidgets);
    });

    testWidgets('no split means no chart and no axis', (tester) async {
      await pump(
        tester,
        AnalysisReport.fromJson({
          ...reportFixture(),
          'report_json': {'summary': <String, Object>{}},
        }),
      );

      expect(find.text(RunReportStrings.chartEmpty), findsOneWidget);
      expect(find.text(RunReportStrings.paceChart), findsNothing);
      expect(find.text(RunReportStrings.chartDetails), findsNothing);
    });

    testWidgets('the per-minute table stays reachable', (tester) async {
      await pump(tester, AnalysisReport.fromJson(reportFixture()));

      await tester.tap(find.text(RunReportStrings.chartDetails));
      await tester.pumpAndSettle();
      // 값은 툴팁이 아니라 표로도 읽을 수 있어야 한다.
      expect(find.textContaining('bpm'), findsWidgets);
    });

    testWidgets('old reports without a series keep the minute view', (
      tester,
    ) async {
      await pump(tester, AnalysisReport.fromJson(reportFixture()));

      expect(find.text(RunReportStrings.charts), findsOneWidget);
      expect(find.text(RunReportStrings.chartHint), findsOneWidget);
      expect(find.text(RunReportStrings.chartSeriesHint), findsNothing);
    });

    testWidgets('the five-second series draws with labelled axes', (
      tester,
    ) async {
      await pump(tester, AnalysisReport.fromJson(_withSeries(reportFixture())));

      expect(find.text(RunReportStrings.chartsSeries), findsOneWidget);
      expect(find.text(RunReportStrings.chartSeriesHint), findsOneWidget);
      // 가로 눈금선마다 값이 붙는다: 페이스 5′30″·6′00″, 심박 140·145·150
      expect(find.text('6′00″'), findsOneWidget);
      expect(find.text('145'), findsOneWidget);
      expect(find.text(RunReportStrings.paceFasterUp), findsOneWidget);
      expect(find.text(RunReportStrings.chartTimeAxis), findsOneWidget);
      // 분 단위 표는 1분 스플릿으로 남는다.
      expect(find.text(RunReportStrings.chartDetails), findsOneWidget);
    });

    testWidgets('tapping and dragging read the value at that moment', (
      tester,
    ) async {
      await pump(tester, AnalysisReport.fromJson(_withSeries(reportFixture())));
      final bar = find.byKey(const Key('run-chart-selection'));
      Finder inBar(String text) =>
          find.descendant(of: bar, matching: find.text(text));
      expect(inBar(RunReportStrings.chartSelectHint), findsOneWidget);

      final plot = find.byKey(const Key('run-chart-pace'));
      await tester.tapAt(tester.getCenter(plot));
      await tester.pumpAndSettle();
      // 600초 러닝의 한가운데 = 300초: 페이스 330초, 심박 145
      expect(inBar('5분 00초'), findsOneWidget);
      expect(inBar('5′30″'), findsOneWidget);
      expect(inBar('145'), findsOneWidget);

      await tester.dragFrom(
        tester.getCenter(plot),
        Offset(tester.getSize(plot).width / 4, 0),
      );
      await tester.pumpAndSettle();
      // 450초: 페이스 360초, 심박 147
      expect(inBar('7분 30초'), findsOneWidget);
      expect(inBar('6′00″'), findsOneWidget);
      expect(inBar('147'), findsOneWidget);
    });

    testWidgets('minute splits select a whole minute', (tester) async {
      await pump(tester, AnalysisReport.fromJson(reportFixture()));
      final plot = find.byKey(const Key('run-chart-pace'));
      final size = tester.getSize(plot);
      await tester.tapAt(
        tester.getTopLeft(plot) + Offset(size.width * .9, size.height / 2),
      );
      await tester.pumpAndSettle();

      // 420초 러닝의 378초 → 6분 스플릿(362초/km)
      final bar = find.byKey(const Key('run-chart-selection'));
      expect(
        find.descendant(
          of: bar,
          matching: find.text(RunReportStrings.minute(6)),
        ),
        findsOneWidget,
      );
      expect(
        find.descendant(of: bar, matching: find.text('6′02″')),
        findsOneWidget,
      );
    });
  });

  group('RunFlowCharts', () {
    testWidgets('the five-second series wins over the minute splits', (
      tester,
    ) async {
      await tester.pumpWidget(
        MaterialApp(
          theme: buildHomeTheme(),
          home: Scaffold(
            body: SingleChildScrollView(
              child: RunFlowCharts(
                report: AnalysisReport.fromJson(_withSeries(reportFixture())),
                liveSplits: const [],
              ),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text(RunReportStrings.chartSeriesHint), findsOneWidget);
      expect(find.text(RunReportStrings.chartHint), findsNothing);
    });
  });
}

/// 10분 동안 5초마다 페이스 330~385초, 심박 140~150.
Map<String, dynamic> _withSeries(Map<String, dynamic> fixture) => {
  ...fixture,
  'report_json': {
    ...(fixture['report_json'] as Map<String, dynamic>),
    'chart_series': [
      for (var t = 5; t <= 600; t += 5)
        {'t': t, 'pace': 330 + t % 60, 'hr': 140 + t ~/ 60},
    ],
  },
};
