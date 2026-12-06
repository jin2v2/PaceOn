import '../l10n/app_strings.dart';

import 'dart:math' as math;

import 'home_data.dart';
import '../services/wear_sync_service.dart';

enum RunPhase {
  ready,
  preparing,
  cancelling,
  starting,
  running,
  pausing,
  paused,
  resuming,
  ending,
  ended,
}

enum RunDelivery { local, unavailable, uploading, processing, ready, failed }

enum RunRouteStatus {
  loading,
  receiving,
  partial,
  ready,
  noCoordinates,
  gpsUnavailable,
  lowAccuracy,
  permissionMissing,
  locationDisabled,
  unsupported,
  legacy,
  failed;

  String get message => switch (this) {
    loading => AppStrings.routeLoading,
    receiving => AppStrings.routeReceiving,
    partial => AppStrings.routePartial,
    ready => AppStrings.routeReady,
    noCoordinates => AppStrings.routeMissing,
    gpsUnavailable => AppStrings.routeGpsUnavailable,
    lowAccuracy => AppStrings.routeLowAccuracy,
    permissionMissing => AppStrings.routePermissionMissing,
    locationDisabled => AppStrings.routeLocationDisabled,
    unsupported => AppStrings.routeUnsupported,
    legacy => AppStrings.routeLegacy,
    failed => AppStrings.routeFailed,
  };
}

/// Display-only route: missing sensor packets must not hide usable coordinates.
/// Upload completeness and server end gating remain the uploader's responsibility.
class RunRouteData {
  const RunRouteData(this.points, this.status);
  final List<RunRoutePoint> points;
  final RunRouteStatus status;

  factory RunRouteData.fromPackets(List<Map<String, dynamic>> packets) {
    final raw = [...packets]
      ..sort((a, b) => (a['sequence'] as int).compareTo(b['sequence'] as int));
    final complete =
        raw.isNotEmpty &&
        raw.last['isFinal'] == true &&
        raw.indexed.every((e) => e.$2['sequence'] == e.$1 + 1);
    final points = <RunRoutePoint>[];
    final diagnostics = <Map>[];
    var hasRaw = false, gap = false, sawCoordinates = false;
    var qualityDropped = false;
    int? previousSequence;
    for (final packet in raw) {
      final sequence = packet['sequence'] as int;
      if (previousSequence != null && sequence != previousSequence + 1) {
        gap = true;
      }
      previousSequence = sequence;
      final data = packet['raw'];
      if (data is! Map) {
        gap = true;
        continue;
      }
      hasRaw = true;
      if (data['locationCapture'] is Map) {
        diagnostics.add(data['locationCapture'] as Map);
      }
      for (final p in (data['locations'] as List? ?? [])) {
        if (p is! Map) continue;
        final lat = (p['latitude'] as num?)?.toDouble();
        final lon = (p['longitude'] as num?)?.toDouble();
        final time = (p['epochMs'] as num?)?.toInt();
        if (lat == null ||
            lon == null ||
            time == null ||
            !lat.isFinite ||
            !lon.isFinite ||
            lat.abs() > 90 ||
            lon.abs() > 180) {
          gap = true;
          continue;
        }
        sawCoordinates = true;
        if (points.isNotEmpty && time <= points.last.epochMs) continue;
        final sourceBreak =
            p['breakBefore'] == true ||
            (points.isNotEmpty && time - points.last.epochMs > 15000);
        final candidate = RunRoutePoint(
          lat,
          lon,
          time,
          horizontalAccuracyMeters: (p['horizontalAccuracyMeters'] as num?)
              ?.toDouble(),
          isMoving: p['isMoving'] as bool?,
          breakBefore: gap || sourceBreak,
        );
        if (!_isReliableRoutePoint(
          candidate,
          points.isEmpty ? null : points.last,
          allowDistantAnchor: sourceBreak,
        )) {
          qualityDropped = true;
          gap = true;
          continue;
        }
        points.add(candidate);
        gap = false;
      }
    }
    bool neverEnabled(String field) =>
        diagnostics.any((d) => d[field] == false) &&
        !diagnostics.any((d) => d[field] == true);
    final status = points.length >= 2
        ? (complete ? RunRouteStatus.ready : RunRouteStatus.partial)
        : !hasRaw && raw.isNotEmpty
        ? RunRouteStatus.legacy
        : !complete
        ? RunRouteStatus.receiving
        : neverEnabled('permissionGranted')
        ? RunRouteStatus.permissionMissing
        : neverEnabled('locationEnabled')
        ? RunRouteStatus.locationDisabled
        : neverEnabled('supported')
        ? RunRouteStatus.unsupported
        : sawCoordinates && qualityDropped
        ? RunRouteStatus.lowAccuracy
        : diagnostics.any(
            (d) =>
                d['permissionGranted'] == true &&
                d['locationEnabled'] == true &&
                d['requested'] == true,
          )
        ? RunRouteStatus.gpsUnavailable
        : RunRouteStatus.noCoordinates;
    return RunRouteData(routePreview(points), status);
  }
}

const _maxRouteAccuracyMeters = 50.0;
const _maxPlausibleRunningSpeedMps = 12.0;

/// Rejects display-only route spikes while retaining every raw sensor packet.
bool _isReliableRoutePoint(
  RunRoutePoint point,
  RunRoutePoint? previous, {
  required bool allowDistantAnchor,
}) {
  final accuracy = point.horizontalAccuracyMeters;
  if (accuracy != null &&
      (!accuracy.isFinite ||
          accuracy < 0 ||
          accuracy > _maxRouteAccuracyMeters)) {
    return false;
  }
  if (previous == null || allowDistantAnchor) return true;
  if (point.isMoving == false) return false;

  final elapsedSeconds = (point.epochMs - previous.epochMs) / 1000.0;
  if (!elapsedSeconds.isFinite || elapsedSeconds <= 0) return false;
  final uncertainty =
      (previous.horizontalAccuracyMeters ?? 15.0) + (accuracy ?? 15.0);
  final allowedMeters =
      _maxPlausibleRunningSpeedMps * elapsedSeconds +
      math.max(8.0, uncertainty);
  return _routeDistanceMeters(previous, point) <= allowedMeters;
}

double _routeDistanceMeters(RunRoutePoint a, RunRoutePoint b) {
  const earthRadiusMeters = 6371000.0;
  final lat1 = a.latitude * math.pi / 180;
  final lat2 = b.latitude * math.pi / 180;
  final deltaLat = (b.latitude - a.latitude) * math.pi / 180;
  final deltaLon = (b.longitude - a.longitude) * math.pi / 180;
  final haversine =
      math.pow(math.sin(deltaLat / 2), 2) +
      math.cos(lat1) * math.cos(lat2) * math.pow(math.sin(deltaLon / 2), 2);
  final normalized = haversine.clamp(0.0, 1.0).toDouble();
  return earthRadiusMeters * 2 * math.asin(math.sqrt(normalized));
}

class RunningGoal {
  const RunningGoal({
    this.minutes = 30,
    this.isFree = false,
    this.zone = 'Z2',
    this.requestedZone,
    this.test,
    this.prescriptionId,
    this.distanceKm,
    this.paceSeconds,
    this.segments = const [],
    this.capped = false,
    this.flags = const [],
  });
  final bool isFree;
  int get limitSeconds => isFree && test == null ? 0 : minutes * 60;
  final int minutes;
  final String zone;
  final String? requestedZone;
  final InitialTest? test;
  final String? prescriptionId;
  final double? distanceKm;
  final double? paceSeconds;
  final List<RunningSegment> segments;
  final bool capped;
  final List<String> flags;
  String get title =>
      test?.label ??
      (prescriptionId == null
          ? (isFree ? AppStrings.freeRunTitle : AppStrings.goalRunTitle)
          : AppStrings.prescribedRunTitle);
  String get description =>
      test?.guide ??
      (isFree
          ? AppStrings.freeRunDescription
          : AppStrings.goalSummary(minutes, AppStrings.intensityLabel(zone)));
  static const zoneNames = AppStrings.intensityLabels;
  factory RunningGoal.fromHome(HomeData? data) {
    final test = data?.nextTest;
    if (test != null) {
      return RunningGoal(
        test: test,
        minutes: switch (test) {
          InitialTest.easy20 => 20,
          InitialTest.effort6 => 6,
          InitialTest.effort12 => 12,
          InitialTest.retest12 => 12,
        },
      );
    }
    final p = data?.prescription;
    return p == null
        ? const RunningGoal()
        : RunningGoal(
            minutes: p.availableMinutes,
            zone: p.zone,
            requestedZone: p.zone,
            prescriptionId: p.id,
            distanceKm: p.distanceKm,
            paceSeconds: p.averagePaceSecKm,
          );
  }
  Map<String, Object?> toJson() => {
    'minutes': minutes,
    'isFree': isFree,
    'zone': zone,
    'requestedZone': requestedZone,
    'test': test?.name,
    'prescriptionId': prescriptionId,
    'distanceKm': distanceKm,
    'paceSeconds': paceSeconds,
    'segments': segments.map((s) => s.toJson()).toList(),
    'capped': capped,
    'flags': flags,
  };
  factory RunningGoal.fromJson(Map<String, dynamic> j) => RunningGoal(
    minutes: j['minutes'] as int? ?? 30,
    isFree: j['isFree'] == true,
    zone: j['zone'] as String? ?? 'Z2',
    requestedZone: j['requestedZone'] as String?,
    test: InitialTest.values.where((t) => t.name == j['test']).firstOrNull,
    prescriptionId: j['prescriptionId'] as String?,
    distanceKm: (j['distanceKm'] as num?)?.toDouble(),
    paceSeconds: (j['paceSeconds'] as num?)?.toDouble(),
    segments: (j['segments'] as List? ?? [])
        .map(
          (s) => RunningSegment.fromJson(Map<String, dynamic>.from(s as Map)),
        )
        .toList(),
    capped: j['capped'] == true,
    flags: (j['flags'] as List? ?? []).whereType<String>().toList(),
  );
}

class RunningSegment {
  const RunningSegment(
    this.label,
    this.seconds,
    this.paceSeconds, {
    this.targetHeartRate,
  });
  final String label;
  final int seconds;
  final double? paceSeconds;
  final int? targetHeartRate;
  Map<String, Object?> toJson() => {
    'label': label,
    'seconds': seconds,
    'paceSeconds': paceSeconds,
    'targetHeartRate': targetHeartRate,
  };
  factory RunningSegment.fromJson(Map<String, dynamic> j) => RunningSegment(
    j['label'] as String,
    j['seconds'] as int,
    (j['paceSeconds'] as num?)?.toDouble(),
    targetHeartRate: (j['targetHeartRate'] as num?)?.toInt(),
  );
}

/// Coordinates retain observation time and gaps; never used to recalculate distance.
class RunRoutePoint {
  const RunRoutePoint(
    this.latitude,
    this.longitude,
    this.epochMs, {
    this.breakBefore = false,
    this.horizontalAccuracyMeters,
    this.isMoving,
  });
  final double latitude, longitude;
  final int epochMs;
  final bool breakBefore;
  final double? horizontalAccuracyMeters;
  final bool? isMoving;
  Map<String, Object?> toJson() => {
    'latitude': latitude,
    'longitude': longitude,
    'epochMs': epochMs,
    'breakBefore': breakBefore,
    'horizontalAccuracyMeters': horizontalAccuracyMeters,
    'isMoving': isMoving,
  };
  factory RunRoutePoint.fromJson(Map<String, dynamic> j) => RunRoutePoint(
    (j['latitude'] as num).toDouble(),
    (j['longitude'] as num).toDouble(),
    j['epochMs'] as int,
    breakBefore: j['breakBefore'] as bool? ?? false,
    horizontalAccuracyMeters: (j['horizontalAccuracyMeters'] as num?)
        ?.toDouble(),
    isMoving: j['isMoving'] as bool?,
  );
}

/// Frozen watch observation for photo stickers. It is NOT a model report.
class RunPhotoSnapshot {
  RunPhotoSnapshot({
    required this.sessionId,
    required this.seconds,
    required this.distanceMeters,
    this.isWatchMeasurement = true,
    this.paceMillis,
    this.speedMps,
    this.heartRate,
    List<RunRoutePoint> route = const [],
  }) : route = List.unmodifiable(route);
  final String sessionId;
  final int seconds;
  final double distanceMeters;

  /// False for a server-only history placeholder, which has no watch result.
  final bool isWatchMeasurement;
  final double? paceMillis, speedMps, heartRate;
  final List<RunRoutePoint> route;
  factory RunPhotoSnapshot.fromWatch(
    WearStoredRunResult r,
    List<RunRoutePoint> route,
  ) => RunPhotoSnapshot(
    sessionId: r.sessionId,
    seconds: r.activeDurationSeconds,
    distanceMeters: r.distanceMeters,
    isWatchMeasurement: true,
    paceMillis: r.averagePaceMillisPerKilometer,
    speedMps: r.averageSpeedMetersPerSecond,
    heartRate: r.averageHeartRateBpm,
    route: route,
  );
}

String runTime(int seconds) {
  final h = seconds ~/ 3600, m = (seconds % 3600) ~/ 60, s = seconds % 60;
  return '${h > 0 ? '$h:' : ''}${m.toString().padLeft(2, '0')}:${s.toString().padLeft(2, '0')}';
}

String runPace(double? millis) {
  if (millis == null || !millis.isFinite || millis <= 0) return '—';
  final s = (millis / 1000).round();
  return '${s ~/ 60}′${(s % 60).toString().padLeft(2, '0')}″';
}

String runSpeed(double? mps) =>
    mps == null || !mps.isFinite ? '—' : (mps * 3.6).toStringAsFixed(1);

/// Bounded display-only sample. Full raw coordinates remain in the native store.
List<RunRoutePoint> routePreview(
  List<RunRoutePoint> points, {
  int limit = 800,
}) {
  if (points.length <= limit) return List.unmodifiable(points);
  final step = math.max(1, (points.length / (limit - 1)).ceil());
  return [
    for (var i = 0; i < points.length; i += step)
      RunRoutePoint(
        points[i].latitude,
        points[i].longitude,
        points[i].epochMs,
        breakBefore: points
            .sublist(math.max(0, i - step + 1), i + 1)
            .any((p) => p.breakBefore),
        horizontalAccuracyMeters: points[i].horizontalAccuracyMeters,
        isMoving: points[i].isMoving,
      ),
    points.last,
  ];
}
