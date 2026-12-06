import '../models/running_session.dart';
import 'run_raw_retention.dart';
import 'running_repository.dart';

/// The display projection survives raw cleanup and is shared by history, maps
/// and photo stickers. Raw packets are only a fallback for older local records.
Future<RunRouteData> loadStoredRunRoute(RunningStore store, String id) async {
  final document = (await store.all())
      .where((doc) => doc['sessionId'] == id)
      .firstOrNull;
  final cached = cachedRunRoute(document);
  if (cached != null) return cached;
  final packets = await store.raw(id);
  final route = RunRouteData.fromPackets(packets);
  final complete =
      packets.isNotEmpty &&
      packets.last['isFinal'] == true &&
      packets.indexed.every(
        (entry) =>
            entry.$2['sequence'] == entry.$1 + 1 && entry.$2['raw'] != null,
      );
  if (document != null && complete) {
    await RunningDocumentWriter.save(store, {
      ...document,
      'localArtifacts': buildLocalRunArtifacts(packets),
    });
  }
  return route;
}
