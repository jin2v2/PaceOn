import 'package:pacepet_flutter/l10n/app_strings.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/app.dart';
import 'package:pacepet_flutter/screens/run_screen.dart';
import 'package:pacepet_flutter/services/home_repository.dart';
import 'package:pacepet_flutter/theme/pace_theme.dart';
import 'package:pacepet_flutter/widgets/adaptive_shell.dart';

import 'widget_test.dart' show stubNativeChannels;

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUpAll(() async {
    final fontLoader = FontLoader('Pretendard')
      ..addFont(rootBundle.load('assets/fonts/Pretendard-Regular.otf'));
    await fontLoader.load();
    await (FontLoader(
      'MaterialIcons',
    )..addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'))).load();
    await (FontLoader('BarlowCondensed')..addFont(
          rootBundle.load('assets/fonts/BarlowCondensed-SemiBold.ttf'),
        ))
        .load();
  });

  Future<void> pumpPhone(
    WidgetTester tester, {
    HomeScenario scenario = HomeScenario.unset,
    double width = 390,
    double textScale = 1,
  }) async {
    await tester.binding.setSurfaceSize(Size(width, 844));
    tester.platformDispatcher.textScaleFactorTestValue = textScale;
    addTearDown(() => tester.binding.setSurfaceSize(null));
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    await tester.pumpWidget(
      PacePetApp(
        homeRepository: SampleHomeRepository(
          scenario: scenario,
          clock: () => DateTime(2026, 9, 18),
        ),
      ),
    );
    await tester.pump();
    // Decoding bundled PNGs uses real I/O. Wait for rendered images, not only
    // fake animation time, before taking the first golden in a fresh process.
    for (var attempt = 0; attempt < 50; attempt++) {
      await tester.runAsync(
        () => Future<void>.delayed(const Duration(milliseconds: 20)),
      );
      await tester.pump();
      if (tester
          .widgetList<RawImage>(find.byType(RawImage))
          .every((image) => image.image != null)) {
        break;
      }
    }
    expect(
      tester
          .widgetList<RawImage>(find.byType(RawImage))
          .every((image) => image.image != null),
      isTrue,
    );
    await tester.pump(const Duration(milliseconds: 600));
  }

  testWidgets('home visual', (tester) async {
    await pumpPhone(tester);
    await expectLater(
      find.byType(Scaffold).first,
      matchesGoldenFile('goldens/home.png'),
    );
  });

  testWidgets('goal setup visual', (tester) async {
    stubNativeChannels(tester);
    await pumpPhone(tester);
    await tester.ensureVisible(find.byKey(const Key('home-primary-button')));
    await tester.tap(find.byKey(const Key('home-primary-button')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('running-goal-sheet')), findsOneWidget);
    expect(find.text(AppStrings.freeRunTitle), findsNothing);
    await expectLater(
      find.byType(Overlay).first,
      matchesGoldenFile('goldens/goal_setup.png'),
    );
    await tester.tap(find.byTooltip('닫기'));
    await tester.pumpAndSettle();
  });

  for (final scenario in [
    HomeScenario.ready,
    HomeScenario.testingR2,
    HomeScenario.disconnected,
    HomeScenario.analyzing,
  ]) {
    testWidgets('home ${scenario.name} visual', (tester) async {
      await pumpPhone(tester, scenario: scenario);
      await expectLater(
        find.byType(Scaffold).first,
        matchesGoldenFile('goldens/home_${scenario.name}.png'),
      );
    });
  }

  testWidgets('home 360 large text visual', (tester) async {
    await pumpPhone(
      tester,
      scenario: HomeScenario.ready,
      width: 360,
      textScale: 1.5,
    );
    await expectLater(
      find.byType(Scaffold).first,
      matchesGoldenFile('goldens/home_large.png'),
    );
  });

  testWidgets('test guide visual', (tester) async {
    await pumpPhone(tester, scenario: HomeScenario.testingR2);
    await tester.tap(find.text('테스트 안내 보기'));
    await tester.pumpAndSettle();
    await expectLater(
      find.byType(Overlay).first,
      matchesGoldenFile('goldens/home_guide.png'),
    );
  });

  testWidgets('active run visual', (tester) async {
    await tester.binding.setSurfaceSize(const Size(390, 844));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(
      MaterialApp(
        theme: buildPaceTheme(Brightness.dark),
        home: AdaptiveShell(
          index: 1,
          onDestinationSelected: (_) {},
          hideNavigation: true,
          child: RunScreen(
            sessionId: 'visual-run',
            startAtEpochMs: DateTime.now().millisecondsSinceEpoch + 3000,
            onClose: () {},
            onFinished: (_) {},
          ),
        ),
      ),
    );
    await tester.pump(const Duration(milliseconds: 240));
    expect(find.byKey(const Key('run-countdown')), findsOneWidget);
    await expectLater(
      find.byType(Scaffold).first,
      matchesGoldenFile('goldens/run.png'),
    );
  });

  testWidgets('my page visual', (tester) async {
    await pumpPhone(tester);
    await tester.tap(find.text('마이').last);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(find.text('나의 러닝'), findsOneWidget);
    await expectLater(
      find.byType(Scaffold).first,
      matchesGoldenFile('goldens/my_page.png'),
    );
  });

  testWidgets('ranking visual', (tester) async {
    await pumpPhone(tester);
    await tester.tap(find.text('랭킹').last);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(find.text('이번 주 랭킹'), findsOneWidget);
    await expectLater(
      find.byType(Scaffold).first,
      matchesGoldenFile('goldens/ranking.png'),
    );
  });
}
