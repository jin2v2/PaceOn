import 'dart:math';

final _uuidPattern = RegExp(
  r'^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$',
  caseSensitive: false,
);

bool isUuid(String value) => _uuidPattern.hasMatch(value);

String newUuidV4([Random? random]) {
  final source = random ?? Random.secure();
  final bytes = List<int>.generate(16, (_) => source.nextInt(256));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  final hex = bytes
      .map((value) => value.toRadixString(16).padLeft(2, '0'))
      .join();
  return '${hex.substring(0, 8)}-${hex.substring(8, 12)}-'
      '${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}';
}

/// Stable UUID-shaped batch identifier for an already durable local chunk key.
/// Reusing it on retry preserves the server's idempotency contract.
String batchUuid(String runId, String chunkKey) {
  if (!isUuid(runId)) {
    throw FormatException('Run id must be a UUID', runId);
  }
  var hash = 0x811c9dc5;
  for (final byte in chunkKey.codeUnits) {
    hash ^= byte;
    hash = (hash * 0x01000193) & 0xffffffff;
  }
  final source = runId.replaceAll('-', '').toLowerCase();
  final suffix = hash.toRadixString(16).padLeft(8, '0');
  final value = '${source.substring(0, 24)}$suffix';
  return '${value.substring(0, 8)}-${value.substring(8, 12)}-'
      '5${value.substring(13, 16)}-8${value.substring(17, 20)}-'
      '${value.substring(20)}';
}
