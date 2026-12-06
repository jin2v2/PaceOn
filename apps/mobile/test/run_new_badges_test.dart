import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/l10n/run_report_strings.dart';
import 'package:pacepet_flutter/models/run_history_entry.dart';
import 'package:pacepet_flutter/models/run_ai_comment.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/services/running_repository.dart';
import 'package:pacepet_flutter/services/sensor_consent_repository.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/badge_image.dart';
import 'package:pacepet_flutter/widgets/running/run_summary_card.dart';

import 'running_test.dart'
    show FakeRunningApi, FakeRunningWatch, MemoryRunStore;

class _BadgeRunningApi extends FakeRunningApi implements RunningBadgeApi {
  int badgeCalls = 0;
  bool failBadges = false;
  List<Map<String, dynamic>> badgeResponse = const [
    {
      'badge_code': 'FIRST_RUN',
      'name': '첫걸음',
      'category': 'RUN',
      'earned_at': '2026-09-18T01:02:03Z',
    },
  ];

  @override
  Future<AnalysisReport> report(String id) async => AnalysisReport(
    status: RunDelivery.ready,
    runId: id,
    payload: const {'summary': <String, Object>{}},
  );

  @override
  Future<List<Map<String, dynamic>>> newBadges(String serverId) async {
    badgeCalls++;
    if (failBadges) throw StateError('offline');
    return badgeResponse;
  }
}

class _SlowBadgeCommentApi extends _BadgeRunningApi
    implements RunningAiCommentApi {
  final badges = Completer<List<Map<String, dynamic>>>();
  int commentCalls = 0;

  @override
  Future<List<Map<String, dynamic>>> newBadges(String serverId) {
    badgeCalls++;
    return badges.future;
  }

  @override
  Future<RunAiComment> aiComment(String serverId) async {
    commentCalls++;
    return RunAiComment(runId: serverId, status: AiCommentStatus.pending);
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('ready run loads new badges once and persists them', () async {
    final store = MemoryRunStore();
    final watch = FakeRunningWatch();
    final api = _BadgeRunningApi()..configured = false;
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
    store.consentRepository.value = const SensorConsent(
      version: SensorConsent.currentVersion,
      acceptedAt: 1,
    );
    final readyReport = await api.report('server-run-150');
    await store.save({
      'sessionId': 'run-150',
      'serverId': 'server-run-150',
      'phase': 'ended',
      'goal': const RunningGoal().toJson(),
      'consent': true,
      'endSent': true,
      'analysisReport': readyReport.toJson(),
    });
    await controller.initialize(restoreId: 'run-150');
    controller.photo = RunPhotoSnapshot(
      sessionId: 'run-150',
      seconds: 600,
      distanceMeters: 2000,
    );
    store.packets = [
      {'sequence': 1, 'isFinal': true, 'raw': <String, dynamic>{}},
    ];
    api.configured = true;

    await controller.sync();
    for (var i = 0; i < 20 && !controller.newBadgesLoaded; i++) {
      await Future<void>.delayed(Duration.zero);
    }

    expect(api.badgeCalls, 1);
    expect(controller.delivery, RunDelivery.ready);
    expect(controller.newBadgesLoaded, isTrue);
    expect(controller.newBadges.single['badge_code'], 'FIRST_RUN');
    expect(
      (store.documents['run-150']!['newBadges'] as List).single,
      containsPair('name', '첫걸음'),
    );

    await controller.sync();
    expect(api.badgeCalls, 1);
  });

  test('badge failure keeps the ready report and can be retried', () async {
    final store = MemoryRunStore();
    final watch = FakeRunningWatch();
    final api = _BadgeRunningApi()..failBadges = true;
    final controller =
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
    addTearDown(() async {
      controller.dispose();
      await watch.stream.close();
    });

    await controller.retryNewBadges();

    expect(controller.delivery, RunDelivery.ready);
    expect(controller.newBadgesFailed, isTrue);
    expect(controller.newBadgesLoaded, isFalse);

    api.failBadges = false;
    await controller.retryNewBadges();

    expect(api.badgeCalls, 2);
    expect(controller.newBadgesFailed, isFalse);
    expect(controller.newBadgesLoaded, isTrue);
    expect(controller.newBadges.single['name'], '첫걸음');
  });

  test('restored ready report loads badges without a local photo', () async {
    final store = MemoryRunStore();
    final watch = FakeRunningWatch();
    final api = _BadgeRunningApi();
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
    final readyReport = await api.report('server-run-150');
    await store.save({
      'sessionId': 'run-150',
      'serverId': 'server-run-150',
      'phase': 'ended',
      'goal': const RunningGoal().toJson(),
      'analysisReport': readyReport.toJson(),
    });

    await controller.initialize(restoreId: 'run-150');
    await Future<void>.delayed(Duration.zero);

    expect(controller.photo, isNull);
    expect(api.badgeCalls, 1);
    expect(controller.newBadgesLoaded, isTrue);
  });

  test(
    'server-only history loads badges after its report becomes ready',
    () async {
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final api = _BadgeRunningApi();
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

      await controller.openHistory(
        'server-run-150',
        serverEntry: RunHistoryEntry.fromApi(const {
          'run_id': 'server-run-150',
          'run_type': 'FREE',
          'duration_s': 600,
          'distance_m': 2000,
          'report_status': 'COMPLETED',
        }),
      );

      for (var i = 0; i < 20 && !controller.newBadgesLoaded; i++) {
        await Future<void>.delayed(Duration.zero);
      }

      expect(controller.delivery, RunDelivery.ready);
      expect(api.badgeCalls, 1);
      expect(controller.newBadgesLoaded, isTrue);
      expect(controller.newBadges.single['badge_code'], 'FIRST_RUN');
    },
  );

  test(
    'history starts AI lookup while the badge request is still pending',
    () async {
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final api = _SlowBadgeCommentApi();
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

      await controller.openHistory(
        'server-run-150',
        serverEntry: RunHistoryEntry.fromApi(const {
          'run_id': 'server-run-150',
          'run_type': 'FREE',
          'duration_s': 600,
          'distance_m': 2000,
          'report_status': 'COMPLETED',
        }),
      );
      await Future<void>.delayed(Duration.zero);

      expect(controller.delivery, RunDelivery.ready);
      expect(api.badgeCalls, 1);
      expect(controller.newBadgesLoading, isTrue);
      expect(api.commentCalls, 1);
      expect(controller.aiCommentPending, isTrue);
      api.badges.complete(const []);
    },
  );

  testWidgets(
    'new badge card uses the named asset without small-screen overflow',
    (tester) async {
      await tester.binding.setSurfaceSize(const Size(320, 568));
      addTearDown(() => tester.binding.setSurfaceSize(null));
      await tester.pumpWidget(
        MaterialApp(
          theme: buildHomeTheme(),
          home: MediaQuery(
            data: const MediaQueryData(textScaler: TextScaler.linear(1.5)),
            child: const Scaffold(
              body: SingleChildScrollView(
                child: RunNewBadgeCard(
                  newBadges: [
                    {
                      'badge_code': 'FIRST_RUN',
                      'name': '첫걸음',
                      'category': 'RUN',
                      'earned_at': '2026-09-18T01:02:03Z',
                    },
                  ],
                ),
              ),
            ),
          ),
        ),
      );
      await tester.pump();

      expect(find.text(RunReportStrings.newBadgesTitle), findsOneWidget);
      expect(find.text('첫걸음'), findsOneWidget);
      expect(find.byType(BadgeImage), findsOneWidget);
      expect(find.byKey(const ValueKey('new-badge-FIRST_RUN')), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );
}
