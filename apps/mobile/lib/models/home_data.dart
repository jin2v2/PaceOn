import '../l10n/app_strings.dart';

/// Display contracts for the home. Values come from the repository, never a
/// client-side prescription or fitness calculation.
enum HomeDestination {
  goalSetup(AppStrings.goalSetup),
  prescription(AppStrings.prescriptionDetails),
  runPreparation(AppStrings.runPreparation),
  testPreparation(AppStrings.testPreparation),
  runnerState(AppStrings.runnerState),
  watch(AppStrings.watchConnection),
  settings(AppStrings.settings);

  const HomeDestination(this.label);
  final String label;
}

enum HomeReportStatus { none, processing, failed }

enum WatchConnection { connected, disconnected, unknown }

enum InitialTest {
  easy20('R1', AppStrings.easyTestTitle, AppStrings.easyTestGuide),
  effort6('R2', AppStrings.effort6Title, AppStrings.effort6Guide),
  effort12('R3', AppStrings.effort12Title, AppStrings.effort12Guide),
  retest12('RT', AppStrings.retest12Title, AppStrings.retest12Guide);

  const InitialTest(this.code, this.label, this.guide);
  final String code;
  final String label;
  final String guide;

  static const initialSequence = [easy20, effort6, effort12];

  bool get isInitial => initialSequence.contains(this);
  int get remainingCount {
    final position = initialSequence.indexOf(this);
    return position < 0 ? 0 : initialSequence.length - position;
  }
}

class HomePrescription {
  const HomePrescription({
    required this.id,
    required this.distanceKm,
    required this.averagePaceSecKm,
    required this.zone,
    required this.availableMinutes,
    this.capped = false,
    this.flags = const [],
  });

  final String id;
  final double distanceKm;
  final double? averagePaceSecKm;
  final String zone;
  final int availableMinutes;
  final bool capped;
  final List<String> flags;

  String get zoneLabel => AppStrings.intensityLabel(zone);

  List<String> get explanation => [
    AppStrings.prescriptionSummary(availableMinutes, zoneLabel),
    AppStrings.prescriptionSegmentsHint,
    if (capped || flags.contains('session_distance_capped'))
      AppStrings.distanceCapped,
    if (flags.any((flag) => flag.endsWith('→built_as_Z2')))
      AppStrings.intensityAdjusted,
    if (flags.contains('time_unfilled')) AppStrings.timeUnfilled,
    if (flags.contains('weekly_increase_gt_20pct'))
      AppStrings.weeklyIncreaseWarning,
  ];
}

class HomeRunnerState {
  const HomeRunnerState({
    required this.daysToTest,
    this.beginner = false,
    this.flags = const [],
  });

  /// Server-provided countdown, including a beginner's 4–6 week schedule.
  final int? daysToTest;
  final bool beginner;
  final List<String> flags;

  String get message {
    if (flags.contains('retest_overdue')) return AppStrings.testOverdue;
    if (flags.contains('retest_due') ||
        (daysToTest != null && daysToTest! <= 0)) {
      return AppStrings.testDue;
    }
    if (flags.contains('hard_within_48h')) return AppStrings.recentHardRun;
    if (flags.contains('weekly_increase_gt_20pct')) {
      return AppStrings.weeklyDistanceIncreased;
    }
    if (flags.any((flag) => flag.startsWith('detraining_applied:'))) {
      return AppStrings.detrainingApplied;
    }
    return beginner
        ? AppStrings.beginnerEncouragement
        : AppStrings.steadyEncouragement;
  }

  String get testSchedule => switch (daysToTest) {
    null => AppStrings.testSchedulePending,
    < 0 => AppStrings.overdueDays(-daysToTest!),
    0 => AppStrings.testToday,
    final days => AppStrings.nextTestDays(days),
  };
}

class HomeData {
  const HomeData({
    required this.localDate,
    required this.weeklyDistanceKm,
    required this.activityDates,
    required this.runner,
    this.prescription,
    this.nextTest,
    this.pendingTest,
    this.initialTestsInProgress = false,
    this.stalledTestRetry = false,
    this.reportStatus = HomeReportStatus.none,
    this.watch = WatchConnection.unknown,
    this.localSource = false,
  });

  /// Calendar dates already expressed in the user's time zone by the data source.
  final DateTime localDate;
  final double? weeklyDistanceKm;
  final List<DateTime> activityDates;
  final HomeRunnerState? runner;
  final HomePrescription? prescription;
  final InitialTest? nextTest;
  final InitialTest? pendingTest;
  final bool initialTestsInProgress;
  final bool stalledTestRetry;
  final HomeReportStatus reportStatus;
  final WatchConnection watch;
  final bool localSource;

  DateTime get weekStart {
    final date = DateTime(localDate.year, localDate.month, localDate.day);
    return date.subtract(Duration(days: date.weekday - DateTime.monday));
  }

  bool ranOn(DateTime day) => activityDates.any(
    (date) =>
        date.year == day.year && date.month == day.month && date.day == day.day,
  );

  HomeDestination get primaryDestination =>
      initialTestsInProgress || nextTest != null
      ? HomeDestination.testPreparation
      : prescription == null
      ? HomeDestination.goalSetup
      : HomeDestination.runPreparation;
}

String formatHomePace(double? secondsPerKm) {
  if (secondsPerKm == null) return '—';
  final seconds = secondsPerKm.round();
  return '${seconds ~/ 60}:${(seconds % 60).toString().padLeft(2, '0')}';
}
