import 'dart:async';

import 'package:flutter/services.dart';

sealed class WearSyncEvent {
  const WearSyncEvent({required this.sessionId});

  final String sessionId;
}

class WearMetricsEvent extends WearSyncEvent {
  const WearMetricsEvent({
    required super.sessionId,
    required this.sequence,
    required this.displayAtEpochMs,
    required this.distanceMeters,
    required this.activeDurationSeconds,
    required this.isMoving,
    required this.isFinal,
    this.measuredAtEpochMs,
    this.exerciseState,
    this.heartRateBpm,
    this.speedMetersPerSecond,
    this.paceMillisPerKilometer,
    this.averageHeartRateBpm,
    this.averageSpeedMetersPerSecond,
    this.averagePaceMillisPerKilometer,
    this.stepsPerMinute,
  });

  final int sequence;
  final int displayAtEpochMs;
  final double? heartRateBpm;
  final double distanceMeters;
  final int activeDurationSeconds;
  final bool isMoving;
  final bool isFinal;
  final int? measuredAtEpochMs;
  final String? exerciseState;
  final double? speedMetersPerSecond;
  final double? paceMillisPerKilometer;
  final double? averageHeartRateBpm;
  final double? averageSpeedMetersPerSecond;
  final double? averagePaceMillisPerKilometer;
  final int? stepsPerMinute;
}

class WearStoredRunResult {
  const WearStoredRunResult({
    required this.sessionId,
    required this.distanceMeters,
    required this.activeDurationSeconds,
    required this.isFinal,
    this.averageHeartRateBpm,
    this.averageSpeedMetersPerSecond,
    this.averagePaceMillisPerKilometer,
  });

  final String sessionId;
  final double distanceMeters;
  final int activeDurationSeconds;
  final bool isFinal;
  final double? averageHeartRateBpm;
  final double? averageSpeedMetersPerSecond;
  final double? averagePaceMillisPerKilometer;
}

class WearStateEvent extends WearSyncEvent {
  const WearStateEvent({required super.sessionId, required this.state});

  final String state;
}

class WatchConnectionInfo {
  const WatchConnectionInfo({
    required this.id,
    required this.name,
    required this.isNearby,
  });

  final String id;
  final String name;
  final bool isNearby;

  String get displayLabel {
    final trimmedName = name.trim();
    if (trimmedName.isNotEmpty) return trimmedName;
    final trimmedId = id.trim();
    return trimmedId.isEmpty ? '연결된 워치' : trimmedId;
  }
}

class WearSyncService {
  WearSyncService._();

  static final instance = WearSyncService._();

  static const _methods = MethodChannel('com.isixs.paceon/wear-methods');
  static const _nativeEvents = EventChannel('com.isixs.paceon/wear-events');
  final _eventController = StreamController<WearSyncEvent>.broadcast();
  StreamSubscription<Object?>? _nativeEventSubscription;

  Stream<WearSyncEvent> get events => _eventController.stream;

  Future<bool> prepareRun(String sessionId) {
    _ensureEventChannel();
    return _send('prepareRun', {'sessionId': sessionId, 'protocolVersion': 2});
  }

  Future<bool> cancelRunStart(String sessionId) =>
      _send('cancelRunStart', {'sessionId': sessionId});

  Future<bool> startRun({
    required String sessionId,
    required int startAtEpochMs,
    int limitSeconds = 0,
  }) async {
    _ensureEventChannel();
    final connected = await _send('startRun', <String, Object>{
      'sessionId': sessionId,
      'startAtEpochMs': startAtEpochMs,
      'limitSeconds': limitSeconds,
    });
    if (connected) _ensureEventChannel();
    return connected;
  }

  Future<bool> pauseRun(String sessionId) =>
      _send('pauseRun', <String, Object>{'sessionId': sessionId});

  Future<void> connect() async {
    try {
      await _methods.invokeMethod<bool>('isWatchConnected');
      _ensureEventChannel();
    } on MissingPluginException {
      // Non-Android hosts and widget tests do not have the native Data Layer.
    } on PlatformException {
      // The preparation screen exposes connection failure with a retry action.
    }
  }

  Future<bool> isConnected() async {
    try {
      return await _methods.invokeMethod<bool>('isWatchConnected') ?? false;
    } on MissingPluginException {
      return false;
    } on PlatformException {
      return false;
    }
  }

  Future<WatchConnectionInfo?> connectionInfo() async {
    try {
      final response = await _methods.invokeMethod<Map<Object?, Object?>>(
        'getConnectedWatch',
      );
      if (response == null) return null;
      return WatchConnectionInfo(
        id: response['id'] as String? ?? '',
        name: response['name'] as String? ?? '',
        isNearby: response['isNearby'] as bool? ?? false,
      );
    } on MissingPluginException {
      return null;
    } on PlatformException {
      return null;
    }
  }

  Future<bool> resumeRun(String sessionId) =>
      _send('resumeRun', <String, Object>{'sessionId': sessionId});

  Future<bool> endRun(String sessionId) =>
      _send('endRun', <String, Object>{'sessionId': sessionId});

  Future<WearStoredRunResult?> endRunAndLoadResult(String sessionId) async {
    _ensureEventChannel();
    final finalMetrics = Completer<void>();
    late final StreamSubscription<WearSyncEvent> subscription;
    subscription = events.listen((event) {
      if (event is WearMetricsEvent &&
          event.sessionId == sessionId &&
          event.isFinal &&
          !finalMetrics.isCompleted) {
        finalMetrics.complete();
      }
    });

    try {
      final sent = await endRun(sessionId);
      if (sent) {
        await finalMetrics.future.timeout(
          const Duration(seconds: 10),
          onTimeout: () {},
        );
      }
    } finally {
      await subscription.cancel();
    }

    return getStoredRunResult(sessionId);
  }

  Future<WearStoredRunResult?> getStoredRunResult(String sessionId) =>
      _readStoredRunResult('getRunResult', <String, Object>{
        'sessionId': sessionId,
      });

  Future<WearStoredRunResult?> getLatestStoredRunResult() =>
      _readStoredRunResult('getLatestRunResult');

  Future<bool> _send(String method, Map<String, Object> arguments) async {
    try {
      final response = await _methods.invokeMethod<Map<Object?, Object?>>(
        method,
        arguments,
      );
      return response?['nodeId'] is String;
    } on MissingPluginException {
      return false;
    } on PlatformException {
      return false;
    }
  }

  Future<WearStoredRunResult?> _readStoredRunResult(
    String method, [
    Map<String, Object>? arguments,
  ]) async {
    try {
      final response = await _methods.invokeMethod<Map<Object?, Object?>>(
        method,
        arguments,
      );
      if (response == null) return null;
      return WearStoredRunResult(
        sessionId: response['sessionId'] as String? ?? '',
        distanceMeters: (response['distanceMeters'] as num?)?.toDouble() ?? 0,
        activeDurationSeconds:
            (response['activeDurationSeconds'] as num?)?.toInt() ?? 0,
        isFinal: response['isFinal'] as bool? ?? false,
        averageHeartRateBpm: (response['averageHeartRateBpm'] as num?)
            ?.toDouble(),
        averageSpeedMetersPerSecond:
            (response['averageSpeedMetersPerSecond'] as num?)?.toDouble(),
        averagePaceMillisPerKilometer:
            (response['averagePaceMillisPerKilometer'] as num?)?.toDouble(),
      );
    } on MissingPluginException {
      return null;
    } on PlatformException {
      return null;
    }
  }

  void _ensureEventChannel() {
    if (_nativeEventSubscription != null) return;
    _nativeEventSubscription = _nativeEvents.receiveBroadcastStream().listen((
      event,
    ) {
      _eventController.add(
        _decodeEvent(Map<Object?, Object?>.from(event as Map)),
      );
    }, onError: _eventController.addError);
  }

  static WearSyncEvent _decodeEvent(Map<Object?, Object?> event) {
    final type = event['type'] as String?;
    final sessionId = event['sessionId'] as String? ?? '';
    if (type == 'metrics') {
      return WearMetricsEvent(
        sessionId: sessionId,
        sequence: (event['sequence'] as num?)?.toInt() ?? 0,
        displayAtEpochMs: (event['displayAtEpochMs'] as num?)?.toInt() ?? 0,
        heartRateBpm: (event['heartRateBpm'] as num?)?.toDouble(),
        distanceMeters: (event['distanceMeters'] as num?)?.toDouble() ?? 0,
        activeDurationSeconds:
            (event['activeDurationSeconds'] as num?)?.toInt() ?? 0,
        isMoving: event['isMoving'] as bool? ?? false,
        isFinal: event['isFinal'] as bool? ?? false,
        measuredAtEpochMs: (event['measuredAtEpochMs'] as num?)?.toInt(),
        exerciseState: event['exerciseState'] as String?,
        speedMetersPerSecond: (event['speedMetersPerSecond'] as num?)
            ?.toDouble(),
        paceMillisPerKilometer: (event['paceMillisPerKilometer'] as num?)
            ?.toDouble(),
        averageHeartRateBpm: (event['averageHeartRateBpm'] as num?)?.toDouble(),
        averageSpeedMetersPerSecond:
            (event['averageSpeedMetersPerSecond'] as num?)?.toDouble(),
        averagePaceMillisPerKilometer:
            (event['averagePaceMillisPerKilometer'] as num?)?.toDouble(),
        stepsPerMinute: (event['stepsPerMinute'] as num?)?.toInt(),
      );
    }
    return WearStateEvent(
      sessionId: sessionId,
      state: event['state'] as String? ?? 'unknown',
    );
  }
}
