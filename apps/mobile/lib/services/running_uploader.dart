import '../l10n/app_strings.dart';

import '../models/analysis_report.dart';
import 'run_phone_event_state.dart';
import 'run_raw_retention.dart';
import 'running_api.dart';
import 'running_document_writer.dart';
import 'running_store.dart';

/// A durable queue per session, independent of the currently visible run.
class RunningUploader {
  RunningUploader(this.api, this.store, {this.canUpload});
  final RunningApi api;
  final RunningStore store;
  final bool Function()? canUpload;
  void _requireConsent() {
    if (canUpload?.call() == false) {
      throw StateError(AppStrings.consentRequired);
    }
  }

  static final _locks = Expando<Map<String, Future<AnalysisReport>>>();
  Future<void> _commit(Map<String, dynamic> document) =>
      RunningDocumentWriter.save(store, document, upload: true);

  Future<AnalysisReport> deliver(Map<String, dynamic> document) {
    final pending = _locks[api] ??= <String, Future<AnalysisReport>>{};
    final id = document['sessionId'] as String;
    return pending[id] ??= _deliver(document).whenComplete(() {
      pending.remove(id);
    });
  }

  Future<AnalysisReport> _deliver(Map<String, dynamic> document) async {
    _requireConsent();
    final id = document['sessionId'] as String;
    final server = await _registeredServer(id, document);
    document['serverId'] = server;
    await _commit(document);

    await _sendPhoneEventsIfNeeded(id, server, document);

    final source = await _loadUploadSource(id, document);
    if (!source.cleaned) {
      document['localArtifacts'] = buildLocalRunArtifacts(source.packets);
      await _commit(document);
    }
    final chunkKeys = await _uploadPendingChunks(
      id: id,
      server: server,
      packets: source.packets,
      document: document,
    );
    await _sendEndIfNeeded(server, source.packets, document);
    await _verifyTransfer(server, source.packets, document);
    final durableAcked = (document['durableAcked'] as List? ?? [])
        .whereType<String>()
        .toSet();
    if (!source.cleaned &&
        api is DurableRunningUpload &&
        chunkKeys.isNotEmpty &&
        chunkKeys.every(durableAcked.contains)) {
      document['rawTransfer'] = {
        'durable': true,
        'finalSequence': source.packets.last['sequence'],
        'sampleCount': source.packets.length,
        'chunkKeys': chunkKeys,
      };
      await _commit(document);
    }
    await _sendRpeIfNeeded(server, document);
    return _fetchReport(server, document);
  }

  Future<void> _sendPhoneEventsIfNeeded(
    String id,
    String server,
    Map<String, dynamic> document,
  ) async {
    if (api is! RunningPhoneEventsApi) return;
    final eventsApi = api as RunningPhoneEventsApi;
    final events = normalizedPhoneEvents(document['phoneEvents']);
    final acknowledged = acknowledgedPhoneEventKeys(document);
    final pending = events
        .where((event) => !acknowledged.contains(phoneEventKey(event)))
        .toList(growable: false);
    if (pending.isEmpty) return;
    final payload = pending.map(phoneEventPayload).toList(growable: false);
    _requireConsent();
    final receipt = await eventsApi
        .postPhoneEvents(
          server,
          payload,
          idempotencyKey: phoneEventIdempotencyKey(id, pending),
        )
        .timeout(_requestTimeout);
    if (receipt.runId != server || receipt.acceptedCount != payload.length) {
      throw StateError(_unverifiedEventReceipt);
    }
    acknowledged.addAll(pending.map(phoneEventKey));
    document['phoneEventAcks'] = acknowledged.toList()..sort();
    document['phoneEventsSent'] = events
        .where((event) => acknowledged.contains(phoneEventKey(event)))
        .length;
    await _commit(document);
  }

  Future<String> _registeredServer(
    String id,
    Map<String, dynamic> document,
  ) async =>
      document['serverId'] as String? ??
      await api
          .register(id, {
            'goal': document['goal'],
            'startedAt': document['startedAt'],
          })
          .timeout(_requestTimeout);

  Future<({bool cleaned, List<Map<String, dynamic>> packets})>
  _loadUploadSource(String id, Map<String, dynamic> document) async {
    // A native save can atomically finish cleanup; refresh its native-owned marker.
    final stored = await store.byId(id);
    document['rawCleanup'] = stored?['rawCleanup'];
    document['lateRawAfterCleanup'] = stored?['lateRawAfterCleanup'];
    final cleaned = (document['rawCleanup'] as Map?)?['state'] == 'deleted';
    if (document['lateRawAfterCleanup'] == true) {
      throw StateError(AppStrings.incompleteRaw);
    }
    final packets = cleaned ? <Map<String, dynamic>>[] : await store.raw(id);
    if (!cleaned && (packets.isEmpty || packets.last['isFinal'] != true)) {
      throw StateError(AppStrings.waitingForRaw);
    }
    for (var i = 0; i < packets.length; i++) {
      final sequence = _integer(packets[i]['sequence']);
      if (sequence != i + 1 || packets[i]['raw'] == null) {
        throw StateError(AppStrings.incompleteRaw);
      }
      // Platform channels may decode an integral JSON number as a double.
      // Normalize it once at the uploader boundary for all downstream users.
      packets[i]['sequence'] = sequence;
    }
    return (cleaned: cleaned, packets: packets);
  }

  Future<List<String>> _uploadPendingChunks({
    required String id,
    required String server,
    required List<Map<String, dynamic>> packets,
    required Map<String, dynamic> document,
  }) async {
    final acked = (document['acked'] as List? ?? const [])
        .whereType<String>()
        .toSet();
    final durableAcked = (document['durableAcked'] as List? ?? [])
        .whereType<String>()
        .toSet();
    final chunkKeys = <String>[];
    for (var i = 0; i < packets.length; i += _chunkSize) {
      final chunk = packets.sublist(
        i,
        (i + _chunkSize).clamp(0, packets.length),
      );
      final key = '$id:${chunk.first['sequence']}-${chunk.last['sequence']}';
      chunkKeys.add(key);
      if (acked.contains(key) &&
          (api is! DurableRunningUpload || durableAcked.contains(key))) {
        continue;
      }
      await _uploadChunk(server, key, chunk, durableAcked, document);
      acked.add(key);
      document['acked'] = acked.toList();
      await _commit(document);
    }
    return chunkKeys;
  }

  Future<void> _verifyTransfer(
    String server,
    List<Map<String, dynamic>> packets,
    Map<String, dynamic> document,
  ) async {
    final transferApi = api;
    if (transferApi is! RunningTransferStatusApi) return;
    final statusApi = transferApi as RunningTransferStatusApi;
    _requireConsent();
    var status = await statusApi
        .transferStatus(server)
        .timeout(_requestTimeout);
    if (status.complete) return;
    if (packets.isNotEmpty && status.missingRanges.isNotEmpty) {
      final durableAcked = (document['durableAcked'] as List? ?? [])
          .whereType<String>()
          .toSet();
      for (var i = 0; i < packets.length; i += _chunkSize) {
        final chunk = packets.sublist(
          i,
          (i + _chunkSize).clamp(0, packets.length),
        );
        final first = chunk.first['sequence'] as int;
        final last = chunk.last['sequence'] as int;
        if (!status.missingRanges.any(
          (range) => range.from <= last && range.to >= first,
        )) {
          continue;
        }
        final key = '${document['sessionId']}:$first-$last';
        await _uploadChunk(server, key, chunk, durableAcked, document);
      }
      status = await statusApi.transferStatus(server).timeout(_requestTimeout);
    }
    if (status.complete) return;
    for (final delay in _transferPollDelays) {
      await Future<void>.delayed(delay);
      _requireConsent();
      status = await statusApi.transferStatus(server).timeout(_requestTimeout);
      if (status.complete) return;
    }
    throw StateError(_incompleteTransfer);
  }

  Future<void> _uploadChunk(
    String server,
    String key,
    List<Map<String, dynamic>> chunk,
    Set<String> durableAcked,
    Map<String, dynamic> document,
  ) async {
    _requireConsent();
    final uploadApi = api;
    if (uploadApi is DurableRunningUpload) {
      final durableUploadApi = uploadApi as DurableRunningUpload;
      final receipt = await durableUploadApi
          .uploadWithReceipt(server, key, chunk)
          .timeout(_requestTimeout);
      if (!receipt.matches(server, key, chunk)) {
        throw StateError(_unverifiedReceipt);
      }
      durableAcked.add(key);
      document['durableAcked'] = durableAcked.toList();
      return;
    }
    await uploadApi.upload(server, key, chunk).timeout(_requestTimeout);
  }

  Future<void> _sendEndIfNeeded(
    String server,
    List<Map<String, dynamic>> packets,
    Map<String, dynamic> document,
  ) async {
    if (document['endSent'] != true) {
      _requireConsent();
      final transfer = document['rawTransfer'] as Map?;
      await api
          .end(
            server,
            totalSampleCount: packets.isEmpty
                ? (_integer(transfer?['sampleCount']) ?? 0)
                : packets.length,
            lastSequence: packets.isEmpty
                ? (_integer(transfer?['finalSequence']) ?? 0)
                : (packets.last['sequence'] as num).toInt(),
          )
          .timeout(_requestTimeout);
      document['endSent'] = true;
      await _commit(document);
    }
  }

  Future<void> _sendRpeIfNeeded(
    String server,
    Map<String, dynamic> document,
  ) async {
    final rpe = _integer(document['rpe']);
    if (rpe == null || rpe == document['sentRpe']) return;
    _requireConsent();
    final receipt = await api.rpe(server, rpe).timeout(_requestTimeout);
    document['sentRpe'] = rpe;
    if (receipt.reprocessing) {
      // 서버가 재처리를 발행했다. 기준선은 다음 조회에서 정한다. 아직 리포트를
      // 한 번도 받지 못했을 수 있어 지금은 비교할 값이 없다.
      document[awaitedRevisionKey] = _baselineUnknown;
    } else {
      document.remove(awaitedRevisionKey);
    }
    await _commit(document);
  }

  /// RPE 재처리로 올라갈 리포트 리비전의 기준선. 이 값이 문서에 남아 있는 동안은
  /// 리포트가 READY 여도 최종이 아니다.
  static const awaitedRevisionKey = 'rpeAwaitedRevision';

  /// 기준선을 아직 모른다는 표시. 실제 리비전은 음수가 되지 않는다.
  static const _baselineUnknown = -1;

  Future<AnalysisReport> _fetchReport(
    String server,
    Map<String, dynamic> document,
  ) async {
    _requireConsent();
    final report = await api.report(server).timeout(_requestTimeout);
    if (report.runId != null && report.runId != server) {
      throw StateError(_reportSessionMismatch);
    }
    document['delivery'] = report.status.name;
    document['analysisReport'] = report.toJson();
    final awaited = _integer(document[awaitedRevisionKey]);
    if (awaited == _baselineUnknown) {
      // 재처리 발행 직후의 조회다. 이 리비전이 아직 반영 전이므로 기준선이 된다.
      document[awaitedRevisionKey] = report.revision;
    } else if (awaited != null && report.revision > awaited) {
      // 기준선을 넘었다. 설문값이 반영된 분석이다.
      document.remove(awaitedRevisionKey);
    }
    await _commit(document);
    return report;
  }

  static int? _integer(Object? value) {
    if (value is! num || !value.isFinite) return null;
    final integer = value.toInt();
    return value == integer ? integer : null;
  }

  static const _chunkSize = 30;
  static const _requestTimeout = Duration(seconds: 20);
  static const _transferPollDelays = [
    Duration(milliseconds: 100),
    Duration(milliseconds: 300),
  ];
  static const _unverifiedReceipt = 'Unverified durable chunk receipt';
  static const _unverifiedEventReceipt = 'Unverified phone event receipt';
  static const _incompleteTransfer = 'Server run transfer is incomplete';
  static const _reportSessionMismatch = 'Report session mismatch';
}
