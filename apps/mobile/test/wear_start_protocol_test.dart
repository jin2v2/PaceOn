import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/services/wear_sync_service.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const methods = MethodChannel('com.isixs.paceon/wear-methods');
  const events = MethodChannel('com.isixs.paceon/wear-events');
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  test('start command always carries an integer time limit', () async {
    final calls = <MethodCall>[];
    messenger.setMockMethodCallHandler(events, (_) async => null);
    messenger.setMockMethodCallHandler(methods, (call) async {
      calls.add(call);
      return {'nodeId': 'test-watch'};
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(methods, null);
      messenger.setMockMethodCallHandler(events, null);
    });
    for (final free in [true, false]) {
      final goal = RunningGoal(isFree: free, minutes: 10);
      await WearSyncService.instance.startRun(
        sessionId: 'protocol-test',
        startAtEpochMs: 1000,
        limitSeconds: goal.limitSeconds,
      );
      final call = calls.last;
      expect(call.method, 'startRun');
      expect(call.arguments['limitSeconds'], isA<int>());
      expect(call.arguments['limitSeconds'], free ? 0 : 600);
    }
    await WearSyncService.instance.startRun(
      sessionId: 'default',
      startAtEpochMs: 1000,
    );
    expect(calls.last.arguments['limitSeconds'], 0);
  });
}
