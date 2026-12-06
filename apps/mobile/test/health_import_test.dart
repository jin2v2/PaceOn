import 'dart:async';
import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/models/imported_run.dart';
import 'package:pacepet_flutter/screens/health_connect_screen.dart';
import 'package:pacepet_flutter/screens/running/imported_run_detail_screen.dart';
import 'package:pacepet_flutter/screens/running/running_history_sheet.dart';
import 'package:pacepet_flutter/services/health_import_repository.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';

import 'running_test.dart' show MemoryRunStore, FakeRunningWatch;

Map<String, dynamic> runJson() => {
  'id': 'health-connect:com.sec.android.app.shealth:original-id',
  'source': 'com.sec.android.app.shealth',
  'sourceRecordId': 'original-id',
  'startedAt': 1789452000000,
  'endedAt': 1789453800000,
  'sourceModifiedAt': 1789453800000,
  'importedAt': 1789454800000,
  'elapsedSeconds': 1800,
  'title': '아침 러닝',
  'distanceMeters': null,
  'averageHeartRate': null,
};

class FakeHealthRepository implements HealthImportRepository {
  HealthConnectionStatus connection = const HealthConnectionStatus(
    availability: 'available',
    historySupported: true,
  );
  List<ImportedRun> records = [];
  int requests = 0, imports = 0;
  bool historyRequested = false;
  bool deny = false;
  Completer<void>? pending;
  @override
  Future<HealthConnectionStatus> status() async => connection;
  @override
  Future<HealthConnectionStatus> requestPermissions({
    required bool history,
  }) async {
    requests++;
    historyRequested = history;
    if (!deny) {
      connection = HealthConnectionStatus(
        availability: 'available',
        exercise: true,
        historySupported: true,
        history: history,
      );
    }
    return connection;
  }

  @override
  Future<List<ImportedRun>> listRuns() async => records;
  @override
  Future<HealthImportResult> importRuns(int days) async {
    imports++;
    await pending?.future;
    records = [ImportedRun.fromJson(runJson())];
    return const HealthImportResult(read: 1, added: 1, updated: 0, removed: 0);
  }

  @override
  Future<void> clear() async {
    records = [];
  }

  @override
  Future<void> disconnect() async {
    connection = const HealthConnectionStatus(availability: 'available');
  }

  @override
  Future<void> openSettings() async {}
  @override
  Future<void> openSamsungHealth() async {}
  @override
  Future<void> showRationale() async {}
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  test('external summary preserves source identifiers, real times and missing metrics', () {
    final run = ImportedRun.fromJson(runJson());
    expect(run.sourceRecordId, 'original-id');
    expect(run.startedAt.millisecondsSinceEpoch, 1789452000000);
    expect(run.elapsedSeconds, 1800);
    expect(run.distanceMeters, isNull);
    expect(run.averageHeartRate, isNull);
    expect(
      () => ImportedRun.fromJson({...runJson(), 'source': 'other.app'}),
      throwsFormatException,
    );
    expect(
      () => ImportedRun.fromJson({...runJson(), 'distanceMeters': -1}),
      throwsFormatException,
    );
  });

  test('native repository sends period and decodes persisted records without watch model conversion', () async {
    const repository = NativeHealthImportRepository();
    final calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(NativeHealthImportRepository.channel, (
          call,
        ) async {
          calls.add(call);
          return switch (call.method) {
            'listRuns' => [jsonEncode(runJson())],
            'importRuns' => {'read': 1, 'added': 0, 'updated': 1, 'removed': 0},
            _ => null,
          };
        });
    addTearDown(
      () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(NativeHealthImportRepository.channel, null),
    );
    expect((await repository.listRuns()).single.sourceRecordId, 'original-id');
    expect((await repository.importRuns(90)).updated, 1);
    expect(calls.last.arguments, {'days': 90});
  });

  Future<void> open(WidgetTester tester, FakeHealthRepository repo) async {
    await tester.binding.setSurfaceSize(const Size(390, 844));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: HealthConnectScreen(repository: repo),
      ),
    );
    await tester.pumpAndSettle();
  }

  testWidgets(
    'permission denial does not import; exercise alone permits nullable summary import',
    (tester) async {
      final repo = FakeHealthRepository()..deny = true;
      await open(tester, repo);
      final connect = find.text('연결 / 읽기 권한 허용');
      await tester.ensureVisible(connect);
      await tester.tap(connect);
      await tester.pumpAndSettle();
      expect(
        tester
            .widget<FilledButton>(find.byKey(const Key('health-import')))
            .onPressed,
        isNull,
      );
      expect(repo.imports, 0);
      repo.deny = false;
      await tester.tap(connect);
      await tester.pumpAndSettle();
      final button = find.byKey(const Key('health-import'));
      await tester.ensureVisible(button);
      await tester.tap(button);
      await tester.pumpAndSettle();
      expect(repo.imports, 1);
      final record = find.text('아침 러닝');
      await tester.ensureVisible(record);
      await tester.tap(record);
      await tester.pumpAndSettle();
      expect(find.byType(ImportedRunDetailScreen), findsOneWidget);
      expect(find.text('—'), findsNWidgets(2));
      expect(find.byKey(const Key('create-run-photo')), findsNothing);
    },
  );

  testWidgets(
    'older period requests history permission and import is protected against repeat taps',
    (tester) async {
      final repo = FakeHealthRepository();
      await open(tester, repo);
      await tester.ensureVisible(find.byType(DropdownButtonFormField<int>));
      await tester.tap(find.byType(DropdownButtonFormField<int>));
      await tester.pumpAndSettle();
      await tester.tap(find.text('최근 90일').last);
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.text('연결 / 읽기 권한 허용'));
      await tester.tap(find.text('연결 / 읽기 권한 허용'));
      await tester.pumpAndSettle();
      expect(repo.historyRequested, true);
      repo.pending = Completer<void>();
      final button = find.byKey(const Key('health-import'));
      await tester.ensureVisible(button);
      await tester.tap(button);
      await tester.pump();
      await tester.tap(button);
      expect(repo.imports, 1);
      repo.pending!.complete();
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets(
    'imported history opens independently of the current running controller',
    (tester) async {
      final store = MemoryRunStore();
      final watch = FakeRunningWatch();
      final controller = RunningController(
        store: store,
        watch: watch,
        consentRepository: store.consentRepository,
      )..sessionId = 'next-run';
      addTearDown(controller.dispose);
      addTearDown(watch.stream.close);
      final repo = FakeHealthRepository()
        ..records = [ImportedRun.fromJson(runJson())];
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: Builder(
              builder: (context) => TextButton(
                onPressed: () => showRunningHistory(
                  context,
                  controller,
                  healthRepository: repo,
                  samsungRepository: FakeHealthRepository(),
                ),
                child: const Text('기록 열기'),
              ),
            ),
          ),
        ),
      );
      await tester.tap(find.text('기록 열기'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('아침 러닝'));
      await tester.pumpAndSettle();
      expect(find.byType(ImportedRunDetailScreen), findsOneWidget);
      expect(controller.sessionId, 'next-run');
      expect(controller.viewingHistory, false);
    },
  );
}
