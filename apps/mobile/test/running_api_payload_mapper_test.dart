import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/services/running_api_payload_mapper.dart';

void main() {
  test('monthly fitness retest uses the retest API run type', () {
    const mapper = RunningApiPayloadMapper();

    expect(mapper.runType({'test': 'retest12'}), 'RETEST_12MIN');
    expect(mapper.runType({'test': 'effort12'}), 'TEST_12MIN');
  });

  test('durable watch distance overrides an incomplete raw aggregate', () {
    const mapper = RunningApiPayloadMapper();

    final sample = mapper.sample({
      'sequence': 7,
      'measuredAtEpochMs': 1_790_076_040_323,
      'distanceMeters': 2271.42,
      'raw': {
        'observedAtEpochMs': 1_790_076_040_100,
        'state': 'ENDED',
        'distanceTotal': {'meters': 3.9, 'endEpochMs': 1_790_076_040_100},
      },
    });

    expect(sample['distance'], {
      'meters': 2271.42,
      'calculatedAt': '2026-09-22T11:20:40.100Z',
    });
  });

  test('a repeated DISTANCE_TOTAL keeps its sensor time across packets', () {
    const mapper = RunningApiPayloadMapper();
    Map<String, dynamic> packet(int sequence, int at) => {
      'sequence': sequence,
      'measuredAtEpochMs': at,
      'distanceMeters': 500.0,
      'raw': {
        'observedAtEpochMs': at,
        'state': 'ACTIVE',
        'distanceTotal': {'meters': 500.0, 'endEpochMs': 1_790_076_010_000},
      },
    };

    // The server recognises a copy only by an unchanged calculatedAt.
    final first = mapper.sample(packet(10, 1_790_076_010_050));
    final copy = mapper.sample(packet(11, 1_790_076_010_320));

    expect(first['distance'], copy['distance']);
    expect(copy['distance'], {
      'meters': 500.0,
      'calculatedAt': '2026-09-22T11:20:10.000Z',
    });
  });

  test('a packet without a raw distance point sends no distance', () {
    const mapper = RunningApiPayloadMapper();

    final sample = mapper.sample({
      'sequence': 12,
      'measuredAtEpochMs': 1_790_076_010_600,
      'distanceMeters': 500.0,
      'raw': {
        'observedAtEpochMs': 1_790_076_010_600,
        'state': 'ACTIVE',
        'distanceTotal': null,
      },
    });

    // A carried-forward value at a new time would read as a stop.
    expect(sample['distance'], isNull);
  });

  test('legacy raw packets keep their DISTANCE_TOTAL value', () {
    const mapper = RunningApiPayloadMapper();

    final sample = mapper.sample({
      'sequence': 1,
      'raw': {
        'observedAtEpochMs': 1_000,
        'state': 'ACTIVE',
        'distanceTotal': {'meters': 12.5, 'endEpochMs': 2_000},
      },
    });

    expect(sample['distance'], {
      'meters': 12.5,
      'calculatedAt': '1970-01-01T00:00:02.000Z',
    });
  });

  test(
    'repeated track laps retain cumulative watch distance and sensor time',
    () {
      const mapper = RunningApiPayloadMapper();
      const start = 1_790_076_000_000;
      Map<String, dynamic> packet({
        required int sequence,
        required int capturedAt,
        required double distanceMeters,
        int? distanceTime,
        required double latitude,
      }) => {
        'sequence': sequence,
        'distanceMeters': distanceMeters,
        'raw': {
          'observedAtEpochMs': capturedAt,
          'state': 'ACTIVE',
          'distanceTotal': distanceTime == null
              ? null
              : {'meters': 4.0, 'endEpochMs': distanceTime},
          'locations': [
            {'latitude': latitude, 'longitude': 127.0, 'epochMs': capturedAt},
          ],
        },
      };

      final samples = [
        packet(
          sequence: 1,
          capturedAt: start,
          distanceMeters: 400,
          distanceTime: start,
          latitude: 36.0,
        ),
        packet(
          sequence: 2,
          capturedAt: start + 300_000,
          distanceMeters: 1100,
          distanceTime: start + 300_000,
          latitude: 36.0,
        ),
        packet(
          sequence: 3,
          capturedAt: start + 300_200,
          distanceMeters: 1100,
          distanceTime: start + 300_000,
          latitude: 36.0001,
        ),
        packet(
          sequence: 4,
          capturedAt: start + 600_000,
          distanceMeters: 1100,
          latitude: 36.0,
        ),
        packet(
          sequence: 5,
          capturedAt: start + 1_201_000,
          distanceMeters: 2760,
          distanceTime: start + 1_201_000,
          latitude: 36.0,
        ),
      ].map(mapper.sample).toList();

      expect(samples.map((sample) => (sample['distance'] as Map?)?['meters']), [
        400,
        1100,
        1100,
        null,
        2760,
      ]);
      expect(samples[1]['distance'], samples[2]['distance']);
      expect(samples[3]['distance'], isNull);
      expect((samples.last['distance'] as Map)['meters'], 2760);
      expect(
        (samples.first['location'] as Map)['latitude'],
        (samples.last['location'] as Map)['latitude'],
      );
    },
  );
}
