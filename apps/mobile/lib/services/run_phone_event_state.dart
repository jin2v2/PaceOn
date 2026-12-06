List<Map<String, dynamic>> normalizedPhoneEvents(Object? value) {
  if (value is! List) return const [];
  final byKey = <String, Map<String, dynamic>>{};
  for (final raw in value.whereType<Map>()) {
    final event = Map<String, dynamic>.from(raw);
    byKey.putIfAbsent(phoneEventKey(event), () => event);
  }
  final indexed = <({int index, Map<String, dynamic> event})>[];
  var index = 0;
  for (final event in byKey.values) {
    indexed.add((index: index++, event: event));
  }
  indexed.sort((first, second) {
    final time = _integer(first.event['occurred_at_ms'])!
        .compareTo(_integer(second.event['occurred_at_ms'])!);
    return time != 0 ? time : first.index.compareTo(second.index);
  });
  return indexed.map((item) => item.event).toList(growable: false);
}

List<Map<String, dynamic>> mergePhoneEvents(Object? first, Object? second) =>
    normalizedPhoneEvents([
      ...(first is List ? first : const []),
      ...(second is List ? second : const []),
    ]);

String phoneEventKey(Map<String, dynamic> event) {
  final occurredAt = _integer(event['occurred_at_ms']);
  final type = event['event_type'];
  final segment = _integer(event['segment_no']);
  if (occurredAt == null || occurredAt < 0 || type is! String || type.isEmpty) {
    throw const FormatException('Invalid phone event');
  }
  if (event['segment_no'] != null && (segment == null || segment < 0)) {
    throw const FormatException('Invalid phone event segment');
  }
  return '$occurredAt|$type|${segment ?? ''}';
}

Set<String> acknowledgedPhoneEventKeys(Map<String, dynamic> document) {
  final explicit = document['phoneEventAcks'];
  if (explicit is List) return explicit.whereType<String>().toSet();

  // Migrate the old prefix counter against its own event list before any
  // document merge can reorder or prepend events.
  final events = _phoneEventsInStoredOrder(document['phoneEvents']);
  final sent = (_integer(document['phoneEventsSent']) ?? 0).clamp(
    0,
    events.length,
  );
  return events.take(sent).map(phoneEventKey).toSet();
}

Map<String, dynamic> phoneEventPayload(Map<String, dynamic> event) => {
  'occurred_at_ms': _integer(event['occurred_at_ms']),
  'event_type': event['event_type'],
  'segment_no': _integer(event['segment_no']),
};

String phoneEventIdempotencyKey(
  String runId,
  Iterable<Map<String, dynamic>> events,
) {
  final values = events.map(phoneEventKey).toList(growable: false);
  var hash = 0x811c9dc5;
  for (final unit in values.join('\u0000').codeUnits) {
    hash ^= unit;
    hash = (hash * 0x01000193) & 0xffffffff;
  }
  final prefix = runId.length <= 42 ? runId : runId.substring(0, 42);
  final suffix = hash.toRadixString(16).padLeft(8, '0');
  return '$prefix:events:$suffix';
}

List<Map<String, dynamic>> _phoneEventsInStoredOrder(Object? value) {
  if (value is! List) return const [];
  final events = <Map<String, dynamic>>[];
  final keys = <String>{};
  for (final raw in value.whereType<Map>()) {
    final event = Map<String, dynamic>.from(raw);
    if (keys.add(phoneEventKey(event))) events.add(event);
  }
  return events;
}

int? _integer(Object? value) {
  if (value is! num || !value.isFinite) return null;
  final integer = value.toInt();
  return value == integer ? integer : null;
}
