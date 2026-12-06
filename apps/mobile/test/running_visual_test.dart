import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/screens/running_tab.dart';
import 'package:pacepet_flutter/screens/run_photo_editor.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/adaptive_shell.dart';
import 'package:pacepet_flutter/services/running_repository.dart';
import 'package:pacepet_flutter/widgets/running/run_analysis_content.dart';
import 'package:pacepet_flutter/widgets/running/rpe_card.dart';

import 'fixtures/run_report_fixture.dart';

import 'running_test.dart'
    show
        MemoryRunStore,
        FakeRunningWatch,
        MemorySensorConsentRepository,
        metric;

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  setUpAll(() async {
    await (FontLoader(
      'Pretendard',
    )..addFont(rootBundle.load('assets/fonts/Pretendard-Regular.otf'))).load();
    await (FontLoader('BarlowCondensed')..addFont(
          rootBundle.load('assets/fonts/BarlowCondensed-SemiBold.ttf'),
        ))
        .load();
    await (FontLoader(
      'MaterialIcons',
    )..addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'))).load();
  });
  testWidgets('complete analysis report visual', (tester) async {
    await tester.binding.setSurfaceSize(const Size(390, 2440));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: Scaffold(
          body: SingleChildScrollView(
            padding: const EdgeInsets.all(22),
            child: RunAnalysisContent(
              report: AnalysisReport.fromJson(reportFixture()),
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/running_analysis.png'),
    );
  });
  testWidgets('full CR10 effort survey visual', (tester) async {
    await tester.binding.setSurfaceSize(const Size(390, 844));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    final watch = FakeRunningWatch();
    final controller = RunningController(watch: watch, store: MemoryRunStore())
      ..phase = RunPhase.ended
      ..sessionId = 'survey';
    addTearDown(controller.dispose);
    addTearDown(watch.stream.close);
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: Scaffold(
          body: Center(child: RpeCard(controller: controller)),
        ),
      ),
    );
    await tester.pumpAndSettle();
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/running_survey.png'),
    );
  });
  for (final phase in [RunPhase.ready, RunPhase.running, RunPhase.ended]) {
    testWidgets('running ${phase.name} visual', (tester) async {
      await tester.binding.setSurfaceSize(const Size(390, 844));
      addTearDown(() => tester.binding.setSurfaceSize(null));
      final watch = FakeRunningWatch();
      final c = RunningController(
        watch: watch,
        store: MemoryRunStore(),
        consentRepository: MemorySensorConsentRepository(),
      );
      addTearDown(c.dispose);
      addTearDown(watch.stream.close);
      await c.setConsent(true);
      c.phase = phase;
      c.connected = true;
      c.sessionId = 'visual';
      if (phase == RunPhase.running) c.metrics = metric('visual', 1);
      if (phase == RunPhase.ended) {
        c.rpeAnswered = true;
        c.photo = RunPhotoSnapshot(
          sessionId: 'visual',
          seconds: 1122,
          distanceMeters: 3020,
          paceMillis: 378000,
          speedMps: 2.65,
        );
        c.delivery = RunDelivery.unavailable;
      }
      await tester.pumpWidget(
        MaterialApp(
          theme: buildHomeTheme(),
          home: AdaptiveShell(
            index: homeDestinationIndex,
            homeStyle: true,
            hideNavigation: true,
            onDestinationSelected: (_) {},
            child: RunningTab(controller: c, onBack: () {}),
          ),
        ),
      );
      for (var i = 0; i < 15; i++) {
        await tester.runAsync(
          () => Future<void>.delayed(const Duration(milliseconds: 20)),
        );
        await tester.pump();
      }
      await expectLater(
        find.byType(Scaffold).first,
        matchesGoldenFile('goldens/running_${phase.name}.png'),
      );
      if (phase == RunPhase.ended) {
        expect(find.byKey(const Key('run-completion-scroll')), findsOneWidget);
        expect(
          find.byKey(const Key('run-history-detail-scroll')),
          findsNothing,
        );
        c.viewingHistory = true;
        await c.checkWatch();
        await tester.pumpAndSettle();
        expect(
          find.byKey(const Key('run-history-detail-scroll')),
          findsOneWidget,
        );
        expect(find.byKey(const Key('run-completion-scroll')), findsNothing);
        expect(find.byKey(const Key('complete-run')), findsNothing);
        await expectLater(
          find.byType(Scaffold).first,
          matchesGoldenFile('goldens/running_history_detail.png'),
        );
      }
      await tester.pumpWidget(const SizedBox.shrink());
    });
  }
  testWidgets('photo stickers drag and preview without analysis API', (
    tester,
  ) async {
    await tester.binding.setSurfaceSize(const Size(390, 844));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    final watch = FakeRunningWatch();
    final c = RunningController(
      watch: watch,
      store: MemoryRunStore(),
      consentRepository: MemorySensorConsentRepository(),
    );
    addTearDown(c.dispose);
    addTearDown(watch.stream.close);
    c.photo = RunPhotoSnapshot(
      sessionId: 'visual',
      seconds: 1122,
      distanceMeters: 3020,
      paceMillis: 378000,
      speedMps: 2.65,
      route: const [
        RunRoutePoint(37.5, 127, 0),
        RunRoutePoint(37.501, 127.003, 1000),
        RunRoutePoint(37.502, 127.002, 2000),
      ],
    );
    // A repository image is only a deterministic camera fixture, never production run data.
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
      const MethodChannel('com.isixs.paceon/run-photo'),
      (call) async => call.method == 'capture'
          ? File('assets/home/coach.png').absolute.path
          : 'content://test/saved',
    );
    addTearDown(
      () => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
        const MethodChannel('com.isixs.paceon/run-photo'),
        null,
      ),
    );
    await tester.pumpWidget(
      MaterialApp(
        home: RunPhotoEditor(
          controller: c,
          photoPath: File('assets/home/coach.png').absolute.path,
        ),
      ),
    );
    await tester.pump();
    for (var i = 0; i < 15; i++) {
      await tester.runAsync(
        () => Future<void>.delayed(const Duration(milliseconds: 20)),
      );
      await tester.pump();
    }
    await tester.tap(find.byKey(const ValueKey('add-distance')));
    await tester.pump();
    expect(find.text('3.02'), findsOneWidget);
    await tester.drag(find.text('3.02'), const Offset(35, -40));
    await tester.pump();
    await tester.tap(find.byKey(const ValueKey('add-route')));
    await tester.pump();
    await tester.tap(find.text('미리보기'));
    await tester.pump();
    expect(find.text('사진 저장'), findsOneWidget);
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/running_photo.png'),
    );
    await tester.pumpWidget(const SizedBox.shrink());
  });
}
