import '../models/home_data.dart';

abstract interface class HomeRepository {
  Future<HomeData> load();
}

enum HomeScenario {
  unset,
  ready,
  testingR1,
  testingR2,
  testingR3,
  beginner,
  analyzing,
  reportFailed,
  disconnected,
  empty,
  overdue,
  capped,
  missing,
  loading,
  error,
}

/// Explicit fixtures. Replacing this source must not change home widgets.
class SampleHomeRepository implements HomeRepository {
  SampleHomeRepository({
    this.scenario = HomeScenario.unset,
    DateTime Function()? clock,
  }) : _clock = clock ?? DateTime.now;

  final HomeScenario scenario;
  final DateTime Function() _clock;

  @override
  Future<HomeData> load() async {
    if (scenario == HomeScenario.error) throw StateError('Sample home failure');
    final now = _clock();
    final today = DateTime(now.year, now.month, now.day);
    final monday = today.subtract(Duration(days: today.weekday - 1));
    final empty = scenario == HomeScenario.empty;
    final missing = scenario == HomeScenario.missing;
    final nextTest = switch (scenario) {
      HomeScenario.testingR1 => InitialTest.easy20,
      HomeScenario.testingR2 => InitialTest.effort6,
      HomeScenario.testingR3 => InitialTest.effort12,
      _ => null,
    };
    final hasGoal =
        !{
          HomeScenario.unset,
          HomeScenario.empty,
          HomeScenario.beginner,
        }.contains(scenario) &&
        nextTest == null;
    return HomeData(
      localDate: today,
      weeklyDistanceKm: missing
          ? null
          : empty || nextTest != null
          ? 0
          : 12.4,
      activityDates: empty || missing || nextTest != null
          ? const []
          : [
              for (final offset in [0, 2, 4])
                if (!monday.add(Duration(days: offset)).isAfter(today))
                  monday.add(Duration(days: offset)),
            ],
      runner: nextTest != null
          ? null
          : HomeRunnerState(
              daysToTest: missing
                  ? null
                  : scenario == HomeScenario.overdue
                  ? -3
                  : scenario == HomeScenario.beginner
                  ? 35
                  : 24,
              beginner: scenario == HomeScenario.beginner,
              flags: scenario == HomeScenario.overdue
                  ? const ['retest_overdue']
                  : const [],
            ),
      nextTest: nextTest,
      prescription: hasGoal
          ? HomePrescription(
              id: 'sample-prescription',
              distanceKm: 5.3,
              averagePaceSecKm: missing ? null : 372,
              zone: 'Z2',
              availableMinutes: 35,
              capped: scenario == HomeScenario.capped,
              flags: scenario == HomeScenario.capped
                  ? const [
                      'time_unfilled',
                      'insufficient_time_for_quality→built_as_Z2',
                    ]
                  : const [],
            )
          : null,
      reportStatus: switch (scenario) {
        HomeScenario.analyzing => HomeReportStatus.processing,
        HomeScenario.reportFailed => HomeReportStatus.failed,
        _ => HomeReportStatus.none,
      },
      watch: missing
          ? WatchConnection.unknown
          : scenario == HomeScenario.disconnected
          ? WatchConnection.disconnected
          : WatchConnection.connected,
    );
  }
}
