import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/l10n/app_strings.dart';
import 'package:pacepet_flutter/l10n/run_report_strings.dart';
import 'package:pacepet_flutter/models/run_ai_comment.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/screens/running/run_completion_screen.dart';
import 'package:pacepet_flutter/services/running_repository.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/running/run_components.dart';
import 'package:pacepet_flutter/widgets/running/run_analysis_content.dart';
import 'package:pacepet_flutter/widgets/running/run_analysis_panel.dart';
import 'package:pacepet_flutter/widgets/running/run_summary_card.dart';
import 'package:pacepet_flutter/widgets/running/rpe_card.dart';

import 'fixtures/run_report_fixture.dart';
import 'running_test.dart'
    show MemoryRunStore, FakeRunningWatch, FakeRunningApi;

class ReportApi extends FakeRunningApi {
  AnalysisReport response = AnalysisReport.fromJson(reportFixture());
  @override
  Future<AnalysisReport> report(String id) async => response;
}

/// 리포트 리비전을 테스트가 직접 올릴 수 있는 API.
class RpeRevisionApi extends FakeRunningApi {
  RpeRevisionApi() {
    rpeReprocessing = true;
  }
  int revision = 1;
  int reportCalls = 0;
  @override
  Future<AnalysisReport> report(String id) async {
    reportCalls++;
    return AnalysisReport.fromJson(reportFixture(revision: revision));
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  late MemoryRunStore store;
  late FakeRunningWatch watch;
  late RunningController controller;
  setUp(() {
    store = MemoryRunStore();
    watch = FakeRunningWatch();
    controller =
        RunningController(
            store: store,
            watch: watch,
            consentRepository: store.consentRepository,
          )
          ..sessionId = 'report-run'
          ..phase = RunPhase.ended;
  });
  tearDown(() async {
    controller.dispose();
    await watch.stream.close();
  });
  Future<void> render(
    WidgetTester tester,
    Widget child, {
    double scale = 1,
  }) async {
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: Scaffold(
          body: MediaQuery(
            data: MediaQueryData(textScaler: TextScaler.linear(scale)),
            child: SingleChildScrollView(child: child),
          ),
        ),
      ),
    );
    await tester.pump();
  }

  test('report envelope preserves revision and null splits', () {
    final report = AnalysisReport.fromJson(reportFixture(revision: 3));
    expect(report.status, RunDelivery.ready);
    expect(report.averagePaceMillis, 368000);
    expect(report.splits[2].pace, isNull);
    expect(report.splits.map((s) => s.minute), [1, 2, 3, 4, 6, 7]);
    expect(report.segments.first.passed, isNull);
    expect(report.segments.last.allowedPaces.first, closeTo(345.6, .001));
    expect(report.segments.last.allowedPaces.last, closeTo(374.4, .001));
    expect(report.pauses.single.startSeconds, 200);
    expect(report.verdictScore, 97.3);
    expect(AnalysisReport.fromJson(report.toJson()).revision, 3);
    expect(
      AnalysisReport.fromJson({'report_status': 'READY'}).status,
      RunDelivery.failed,
    );
  });

  test(
    'ready report survives late metadata, pending response and older revision',
    () async {
      final doc = <String, dynamic>{
        'sessionId': 'report-run',
        'phase': 'ended',
        'goal': const RunningGoal().toJson(),
        'analysisReport': reportFixture(revision: 3),
      };
      await store.save(doc);
      await RunningDocumentWriter.save(store, {
        ...doc,
        'sessionId': 'report-run',
        'analysisReport': reportFixture(revision: 2),
      }, upload: true);
      expect(
        (store.documents['report-run']!['analysisReport']
            as Map)['report_revision'],
        3,
      );
      await RunningDocumentWriter.save(store, {
        ...doc,
        'sessionId': 'report-run',
        'analysisReport': {'report_revision': 3, 'report_status': 'PROCESSING'},
      }, upload: true);
      expect(
        (store.documents['report-run']!['analysisReport']
            as Map)['report_status'],
        'READY',
      );
      await controller.initialize(restoreId: 'report-run');
      expect(controller.report?.revision, 3);
      expect(controller.delivery, RunDelivery.ready);
    },
  );

  test('uploader persists report and rejects another run result', () async {
    final api = ReportApi();
    final doc = <String, dynamic>{
      'sessionId': 'report-run',
      'goal': const RunningGoal().toJson(),
      'phase': 'ended',
    };
    store.packets = [
      {'sequence': 1, 'isFinal': true, 'raw': <String, dynamic>{}},
    ];
    await store.save(doc);
    await RunningUploader(api, store).deliver(doc);
    expect(
      (store.documents['report-run']!['analysisReport']
          as Map)['report_status'],
      'READY',
    );
    api.response = AnalysisReport.fromJson({
      ...reportFixture(),
      'run_id': 'another-user-run',
    });
    await expectLater(
      RunningUploader(api, store).deliver(doc),
      throwsStateError,
    );
  });

  test('a reprocessing RPE waits for a revision past the one it saw', () async {
    final api = RpeRevisionApi();
    final doc = <String, dynamic>{
      'sessionId': 'report-run',
      'goal': const RunningGoal().toJson(),
      'phase': 'ended',
      'rpe': 7,
    };
    store.packets = [
      {'sequence': 1, 'isFinal': true, 'raw': <String, dynamic>{}},
    ];
    await store.save(doc);

    await RunningUploader(api, store).deliver(doc);
    // 재처리 직후에 받은 리비전은 아직 설문값이 빠진 것이다. 기준선이 된다.
    expect(api.rpes, [7]);
    expect(doc[RunningUploader.awaitedRevisionKey], 1);
    expect(
      store.documents['report-run']![RunningUploader.awaitedRevisionKey],
      1,
      reason: '화면 저장이 끼어들어도 남아 있어야 하므로 문서에 실린다',
    );

    // 같은 리비전이 다시 와도 기다림은 끝나지 않는다. READY 는 최종이 아니다.
    await RunningUploader(api, store).deliver(doc);
    expect(doc[RunningUploader.awaitedRevisionKey], 1);
    // 같은 값을 다시 보내지 않는다. 서버는 다른 값일 때만 409 를 낸다.
    expect(api.rpes, [7]);

    api.revision = 2;
    await RunningUploader(api, store).deliver(doc);
    expect(doc.containsKey(RunningUploader.awaitedRevisionKey), isFalse);
    expect(
      store.documents['report-run']!.containsKey(
        RunningUploader.awaitedRevisionKey,
      ),
      isFalse,
    );
  });

  test('an RPE the server did not reprocess is final at once', () async {
    final api = RpeRevisionApi()..rpeReprocessing = false;
    final doc = <String, dynamic>{
      'sessionId': 'report-run',
      'goal': const RunningGoal().toJson(),
      'phase': 'ended',
      'rpe': 4,
    };
    store.packets = [
      {'sequence': 1, 'isFinal': true, 'raw': <String, dynamic>{}},
    ];
    await store.save(doc);

    await RunningUploader(api, store).deliver(doc);

    expect(api.rpes, [4]);
    expect(doc.containsKey(RunningUploader.awaitedRevisionKey), isFalse);
  });

  test('no answer sends nothing and waits for nothing', () async {
    final api = RpeRevisionApi();
    final doc = <String, dynamic>{
      'sessionId': 'report-run',
      'goal': const RunningGoal().toJson(),
      'phase': 'ended',
      'rpe': null,
      'rpeAnswered': true,
    };
    store.packets = [
      {'sequence': 1, 'isFinal': true, 'raw': <String, dynamic>{}},
    ];
    await store.save(doc);

    await RunningUploader(api, store).deliver(doc);

    expect(api.rpes, isEmpty);
    expect(doc.containsKey(RunningUploader.awaitedRevisionKey), isFalse);
    // 설문을 건너뛴 것이 분석을 막지는 않는다.
    expect(
      (store.documents['report-run']!['analysisReport']
          as Map)['report_status'],
      'READY',
    );
  });

  test(
    'RPE skips may be answered later but the first number cannot be replaced',
    () async {
      expect(await controller.answerRpe(null), isTrue);
      expect(await controller.answerRpe(6), isTrue);
      expect(await controller.answerRpe(8), isFalse);
      expect(await controller.answerRpe(null), isFalse);
      expect(controller.rpe, 6);
    },
  );

  testWidgets(
    'immediate summary has time pace heart rate, not duplicate speed',
    (tester) async {
      await render(
        tester,
        RunSummaryCard(
          photo: RunPhotoSnapshot(
            sessionId: 'local',
            seconds: 600,
            distanceMeters: 2000,
          ),
        ),
      );
      expect(find.text('10:00'), findsOneWidget);
      expect(find.text('5′00″'), findsOneWidget);
      expect(find.text('—'), findsOneWidget);
      expect(find.text(RunReportStrings.averageHeartRate), findsOneWidget);
      expect(find.textContaining('km/h'), findsNothing);
    },
  );

  testWidgets(
    'large watch and analysis distance gap is visible in the report',
    (tester) async {
      AnalysisReport reportWithDistance(int meters) {
        final envelope = reportFixture();
        final body = Map<String, dynamic>.from(envelope['report_json'] as Map);
        body['summary'] = {
          ...Map<String, dynamic>.from(body['summary'] as Map),
          'distance_m': meters,
          'duration_s': 1201,
          'avg_pace_sec_km': 15399,
        };
        return AnalysisReport.fromJson({...envelope, 'report_json': body});
      }

      final photo = RunPhotoSnapshot(
        sessionId: 'circular-track-run',
        seconds: 1201,
        distanceMeters: 2760,
      );
      await render(
        tester,
        RunSummaryCard(photo: photo, report: reportWithDistance(80)),
      );

      expect(find.text('0.08'), findsOneWidget);
      expect(
        find.text(RunReportStrings.distanceComparison('2.76', '0.08', '97.1')),
        findsOneWidget,
      );
      expect(
        find.text(RunReportStrings.distanceMismatch('2.76', '0.08')),
        findsOneWidget,
      );

      await render(
        tester,
        RunSummaryCard(photo: photo, report: reportWithDistance(2700)),
      );
      expect(find.byKey(const Key('run-distance-mismatch')), findsNothing);
      expect(find.byKey(const Key('run-distance-comparison')), findsOneWidget);

      await render(
        tester,
        RunSummaryCard(
          photo: RunPhotoSnapshot(
            sessionId: 'outdoor-three-laps',
            seconds: 1200,
            distanceMeters: 2150,
          ),
          report: reportWithDistance(2010),
        ),
      );
      expect(
        find.text(RunReportStrings.distanceComparison('2.15', '2.01', '6.5')),
        findsOneWidget,
      );
      expect(find.byKey(const Key('run-distance-mismatch')), findsNothing);

      await render(
        tester,
        RunSummaryCard(
          photo: RunPhotoSnapshot(
            sessionId: 'server-only',
            seconds: 1200,
            distanceMeters: 2010,
            isWatchMeasurement: false,
          ),
          report: reportWithDistance(2010),
        ),
      );
      expect(find.byKey(const Key('run-distance-comparison')), findsNothing);
    },
  );

  testWidgets(
    'analysis content handles 320px at 200 percent text and hides internals',
    (tester) async {
      await tester.binding.setSurfaceSize(const Size(320, 640));
      addTearDown(() => tester.binding.setSurfaceSize(null));
      await render(
        tester,
        RunAnalysisContent(report: AnalysisReport.fromJson(reportFixture())),
        scale: 2,
      );
      expect(find.text('계획대로'), findsOneWidget);
      expect(find.text(RunReportStrings.notEvaluated), findsOneWidget);
      expect(find.text(RunReportStrings.conditionExcluded), findsOneWidget);
      expect(find.textContaining('97.3'), findsNothing);
      expect(find.textContaining('1.237'), findsNothing);
      expect(find.textContaining('no_update:'), findsNothing);
      expect(find.textContaining('unknown_internal'), findsNothing);
      await tester.drag(
        find.byType(SingleChildScrollView),
        const Offset(0, -1400),
      );
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets('free run hides prescription judgment and comparisons', (
    tester,
  ) async {
    await render(
      tester,
      RunAnalysisContent(
        report: AnalysisReport.fromJson(reportFixture(prescribed: false)),
      ),
    );
    expect(find.text('계획대로'), findsNothing);
    expect(find.text(RunReportStrings.segments), findsNothing);
  });

  testWidgets('waiting transitions to delay and completed report inline', (
    tester,
  ) async {
    controller.delivery = RunDelivery.processing;
    await render(
      tester,
      ListenableBuilder(
        listenable: controller,
        builder: (_, _) => RunAnalysisPanel(controller: controller),
      ),
    );
    expect(find.text(AppStrings.analysisProcessing), findsOneWidget);
    await tester.pump(const Duration(seconds: 31));
    expect(find.text(RunReportStrings.delayed), findsOneWidget);
    controller.report = AnalysisReport.fromJson(reportFixture());
    controller.delivery = RunDelivery.ready;
    await controller.checkWatch();
    await tester.pump();
    expect(find.text('계획대로'), findsOneWidget);
    expect(find.text(RunReportStrings.delayed), findsNothing);
    expect(find.text(RunReportStrings.rpeAgain), findsOneWidget);
    controller.viewingHistory = true;
    await controller.checkWatch();
    await tester.pump();
    expect(find.text(RunReportStrings.rpeAgain), findsNothing);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('completion shows the basic evaluation while AI is pending', (
    tester,
  ) async {
    controller
      ..report = AnalysisReport.fromJson(reportFixture())
      ..delivery = RunDelivery.ready
      ..rpeAnswered = true
      ..aiComment = const RunAiComment(
        runId: 'server-report-run',
        status: AiCommentStatus.pending,
      );
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: Scaffold(body: RunCompletionScreen(controller: controller)),
      ),
    );

    expect(find.byType(RunAnalysisContent), findsOneWidget);
    expect(find.text(RunReportStrings.aiCommentPending), findsOneWidget);
    expect(
      tester.getTopLeft(find.byType(RunAnalysisContent)).dy,
      lessThan(
        tester.getTopLeft(find.text(RunReportStrings.aiCommentPending)).dy,
      ),
    );

    controller.aiComment = const RunAiComment(
      runId: 'server-report-run',
      status: AiCommentStatus.ready,
      headline: 'AI explanation ready',
    );
    await controller.checkWatch();
    await tester.pump();
    expect(find.byType(RunAnalysisContent), findsOneWidget);
    expect(find.text('AI explanation ready'), findsOneWidget);
  });

  testWidgets('a run with no new badge draws no card at all', (tester) async {
    await render(tester, const RunNewBadgeCard());
    // 빈 카드는 무언가 빠진 것처럼 보인다.
    expect(find.byType(RunCard), findsNothing);

    await render(tester, const RunNewBadgeCard(badgesLoading: true));
    expect(find.text(RunReportStrings.newBadgesChecking), findsOneWidget);
  });

  testWidgets('RPE slider shows each description and saves only on confirm', (
    tester,
  ) async {
    await render(tester, RpeCard(controller: controller));
    final slider = find.byKey(const ValueKey('rpe-slider'));
    expect(tester.widget<Slider>(slider).divisions, 10);
    expect(find.text('5/10 · 힘듦'), findsOneWidget);
    await tester.drag(slider, const Offset(-500, 0));
    await tester.pump();
    expect(find.text('0/10 · 전혀 힘들지 않음'), findsOneWidget);
    expect(find.text('휴식과 비슷했어요'), findsOneWidget);
    await tester.drag(slider, const Offset(500, 0));
    await tester.pump();
    expect(find.text('10/10 · 최대한 힘듦'), findsOneWidget);
    expect(find.text('더는 못 뛸 것 같았어요'), findsOneWidget);
    tester.widget<Slider>(slider).onChanged!(4);
    await tester.pump();
    expect(find.text('4/10 · 조금 힘듦'), findsOneWidget);
    expect(find.text('짧은 문장 정도는 말할 수 있었어요'), findsOneWidget);
    expect(controller.rpe, isNull);
    await tester.tap(find.text('체감 강도 4/10 저장'));
    await tester.pumpAndSettle();
    expect(controller.rpe, 4);
    expect(store.documents['report-run']!['rpe'], 4);
  });

  testWidgets('automatic RPE sheet can be swiped away and answered later', (
    tester,
  ) async {
    await render(tester, RunRpePrompt(controller: controller));
    await tester.pumpAndSettle();
    expect(find.byType(BottomSheet), findsOneWidget);
    final sheet = tester.getRect(find.byType(BottomSheet));
    await tester.dragFrom(
      Offset(sheet.center.dx, sheet.top + 12),
      const Offset(0, 900),
    );
    await tester.pumpAndSettle();
    expect(find.byType(BottomSheet), findsNothing);
    expect(controller.rpe, isNull);
    expect(controller.rpeAnswered, isTrue);
    expect(store.documents['report-run']!['rpe'], isNull);
    expect(await controller.answerRpe(6), isTrue);
    expect(controller.rpe, 6);
  });

  testWidgets('RPE sheet stays open after failed save and retries one answer', (
    tester,
  ) async {
    store.fail = true;
    await render(tester, RunRpePrompt(controller: controller));
    await tester.pumpAndSettle();
    final slider = find.byKey(const ValueKey('rpe-slider'));
    tester.widget<Slider>(slider).onChanged!(4);
    await tester.pump();
    await tester.tap(find.text('체감 강도 4/10 저장'));
    await tester.pumpAndSettle();
    expect(find.byType(BottomSheet), findsOneWidget);
    expect(controller.rpe, isNull);
    expect(controller.rpeAnswered, isFalse);
    store.fail = false;
    tester.widget<Slider>(slider).onChanged!(6);
    await tester.pump();
    await tester.tap(find.text('체감 강도 6/10 저장'));
    await tester.pumpAndSettle();
    expect(find.byType(BottomSheet), findsNothing);
    expect(store.documents['report-run']!['rpe'], 6);
  });

  testWidgets(
    'history and an overlaid route do not open an automatic RPE sheet',
    (tester) async {
      controller.viewingHistory = true;
      await render(tester, RunRpePrompt(controller: controller));
      await tester.pumpAndSettle();
      expect(find.byType(BottomSheet), findsNothing);
      controller.viewingHistory = false;
      var showPrompt = false;
      late StateSetter rebuild;
      late BuildContext pageContext;
      await render(
        tester,
        StatefulBuilder(
          builder: (context, setState) {
            rebuild = setState;
            pageContext = context;
            return showPrompt
                ? RunRpePrompt(controller: controller)
                : const SizedBox.shrink();
          },
        ),
      );
      Navigator.of(pageContext).push(
        MaterialPageRoute<void>(
          builder: (_) => const Scaffold(body: Text('photo route')),
        ),
      );
      await tester.pumpAndSettle();
      rebuild(() => showPrompt = true);
      await tester.pumpAndSettle();
      expect(find.text('photo route'), findsOneWidget);
      expect(find.byType(BottomSheet), findsNothing);
      expect(controller.rpeAnswered, isFalse);
    },
  );
}
