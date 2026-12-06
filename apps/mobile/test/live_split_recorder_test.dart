import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/l10n/run_report_strings.dart';
import 'package:pacepet_flutter/services/live_split_recorder.dart';
import 'package:pacepet_flutter/services/running_repository.dart';
import 'package:pacepet_flutter/services/wear_sync_service.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/running/run_report_charts.dart';

import 'fixtures/run_report_fixture.dart';

/// 초 단위 누적 표본. 페이스를 맞추기 위해 거리와 시간을 함께 올린다.
WearMetricsEvent sample({
  required int sequence,
  required int activeSeconds,
  required double meters,
  double? heartRate,
  bool isFinal = false,
  String? exerciseState,
}) => WearMetricsEvent(
  sessionId: 'run',
  sequence: sequence,
  displayAtEpochMs: activeSeconds * 1000,
  distanceMeters: meters,
  activeDurationSeconds: activeSeconds,
  isMoving: true,
  isFinal: isFinal,
  heartRateBpm: heartRate,
  exerciseState: exerciseState,
);

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('LiveSplitRecorder', () {
    test('folds seconds into minutes numbered from one', () {
      final recorder = LiveSplitRecorder();
      // 5분/km 를 3분 동안. 1분에 200m.
      for (var second = 10; second <= 180; second += 10) {
        recorder.observe(
          sample(
            sequence: second,
            activeSeconds: second,
            meters: second * (200 / 60),
            heartRate: 150,
          ),
        );
      }
      final splits = recorder.splits;
      expect(splits.map((s) => s.minute), [1, 2, 3]);
      for (final split in splits) {
        expect(split.pace, closeTo(300, 1));
        expect(split.heartRate, closeTo(150, .01));
      }
    });

    test('pace comes from distance over time, not averaged samples', () {
      final recorder = LiveSplitRecorder();
      // 한 분 안에서 앞 30초는 빠르게, 뒤 30초는 느리게 달린다. 순간 페이스를
      // 산술평균하면 실제보다 빨라 보인다.
      recorder.observe(sample(sequence: 1, activeSeconds: 30, meters: 150));
      recorder.observe(sample(sequence: 2, activeSeconds: 60, meters: 200));
      // 60초에 200m => 300초/km.
      expect(recorder.splits.single.pace, closeTo(300, 1));
    });

    test('a gap spreads over the minutes it spans', () {
      final recorder = LiveSplitRecorder();
      recorder.observe(sample(sequence: 1, activeSeconds: 30, meters: 100));
      // 2분 구간의 표본이 통째로 빠졌다. 30초에서 150초까지의 구간을 걸친
      // 세 분에 시간 비율로 나눠야 어느 한 분도 부풀지 않는다.
      recorder.observe(sample(sequence: 2, activeSeconds: 150, meters: 500));
      final byMinute = {
        for (final split in recorder.splits) split.minute: split,
      };
      expect(byMinute.keys, [1, 2, 3]);
      for (final split in byMinute.values) {
        expect(split.pace, closeTo(300, 1));
      }
    });

    test('a delayed heart-rate sample fills every minute it spans', () {
      final recorder = LiveSplitRecorder();
      recorder.observe(
        sample(sequence: 1, activeSeconds: 30, meters: 100, heartRate: 120),
      );
      recorder.observe(
        sample(sequence: 2, activeSeconds: 150, meters: 500, heartRate: 150),
      );

      final byMinute = {
        for (final split in recorder.splits) split.minute: split,
      };
      expect(byMinute.keys, [1, 2, 3]);
      expect(byMinute[1]!.heartRate, closeTo(135, .01));
      expect(byMinute[2]!.heartRate, closeTo(150, .01));
      expect(byMinute[3]!.heartRate, closeTo(150, .01));
    });

    test('a sample on a minute boundary belongs to the minute just ended', () {
      final recorder = LiveSplitRecorder();
      // 정확히 3분을 달렸다. 4분 칸이 생기면 안 된다.
      for (var second = 60; second <= 180; second += 60) {
        recorder.observe(
          sample(
            sequence: second,
            activeSeconds: second,
            meters: second * (200 / 60),
            heartRate: 150,
          ),
        );
      }
      expect(recorder.splits.map((s) => s.minute), [1, 2, 3]);
    });

    test('drops values outside a plausible range', () {
      final recorder = LiveSplitRecorder();
      // 1분에 10km => 6초/km. 사람이 낼 수 없는 값이라 버린다.
      recorder.observe(
        sample(sequence: 1, activeSeconds: 60, meters: 10000, heartRate: 300),
      );
      expect(recorder.splits, isEmpty);
    });

    test('a rewound sample re-anchors instead of reversing the pace', () {
      final recorder = LiveSplitRecorder();
      recorder.observe(sample(sequence: 1, activeSeconds: 60, meters: 200));
      recorder.observe(sample(sequence: 2, activeSeconds: 30, meters: 100));
      recorder.observe(sample(sequence: 3, activeSeconds: 90, meters: 300));
      for (final split in recorder.splits) {
        expect(split.pace == null || split.pace! > 0, isTrue);
      }
    });

    test('survives a restart without collapsing the run into one minute', () {
      final recorder = LiveSplitRecorder();
      for (var second = 30; second <= 120; second += 30) {
        recorder.observe(
          sample(
            sequence: second,
            activeSeconds: second,
            meters: second * (200 / 60),
            heartRate: 140,
          ),
        );
      }
      final restored = LiveSplitRecorder.fromJson(recorder.toJson());
      expect(restored.splits.map((s) => s.minute), [1, 2]);

      // 재시작 뒤 첫 표본은 기준점만 잡는다. 러닝 전체가 한 칸에 몰리지 않는다.
      restored.observe(sample(sequence: 200, activeSeconds: 200, meters: 700));
      restored.observe(sample(sequence: 210, activeSeconds: 210, meters: 730));
      final byMinute = {
        for (final split in restored.splits) split.minute: split,
      };
      expect(byMinute[1]!.pace, closeTo(300, 1));
      expect(byMinute[4]!.pace, closeTo(333, 5));
    });

    test('clear forgets the run', () {
      final recorder = LiveSplitRecorder();
      recorder.observe(sample(sequence: 1, activeSeconds: 60, meters: 200));
      expect(recorder.isEmpty, isFalse);
      recorder.clear();
      expect(recorder.isEmpty, isTrue);
      expect(recorder.toJson(), isEmpty);
    });

    test('keeps heart rate for a minute with no usable distance', () {
      final recorder = LiveSplitRecorder();
      recorder.observe(
        sample(sequence: 1, activeSeconds: 30, meters: 0, heartRate: 96),
      );
      final split = recorder.splits.single;
      expect(split.pace, isNull);
      expect(split.heartRate, closeTo(96, .01));
    });

    test('several samples in one second still count their distance', () {
      final recorder = LiveSplitRecorder();
      const speed = 200 / 60; // 5분/km
      var sequence = 0;
      // 워치는 초당 여러 표본을 보내지만 활동 시간은 초 단위다. 거리는 매 초
      // 0.4초 지점에 갱신되므로 그 초의 첫 표본은 직전 거리를 들고 온다.
      for (var second = 0; second <= 120; second++) {
        final carried = second == 0 ? 0.0 : (second - .6) * speed;
        final updated = (second + .4) * speed;
        for (final meters in [carried, updated, updated]) {
          recorder.observe(
            sample(
              sequence: ++sequence,
              activeSeconds: second,
              meters: meters,
              exerciseState: 'ACTIVE',
            ),
          );
        }
      }
      final splits = recorder.splits;
      expect(splits.map((s) => s.minute), [1, 2]);
      for (final split in splits) {
        expect(split.pace, closeTo(300, 5));
      }
    });

    test('distance that grows while paused is not credited on resume', () {
      final recorder = LiveSplitRecorder();
      const speed = 200 / 60;
      var sequence = 0;
      for (var second = 1; second <= 60; second++) {
        recorder.observe(
          sample(
            sequence: ++sequence,
            activeSeconds: second,
            meters: second * speed,
            exerciseState: 'ACTIVE',
          ),
        );
      }
      // 일시정지 중에는 활동 시간이 멈춘다. 그동안 GPS가 30m 튀었다.
      for (var drift = 5; drift <= 30; drift += 5) {
        recorder.observe(
          sample(
            sequence: ++sequence,
            activeSeconds: 60,
            meters: 200.0 + drift,
            exerciseState: 'USER_PAUSED',
          ),
        );
      }
      for (var second = 61; second <= 120; second++) {
        recorder.observe(
          sample(
            sequence: ++sequence,
            activeSeconds: second,
            meters: 230 + (second - 60) * speed,
            exerciseState: 'ACTIVE',
          ),
        );
      }
      final byMinute = {
        for (final split in recorder.splits) split.minute: split,
      };
      expect(byMinute[1]!.pace, closeTo(300, 1));
      expect(byMinute[2]!.pace, closeTo(300, 1));
    });
  });

  group('RunFlowCharts', () {
    Future<void> pump(
      WidgetTester tester, {
      AnalysisReport? report,
      List<ReportSplit> live = const [],
    }) async {
      await tester.pumpWidget(
        MaterialApp(
          theme: buildHomeTheme(),
          home: Scaffold(
            body: SingleChildScrollView(
              child: RunFlowCharts(report: report, liveSplits: live),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
    }

    testWidgets('draws device values before the server answers', (
      tester,
    ) async {
      await pump(
        tester,
        live: [
          const ReportSplit({'min': 1, 'pace': 320.0, 'hr': 148.0}),
          const ReportSplit({'min': 2, 'pace': 310.0, 'hr': 152.0}),
        ],
      );

      expect(find.text(RunReportStrings.paceChart), findsOneWidget);
      // 값이 바뀔 수 있다는 사실을 화면에 적어 둔다.
      expect(find.text(RunReportStrings.chartProvisionalHint), findsOneWidget);
      expect(find.text(RunReportStrings.chartHint), findsNothing);
    });

    testWidgets('the server report wins once it is ready', (tester) async {
      await pump(
        tester,
        report: AnalysisReport.fromJson(reportFixture()),
        live: [
          const ReportSplit({'min': 1, 'pace': 999.0}),
        ],
      );

      expect(find.text(RunReportStrings.chartHint), findsOneWidget);
      expect(find.text(RunReportStrings.chartProvisionalHint), findsNothing);
    });

    testWidgets('takes no room when there is nothing to draw', (tester) async {
      await pump(tester);
      expect(find.text(RunReportStrings.paceChart), findsNothing);
      expect(find.text(RunReportStrings.chartEmpty), findsNothing);
    });
  });
}
