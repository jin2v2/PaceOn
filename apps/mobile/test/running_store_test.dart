import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/services/running_repository.dart';

import 'running_test.dart' show MemoryRunStore, FakeRunningApi;

class DirectLookupStore extends MemoryRunStore {
  final lookedUpIds = <String>[];

  @override
  Future<List<Map<String, dynamic>>> all() =>
      throw StateError('Uploader must not enumerate session history');

  @override
  Future<Map<String, dynamic>?> byId(String sessionId) {
    lookedUpIds.add(sessionId);
    return super.byId(sessionId);
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test(
    'native single lookup sends the ID and handles a missing session',
    () async {
      final calls = <MethodCall>[];
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(NativeRunningStore.channel, (
        call,
      ) async {
        calls.add(call);
        return call.arguments['sessionId'] == 'one'
            ? jsonEncode({'sessionId': 'one', 'rpe': 6})
            : null;
      });
      addTearDown(
        () => messenger.setMockMethodCallHandler(
          NativeRunningStore.channel,
          null,
        ),
      );
      final store = NativeRunningStore();
      expect(await store.byId('one'), {'sessionId': 'one', 'rpe': 6});
      expect(await store.byId('missing'), isNull);
      expect(calls.map((call) => call.method), ['sessionById', 'sessionById']);
      expect(calls.map((call) => call.arguments), [
        {'sessionId': 'one'},
        {'sessionId': 'missing'},
      ]);
    },
  );

  test(
    'many upload chunks use direct lookup and preserve current metadata',
    () async {
      final store = DirectLookupStore();
      for (var i = 0; i < 500; i++) {
        await store.save({'sessionId': 'old-$i', 'rpe': 4});
      }
      final current = <String, dynamic>{
        'sessionId': 'run',
        'rpe': 6,
        'rpeAnswered': true,
        'photoSaved': true,
        'postRunCompleted': true,
        'analysisReport': {'report_status': 'READY', 'report_revision': 3},
      };
      await store.save(current);
      store.packets = List.generate(
        301,
        (i) => {
          'sequence': i + 1,
          'isFinal': i == 300,
          'raw': {'state': i == 300 ? 'ENDED' : 'ACTIVE'},
        },
      );
      final api = FakeRunningApi();
      await RunningUploader(
        api,
        store,
      ).deliver({'sessionId': 'run', 'goal': {}});
      final saved = store.documents['run']!;
      expect(api.chunks.length, 11);
      expect(saved['acked'], api.chunks);
      expect(saved['rpe'], 6);
      expect(saved['photoSaved'], isTrue);
      expect(saved['postRunCompleted'], isTrue);
      expect(saved['analysisReport'], current['analysisReport']);
      expect(store.lookedUpIds.length, greaterThanOrEqualTo(11));
      expect(store.lookedUpIds.toSet(), {'run'});
      expect(store.documents['old-499'], {'sessionId': 'old-499', 'rpe': 4});
    },
  );
}
