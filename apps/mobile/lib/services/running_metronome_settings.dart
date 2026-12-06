import 'dart:io' show Platform;

import 'package:flutter/services.dart';

class RunningMetronomeConfig {
  const RunningMetronomeConfig({this.enabled = false, this.bpm = 170});

  final bool enabled;
  final int bpm;
}

abstract interface class RunningMetronomeSettings {
  static const defaultBpm = 170;
  static const minBpm = 120;
  static const maxBpm = 200;

  Future<RunningMetronomeConfig> load();
  Future<void> save(RunningMetronomeConfig config);
}

class NativeRunningMetronomeSettings implements RunningMetronomeSettings {
  static const channel = MethodChannel('com.isixs.paceon/run-audio');

  @override
  Future<RunningMetronomeConfig> load() async {
    if (!Platform.isAndroid) return const RunningMetronomeConfig();
    try {
      final value = await channel.invokeMapMethod<String, dynamic>(
        'loadMetronome',
      );
      final bpm = value?['bpm'] as int?;
      return RunningMetronomeConfig(
        enabled: value?['enabled'] == true,
        bpm:
            bpm != null &&
                bpm >= RunningMetronomeSettings.minBpm &&
                bpm <= RunningMetronomeSettings.maxBpm &&
                bpm % 5 == 0
            ? bpm
            : RunningMetronomeSettings.defaultBpm,
      );
    } on MissingPluginException {
      return const RunningMetronomeConfig();
    }
  }

  @override
  Future<void> save(RunningMetronomeConfig config) =>
      channel.invokeMethod<void>('saveMetronome', {
        'enabled': config.enabled,
        'bpm': config.bpm,
      });
}
