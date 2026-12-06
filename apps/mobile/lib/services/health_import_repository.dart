import 'dart:convert';

import 'package:flutter/services.dart';

import '../models/imported_run.dart';

class HealthConnectionStatus {
  const HealthConnectionStatus({
    this.availability = 'unavailable',
    this.exercise = false,
    this.distance = false,
    this.heartRate = false,
    this.history = false,
    this.historySupported = false,
    this.lastSync,
  });
  final String availability;
  final bool exercise, distance, heartRate, history, historySupported;
  final DateTime? lastSync;
  bool get available => availability == 'available';
  factory HealthConnectionStatus.fromJson(Map<Object?, Object?> json) =>
      HealthConnectionStatus(
        availability: json['availability'] as String,
        exercise: json['exercise'] == true,
        distance: json['distance'] == true,
        heartRate: json['heartRate'] == true,
        history: json['history'] == true,
        historySupported: json['historySupported'] == true,
        lastSync: json['lastSync'] == null
            ? null
            : DateTime.fromMillisecondsSinceEpoch(
                (json['lastSync'] as num).toInt(),
              ),
      );
}

class HealthImportResult {
  const HealthImportResult({
    required this.read,
    required this.added,
    required this.updated,
    required this.removed,
  });
  final int read, added, updated, removed;
}

abstract interface class HealthImportRepository {
  Future<HealthConnectionStatus> status();
  Future<HealthConnectionStatus> requestPermissions({required bool history});
  Future<HealthImportResult> importRuns(int days);
  Future<List<ImportedRun>> listRuns();
  Future<void> openSettings();
  Future<void> openSamsungHealth();
  Future<void> showRationale();
  Future<void> disconnect();
  Future<void> clear();
}

class NativeHealthImportRepository implements HealthImportRepository {
  const NativeHealthImportRepository();
  static const channel = MethodChannel('com.isixs.paceon/health-connect');
  MethodChannel get methodChannel => channel;
  @override
  Future<HealthConnectionStatus> status() async {
    try {
      return HealthConnectionStatus.fromJson(
        (await methodChannel.invokeMapMethod<Object?, Object?>('status'))!,
      );
    } on MissingPluginException {
      return const HealthConnectionStatus();
    }
  }

  @override
  Future<List<ImportedRun>> listRuns() async {
    try {
      final rows =
          await methodChannel.invokeListMethod<String>('listRuns') ?? [];
      return rows
          .map(
            (row) =>
                ImportedRun.fromJson(jsonDecode(row) as Map<String, dynamic>),
          )
          .toList();
    } on MissingPluginException {
      return [];
    }
  }

  @override
  Future<HealthConnectionStatus> requestPermissions({
    required bool history,
  }) async => HealthConnectionStatus.fromJson(
    (await methodChannel.invokeMapMethod<Object?, Object?>(
      'requestPermissions',
      {'history': history},
    ))!,
  );
  @override
  Future<HealthImportResult> importRuns(int days) async {
    final result = (await methodChannel.invokeMapMethod<String, dynamic>(
      'importRuns',
      {'days': days},
    ))!;
    return HealthImportResult(
      read: result['read'] as int,
      added: result['added'] as int,
      updated: result['updated'] as int,
      removed: result['removed'] as int,
    );
  }

  @override
  Future<void> openSettings() =>
      methodChannel.invokeMethod<void>('openSettings');
  @override
  Future<void> openSamsungHealth() =>
      methodChannel.invokeMethod<void>('openSamsungHealth');
  @override
  Future<void> showRationale() =>
      methodChannel.invokeMethod<void>('showRationale');
  @override
  Future<void> disconnect() => methodChannel.invokeMethod<void>('disconnect');
  @override
  Future<void> clear() => methodChannel.invokeMethod<void>('clear');
}

class NativeSamsungHealthImportRepository extends NativeHealthImportRepository {
  const NativeSamsungHealthImportRepository();
  static const samsungChannel = MethodChannel(
    'com.isixs.paceon/samsung-health',
  );
  @override
  MethodChannel get methodChannel => samsungChannel;
}
