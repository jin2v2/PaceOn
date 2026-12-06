import '../l10n/history_strings.dart';
import 'home_data.dart';
import 'imported_run.dart';
import 'running_session.dart';

enum RunHistorySource {
  paceOn,
  samsung,
  healthConnect;

  String get label => switch (this) {
    paceOn => HistoryStrings.local,
    samsung => HistoryStrings.samsung,
    healthConnect => HistoryStrings.connect,
  };
}

/// Read-only archive projection. Never used as a live session or upload payload.
class RunHistoryEntry {
  const RunHistoryEntry({
    required this.id,
    required this.source,
    required this.title,
    this.startedAt,
    this.distanceMeters,
    this.seconds,
    this.paceMillis,
    this.imported,
    this.testCode,
    this.heartRate,
    this.reportStatus,
    this.serverBacked = false,
  });
  final String id, title;
  final RunHistorySource source;
  final DateTime? startedAt;
  final double? distanceMeters, paceMillis;
  final double? heartRate;
  final int? seconds;
  final ImportedRun? imported;
  final String? testCode, reportStatus;
  final bool serverBacked;
  String get timeLabel =>
      imported != null && imported!.activeDurationMillis == null
      ? HistoryStrings.elapsed
      : HistoryStrings.duration;
  String get distanceLabel => distanceMeters == null
      ? HistoryStrings.missing
      : '${(distanceMeters! / 1000).toStringAsFixed(2)} km';
  String get durationLabel =>
      seconds == null ? HistoryStrings.missing : runTime(seconds!);
  String get paceLabel => paceMillis == null
      ? HistoryStrings.missing
      : '${runPace(paceMillis)} /km';
  factory RunHistoryEntry.fromImported(ImportedRun run) => RunHistoryEntry(
    id: run.id,
    source: run.direct
        ? RunHistorySource.samsung
        : RunHistorySource.healthConnect,
    title: run.title?.trim().isNotEmpty == true
        ? run.title!
        : HistoryStrings.running,
    startedAt: run.startedAt.toLocal(),
    distanceMeters: run.distanceMeters,
    seconds: run.activeDurationMillis == null
        ? run.elapsedSeconds
        : run.activeDurationMillis! ~/ 1000,
    // Preserve source metrics. No invented pace or GPS from summary-only imports.
    imported: run,
  );

  factory RunHistoryEntry.fromApi(Map<String, dynamic> json) {
    final id = json['run_id'];
    final runType = json['run_type'];
    if (id is! String || id.trim().isEmpty || runType is! String) {
      throw const FormatException('Invalid run history item');
    }
    final test = switch (runType) {
      'TEST_EASY20' => InitialTest.easy20,
      'TEST_6MIN' => InitialTest.effort6,
      'TEST_12MIN' => InitialTest.effort12,
      'RETEST_12MIN' => InitialTest.retest12,
      _ => null,
    };
    final stamp = json['started_at'] ?? json['ended_at'] ?? json['created_at'];
    final distance = _finite(json['distance_m']);
    final duration = _finite(json['duration_s']);
    final paceSeconds = _finite(json['avg_pace_sec_per_km']);
    return RunHistoryEntry(
      id: id,
      source: RunHistorySource.paceOn,
      title: test == null
          ? HistoryStrings.running
          : HistoryStrings.test(test.code, test.label),
      testCode: test?.code,
      startedAt: stamp is String ? DateTime.tryParse(stamp)?.toLocal() : null,
      distanceMeters: distance != null && distance >= 0 ? distance : null,
      seconds: duration != null && duration >= 0 ? duration.toInt() : null,
      paceMillis: paceSeconds != null && paceSeconds > 0
          ? paceSeconds * 1000
          : null,
      heartRate: _finite(json['avg_hr_bpm']),
      reportStatus: json['report_status'] as String?,
      serverBacked: true,
    );
  }

  static double? _finite(Object? value) =>
      value is num && value.isFinite ? value.toDouble() : null;
}

class RunHistoryResult {
  const RunHistoryResult(this.entries, {this.partial = false});
  final List<RunHistoryEntry> entries;
  final bool partial;
}
