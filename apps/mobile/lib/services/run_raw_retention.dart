import '../models/running_session.dart';

/// Implement only when the deployed upload adapter verifies a committed server
/// receipt (not a socket send, Kafka publish, HTTP 202, or local queue insertion).
abstract interface class DurableRunningUpload {
  Future<RunChunkReceipt> uploadWithReceipt(
    String serverId,
    String chunkId,
    List<Map<String, dynamic>> raw,
  );
}

class RunChunkReceipt {
  const RunChunkReceipt({
    required this.runId,
    required this.chunkId,
    required this.firstSequence,
    required this.lastSequence,
    required this.durablyStored,
  });
  final String runId, chunkId;
  final int firstSequence, lastSequence;
  final bool durablyStored;
  bool matches(String server, String chunk, List<Map<String, dynamic>> raw) =>
      durablyStored &&
      runId == server &&
      chunkId == chunk &&
      firstSequence == raw.first['sequence'] &&
      lastSequence == raw.last['sequence'];
}

/// Small display projection retained independently of raw sensor packets.
/// The native store retains one sanitized final summary row as well.
Map<String, dynamic> buildLocalRunArtifacts(List<Map<String, dynamic>> raw) {
  final route = RunRouteData.fromPackets(raw);
  return {
    'version': 1,
    'finalSequence': raw.last['sequence'],
    'routeStatus': route.status.name,
    'route': route.points.map((point) => point.toJson()).toList(),
  };
}

RunRouteData? cachedRunRoute(Map<String, dynamic>? document) {
  final artifacts = document?['localArtifacts'];
  if (artifacts is! Map ||
      artifacts['version'] != 1 ||
      artifacts['route'] is! List) {
    return null;
  }
  try {
    return RunRouteData(
      (artifacts['route'] as List)
          .map(
            (point) =>
                RunRoutePoint.fromJson(Map<String, dynamic>.from(point as Map)),
          )
          .toList(),
      RunRouteStatus.values.byName(artifacts['routeStatus'] as String),
    );
  } catch (_) {
    return null;
  }
}
