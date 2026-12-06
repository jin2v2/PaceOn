import 'dart:async';

import 'wear_sync_service.dart';

abstract interface class RunningWatch {
  Stream<WearSyncEvent> get events;
  Future<bool> connected();
  Future<WatchConnectionInfo?> connectionInfo();
  Future<bool> prepare(String id);
  Future<bool> cancelStart(String id);
  Future<bool> start(String id, int at, {int limitSeconds = 0});
  Future<bool> pause(String id);
  Future<bool> resume(String id);
  Future<bool> end(String id);
  Future<WearStoredRunResult?> result(String id);
}

class NativeRunningWatch implements RunningWatch {
  final _wear = WearSyncService.instance;
  @override
  Stream<WearSyncEvent> get events {
    unawaited(_wear.connect());
    return _wear.events;
  }

  @override
  Future<bool> connected() => _wear.isConnected();
  @override
  Future<WatchConnectionInfo?> connectionInfo() => _wear.connectionInfo();
  @override
  Future<bool> prepare(String id) => _wear.prepareRun(id);
  @override
  Future<bool> cancelStart(String id) => _wear.cancelRunStart(id);
  @override
  Future<bool> start(String id, int at, {int limitSeconds = 0}) => _wear
      .startRun(sessionId: id, startAtEpochMs: at, limitSeconds: limitSeconds);
  @override
  Future<bool> pause(String id) => _wear.pauseRun(id);
  @override
  Future<bool> resume(String id) => _wear.resumeRun(id);
  @override
  Future<bool> end(String id) => _wear.endRun(id);
  @override
  Future<WearStoredRunResult?> result(String id) =>
      _wear.getStoredRunResult(id);
}
