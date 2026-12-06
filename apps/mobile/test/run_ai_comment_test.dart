import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/l10n/app_strings.dart';
import 'package:pacepet_flutter/l10n/run_report_strings.dart';
import 'package:pacepet_flutter/models/run_ai_comment.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/screens/running/running_goal_sheet.dart';
import 'package:pacepet_flutter/services/running_repository.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/running/run_ai_comment_card.dart';

import 'running_test.dart'
    show FakeRunningApi, FakeRunningWatch, MemoryRunStore;
import 'widget_test.dart' show stubNativeChannels;

class _CommentApi extends FakeRunningApi
    implements RunningAiCommentApi, RunningSuggestionApi {
  int commentCalls = 0;
  int suggestionCalls = 0;
  bool failComment = false;
  RunAiComment response = const RunAiComment(
    runId: 'server-run-150',
    status: AiCommentStatus.ready,
    headline: '계획보다 조금 빠르게, 그래도 끝까지 잘 달렸어요.',
    sections: {'today': '오늘은 계획대로 달렸어요.'},
  );
  NextSessionSuggestion? suggestion;

  @override
  Future<AnalysisReport> report(String id) async => AnalysisReport(
    status: RunDelivery.ready,
    runId: id,
    payload: const {'summary': <String, Object>{}},
  );

  @override
  Future<RunAiComment> aiComment(String serverId) async {
    commentCalls++;
    if (failComment) throw StateError('offline');
    return response;
  }

  @override
  Future<NextSessionSuggestion?> nextSuggestion() async {
    suggestionCalls++;
    return suggestion;
  }
}

RunningController _endedController(
  MemoryRunStore store,
  FakeRunningWatch watch,
  _CommentApi api,
) =>
    RunningController(
        store: store,
        watch: watch,
        api: api,
        consentRepository: store.consentRepository,
      )
      ..sessionId = 'run-150'
      ..serverId = 'server-run-150'
      ..phase = RunPhase.ended
      ..delivery = RunDelivery.ready
      ..report = const AnalysisReport(
        status: RunDelivery.ready,
        runId: 'server-run-150',
        payload: {'summary': <String, Object>{}},
      );

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('RunAiComment parsing', () {
    test('drops null and unknown sections', () {
      final comment = RunAiComment.fromApi(const {
        'run_id': 'run-1',
        'comment_status': 'READY',
        'comment_json': {
          'headline': ' 잘 달렸어요. ',
          'sections': {
            'today': '오늘은 좋았어요.',
            'character': '  ',
            'vs_usual': null,
            'unknown': '무시한다',
          },
        },
      }, runId: 'run-1');

      expect(comment.status, AiCommentStatus.ready);
      expect(comment.headline, '잘 달렸어요.');
      expect(comment.sections, {'today': '오늘은 좋았어요.'});
      expect(comment.hasBody, isTrue);
    });

    test('pending has no body and is not an error', () {
      final comment = RunAiComment.fromApi(const {
        'run_id': 'run-1',
        'comment_status': 'PENDING',
        'comment_json': null,
      }, runId: 'run-1');

      expect(comment.pending, isTrue);
      expect(comment.hasBody, isFalse);
    });

    test('rejects a mismatched run id, unknown status and bodiless READY', () {
      expect(
        () => RunAiComment.fromApi(const {
          'run_id': 'other',
          'comment_status': 'READY',
        }, runId: 'run-1'),
        throwsFormatException,
      );
      expect(
        () => RunAiComment.fromApi(const {
          'run_id': 'run-1',
          'comment_status': 'DONE',
        }, runId: 'run-1'),
        throwsFormatException,
      );
      expect(
        () => RunAiComment.fromApi(const {
          'run_id': 'run-1',
          'comment_status': 'READY',
          'comment_json': null,
        }, runId: 'run-1'),
        throwsFormatException,
      );
    });

    test('survives a document round trip', () {
      const comment = RunAiComment(
        runId: 'run-1',
        status: AiCommentStatus.ready,
        headline: '좋았어요.',
        sections: {'today': '오늘은 좋았어요.', 'trend': '기록이 좋아지고 있어요.'},
      );
      final restored = RunAiComment.fromJson(comment.toJson());
      expect(restored.status, AiCommentStatus.ready);
      expect(restored.headline, '좋았어요.');
      expect(restored.sections.keys, ['today', 'trend']);
    });
  });

  group('NextSessionSuggestion parsing', () {
    test('maps the zone label and joins the reason with the action', () {
      final suggestion = NextSessionSuggestion.fromApi(const {
        'next_suggestion': {
          'zone_label': '편함',
          'minutes': 30,
          'reason': '최근에 강한 러닝을 했으니',
          'action': '오늘은 편한 강도로 30분만 뛰어볼까요?',
          'generated_at': '2026-09-20T01:02:03Z',
        },
      });

      expect(suggestion!.zoneCode, 'Z2');
      expect(suggestion.minutes, 30);
      expect(suggestion.message, '최근에 강한 러닝을 했으니 오늘은 편한 강도로 30분만 뛰어볼까요?');
    });

    test('an absent suggestion is null, not an error', () {
      expect(
        NextSessionSuggestion.fromApi(const {'next_suggestion': null}),
        isNull,
      );
    });

    test('a reasonless suggestion shows the action alone', () {
      final suggestion = NextSessionSuggestion.fromApi(const {
        'next_suggestion': {
          'zone_label': '보통',
          'minutes': 40,
          'action': '40분만 뛰어볼까요?',
        },
      });
      expect(suggestion!.message, '40분만 뛰어볼까요?');
      expect(suggestion.zoneCode, 'Z3');
    });

    test('rejects a malformed suggestion', () {
      expect(
        () => NextSessionSuggestion.fromApi(const {
          'next_suggestion': {'zone_label': '편함', 'minutes': 0, 'action': 'x'},
        }),
        throwsFormatException,
      );
    });
  });

  group('controller', () {
    test('loads the comment once and persists a ready one', () async {
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final api = _CommentApi();
      final controller = _endedController(store, watch, api);
      addTearDown(() async {
        controller.dispose();
        await watch.stream.close();
      });

      await controller.retryAiComment();

      expect(api.commentCalls, 1);
      expect(controller.aiComment?.headline, isNotNull);
      expect(controller.aiCommentFailed, isFalse);
      expect(
        (store.documents['run-150']?['aiComment'] as Map?)?['status'],
        'READY',
      );
    });

    test('a failed fetch keeps the report and can be retried', () async {
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final api = _CommentApi()..failComment = true;
      final controller = _endedController(store, watch, api);
      addTearDown(() async {
        controller.dispose();
        await watch.stream.close();
      });

      await controller.retryAiComment();

      expect(controller.delivery, RunDelivery.ready);
      expect(controller.aiCommentFailed, isTrue);
      expect(controller.aiComment, isNull);

      api.failComment = false;
      await controller.retryAiComment();

      expect(api.commentCalls, 2);
      expect(controller.aiCommentFailed, isFalse);
      expect(controller.aiComment?.status, AiCommentStatus.ready);
    });

    test('a pending comment is kept out of the saved document', () async {
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final api = _CommentApi()
        ..response = const RunAiComment(
          runId: 'server-run-150',
          status: AiCommentStatus.pending,
        );
      final controller = _endedController(store, watch, api);
      addTearDown(() async {
        controller.dispose();
        await watch.stream.close();
      });

      await controller.retryAiComment();

      expect(controller.aiCommentPending, isTrue);
      expect(store.documents['run-150']?['aiComment'], isNull);
    });

    testWidgets('pending polls back off and stop after leaving the screen', (
      tester,
    ) async {
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final api = _CommentApi()
        ..response = const RunAiComment(
          runId: 'server-run-150',
          status: AiCommentStatus.pending,
        );
      final controller = _endedController(store, watch, api);
      addTearDown(() async {
        controller.dispose();
        await watch.stream.close();
      });

      await controller.retryAiComment();
      expect(api.commentCalls, 1);
      await tester.pump(const Duration(seconds: 1));
      expect(api.commentCalls, 1);
      await tester.pump(const Duration(seconds: 1));
      expect(api.commentCalls, 2);
      await tester.pump(const Duration(seconds: 3));
      expect(api.commentCalls, 2);
      await tester.pump(const Duration(seconds: 1));
      expect(api.commentCalls, 3);

      controller.pauseAiCommentPolling();
      await tester.pump(const Duration(seconds: 30));
      expect(api.commentCalls, 3);
      controller.resumeAiCommentPolling();
      expect(api.commentCalls, 4);
      controller.pauseAiCommentPolling();
    });

    testWidgets('pending poll limit permits a manual check', (tester) async {
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final api = _CommentApi()
        ..response = const RunAiComment(
          runId: 'server-run-150',
          status: AiCommentStatus.pending,
        );
      final controller = _endedController(store, watch, api);
      addTearDown(() async {
        controller.dispose();
        await watch.stream.close();
      });

      await controller.retryAiComment();
      for (final delay in [2, 4, 8, 12, 16]) {
        await tester.pump(Duration(seconds: delay));
      }
      expect(api.commentCalls, 6);
      expect(controller.aiCommentPollExhausted, isTrue);
      await tester.pump(const Duration(seconds: 60));
      expect(api.commentCalls, 6);

      api.response = const RunAiComment(
        runId: 'server-run-150',
        status: AiCommentStatus.ready,
        headline: 'Analysis ready',
      );
      await controller.retryAiComment();
      expect(api.commentCalls, 7);
      expect(controller.aiComment?.headline, 'Analysis ready');
      expect(controller.aiCommentPollExhausted, isFalse);
    });

    test('a ready comment invalidates the cached suggestion', () async {
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final api = _CommentApi()
        ..suggestion = const NextSessionSuggestion(
          zoneLabel: '편함',
          minutes: 30,
          action: '30분만 뛰어볼까요?',
        );
      final controller = _endedController(store, watch, api);
      addTearDown(() async {
        controller.dispose();
        await watch.stream.close();
      });

      await controller.loadNextSuggestion();
      expect(api.suggestionCalls, 1);

      // 해설과 제안은 같은 파이프라인에서 함께 쓰인다.
      await controller.retryAiComment();
      api.suggestion = const NextSessionSuggestion(
        zoneLabel: '보통',
        minutes: 40,
        action: '40분만 뛰어볼까요?',
      );
      await controller.loadNextSuggestion();

      expect(api.suggestionCalls, 2);
      expect(controller.nextSuggestion?.minutes, 40);
    });

    test('viewing history never writes a local session document', () async {
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final api = _CommentApi();
      final controller = _endedController(store, watch, api)
        ..viewingHistory = true
        ..nextSuggestion = const NextSessionSuggestion(
          zoneLabel: '편함',
          minutes: 30,
          action: '30분만 뛰어볼까요?',
        );
      addTearDown(() async {
        controller.dispose();
        await watch.stream.close();
      });

      await controller.retryAiComment();

      expect(controller.aiComment?.status, AiCommentStatus.ready);
      // 서버에만 있는 과거 러닝이 로컬 세션으로 되살아나면 안 된다.
      expect(store.documents['run-150'], isNull);
      // 과거 러닝의 해설은 새 제안을 뜻하지 않는다.
      expect(controller.nextSuggestion?.minutes, 30);
    });

    test('the suggestion is read once and failures stay silent', () async {
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final api = _CommentApi()
        ..suggestion = const NextSessionSuggestion(
          zoneLabel: '편함',
          minutes: 30,
          action: '30분만 뛰어볼까요?',
        );
      final controller = _endedController(store, watch, api);
      addTearDown(() async {
        controller.dispose();
        await watch.stream.close();
      });

      await controller.loadNextSuggestion();
      await controller.loadNextSuggestion();

      expect(api.suggestionCalls, 1);
      expect(controller.nextSuggestion?.minutes, 30);
    });
  });

  group('widget', () {
    Future<void> pump(WidgetTester tester, Widget child) => tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: Scaffold(body: child),
      ),
    );

    testWidgets('renders only the sections the server sent', (tester) async {
      await pump(
        tester,
        const RunAiCommentCard(
          comment: RunAiComment(
            runId: 'run-1',
            status: AiCommentStatus.ready,
            headline: '잘 달렸어요.',
            sections: {'today': '오늘은 좋았어요.'},
          ),
        ),
      );

      expect(find.text('잘 달렸어요.'), findsOneWidget);
      expect(
        find.text(RunReportStrings.aiCommentSections['today']!),
        findsOneWidget,
      );
      expect(
        find.text(RunReportStrings.aiCommentSections['vs_usual']!),
        findsNothing,
      );
    });

    testWidgets('pending shows the skeleton, FAILED hides the area', (
      tester,
    ) async {
      await pump(
        tester,
        const RunAiCommentCard(
          comment: RunAiComment(
            runId: 'run-1',
            status: AiCommentStatus.pending,
          ),
        ),
      );
      expect(find.text(RunReportStrings.aiCommentPending), findsOneWidget);

      await pump(
        tester,
        const RunAiCommentCard(
          comment: RunAiComment(runId: 'run-1', status: AiCommentStatus.failed),
        ),
      );
      expect(find.byKey(const Key('ai-comment-body')), findsNothing);
      expect(find.text(RunReportStrings.aiComment), findsNothing);
    });

    testWidgets('a fetch failure offers a retry', (tester) async {
      var retried = false;
      await pump(
        tester,
        RunAiCommentCard(
          comment: null,
          failed: true,
          onRetry: () => retried = true,
        ),
      );

      await tester.tap(find.byKey(const Key('ai-comment-retry')));
      expect(retried, isTrue);
    });

    testWidgets('a delayed pending comment offers a manual retry', (
      tester,
    ) async {
      var retried = false;
      await pump(
        tester,
        RunAiCommentCard(
          comment: const RunAiComment(
            runId: 'run-1',
            status: AiCommentStatus.pending,
          ),
          pollExhausted: true,
          onRetry: () => retried = true,
        ),
      );

      expect(find.text(RunReportStrings.aiCommentDelayed), findsOneWidget);
      await tester.tap(find.byKey(const Key('ai-comment-retry')));
      expect(retried, isTrue);
    });

    testWidgets('the goal sheet applies the suggested zone and minutes', (
      tester,
    ) async {
      stubNativeChannels(tester);
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final api = _CommentApi()
        ..suggestion = const NextSessionSuggestion(
          zoneLabel: '보통',
          minutes: 40,
          reason: '최근에 강한 러닝을 했으니',
          action: '오늘은 40분만 뛰어볼까요?',
        );
      final controller = RunningController(
        store: store,
        watch: watch,
        api: api,
        consentRepository: store.consentRepository,
      );
      addTearDown(() async {
        controller.dispose();
        await watch.stream.close();
      });
      await controller.initialize();
      await controller.loadNextSuggestion();

      await tester.pumpWidget(
        MaterialApp(
          theme: buildHomeTheme(),
          home: Builder(
            builder: (context) => Scaffold(
              body: TextButton(
                onPressed: () => showRunningGoal(context, controller),
                child: const Text('open'),
              ),
            ),
          ),
        ),
      );
      await tester.tap(find.text('open'));
      await tester.pumpAndSettle();

      expect(find.byKey(const Key('next-suggestion-card')), findsOneWidget);
      await tester.tap(find.byKey(const Key('apply-next-suggestion')));
      await tester.pumpAndSettle();

      expect(find.text(RunReportStrings.nextSuggestionMatched), findsOneWidget);
      final summary = tester.widget<Text>(
        find.byKey(const Key('goal-selection-summary')),
      );
      expect(
        summary.data,
        AppStrings.goalSummary(40, AppStrings.intensityLabel('Z3')),
      );

      // 적용한 뒤 강도를 직접 바꾸면 더 이상 제안과 같은 목표가 아니다.
      final scroll = find.descendant(
        of: find.byKey(const Key('goal-scroll')),
        matching: find.byType(Scrollable),
      );
      final z2 = find.byKey(const ValueKey('goal-intensity-Z2'));
      await tester.scrollUntilVisible(z2, 140, scrollable: scroll);
      tester.widget<InkWell>(z2).onTap!();
      await tester.pump();

      expect(
        tester
            .widget<Text>(find.byKey(const Key('goal-selection-summary')))
            .data,
        AppStrings.goalSummary(40, AppStrings.intensityLabel('Z2')),
      );
      final apply = find.byKey(const Key('apply-next-suggestion'));
      await tester.scrollUntilVisible(apply, -140, scrollable: scroll);
      expect(find.text(RunReportStrings.nextSuggestionMatched), findsNothing);
      expect(apply, findsOneWidget);
    });
  });
}
