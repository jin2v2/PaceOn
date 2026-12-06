import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/services/running_audio_settings.dart';
import 'package:pacepet_flutter/services/running_session_document.dart';

void main() {
  test(
    'persisted session normalizes platform-channel numbers at its boundary',
    () {
      final document = RunningSessionDocument.fromJson({
        'goal': const RunningGoal().toJson(),
        'sessionId': 'session-1',
        'phase': 'running',
        'startedAt': 1000.0,
        'audioIntervalMeters': 999.0,
        'consentVersion': 2.0,
        'rpe': 7.0,
        'sentRpe': 6.0,
        'acked': ['first', 2, 'second'],
      });

      expect(document.startedAt, 1000);
      expect(
        document.audioIntervalMeters,
        RunningAudioSettings.defaultIntervalMeters,
      );
      expect(document.consentVersion, 2);
      expect(document.rpe, 7);
      expect(document.sentRpe, 6);
      expect(document.ackedChunkIds, {'first', 'second'});
    },
  );

  test(
    'ready pointer clears run-owned state while preserving the next goal',
    () {
      const goal = RunningGoal(distanceKm: 5);
      final pointer = RunningSessionDocument.readyPointer(
        goal: goal,
        goalConfigured: true,
        goalDate: '2026-09-16',
        viewedAt: 42,
      );

      expect(pointer['goal'], goal.toJson());
      expect(pointer['goalConfigured'], isTrue);
      expect(pointer['sessionId'], isNull);
      expect(pointer['phase'], RunPhase.ready.name);
      expect(pointer['consent'], isFalse);
      expect(pointer['acked'], isEmpty);
      expect(pointer['viewedAt'], 42);
    },
  );
}
