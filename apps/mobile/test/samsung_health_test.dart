import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/models/imported_run.dart';
import 'package:pacepet_flutter/services/health_import_repository.dart';
import 'package:pacepet_flutter/screens/samsung_health_screen.dart';

import 'health_import_test.dart' show runJson, FakeHealthRepository;

class UnavailableSamsungStatus extends FakeHealthRepository {
  @override
  Future<HealthConnectionStatus> status() async => throw StateError('offline');
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  testWidgets('cached runs remain visible when provider status fails', (
    tester,
  ) async {
    final repository = UnavailableSamsungStatus()
      ..records = [
        ImportedRun.fromJson({...runJson(), 'provider': 'samsung-health'}),
      ];
    await tester.pumpWidget(
      MaterialApp(home: SamsungHealthScreen(repository: repository)),
    );
    await tester.pumpAndSettle();
    await tester.scrollUntilVisible(find.text('아침 러닝'), 300);
    expect(find.text('아침 러닝'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
  test('direct SDK summary preserves exact metrics and active duration', () {
    final raw = {
      ...runJson(),
      'provider': 'samsung-health',
      'sourceModifiedAt': null,
      'activeDurationMillis': 1427123,
      'distanceMeters': 3026.071,
      'sourceData': {
        'uid': 'original-id',
        'session': {'duration': 'PT23M47.123S'},
      },
    };
    final run = ImportedRun.fromJson(raw);
    expect(run.durationLabel, '23분 47초');
    expect(run.elapsedSeconds, 1800);
    expect(run.activeDurationMillis, 1427123);
    expect(run.distanceMeters, 3026.071);
    expect(run.sourceModifiedAt, isNull);
    expect(run.sourceData, raw['sourceData']);
    expect(
      () => ImportedRun.fromJson({...raw, 'activeDurationMillis': -1}),
      throwsFormatException,
    );
  });
  test('direct repository uses Samsung channel with all-time window', () async {
    final calls = <MethodCall>[];
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(
      NativeSamsungHealthImportRepository.samsungChannel,
      (call) async {
        calls.add(call);
        return call.method == 'listRuns'
            ? [
                jsonEncode({...runJson(), 'provider': 'samsung-health'}),
              ]
            : {'read': 1, 'added': 1, 'updated': 0, 'removed': 0};
      },
    );
    addTearDown(
      () => messenger.setMockMethodCallHandler(
        NativeSamsungHealthImportRepository.samsungChannel,
        null,
      ),
    );
    const repository = NativeSamsungHealthImportRepository();
    expect((await repository.listRuns()).single.direct, true);
    await repository.importRuns(0);
    expect(calls.last.arguments, {'days': 0});
  });
  testWidgets(
    'direct import needs exercise permission and no HC history permission',
    (tester) async {
      final repo = FakeHealthRepository();
      await tester.pumpWidget(
        MaterialApp(home: SamsungHealthScreen(repository: repo)),
      );
      await tester.pumpAndSettle();
      final button = find.byKey(const Key('samsung-import'));
      expect(repo.imports, 0);
      await tester.tap(button);
      await tester.pumpAndSettle();
      expect(repo.requests, 0);
      await tester.tap(find.text('확인하고 권한 설정'));
      await tester.pumpAndSettle();
      expect(repo.requests, 1);
      expect(repo.historyRequested, false);
      await tester.ensureVisible(button);
      await tester.tap(button);
      await tester.pumpAndSettle();
      expect(repo.imports, 1);
      expect(find.text('연결 해제'), findsNothing);
    },
  );
}
