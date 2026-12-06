class RunResult {
  const RunResult({
    required this.sessionId,
    required this.seconds,
    required this.distanceKm,
    this.averagePaceMillisPerKilometer,
    this.averageSpeedMetersPerSecond,
    this.averageHeartRateBpm,
  });

  final String sessionId;
  final int seconds;
  final double distanceKm;
  final double? averagePaceMillisPerKilometer;
  final double? averageSpeedMetersPerSecond;
  final double? averageHeartRateBpm;

  double? get resolvedAverageSpeedMetersPerSecond {
    final measured = averageSpeedMetersPerSecond;
    if (measured != null && measured.isFinite && measured > 0) {
      return measured;
    }
    if (seconds <= 0 || !distanceKm.isFinite || distanceKm <= 0) return null;
    return distanceKm * 1000 / seconds;
  }

  double? get resolvedAveragePaceMillisPerKilometer {
    final measured = averagePaceMillisPerKilometer;
    if (measured != null && measured.isFinite && measured > 0) {
      return measured;
    }
    if (seconds <= 0 || !distanceKm.isFinite || distanceKm <= 0) return null;
    return seconds * 1000 / distanceKm;
  }
}
