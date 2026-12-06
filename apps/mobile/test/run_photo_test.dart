import 'dart:async';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/screens/run_photo_editor.dart';
import 'package:pacepet_flutter/services/wear_sync_service.dart';

import 'running_test.dart' show MemoryRunStore, FakeRunningWatch;

Map<String, dynamic> packet(
  int sequence, {
  bool finalPacket = false,
  List<Object?> locations = const [],
  Map<String, Object?>? capture,
}) => {
  'sequence': sequence,
  'isFinal': finalPacket,
  'raw': {'locations': locations, 'locationCapture': ?capture},
};
Map<String, Object?> point(
  int time, {
  bool gap = false,
  double? accuracy,
  bool? moving,
}) => {
  'latitude': 37 + time / 1000000000,
  'longitude': 127.0,
  'epochMs': time,
  'breakBefore': gap,
  'horizontalAccuracyMeters': ?accuracy,
  'isMoving': ?moving,
};

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  late MemoryRunStore store;
  late FakeRunningWatch watch;
  late RunningController c;
  setUp(() {
    store = MemoryRunStore();
    watch = FakeRunningWatch();
    c = RunningController(
      store: store,
      watch: watch,
      consentRepository: store.consentRepository,
    )..sessionId = 'test';
  });
  tearDown(() async {
    c.dispose();
    await watch.stream.close();
  });

  test(
    'received route remains usable with a missing packet; gap is not connected',
    () {
      final route = RunRouteData.fromPackets([
        packet(3, finalPacket: true, locations: [point(3000), point(4000)]),
        packet(1, locations: [point(1000), point(2000)]),
      ]);
      expect(route.points.length, 4);
      expect(route.points[2].breakBefore, true);
      expect(route.points[3].breakBefore, false);
      expect(route.status, RunRouteStatus.partial);
    },
  );
  test(
    'invalid, duplicate and paused locations never create a fake segment',
    () {
      final route = RunRouteData.fromPackets([
        packet(
          1,
          finalPacket: true,
          locations: [
            point(1000),
            {'latitude': 91, 'longitude': 0, 'epochMs': 2000},
            point(3000),
            point(3000),
            point(4000, gap: true),
            point(30000),
          ],
        ),
      ]);
      expect(route.points.length, 4);
      expect(route.points.skip(1).every((p) => p.breakBefore), true);
    },
  );
  test('low accuracy, stationary jitter and impossible jumps are removed', () {
    final route = RunRouteData.fromPackets([
      packet(
        1,
        finalPacket: true,
        locations: [
          point(1000, accuracy: 5, moving: true),
          point(2000, accuracy: 80, moving: true),
          point(3000, accuracy: 5, moving: true),
          point(4000, accuracy: 5, moving: false),
          {
            'latitude': 38.0,
            'longitude': 128.0,
            'epochMs': 5000,
            'horizontalAccuracyMeters': 5.0,
            'isMoving': true,
          },
        ],
      ),
    ]);
    expect(route.points, hasLength(2));
    expect(route.points.last.breakBefore, true);
    expect(route.status, RunRouteStatus.ready);
  });
  test('only rejected GPS fixes report low route accuracy', () {
    final route = RunRouteData.fromPackets([
      packet(
        1,
        finalPacket: true,
        locations: [
          point(1000, accuracy: 120, moving: true),
          point(2000, accuracy: 90, moving: true),
        ],
      ),
    ]);
    expect(route.points, isEmpty);
    expect(route.status, RunRouteStatus.lowAccuracy);
  });
  test('route quality metadata survives the local artifact projection', () {
    const original = RunRoutePoint(
      37,
      127,
      1000,
      horizontalAccuracyMeters: 4.5,
      isMoving: true,
    );
    final restored = RunRoutePoint.fromJson(original.toJson());
    expect(restored.horizontalAccuracyMeters, 4.5);
    expect(restored.isMoving, true);
  });
  test('missing raw and legacy records are distinct from confirmed missing GPS fixes', () {
    expect(RunRouteData.fromPackets([]).status, RunRouteStatus.receiving);
    expect(
      RunRouteData.fromPackets([
        {'sequence': 1, 'isFinal': true, 'raw': null},
      ]).status,
      RunRouteStatus.legacy,
    );
    expect(
      RunRouteData.fromPackets([packet(1, finalPacket: true)]).status,
      RunRouteStatus.noCoordinates,
    );
    expect(
      RunRouteData.fromPackets([packet(2, finalPacket: true)]).status,
      RunRouteStatus.receiving,
    );
  });
  for (final diagnostic in {
    'permissionGranted': RunRouteStatus.permissionMissing,
    'locationEnabled': RunRouteStatus.locationDisabled,
    'supported': RunRouteStatus.unsupported,
  }.entries) {
    test(
      'watch ${diagnostic.key} is reported without guessing or generating a route',
      () {
        final data = RunRouteData.fromPackets([
          packet(1, finalPacket: true, capture: {diagnostic.key: false}),
        ]);
        expect(data.status, diagnostic.value);
        expect(data.points, isEmpty);
      },
    );
  }
  test('photo metrics unlock while route is still loading, then update on late packets', () async {
    watch.finalResult = const WearStoredRunResult(
      sessionId: 'test',
      distanceMeters: 100,
      activeDurationSeconds: 60,
      isFinal: true,
    );
    store.delayedRaw = Completer();
    final loading = c.loadFinal();
    await Future<void>.delayed(Duration.zero);
    expect(c.photo, isNotNull);
    expect(c.routeStatus, RunRouteStatus.loading);
    store.delayedRaw!.complete([
      packet(1, locations: [point(1000), point(2000)]),
    ]);
    await loading;
    expect(c.photo!.route.length, 2);
    expect(c.routeStatus, RunRouteStatus.partial);
    store.delayedRaw = null;
    store.packets = [
      packet(1, locations: [point(1000), point(2000)]),
      packet(2, finalPacket: true, locations: [point(3000)]),
    ];
    await c.loadFinal();
    expect(c.photo!.route.length, 3);
    expect(c.routeStatus, RunRouteStatus.ready);
  });

  test('granted location with no GPS fixes does not ask users to grant permission again', () {
    final route = RunRouteData.fromPackets([
      packet(
        1,
        finalPacket: true,
        capture: {
          'permissionGranted': true,
          'locationEnabled': true,
          'supported': true,
          'requested': true,
        },
      ),
    ]);
    expect(route.status, RunRouteStatus.gpsUnavailable);
    expect(route.points, isEmpty);
  });

  void camera(
    WidgetTester tester,
    Future<Object?> Function(MethodCall) handler,
  ) {
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
      RunPhotoEditor.channel,
      handler,
    );
    addTearDown(
      () => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
        RunPhotoEditor.channel,
        null,
      ),
    );
  }

  Widget entry() => MaterialApp(
    home: Builder(
      builder: (context) => Scaffold(
        body: TextButton(
          onPressed: () => RunPhotoEditor.open(context, c),
          child: const Text('촬영 시작'),
        ),
      ),
    ),
  );
  void readyPhoto() {
    c.photo = RunPhotoSnapshot(
      sessionId: 'test',
      seconds: 60,
      distanceMeters: 100,
      paceMillis: 360000,
      speedMps: 2.5,
      route: const [
        RunRoutePoint(37, 127, 1000),
        RunRoutePoint(37.01, 127.01, 2000),
      ],
    );
    c.routeStatus = RunRouteStatus.ready;
  }

  Future<void> editor(WidgetTester tester, {double scale = 1}) async {
    await tester.binding.setSurfaceSize(const Size(390, 844));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(
      MaterialApp(
        home: MediaQuery(
          data: MediaQueryData(textScaler: TextScaler.linear(scale)),
          child: RunPhotoEditor(controller: c, photoPath: '/test-photo.jpg'),
        ),
      ),
    );
    await tester.pumpAndSettle();
  }

  testWidgets(
    'camera is first and duplicate entry taps do not launch another capture',
    (tester) async {
      final capture = Completer<String?>();
      var calls = 0;
      camera(tester, (call) {
        expect(call.method, 'capture');
        calls++;
        return capture.future;
      });
      await tester.pumpWidget(entry());
      await tester.tap(find.text('촬영 시작'));
      await tester.tap(find.text('촬영 시작'));
      await tester.pump();
      expect(calls, 1);
      expect(find.byType(RunPhotoEditor), findsNothing);
      capture.complete('/test-photo.jpg');
      await tester.pumpAndSettle();
      expect(find.byType(RunPhotoEditor), findsOneWidget);
      expect(find.text('사진 선택'), findsNothing);
      expect(c.report, isNull);
      tester.state<NavigatorState>(find.byType(Navigator)).pop();
      await tester.pumpAndSettle();
    },
  );
  testWidgets('camera failure keeps entry usable and retries cleanly', (
    tester,
  ) async {
    var calls = 0;
    camera(tester, (_) async {
      if (calls++ == 0) throw PlatformException(code: 'NO_CAMERA');
      return null;
    });
    await tester.pumpWidget(entry());
    await tester.tap(find.text('촬영 시작'));
    await tester.pumpAndSettle();
    expect(find.textContaining('카메라를 열거나'), findsOneWidget);
    await tester.tap(find.text('촬영 시작'));
    await tester.pumpAndSettle();
    expect(calls, 2);
    expect(find.byType(RunPhotoEditor), findsNothing);
  });
  testWidgets(
    'all six stickers add, drag and delete; retake cancellation preserves edits',
    (tester) async {
      readyPhoto();
      camera(tester, (_) async => null);
      await editor(tester);
      for (final kind in RunStickerKind.values) {
        await tester.tap(find.byKey(ValueKey('add-${kind.name}')));
        await tester.pump();
      }
      for (var i = 0; i < 6; i++) {
        expect(find.byKey(ValueKey('sticker-$i')), findsOneWidget);
      }
      final last = find.byKey(const ValueKey('sticker-5'));
      final before = tester.getTopLeft(last);
      await tester.drag(last, const Offset(20, -30));
      await tester.pump();
      expect(tester.getTopLeft(last), isNot(before));
      await tester.tap(find.text('다시 촬영'));
      await tester.pumpAndSettle();
      expect(find.byKey(const ValueKey('sticker-5')), findsOneWidget);
      expect(
        tester.widget<Image>(find.byType(Image)).image,
        const FileImageTestMatcher('/test-photo.jpg'),
      );
      await tester.tap(find.byTooltip('선택한 스티커 삭제'));
      await tester.pump();
      expect(find.byKey(const ValueKey('sticker-5')), findsNothing);
      expect(tester.takeException(), isNull);
    },
  );
  testWidgets(
    'unavailable metrics explain why and late averages unlock without changing frozen distance',
    (tester) async {
      c.photo = RunPhotoSnapshot(
        sessionId: 'test',
        seconds: 60,
        distanceMeters: 100,
      );
      c.routeStatus = RunRouteStatus.receiving;
      await editor(tester, scale: 1.3);
      await tester.tap(find.byKey(const ValueKey('add-pace')));
      await tester.pump();
      expect(find.textContaining('평균 페이스 기록이 없어요'), findsOneWidget);
      expect(find.byKey(const ValueKey('sticker-0')), findsNothing);
      c.photo = RunPhotoSnapshot(
        sessionId: 'test',
        seconds: 99,
        distanceMeters: 999,
        paceMillis: 360000,
        speedMps: 2.5,
      );
      c.routeStatus = RunRouteStatus.noCoordinates;
      // Rebuild on a real controller notification without modifying survey data.
      await c.checkWatch();
      await tester.pump();
      await tester.tap(find.byKey(const ValueKey('add-pace')));
      await tester.pump();
      expect(find.byKey(const ValueKey('sticker-0')), findsOneWidget);
      await tester.tap(find.byKey(const ValueKey('add-distance')));
      await tester.pump();
      expect(find.text('0.10'), findsOneWidget);
      expect(find.text('1.00'), findsNothing);
      expect(find.text(RunRouteStatus.noCoordinates.message), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );

  Future<void> pumpNativeWork(WidgetTester tester) async {
    for (var i = 0; i < 50; i++) {
      await tester.runAsync(
        () => Future<void>.delayed(const Duration(milliseconds: 10)),
      );
      await tester.pump(const Duration(milliseconds: 20));
    }
  }

  for (final outcome in ['success', 'cancel', 'failure', 'metadata-failure']) {
    testWidgets('photo export $outcome only finishes after durable success', (
      tester,
    ) async {
      readyPhoto();
      c.phase = RunPhase.ended;
      await c.answerRpe(4);
      var exports = 0;
      camera(tester, (call) async {
        if (call.method == 'capture') {
          return File('assets/home/coach.png').absolute.path;
        }
        expect(call.method, 'save');
        exports++;
        expect((call.arguments as Map)['bytes'], isNotEmpty);
        if (outcome == 'cancel') return null;
        if (outcome == 'failure') throw PlatformException(code: 'SAVE_FAILED');
        if (outcome == 'metadata-failure') store.fail = true;
        return 'content://test/saved';
      });
      await tester.pumpWidget(entry());
      await tester.tap(find.text('촬영 시작'));
      await tester.pumpAndSettle();
      await pumpNativeWork(tester);
      await tester.tap(find.text('미리보기'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('사진 저장'));
      await pumpNativeWork(tester);
      expect(exports, 1);
      if (outcome == 'success') {
        expect(find.byType(RunPhotoEditor), findsNothing);
        expect(c.phase, RunPhase.ready);
        expect(store.documents['test']!['photoSaved'], true);
        expect(store.documents['test']!['rpe'], 4);
      } else {
        expect(find.byType(RunPhotoEditor), findsOneWidget);
        expect(c.ended, true);
        expect(c.photoSaved, false);
        if (outcome == 'metadata-failure') {
          expect(find.textContaining('사진은 앨범에 저장했지만'), findsOneWidget);
          store.fail = false;
          await tester.tap(find.text('완료 다시 시도'));
          await pumpNativeWork(tester);
          expect(exports, 1);
          expect(c.phase, RunPhase.ready);
          expect(find.byType(RunPhotoEditor), findsNothing);
        } else {
          // Unwind the static camera entry guard before the next test.
          tester.state<NavigatorState>(find.byType(Navigator)).pop();
          await tester.pumpAndSettle();
        }
      }
      expect(tester.takeException(), isNull);
    });
  }
}

class FileImageTestMatcher extends Matcher {
  const FileImageTestMatcher(this.path);
  final String path;
  @override
  bool matches(Object? item, Map matchState) =>
      item is ResizeImage &&
      item.imageProvider is FileImage &&
      (item.imageProvider as FileImage).file.path == path;
  @override
  Description describe(Description description) =>
      description.add('photo file $path');
}
