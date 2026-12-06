import 'dart:math' as math;

import '../models/analysis_report.dart';
import 'wear_sync_service.dart';

/// 서버 분석을 기다리지 않고 그릴 수 있는 분 단위 페이스·심박.
///
/// 워치 표본은 초 단위로 들어오지만 보관은 분 단위로 접는다. 한 시간을 달려도
/// 예순 칸을 넘지 않으므로 세션 문서에 그대로 실어도 된다.
///
/// 이 값은 정제되지 않은 생값이다. 서버는 GPS 표류와 심박 이상치를 걸러낸 뒤
/// 다시 계산하므로, 분석이 끝나면 화면은 서버 값으로 바뀐다. 따라서 이 값을
/// 보여줄 때는 잠정값임을 함께 알려야 한다.
class LiveSplitRecorder {
  LiveSplitRecorder();

  /// 저장된 분 단위 값에서 복구한다. 누적 기준점이 없으므로 다음 표본은
  /// 기준점만 잡고 넘어간다. 그러지 않으면 재시작 이후의 첫 표본이
  /// 러닝 전체 구간을 한 분에 몰아넣는다.
  factory LiveSplitRecorder.fromJson(Object? value) {
    final recorder = LiveSplitRecorder().._needsAnchor = true;
    if (value is! List) return recorder;
    for (final entry in value) {
      if (entry is! Map) continue;
      final minute = _number(entry['min'])?.toInt();
      if (minute == null || minute <= 0) continue;
      recorder._restored[minute] = ReportSplit({
        'min': minute,
        'pace': _number(entry['pace']),
        'hr': _number(entry['hr']),
      });
    }
    return recorder;
  }

  /// 페이스 하한·상한. 밖으로 벗어난 값은 측정 잡음이다. 2′00″/km 보다 빠른
  /// 구간은 사람이 낼 수 없고, 30′00″/km 보다 느린 구간은 사실상 멈춘 것이다.
  static const _minPaceSecondsPerKm = 120.0;
  static const _maxPaceSecondsPerKm = 1800.0;

  /// 심박 하한·상한. 네이티브 DistanceReminderGate 와 같은 범위를 쓴다.
  static const _minHeartRate = 40.0;
  static const _maxHeartRate = 220.0;

  final _buckets = <int, _MinuteBucket>{};
  final _restored = <int, ReportSplit>{};
  int _lastActiveSeconds = 0;
  double _lastDistanceMeters = 0;
  bool _needsAnchor = false;

  /// 누적 표본 하나를 접어 넣는다.
  ///
  /// 워치가 주는 거리와 활동 시간은 누적값이므로, 직전 표본과의 차이만 더한다.
  /// 그 차이가 분 경계를 넘으면 걸친 분마다 시간 비율로 나눠 넣는다. 표본이
  /// 몇 개 빠져도 빠진 구간이 한 분에 몰려 페이스를 망가뜨리지 않는다. 자동
  /// 일시정지 동안에는 활동 시간과 거리가 함께 멈추므로 따로 걸러낼 것이 없다.
  void observe(WearMetricsEvent event) {
    final seconds = event.activeDurationSeconds;
    final meters = event.distanceMeters;
    if (seconds < 0 || !meters.isFinite || meters < 0) return;
    // 기준점이 없거나 표본이 되감겼으면 기준점만 다시 잡는다. 음수 구간을
    // 더하면 페이스가 뒤집힌다.
    final anchorOnly =
        _needsAnchor ||
        seconds < _lastActiveSeconds ||
        meters < _lastDistanceMeters;
    // 활동 시간은 초 단위라 초당 여러 표본이 같은 초로 온다. 달리는 중이면
    // 기준점을 그대로 두어 이 거리를 다음 초의 표본에 합산한다. 기준점을
    // 옮기면 그 거리는 영영 계산되지 않는다. 일시정지·종료 중에는 활동 시간이
    // 멈춰 있으므로 아래에서 지금처럼 버린다. 그러지 않으면 정지 중 튄 거리가
    // 재개 직후 한 분에 몰린다.
    if (!anchorOnly &&
        seconds == _lastActiveSeconds &&
        event.exerciseState == 'ACTIVE') {
      _addHeartRate(_bucketFor(seconds), event.heartRateBpm);
      return;
    }
    if (!anchorOnly) {
      _accumulate(
        _lastActiveSeconds,
        seconds,
        meters - _lastDistanceMeters,
        heartRateBpm: event.heartRateBpm,
      );
    } else {
      _addHeartRate(_bucketFor(seconds), event.heartRateBpm);
    }
    _needsAnchor = false;
    _lastActiveSeconds = seconds;
    _lastDistanceMeters = meters;
  }

  /// [fromSeconds] 부터 [toSeconds] 까지 달린 [meters] 를 걸친 분들에 나눈다.
  void _accumulate(
    int fromSeconds,
    int toSeconds,
    double meters, {
    double? heartRateBpm,
  }) {
    final total = toSeconds - fromSeconds;
    // 시간이 흐르지 않았는데 늘어난 거리는 근거가 없다. 버린다.
    if (total <= 0) {
      _addHeartRate(_bucketFor(toSeconds), heartRateBpm);
      return;
    }
    if (!meters.isFinite || meters < 0) return;
    var cursor = fromSeconds;
    while (cursor < toSeconds) {
      final minute = cursor ~/ 60 + 1;
      final slice = math.min(minute * 60, toSeconds) - cursor;
      final bucket = _buckets.putIfAbsent(minute, _MinuteBucket.new);
      bucket.seconds += slice;
      bucket.meters += meters * slice / total;
      _addHeartRate(bucket, heartRateBpm);
      cursor += slice;
    }
  }

  void clear() {
    _buckets.clear();
    _restored.clear();
    _lastActiveSeconds = 0;
    _lastDistanceMeters = 0;
    _needsAnchor = false;
  }

  bool get isEmpty => splits.isEmpty;

  /// 분 번호는 1부터다. 서버 리포트의 `min` 과 같은 기준이라 같은 차트에
  /// 그대로 넣을 수 있다.
  List<ReportSplit> get splits {
    final byMinute = <int, ReportSplit>{..._restored};
    for (final entry in _buckets.entries) {
      final split = entry.value.toSplit(entry.key);
      // 값이 둘 다 없는 분은 서버 리포트에서도 비어 있는 것과 같다. 복구된
      // 값이 있으면 그것을 남긴다.
      if (split != null) byMinute[entry.key] = split;
    }
    final minutes = byMinute.keys.toList()..sort();
    return [for (final minute in minutes) byMinute[minute]!];
  }

  List<Map<String, dynamic>> toJson() => [
    for (final split in splits)
      {
        'min': split.minute,
        if (split.pace != null) 'pace': split.pace,
        if (split.heartRate != null) 'hr': split.heartRate,
      },
  ];

  /// n 번째 분은 `(n-1)*60 < t <= n*60` 을 덮는다. 경계에 정확히 걸린 표본은
  /// 방금 끝낸 분의 것이다. 그러지 않으면 3분 러닝의 마지막 표본이 있지도 않은
  /// 4분 칸을 만든다.
  _MinuteBucket _bucketFor(int activeSeconds) => _buckets.putIfAbsent(
    activeSeconds <= 0 ? 1 : (activeSeconds + 59) ~/ 60,
    _MinuteBucket.new,
  );

  void _addHeartRate(_MinuteBucket bucket, double? bpm) {
    if (bpm == null ||
        !bpm.isFinite ||
        bpm < _minHeartRate ||
        bpm > _maxHeartRate) {
      return;
    }
    bucket.heartRateSum += bpm;
    bucket.heartRateCount++;
  }

  static double? _number(Object? value) =>
      value is num && value.isFinite ? value.toDouble() : null;
}

class _MinuteBucket {
  double seconds = 0;
  double meters = 0;
  double heartRateSum = 0;
  int heartRateCount = 0;

  /// 그 분에 실제로 달린 거리와 시간으로 페이스를 낸다. 순간 페이스를 평균하면
  /// 느린 구간이 과소평가되므로 쓰지 않는다.
  double? get pace {
    if (seconds <= 0 || meters <= 0) return null;
    final secondsPerKm = seconds / (meters / 1000);
    if (!secondsPerKm.isFinite ||
        secondsPerKm < LiveSplitRecorder._minPaceSecondsPerKm ||
        secondsPerKm > LiveSplitRecorder._maxPaceSecondsPerKm) {
      return null;
    }
    return secondsPerKm;
  }

  double? get heartRate =>
      heartRateCount == 0 ? null : heartRateSum / heartRateCount;

  ReportSplit? toSplit(int minute) {
    final currentPace = pace;
    final currentHeartRate = heartRate;
    if (currentPace == null && currentHeartRate == null) return null;
    return ReportSplit({
      'min': minute,
      'pace': ?currentPace,
      'hr': ?currentHeartRate,
    });
  }
}
