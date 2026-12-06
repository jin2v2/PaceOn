import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/l10n/app_strings.dart';
import 'package:pacepet_flutter/screens/initial_test_completion_screen.dart';

void main() {
  testWidgets('third test completion offers the first prescribed goal', (
    tester,
  ) async {
    bool? result;
    await tester.pumpWidget(
      MaterialApp(
        home: Builder(
          builder: (context) => FilledButton(
            onPressed: () async {
              result = await Navigator.of(context).push<bool>(
                MaterialPageRoute(
                  builder: (_) => const InitialTestCompletionScreen(),
                ),
              );
            },
            child: const Text('open'),
          ),
        ),
      ),
    );

    await tester.tap(find.text('open'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 1200));

    expect(find.text(AppStrings.initialTestCompleteTitle), findsOneWidget);
    expect(find.text(AppStrings.initialTestCompleteBody), findsOneWidget);
    expect(find.text(AppStrings.prepareFirstGoal), findsOneWidget);

    await tester.tap(find.byKey(const Key('prepare-first-goal')));
    await tester.pumpAndSettle();
    expect(result, isTrue);
  });

  testWidgets('completion stays usable on a narrow screen with large text', (
    tester,
  ) async {
    await tester.binding.setSurfaceSize(const Size(320, 568));
    addTearDown(() => tester.binding.setSurfaceSize(null));

    await tester.pumpWidget(
      MaterialApp(
        builder: (context, child) => MediaQuery(
          data: MediaQuery.of(context).copyWith(
            textScaler: const TextScaler.linear(2),
            disableAnimations: true,
          ),
          child: child!,
        ),
        home: const InitialTestCompletionScreen(),
      ),
    );
    await tester.pump();

    expect(tester.takeException(), isNull);
    expect(find.byKey(const Key('prepare-first-goal')), findsOneWidget);
    await tester.scrollUntilVisible(
      find.byKey(const Key('prepare-first-goal')),
      300,
      scrollable: find.byType(Scrollable),
    );
    expect(tester.takeException(), isNull);
  });
}
