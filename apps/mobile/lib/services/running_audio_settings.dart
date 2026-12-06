import 'package:flutter/services.dart';

/// A listening preference, independent of prescriptions, model splits and RPE.
abstract interface class RunningAudioSettings {
  static const defaultIntervalMeters = 1000;
  static const intervals = [1000, 2000, 3000, 5000, 0];
  Future<int> load();
  Future<void> save(int meters);
  Future<bool> preview(int meters);
  Future<void> begin(String sessionId, {double? goalMeters});
  Future<void> stop();
}

class NativeRunningAudioSettings implements RunningAudioSettings {
  static const channel = MethodChannel('com.isixs.paceon/run-audio');
  @override
  Future<int> load() async {
    try {
      final meters = await channel.invokeMethod<int>('loadInterval');
      return RunningAudioSettings.intervals.contains(meters)
          ? meters!
          : RunningAudioSettings.defaultIntervalMeters;
    } on MissingPluginException {
      return RunningAudioSettings.defaultIntervalMeters;
    }
  }

  @override
  Future<void> save(int meters) =>
      channel.invokeMethod<void>('saveInterval', {'meters': meters});

  @override
  Future<bool> preview(int meters) async =>
      await channel.invokeMethod<bool>('preview', {'meters': meters}) ?? false;

  @override
  Future<void> begin(String sessionId, {double? goalMeters}) async {
    try {
      await channel.invokeMethod<void>('begin', {
        'sessionId': sessionId,
        'goalMeters': goalMeters,
      });
    } on MissingPluginException {
      // Non-Android test/preview targets have no native voice service.
    }
  }

  @override
  Future<void> stop() async {
    try {
      await channel.invokeMethod<void>('stop');
    } on MissingPluginException {
      // No native playback service on non-Android preview targets.
    }
  }
}
