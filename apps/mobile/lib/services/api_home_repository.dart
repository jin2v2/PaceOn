import '../models/home_data.dart';
import '../models/test_run_status.dart';
import 'home_repository.dart';
import 'paceon_backend_api.dart';

class ApiHomeRepository implements HomeRepository {
  ApiHomeRepository({required this.fallback, required this.api});

  final HomeRepository fallback;
  final PaceOnBackendApi api;

  @override
  Future<HomeData> load() async {
    final local = await fallback.load();
    if (!api.configured) return local;
    final [runnerData, weekly, runs, testData] = await Future.wait([
      _optional(api.runnerState()),
      _optional(api.weeklyReports(weeks: 1)),
      _optional(api.listRuns(size: 50)),
      _optional(api.testRunStatus()),
    ]);
    final runnerState = _mapRunner(runnerData, local.localDate);
    final testStatus = _testStatus(testData);
    final retestDue =
        local.nextTest == null &&
        (runnerState?.flags.any(
                  (flag) => flag == 'retest_due' || flag == 'retest_overdue',
                ) ==
                true ||
            (runnerState?.daysToTest != null && runnerState!.daysToTest! <= 0));
    final items = _objects(runs?['items']);
    final retry = testStatus?.retryableTest();
    final currentWeek = _objects(weekly?['weeks']).firstOrNull;
    return HomeData(
      localDate: local.localDate,
      weeklyDistanceKm: _double(currentWeek?['distance_m']) == null
          ? local.weeklyDistanceKm
          : _double(currentWeek?['distance_m'])! / 1000,
      activityDates: _activityDates(items, local),
      runner: runnerState ?? local.runner,
      prescription: local.prescription,
      // A server response owns the next test; local progress is only fallback.
      nextTest: testStatus != null
          ? testStatus.requiredInitialTest ?? retry?.$1
          : local.nextTest,
      stalledTestRetry: retry?.$2 ?? false,
      initialTestsInProgress: testStatus != null
          ? !testStatus.initialSequenceDone
          : local.initialTestsInProgress ||
                (local.prescription == null && local.nextTest == null),
      pendingTest:
          local.pendingTest ?? (retestDue ? InitialTest.retest12 : null),
      reportStatus: _reportStatus(items),
      watch: local.watch,
      localSource: false,
    );
  }

  static Future<Map<String, dynamic>?> _optional(
    Future<Map<String, dynamic>> request,
  ) async {
    try {
      return await request;
    } catch (_) {
      return null;
    }
  }

  static TestRunStatus? _testStatus(Map<String, dynamic>? data) {
    if (data == null) return null;
    try {
      return TestRunStatus.fromApi(data);
    } catch (_) {
      return null;
    }
  }

  static HomeRunnerState? _mapRunner(
    Map<String, dynamic>? data,
    DateTime today,
  ) {
    final state = _object(data?['state']);
    if (state == null) return null;
    final due = DateTime.tryParse(state['next_test_due_at'] as String? ?? '');
    final localToday = DateTime(today.year, today.month, today.day);
    final days = due == null
        ? null
        : DateTime(due.year, due.month, due.day).difference(localToday).inDays;
    return HomeRunnerState(
      daysToTest: days,
      beginner: state['tier'] == 'beginner',
      flags: _strings(state['flags']),
    );
  }

  static List<DateTime> _activityDates(
    List<Map<String, dynamic>> runs,
    HomeData fallback,
  ) {
    final dates = runs
        .map((run) => run['ended_at'] ?? run['started_at'] ?? run['created_at'])
        .whereType<String>()
        .map(DateTime.tryParse)
        .whereType<DateTime>()
        .map((date) => date.toLocal())
        .map((date) => DateTime(date.year, date.month, date.day))
        .toSet()
        .toList();
    return dates.isEmpty ? fallback.activityDates : dates;
  }

  static HomeReportStatus _reportStatus(List<Map<String, dynamic>> runs) {
    if (runs.isEmpty) return HomeReportStatus.none;
    DateTime? timeOf(Map<String, dynamic> run) {
      final value = run['ended_at'] ?? run['started_at'] ?? run['created_at'];
      return value is String ? DateTime.tryParse(value) : null;
    }

    final latest = runs.reduce((current, candidate) {
      final currentTime = timeOf(current);
      final candidateTime = timeOf(candidate);
      return candidateTime != null &&
              (currentTime == null || candidateTime.isAfter(currentTime))
          ? candidate
          : current;
    });
    return switch (latest['report_status']) {
      'PENDING' || 'PROCESSING' => HomeReportStatus.processing,
      'FAILED' => HomeReportStatus.failed,
      _ => HomeReportStatus.none,
    };
  }

  static Map<String, dynamic>? _object(Object? value) =>
      value is Map ? Map<String, dynamic>.from(value) : null;
  static List<Map<String, dynamic>> _objects(Object? value) => value is List
      ? value.whereType<Map>().map(Map<String, dynamic>.from).toList()
      : const [];
  static List<String> _strings(Object? value) =>
      value is List ? value.whereType<String>().toList() : const [];
  static double? _double(Object? value) =>
      value is num && value.isFinite ? value.toDouble() : null;
}
