import 'run_phone_event_state.dart';

/// Preserves monotonic run state when UI writes race with upload acknowledgments.
class RunningDocumentMergePolicy {
  const RunningDocumentMergePolicy._();

  static void mergeInto(
    Map<String, dynamic> incoming,
    Map<String, dynamic> current, {
    required bool upload,
    required bool rpeUpdate,
  }) {
    incoming['serverId'] ??= current['serverId'];
    incoming['acked'] = _union(current['acked'], incoming['acked']);
    incoming['durableAcked'] = _union(
      current['durableAcked'],
      incoming['durableAcked'],
    );
    for (final key in _nativeOwnedKeys) {
      incoming[key] ??= current[key];
    }
    incoming['endSent'] =
        current['endSent'] == true || incoming['endSent'] == true;
    incoming['sentRpe'] ??= current['sentRpe'];
    final acknowledgedEvents = {
      ...acknowledgedPhoneEventKeys(current),
      ...acknowledgedPhoneEventKeys(incoming),
    };
    final phoneEvents = mergePhoneEvents(
      current['phoneEvents'],
      incoming['phoneEvents'],
    );
    incoming['phoneEvents'] = phoneEvents;
    incoming['phoneEventAcks'] = acknowledgedEvents.toList()..sort();
    incoming['phoneEventsSent'] = phoneEvents
        .where((event) => acknowledgedEvents.contains(phoneEventKey(event)))
        .length;
    for (final key in _monotonicBooleanKeys) {
      incoming[key] = current[key] == true || incoming[key] == true;
    }
    if (!rpeUpdate) {
      for (final key in _rpeKeys) {
        incoming[key] = current[key];
      }
    }
    if (_shouldKeepCurrentReport(current, incoming, upload: upload)) {
      incoming['analysisReport'] = current['analysisReport'];
    }
    if (upload) incoming['viewedAt'] = current['viewedAt'];
  }

  static List<Object?> _union(Object? current, Object? incoming) => {
    ...(current is List ? current : const []),
    ...(incoming is List ? incoming : const []),
  }.toList();

  static bool _shouldKeepCurrentReport(
    Map<String, dynamic> current,
    Map<String, dynamic> incoming, {
    required bool upload,
  }) {
    final currentReport = current['analysisReport'];
    final incomingReport = incoming['analysisReport'];
    if (currentReport is! Map) return false;
    if (incomingReport is! Map) return true;
    if (currentReport['report_status'] == 'READY' &&
        incomingReport['report_status'] != 'READY') {
      return true;
    }
    final currentRevision = _number(currentReport['report_revision']);
    final incomingRevision = _number(incomingReport['report_revision']);
    return currentRevision > incomingRevision ||
        (!upload && currentRevision == incomingRevision);
  }

  static const _nativeOwnedKeys = [
    'localArtifacts',
    'rawTransfer',
    'rawCleanup',
    'lateRawAfterCleanup',
  ];
  static const _monotonicBooleanKeys = ['photoSaved', 'postRunCompleted'];
  static const _rpeKeys = ['rpe', 'rpeAnswered'];

  static num _number(Object? value) => value is num ? value : 0;
}
