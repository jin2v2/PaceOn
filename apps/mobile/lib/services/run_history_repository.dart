import '../l10n/history_strings.dart';
import '../models/home_data.dart';
import '../models/run_history_entry.dart';
import 'health_import_repository.dart';
import 'paceon_backend_api.dart';
import 'running_repository.dart';
import 'running_watch.dart';

class RunHistoryRepository {
  static const defaultMaxBackendPages = 3;

  RunHistoryRepository({
    required this.store,
    required this.watch,
    this.health = const NativeHealthImportRepository(),
    this.samsung = const NativeSamsungHealthImportRepository(),
    this.api,
    this.maxBackendPages = defaultMaxBackendPages,
  }) : assert(maxBackendPages > 0);
  final RunningStore store;
  final RunningWatch watch;
  final HealthImportRepository health, samsung;
  final PaceOnBackendApi? api;
  final int maxBackendPages;
  Future<RunHistoryResult> load({bool Function()? isCurrent}) async {
    final groups = await Future.wait([
      _loadBackend(isCurrent),
      _loadLocal(isCurrent),
      _loadImported(health),
      _loadImported(samsung),
    ]);
    final indexed = <String, RunHistoryEntry>{};
    for (final entry in groups.expand((group) => group.entries)) {
      final key = '${entry.source.name}:${entry.id}';
      indexed[key] = switch (indexed[key]) {
        final existing? => _merge(existing, entry),
        null => entry,
      };
    }
    final entries = indexed.values.toList()..sort(_newestFirst);
    return RunHistoryResult(
      List.unmodifiable(entries),
      partial: groups.any((group) => group.partial),
    );
  }

  Future<RunHistoryResult> _loadBackend(bool Function()? isCurrent) async {
    final backend = api;
    if (backend == null || !backend.configured) {
      return const RunHistoryResult([]);
    }
    final entries = <RunHistoryEntry>[];
    final cursors = <String>{};
    var partial = false;
    var loadedPages = 0;
    String? cursor;
    try {
      do {
        if (isCurrent != null && !isCurrent()) {
          return RunHistoryResult(entries, partial: true);
        }
        final data = await backend
            .listRuns(cursor: cursor, size: 50)
            .timeout(const Duration(seconds: 8));
        loadedPages++;
        final items = data['items'];
        if (items is! List) {
          throw const FormatException('Run history items are missing');
        }
        for (final item in items.whereType<Map>()) {
          try {
            entries.add(
              RunHistoryEntry.fromApi(Map<String, dynamic>.from(item)),
            );
          } catch (_) {
            // One malformed server row must not hide the remaining history.
            partial = true;
          }
        }
        final next = data['next_cursor'];
        cursor = next is String && next.isNotEmpty ? next : null;
        if (cursor != null && !cursors.add(cursor)) {
          return RunHistoryResult(entries, partial: true);
        }
      } while (cursor != null && loadedPages < maxBackendPages);
      partial |= cursor != null;
      return RunHistoryResult(entries, partial: partial);
    } catch (_) {
      return RunHistoryResult(entries, partial: true);
    }
  }

  Future<RunHistoryResult> _loadImported(HealthImportRepository source) async {
    try {
      final records = await source.listRuns().timeout(
        const Duration(seconds: 8),
      );
      return RunHistoryResult(
        records.map(RunHistoryEntry.fromImported).toList(),
      );
    } catch (_) {
      return const RunHistoryResult([], partial: true);
    }
  }

  Future<RunHistoryResult> _loadLocal(bool Function()? isCurrent) async {
    final entries = <RunHistoryEntry>[];
    var partial = false;
    try {
      final records = (await store.all().timeout(const Duration(seconds: 8)))
          .where((record) => record['phase'] == 'ended')
          .toList();
      // Bound native calls and stop scheduling after the screen is disposed.
      for (var offset = 0; offset < records.length; offset += 6) {
        if (isCurrent != null && !isCurrent()) break;
        final batch = await Future.wait(
          records.skip(offset).take(6).map(_readLocalEntry),
        );
        entries.addAll(batch.expand((result) => result.entries));
        partial |= batch.any((result) => result.partial);
      }
    } catch (_) {
      partial = true;
    }
    return RunHistoryResult(entries, partial: partial);
  }

  Future<RunHistoryResult> _readLocalEntry(Map<String, dynamic> record) async {
    try {
      final id = record['sessionId'] as String;
      if (id.trim().isEmpty) {
        throw const FormatException('Empty session id');
      }
      final stamp = record['startedAt'];
      final goal = record['goal'];
      final test = goal is Map
          ? InitialTest.values.where((t) => t.name == goal['test']).firstOrNull
          : null;
      double? distance, pace;
      int? seconds;
      var partial = false;
      try {
        final result = await watch
            .result(id)
            .timeout(const Duration(seconds: 5));
        if (result != null && result.sessionId == id && result.isFinal) {
          distance = _valid(result.distanceMeters);
          seconds = result.activeDurationSeconds >= 0
              ? result.activeDurationSeconds
              : null;
          pace = _valid(result.averagePaceMillisPerKilometer);
          if (pace == 0) pace = null;
        }
      } catch (_) {
        partial = true;
      }
      return RunHistoryResult([
        RunHistoryEntry(
          id: id,
          source: RunHistorySource.paceOn,
          title: test == null
              ? HistoryStrings.running
              : HistoryStrings.test(test.code, test.label),
          testCode: test?.code,
          startedAt: stamp is int
              ? DateTime.fromMillisecondsSinceEpoch(stamp).toLocal()
              : null,
          distanceMeters: distance,
          seconds: seconds,
          paceMillis: pace,
        ),
      ], partial: partial);
    } catch (_) {
      return const RunHistoryResult([], partial: true);
    }
  }

  static int _newestFirst(RunHistoryEntry a, RunHistoryEntry b) {
    final compared = (b.startedAt?.millisecondsSinceEpoch ?? -1).compareTo(
      a.startedAt?.millisecondsSinceEpoch ?? -1,
    );
    return compared != 0
        ? compared
        : '${a.source.name}:${a.id}'.compareTo('${b.source.name}:${b.id}');
  }

  static RunHistoryEntry _merge(RunHistoryEntry first, RunHistoryEntry second) {
    if (first.source != RunHistorySource.paceOn ||
        second.source != RunHistorySource.paceOn) {
      return first;
    }
    final server = first.serverBacked ? first : second;
    final local = first.serverBacked ? second : first;
    return RunHistoryEntry(
      id: server.id,
      source: RunHistorySource.paceOn,
      title: local.testCode == null ? server.title : local.title,
      testCode: local.testCode ?? server.testCode,
      startedAt: server.startedAt ?? local.startedAt,
      distanceMeters: server.distanceMeters ?? local.distanceMeters,
      seconds: server.seconds ?? local.seconds,
      paceMillis: server.paceMillis ?? local.paceMillis,
      heartRate: server.heartRate ?? local.heartRate,
      reportStatus: server.reportStatus,
      serverBacked: first.serverBacked || second.serverBacked,
    );
  }

  static double? _valid(double? value) =>
      value != null && value.isFinite && value >= 0 ? value : null;
}
