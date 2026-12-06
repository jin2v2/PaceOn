/// Health Connect summaries never enter the live watch session/upload model.
class ImportedRun {
  const ImportedRun({
    required this.id,
    required this.sourceRecordId,
    required this.startedAt,
    required this.endedAt,
    required this.importedAt,
    required this.sourceModifiedAt,
    required this.elapsedSeconds,
    this.title,
    this.distanceMeters,
    this.averageHeartRate,
    this.provider = 'health-connect',
    this.activeDurationMillis,
    this.sourceData = const {},
  });

  final String id, sourceRecordId;
  final DateTime startedAt, endedAt, importedAt;
  final DateTime? sourceModifiedAt;
  final String provider;
  final int? activeDurationMillis;
  final Map<String, dynamic> sourceData;
  bool get direct => provider == 'samsung-health';
  String get providerLabel =>
      direct ? 'Samsung Health 직접 연결' : 'Health Connect';
  final int elapsedSeconds;
  final String? title;
  final double? distanceMeters, averageHeartRate;

  String get displayTitle => title?.trim().isNotEmpty == true ? title! : '러닝';
  String get dateLabel => startedAt.toLocal().toString().substring(0, 16);
  String get durationLabel {
    final durationSeconds = activeDurationMillis == null
        ? elapsedSeconds
        : activeDurationMillis! ~/ 1000;
    final hours = durationSeconds ~/ 3600;
    final minutes = (durationSeconds % 3600) ~/ 60;
    final seconds = durationSeconds % 60;
    return '${hours > 0 ? '$hours시간 ' : ''}$minutes분 $seconds초';
  }

  factory ImportedRun.fromJson(Map<String, dynamic> json) {
    if (json['source'] != 'com.sec.android.app.shealth') {
      throw const FormatException('Unexpected health data source');
    }
    DateTime time(String key) => DateTime.fromMillisecondsSinceEpoch(
      (json[key] as num).toInt(),
      isUtc: true,
    );
    double? metric(String key) {
      final value = (json[key] as num?)?.toDouble();
      if (value != null && (!value.isFinite || value < 0)) {
        throw FormatException('Invalid $key');
      }
      return value;
    }

    final start = time('startedAt');
    final end = time('endedAt');
    final elapsed = (json['elapsedSeconds'] as num).toInt();
    if (!end.isAfter(start) || elapsed < 0) {
      throw const FormatException('Invalid session time');
    }
    final active = metric('activeDurationMillis')?.toInt();
    final provider = json['provider'] as String? ?? 'health-connect';
    if (!{'health-connect', 'samsung-health'}.contains(provider)) {
      throw const FormatException('Unexpected import provider');
    }
    return ImportedRun(
      id: json['id'] as String,
      sourceRecordId: json['sourceRecordId'] as String,
      startedAt: start,
      endedAt: end,
      importedAt: time('importedAt'),
      sourceModifiedAt: json['sourceModifiedAt'] == null
          ? null
          : time('sourceModifiedAt'),
      provider: provider,
      activeDurationMillis: active,
      sourceData: Map<String, dynamic>.from(json['sourceData'] as Map? ?? {}),
      elapsedSeconds: elapsed,
      title: json['title'] as String?,
      distanceMeters: metric('distanceMeters'),
      averageHeartRate: metric('averageHeartRate'),
    );
  }
}
