/// Converts the watch's dynamic JSON document into the PaceOn API schema.
/// Transport concerns stay in [OpenApiRunningApi]; this class owns validation
/// and payload normalization only.
class RunningApiPayloadMapper {
  const RunningApiPayloadMapper();

  String runType(Map<String, dynamic> goal) => switch (goal['test']) {
    'easy20' => 'TEST_EASY20',
    'effort6' => 'TEST_6MIN',
    'effort12' => 'TEST_12MIN',
    'retest12' => 'RETEST_12MIN',
    _ => 'DAILY',
  };

  Map<String, dynamic> sample(Map<String, dynamic> packet) {
    final packetSequence = sequence(packet);
    final raw = object(packet['raw']);
    final observedAt = integer(raw['observedAtEpochMs']);
    if (observedAt == null || observedAt <= 0) {
      throw const FormatException('Raw observation time is missing');
    }
    final capturedAt = _iso(observedAt);
    final heartRate = _lastPoint(raw['heartRateBpm']);
    final pace = _lastPoint(raw['paceMillisPerKilometer']);
    final speed = _lastPoint(raw['speedMetersPerSecond']);
    final distance = objectOrNull(raw['distanceTotal']);
    final storedDistance = finiteDouble(packet['distanceMeters']);
    final location = _lastLocation(raw['locations']);
    return {
      'seq': packetSequence,
      'capturedAt': capturedAt,
      'heartRate': heartRate == null
          ? null
          : {
              'value': (finiteDouble(heartRate['value']) ?? 0).round(),
              'sampledAt': _pointTime(heartRate, observedAt),
              'measurementStatus': 'VALID',
              'provider': 'HEALTH_SERVICES',
              'providerStatus': null,
            },
      'pace': pace == null
          ? null
          : {
              'secondsPerKm': (finiteDouble(pace['value']) ?? 0) / 1000,
              'sampledAt': _pointTime(pace, observedAt),
            },
      'speed': speed == null
          ? null
          : {
              'metersPerSecond': finiteDouble(speed['value']),
              'sampledAt': _pointTime(speed, observedAt),
            },
      // Keep the sensor's end time and send no distance when the raw point is
      // absent: the server treats a repeated time or a missing point as a copy.
      // A packet time would turn every carried-forward value into a fresh stop,
      // and the 8 m/s filter would then delete the distance that was run.
      'distance': distance == null
          ? null
          : {
              'meters': storedDistance ?? finiteDouble(distance['meters']),
              'calculatedAt': _iso(
                integer(distance['endEpochMs']) ?? observedAt,
              ),
            },
      'location': location == null
          ? null
          : {
              'latitude': finiteDouble(location['latitude']),
              'longitude': finiteDouble(location['longitude']),
              'altitudeMeters': null,
              'bearingDegrees': null,
              'horizontalAccuracyMeters': finiteDouble(
                location['horizontalAccuracyMeters'],
              ),
              'verticalAccuracyMeters': null,
              'sampledAt': _iso(integer(location['epochMs']) ?? observedAt),
            },
      'state': raw['state'] as String? ?? 'UNKNOWN',
    };
  }

  int sequence(Map<String, dynamic> packet) {
    final value = integer(packet['sequence']);
    if (value == null || value < 0) {
      throw const FormatException('Invalid packet sequence');
    }
    return value;
  }

  Map<String, dynamic> responseData(Map<String, dynamic> response) {
    final data = objectOrNull(response['data']);
    if (data == null) throw const FormatException('API data is missing');
    return data;
  }

  Map<String, dynamic> object(Object? value) =>
      value is Map ? Map<String, dynamic>.from(value) : <String, dynamic>{};

  Map<String, dynamic>? objectOrNull(Object? value) =>
      value is Map ? Map<String, dynamic>.from(value) : null;

  int? integer(Object? value) => value is num
      ? value.toInt()
      : value is String
      ? int.tryParse(value)
      : null;

  double? finiteDouble(Object? value) =>
      value is num && value.isFinite ? value.toDouble() : null;

  Map<String, dynamic>? _lastPoint(Object? value) {
    if (value is! List) return null;
    for (final entry in value.reversed) {
      final point = objectOrNull(entry);
      final number = finiteDouble(point?['value']);
      if (point != null && number != null && number >= 0) return point;
    }
    return null;
  }

  Map<String, dynamic>? _lastLocation(Object? value) {
    if (value is! List) return null;
    for (final entry in value.reversed) {
      final point = objectOrNull(entry);
      final latitude = finiteDouble(point?['latitude']);
      final longitude = finiteDouble(point?['longitude']);
      if (point != null &&
          latitude != null &&
          longitude != null &&
          latitude >= -90 &&
          latitude <= 90 &&
          longitude >= -180 &&
          longitude <= 180) {
        return point;
      }
    }
    return null;
  }

  String _pointTime(Map<String, dynamic> point, int fallback) =>
      _iso(integer(point['epochMs']) ?? fallback);

  String _iso(int epochMs) => DateTime.fromMillisecondsSinceEpoch(
    epochMs,
    isUtc: true,
  ).toIso8601String();
}
