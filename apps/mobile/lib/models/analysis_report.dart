import 'running_session.dart';

Map<String, dynamic> reportObject(Object? value) =>
    value is Map ? Map<String, dynamic>.from(value) : const {};
double? reportNumber(Object? value) =>
    value is num && value.isFinite ? value.toDouble() : null;
List<Map<String, dynamic>> _objects(Object? value) => value is List
    ? value.whereType<Map>().map(reportObject).toList(growable: false)
    : const [];
List<String> _strings(Object? value) =>
    value is List ? value.whereType<String>().toList() : const [];

/// API display projection, never calculated from the phone's sensor stream.
/// Keep the original envelope for offline reading and revision replacement.
class AnalysisReport {
  const AnalysisReport({
    required this.status,
    this.payload = const {},
    this.revision = 0,
    this.runId,
    this.error,
  });

  final RunDelivery status;
  final Map<String, dynamic> payload;
  final int revision;
  final String? runId, error;

  factory AnalysisReport.fromJson(Map<String, dynamic> json) {
    final payload = reportObject(json['report_json']);
    final status = switch (json['report_status']) {
      'READY' => payload.isEmpty ? RunDelivery.failed : RunDelivery.ready,
      'FAILED' => RunDelivery.failed,
      _ => RunDelivery.processing,
    };
    return AnalysisReport(
      status: status,
      payload: payload,
      revision: reportNumber(json['report_revision'])?.toInt() ?? 0,
      runId: json['run_id'] as String?,
      error: reportObject(json['error'])['code'] as String?,
    );
  }

  Map<String, dynamic> toJson() => {
    'run_id': runId,
    'report_status': switch (status) {
      RunDelivery.ready => 'READY',
      RunDelivery.failed => 'FAILED',
      _ => 'PROCESSING',
    },
    'report_revision': revision,
    'report_json': payload.isEmpty ? null : payload,
    'error': error == null ? null : {'code': error},
  };

  Map<String, dynamic> get summary => reportObject(payload['summary']);
  double? get distanceMeters => reportNumber(summary['distance_m']);
  int? get seconds => reportNumber(summary['duration_s'])?.toInt();
  double? get averagePaceMillis =>
      reportNumber(summary['avg_pace_sec_km']) == null
      ? null
      : reportNumber(summary['avg_pace_sec_km'])! * 1000;
  double? get averageHeartRate => reportNumber(summary['avg_hr']);
  Map<String, dynamic> get verdict => reportObject(payload['verdict']);
  String? get verdictLabel => verdict['label'] as String?;
  double? get verdictScore => reportNumber(verdict['score']);
  List<String> get verdictReasons => _strings(verdict['reason_keys']);
  List<String> get verdictTags => _strings(verdict['tags']);
  Map<String, dynamic> get condition => reportObject(payload['condition']);
  Map<String, dynamic> get level => reportObject(payload['level']);
  Map<String, dynamic> get next => reportObject(payload['next']);
  bool get rpeAsked => reportObject(payload['rpe'])['asked'] == true;
  List<String> get dataNotes => _strings(payload['data_notes']);
  List<ReportSegment> get segments =>
      _objects(payload['segments'])
          .map(ReportSegment.new)
          .toList(growable: false);
  List<ReportSplit> get splits {
    final byMinute = <int, ReportSplit>{};
    for (final json in _objects(payload['splits'])) {
      final split = ReportSplit(json);
      if (split.minute > 0) byMinute[split.minute] = split;
    }
    return byMinute.values.toList()
      ..sort((a, b) => a.minute.compareTo(b.minute));
  }

  /// 결과 그래프 전용 5초 시계열. 이 키가 없는 예전 리포트는 빈 목록이다.
  List<ReportChartPoint> get chartSeries {
    final bySecond = <int, ReportChartPoint>{};
    for (final json in _objects(payload['chart_series'])) {
      final point = ReportChartPoint(json);
      if (point.seconds > 0) bySecond[point.seconds] = point;
    }
    return bySecond.values.toList()
      ..sort((a, b) => a.seconds.compareTo(b.seconds));
  }

  List<ReportPause> get pauses =>
      _objects(payload['pauses'])
          .map(ReportPause.new)
          .where((p) => p.startSeconds >= 0 && p.duration > 0)
          .toList(growable: false);
}

class ReportSegment {
  const ReportSegment(this.json);
  final Map<String, dynamic> json;
  String get label => json['label'] as String? ?? '';
  double? get plannedPace => reportNumber(json['planned_pace']);
  double? get actualPace => reportNumber(json['actual_pace']);
  bool? get passed => json['passed'] as bool?;

  /// Fractional model tolerances translated to display-only pace bounds.
  List<double> get allowedPaces => plannedPace == null || tolerance.length != 2
      ? const []
      : tolerance.map((deviation) => plannedPace! * (1 + deviation)).toList();
  List<double> get tolerance => (json['tol'] is List ? json['tol'] as List : [])
      .map(reportNumber)
      .whereType<double>()
      .toList();
}

class ReportSplit {
  const ReportSplit(this.json);
  final Map<String, dynamic> json;
  int get minute => reportNumber(json['min'])?.toInt() ?? 0;
  double? get pace => _positive(json['pace']);
  double? get heartRate => _positive(json['hr']);
  static double? _positive(Object? value) {
    final number = reportNumber(value);
    return number != null && number > 0 ? number : null;
  }
}

/// `chart_series` 한 점. [seconds] 는 활동 시간(초)이다.
class ReportChartPoint {
  const ReportChartPoint(this.json);
  final Map<String, dynamic> json;
  int get seconds => reportNumber(json['t'])?.toInt() ?? 0;
  double? get pace => ReportSplit._positive(json['pace']);
  double? get heartRate => ReportSplit._positive(json['hr']);
}

class ReportPause {
  const ReportPause(this.json);
  final Map<String, dynamic> json;
  double get startSeconds => reportNumber(json['start_active_s']) ?? -1;
  int get duration => reportNumber(json['duration_s'])?.toInt() ?? 0;
  bool get automatic => json['type'] == 'auto';
}
