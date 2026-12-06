import '../models/home_data.dart';
import 'home_repository.dart';
import 'running_repository.dart';
import 'running_watch.dart';
import 'initial_test_progress.dart';

/// Device observations only. No fabricated prescription, test status or score.
class LocalHomeRepository implements HomeRepository {
  LocalHomeRepository({
    required this.store,
    required this.watch,
    DateTime Function()? clock,
  }) : clock = clock ?? DateTime.now;
  final RunningStore store;
  final RunningWatch watch;
  final DateTime Function() clock;

  @override
  Future<HomeData> load() async {
    final now = clock();
    final today = DateTime(now.year, now.month, now.day);
    final weekStart = today.subtract(Duration(days: today.weekday - 1));
    final documents = await store.all();
    final completed = documents.where(
      (entry) => entry['phase'] == 'ended' && entry['startedAt'] is int,
    );
    final dates = <DateTime>[];
    var weeklyMeters = 0.0;
    var missingObservation = false;
    for (final record in completed) {
      final started = DateTime.fromMillisecondsSinceEpoch(
        record['startedAt'] as int,
      );
      final date = DateTime(started.year, started.month, started.day);
      if (date.isBefore(weekStart) || date.isAfter(today)) continue;
      dates.add(date);
      try {
        final observation = await watch.result(record['sessionId'] as String);
        if (observation == null ||
            !observation.isFinal ||
            !observation.distanceMeters.isFinite) {
          missingObservation = true;
        } else {
          weeklyMeters += observation.distanceMeters.clamp(0, double.infinity);
        }
      } catch (_) {
        missingObservation = true;
      }
    }
    final current = await store.load();
    final progress = await InitialTestProgress.load(store, watch);
    final goal = current?['goal'];
    final hasGoal =
        current?['goalConfigured'] == true &&
        current?['goalDate'] == today.toIso8601String().substring(0, 10) &&
        current?['phase'] == 'ready' &&
        goal is Map;
    final savedGoal = hasGoal ? Map<String, dynamic>.from(goal) : null;
    var connection = WatchConnection.unknown;
    final savedTest = hasGoal
        ? InitialTest.values
              .where((test) => test.name == savedGoal?['test'])
              .firstOrNull
        : null;
    final prescriptionId = savedGoal?['prescriptionId'] as String?;
    try {
      connection = await watch.connected().timeout(const Duration(seconds: 4))
          ? WatchConnection.connected
          : WatchConnection.disconnected;
    } catch (_) {
      /* Unknown is not connected. */
    }
    return HomeData(
      localDate: today,
      weeklyDistanceKm: missingObservation ? null : weeklyMeters / 1000,
      activityDates: dates,
      runner: null,
      watch: connection,
      localSource: true,
      nextTest: savedTest?.isInitial == true ? savedTest : progress.next,
      initialTestsInProgress: !progress.initialSequenceDone,
      pendingTest: savedTest == InitialTest.retest12
          ? InitialTest.retest12
          : null,
      prescription: _savedPrescription(savedGoal, prescriptionId),
    );
  }

  static HomePrescription? _savedPrescription(
    Map<String, dynamic>? goal,
    String? prescriptionId,
  ) {
    final distance = (goal?['distanceKm'] as num?)?.toDouble();
    final pace = (goal?['paceSeconds'] as num?)?.toDouble();
    final zone = goal?['zone'] as String?;
    final minutes = goal?['minutes'] as int?;
    if (prescriptionId == null ||
        prescriptionId.trim().isEmpty ||
        distance == null ||
        !distance.isFinite ||
        distance <= 0 ||
        (pace != null && (!pace.isFinite || pace <= 0)) ||
        zone == null ||
        zone.trim().isEmpty ||
        minutes == null ||
        minutes <= 0) {
      return null;
    }
    return HomePrescription(
      id: prescriptionId,
      distanceKm: distance,
      averagePaceSecKm: pace,
      zone: zone,
      availableMinutes: minutes,
      capped: goal?['capped'] == true,
      flags: (goal?['flags'] as List? ?? const []).whereType<String>().toList(),
    );
  }
}
