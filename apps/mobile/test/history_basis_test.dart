import 'dart:async';
import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/l10n/basis_strings.dart';
import 'package:pacepet_flutter/l10n/history_strings.dart';
import 'package:pacepet_flutter/models/imported_run.dart';
import 'package:pacepet_flutter/models/run_history_entry.dart';
import 'package:pacepet_flutter/models/running_basis.dart';
import 'package:pacepet_flutter/screens/running/run_history_list_screen.dart';
import 'package:pacepet_flutter/screens/running_basis_screen.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';
import 'package:pacepet_flutter/services/paceon_backend_api.dart';
import 'package:pacepet_flutter/services/run_history_repository.dart';
import 'package:pacepet_flutter/services/wear_sync_service.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/running/run_history_card.dart';
import 'package:pacepet_flutter/widgets/running_basis/basis_content.dart';

import 'health_import_test.dart' show FakeHealthRepository, runJson;
import 'onboarding_test.dart' show TestResultsWatch;
import 'running_test.dart' show MemoryRunStore;

class BrokenHealth extends FakeHealthRepository {
  @override
  Future<List<ImportedRun>> listRuns() async => throw StateError('unavailable');
}

class UnmodifiableHealth extends FakeHealthRepository {
  @override
  Future<List<ImportedRun>> listRuns() async => List.unmodifiable(records);
}

class BrokenHistoryStore extends MemoryRunStore {
  @override
  Future<List<Map<String, dynamic>>> all() async =>
      throw StateError('unavailable');
}

class HistoryApiTransport implements JsonApiTransport {
  final responses = <ApiResponse>[];
  final uris = <Uri>[];

  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    uris.add(uri);
    return responses.removeAt(0);
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  setUpAll(() async {
    await (FontLoader(
      'Pretendard',
    )..addFont(rootBundle.load('assets/fonts/Pretendard-Regular.otf'))).load();
    await (FontLoader(
      'MaterialIcons',
    )..addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'))).load();
  });
  late MemoryRunStore store;
  late TestResultsWatch watch;
  late FakeHealthRepository samsung;
  setUp(() {
    store = MemoryRunStore();
    watch = TestResultsWatch();
    samsung = UnmodifiableHealth()
      ..records = [
        ImportedRun.fromJson({
          ...runJson(),
          'provider': 'samsung-health',
          'startedAt': DateTime(2026, 9, 14, 7).millisecondsSinceEpoch,
          'activeDurationMillis': 1427000,
          'distanceMeters': 3026.071,
        }),
      ];
    store.documents['local'] = {
      'sessionId': 'local',
      'phase': 'ended',
      'startedAt': DateTime(2026, 9, 15, 7, 30).millisecondsSinceEpoch,
      'goal': {'test': 'easy20'},
    };
    watch.results['local'] = const WearStoredRunResult(
      sessionId: 'local',
      distanceMeters: 2100,
      activeDurationSeconds: 1200,
      isFinal: true,
      averagePaceMillisPerKilometer: 571429,
    );
  });
  tearDown(() => watch.stream.close());
  RunHistoryRepository repository({FakeHealthRepository? health}) =>
      RunHistoryRepository(
        store: store,
        watch: watch,
        health: health ?? FakeHealthRepository(),
        samsung: samsung,
      );
  test('archive mixes sources in date order and preserves exact observation metrics', () async {
    final result = await repository().load();
    expect(result.entries.map((e) => e.source), [
      RunHistorySource.paceOn,
      RunHistorySource.samsung,
    ]);
    expect(result.entries.first.testCode, 'R1');
    expect(result.entries.first.distanceMeters, 2100);
    expect(result.entries.last.distanceMeters, 3026.071);
    expect(result.entries.last.seconds, 1427);
    expect(result.entries.last.paceMillis, isNull);
    expect(samsung.records, hasLength(1));
  });
  test(
    'malformed row and one failed source do not hide valid records',
    () async {
      store.documents['bad'] = {'phase': 'ended', 'sessionId': 7};
      final result = await repository(health: BrokenHealth()).load();
      expect(result.partial, true);
      expect(result.entries, hasLength(2));
    },
  );
  test('failed local store still shows imported records', () async {
    final result = await RunHistoryRepository(
      store: BrokenHistoryStore(),
      watch: watch,
      samsung: samsung,
      health: FakeHealthRepository(),
    ).load();
    expect(result.partial, true);
    expect(result.entries.single.source, RunHistorySource.samsung);
  });
  test('server history is paged and merged with matching local runs', () async {
    final transport = HistoryApiTransport()
      ..responses.addAll([
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'items': [
                {
                  'run_id': 'local',
                  'run_type': 'DAILY',
                  'report_status': 'READY',
                  'started_at': '2026-09-15T00:30:00Z',
                  'ended_at': '2026-09-15T00:50:00Z',
                  'distance_m': 2500,
                  'duration_s': 1200,
                  'avg_pace_sec_per_km': 480,
                  'avg_hr_bpm': 151,
                  'created_at': '2026-09-15T00:29:00Z',
                },
              ],
              'next_cursor': 'page-2',
            },
          },
        ),
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'items': [
                {
                  'run_id': 'remote',
                  'run_type': 'TEST_6MIN',
                  'report_status': 'PROCESSING',
                  'started_at': '2026-09-16T00:00:00Z',
                  'ended_at': '2026-09-16T00:06:00Z',
                  'distance_m': null,
                  'duration_s': null,
                  'avg_pace_sec_per_km': null,
                  'avg_hr_bpm': null,
                  'created_at': '2026-09-15T23:59:00Z',
                },
              ],
              'next_cursor': null,
            },
          },
        ),
      ]);
    final api = PaceOnBackendApi(
      PaceOnApiClient(
        baseUri: Uri.parse('https://api.paceon.test'),
        tokenProvider: const StaticApiTokenProvider('token'),
        transport: transport,
      ),
    );

    final result = await RunHistoryRepository(
      store: store,
      watch: watch,
      health: FakeHealthRepository(),
      samsung: FakeHealthRepository(),
      api: api,
    ).load();

    expect(result.partial, isFalse);
    expect(result.entries, hasLength(2));
    final local = result.entries.singleWhere((entry) => entry.id == 'local');
    expect(local.serverBacked, isTrue);
    expect(local.testCode, 'R1');
    expect(local.distanceMeters, 2500);
    expect(local.heartRate, 151);
    final remote = result.entries.singleWhere((entry) => entry.id == 'remote');
    expect(remote.testCode, 'R2');
    expect(remote.reportStatus, 'PROCESSING');
    expect(transport.uris, hasLength(2));
    expect(transport.uris.last.queryParameters['cursor'], 'page-2');
  });
  test('server history pagination is bounded per load', () async {
    store.documents.clear();
    final transport = HistoryApiTransport()
      ..responses.addAll(
        List.generate(
          2,
          (index) => ApiResponse(
            statusCode: 200,
            body: {
              'data': {
                'items': [
                  {
                    'run_id': 'remote-$index',
                    'run_type': 'DAILY',
                    'report_status': 'READY',
                    'started_at': '2026-09-16T00:00:00Z',
                  },
                ],
                'next_cursor': 'page-${index + 2}',
              },
            },
          ),
        ),
      );
    final api = PaceOnBackendApi(
      PaceOnApiClient(
        baseUri: Uri.parse('https://api.paceon.test'),
        tokenProvider: const StaticApiTokenProvider('token'),
        transport: transport,
      ),
    );

    final result = await RunHistoryRepository(
      store: store,
      watch: watch,
      health: FakeHealthRepository(),
      samsung: FakeHealthRepository(),
      api: api,
      maxBackendPages: 2,
    ).load();

    expect(transport.uris, hasLength(2));
    expect(result.entries, hasLength(2));
    expect(result.partial, isTrue);
  });
  test(
    'missing observation is missing, never a target or invented zero',
    () async {
      watch.results.clear();
      final entry = (await repository().load()).entries.first;
      expect(entry.distanceMeters, isNull);
      expect(entry.seconds, isNull);
      expect(entry.distanceLabel, HistoryStrings.missing);
    },
  );
  test(
    'basis preserves every original section, block, formula and reference',
    () async {
      final raw = jsonDecode(
        await rootBundle.loadString('assets/content/running_basis.json'),
      ) as Map;
      final basis = await RunningBasis.load();
      expect(basis.sections, hasLength(6));
      expect(
        basis.sections.map((s) => s.blocks).toList(),
        (raw['sections'] as List).map((s) => s['blocks']).toList(),
      );
      expect(basis.references, raw['references']);
      expect(basis.meta, raw['meta']);
      expect(basis.referencesNote, raw['referencesNote']);
    },
  );
  testWidgets(
    'history shows metrics, filters and guards repeated detail taps',
    (tester) async {
      var opened = 0;
      final pending = Completer<void>();
      await tester.pumpWidget(
        MaterialApp(
          theme: buildHomeTheme(),
          home: RunHistoryListScreen(
            repository: repository(),
            onSelected: (_) async {
              opened++;
              await pending.future;
            },
          ),
        ),
      );
      await tester.pumpAndSettle();
      expect(find.text('2.10 km'), findsOneWidget);
      await tester.tap(find.widgetWithText(ChoiceChip, HistoryStrings.samsung));
      await tester.pumpAndSettle();
      expect(find.byType(RunHistoryCard), findsOneWidget);
      expect(find.text('3.03 km'), findsOneWidget);
      await tester.tap(find.byType(RunHistoryCard));
      await tester.tap(find.byType(RunHistoryCard));
      expect(opened, 1);
      pending.complete();
      await tester.pumpAndSettle();
    },
  );
  testWidgets('history and guide overview visuals', (tester) async {
    await tester.binding.setSurfaceSize(const Size(390, 844));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(
      MaterialApp(
        debugShowCheckedModeBanner: false,
        theme: buildHomeTheme(),
        home: RunHistoryListScreen(
          repository: repository(),
          onSelected: (_) async {},
        ),
      ),
    );
    await tester.pumpAndSettle();
    await tester.runAsync(
      () => Future<void>.delayed(const Duration(milliseconds: 100)),
    );
    await tester.pumpAndSettle();
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/history_cards.png'),
    );
    await tester.pumpWidget(const SizedBox());
    await tester.pumpWidget(
      MaterialApp(
        debugShowCheckedModeBanner: false,
        theme: buildHomeTheme(),
        home: const RunningBasisScreen(),
      ),
    );
    await tester.pump();
    await tester.runAsync(
      () => Future<void>.delayed(const Duration(milliseconds: 100)),
    );
    await tester.pumpAndSettle();
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/running_basis.png'),
    );
    await tester.ensureVisible(find.text('VDOT'));
    await tester.tap(find.text('VDOT'));
    await tester.pumpAndSettle();
    await expectLater(
      find.byType(Scaffold).last,
      matchesGoldenFile('goldens/running_basis_vdot.png'),
    );
  });
  testWidgets(
    'all six guide sections support large text and inline source links',
    (tester) async {
      final basis = (await tester.runAsync(RunningBasis.load))!;
      await tester.binding.setSurfaceSize(const Size(320, 568));
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      addTearDown(() {
        tester.binding.setSurfaceSize(null);
        tester.platformDispatcher.clearTextScaleFactorTestValue();
      });
      for (final section in basis.sections) {
        await tester.pumpWidget(const SizedBox());
        await tester.pumpWidget(
          MaterialApp(
            theme: buildHomeTheme(),
            home: BasisSectionScreen(basis: basis, section: section),
          ),
        );
        await tester.pumpAndSettle();
        final scroll = tester
            .state<ScrollableState>(find.byType(Scrollable).first)
            .position;
        while (scroll.pixels < scroll.maxScrollExtent) {
          scroll.jumpTo((scroll.pixels + 400).clamp(0, scroll.maxScrollExtent));
          await tester.pump();
        }
        expect(tester.takeException(), isNull, reason: section.id);
      }
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: BasisText(
              text: '**VDOT** {{cite:E1}}',
              basis: basis,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      expect(find.byType(ActionChip), findsNothing);
      expect(find.text('근거 E1'), findsOneWidget);
      await tester.tap(find.text('근거 E1'));
      await tester.pumpAndSettle();
      expect(
        find.text(basis.references['E1']!['text'] as String),
        findsOneWidget,
      );
      expect(find.text(BasisStrings.close), findsOneWidget);
    },
  );
  testWidgets('five intensity levels show ratios and example pace as a scale', (
    tester,
  ) async {
    final basis = (await tester.runAsync(RunningBasis.load))!;
    final section = basis.sections.firstWhere(
      (section) => section.id == 'zones',
    );
    await tester.binding.setSurfaceSize(const Size(390, 844));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: BasisSectionScreen(basis: basis, section: section),
      ),
    );
    await tester.pumpAndSettle();
    await tester.scrollUntilVisible(find.text('VDOT 42 페이스').first, 200);
    expect(find.text('%VDOT').first, findsOneWidget);
    expect(find.text('VDOT 42 페이스').first, findsOneWidget);
    expect(find.text('근거 E1'), findsOneWidget);
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/running_basis_zones.png'),
    );
  });
}
