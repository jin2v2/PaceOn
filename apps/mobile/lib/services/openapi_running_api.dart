import 'api_identifiers.dart';
import '../models/analysis_report.dart';
import '../models/run_ai_comment.dart';
import '../models/test_run_status.dart';
import '../models/running_session.dart';
import 'paceon_api_client.dart';
import 'paceon_backend_api.dart';
import 'run_raw_retention.dart';
import 'running_api.dart';
import 'running_api_payload_mapper.dart';

class OpenApiRunningApi
    implements
        RunningApi,
        DurableRunningUpload,
        RunningPrescriptionApi,
        RunningPrescriptionDetailApi,
        RunningPhoneEventsApi,
        RunningTransferStatusApi,
        RunningBadgeApi,
        RunningAiCommentApi,
        RunningSuggestionApi,
        RunningTestStatusApi {
  OpenApiRunningApi(
    this.client, {
    this.payloadMapper = const RunningApiPayloadMapper(),
  });

  factory OpenApiRunningApi.fromEnvironment({JsonApiTransport? transport}) =>
      OpenApiRunningApi(PaceOnApiClient.fromEnvironment(transport: transport));

  final PaceOnApiClient client;
  final RunningApiPayloadMapper payloadMapper;

  @override
  bool get configured => client.configured;

  @override
  Future<RunningGoal> createPrescription(
    RunningGoal requested, {
    required String idempotencyKey,
  }) async {
    final response = await client.request(
      'POST',
      '/api/prescriptions',
      body: {
        'requested_zone': requested.zone,
        'available_min': requested.minutes,
      },
      idempotencyKey: idempotencyKey,
      success: const {201},
    );
    return _prescriptionGoal(response);
  }

  @override
  Future<RunningGoal> prescription(String prescriptionId) async {
    final id = int.tryParse(prescriptionId);
    if (id == null || id < 1) {
      throw const FormatException('Invalid prescription id');
    }
    final response = await client.request('GET', '/api/prescriptions/$id');
    final goal = _prescriptionGoal(response);
    if (goal.prescriptionId != prescriptionId) {
      throw const FormatException('Prescription id mismatch');
    }
    return goal;
  }

  RunningGoal _prescriptionGoal(Map<String, dynamic> response) {
    final data = payloadMapper.responseData(response);
    final id = payloadMapper.integer(data['prescription_id']);
    final distanceMeters = payloadMapper.finiteDouble(
      data['target_distance_m'],
    );
    final availableMinutes = payloadMapper.integer(data['available_min']);
    final requestedZone = data['requested_zone'] as String?;
    final builtZone = data['built_zone'] as String?;
    final capped = data['capped'];
    final rawFlags = data['flags'];
    final rawSegments = data['segments'];
    if (id == null ||
        distanceMeters == null ||
        distanceMeters <= 0 ||
        availableMinutes == null ||
        requestedZone == null ||
        builtZone == null ||
        capped is! bool ||
        rawFlags is! List ||
        rawFlags.any((flag) => flag is! String) ||
        rawSegments is! List) {
      throw const FormatException('Invalid prescription response');
    }
    final segments = rawSegments
        .map((value) {
          final segment = payloadMapper.object(value);
          final seconds = payloadMapper.integer(segment['duration_s']);
          final rawPace = segment['target_pace_sec_per_km'];
          final pace = rawPace == null
              ? null
              : payloadMapper.finiteDouble(rawPace);
          final type = segment['segment_type'] as String?;
          final heartRate = payloadMapper.integer(segment['target_hr_bpm']);
          if (seconds == null ||
              seconds <= 0 ||
              type == null ||
              (rawPace != null && (pace == null || pace <= 0))) {
            throw const FormatException('Invalid prescription segment');
          }
          return RunningSegment(
            type,
            seconds,
            pace,
            targetHeartRate: heartRate,
          );
        })
        .toList(growable: false);
    final totalSeconds = segments.fold<int>(
      0,
      (sum, item) => sum + item.seconds,
    );
    return RunningGoal(
      minutes: availableMinutes,
      zone: builtZone,
      requestedZone: requestedZone,
      prescriptionId: id.toString(),
      distanceKm: distanceMeters / 1000,
      paceSeconds: totalSeconds / (distanceMeters / 1000),
      segments: segments,
      capped: capped,
      flags: rawFlags.cast<String>(),
    );
  }

  @override
  Future<String> register(String localId, Map<String, dynamic> metadata) async {
    if (!isUuid(localId)) {
      throw FormatException('The run API requires a UUID session id', localId);
    }
    final goal = payloadMapper.object(metadata['goal']);
    final prescription = payloadMapper.integer(goal['prescriptionId']);
    final runType = payloadMapper.runType(goal);
    if (runType == 'DAILY' && prescription == null) {
      throw const FormatException(
        'The run API requires a prescription for DAILY runs',
      );
    }
    late final Map<String, dynamic> response;
    try {
      response = await client.request(
        'POST',
        '/api/runs',
        body: {
          'run_id': localId,
          'run_type': runType,
          'prescription_id': ?prescription,
        },
        idempotencyKey: localId,
        success: const {201},
      );
    } on PaceOnApiException catch (error) {
      if (error.statusCode != 409 || error.code != 'RUN_ID_DUPLICATE') rethrow;
      // A prior create may have succeeded before its response was lost. The
      // status endpoint is owner scoped, so a successful lookup verifies it.
      await transferStatus(localId);
      return localId;
    }
    final data = payloadMapper.responseData(response);
    final runId = data['run_id'] as String?;
    if (runId != localId) throw const FormatException('Run id mismatch');
    return runId!;
  }

  @override
  Future<void> upload(
    String serverId,
    String chunkId,
    List<Map<String, dynamic>> raw,
  ) async {
    await uploadWithReceipt(serverId, chunkId, raw);
  }

  @override
  Future<RunChunkReceipt> uploadWithReceipt(
    String serverId,
    String chunkId,
    List<Map<String, dynamic>> raw,
  ) async {
    if (raw.isEmpty) throw const FormatException('A run batch cannot be empty');
    final batchId = batchUuid(serverId, chunkId);
    final first = payloadMapper.sequence(raw.first);
    final last = payloadMapper.sequence(raw.last);
    final samples = raw.map(payloadMapper.sample).toList(growable: false);
    final response = await client.request(
      'PUT',
      '/api/runs/$serverId/batches/$batchId',
      body: {
        'type': 'RUN_METRICS_BATCH',
        'schemaVersion': 2,
        'batchId': batchId,
        'clientRunId': serverId,
        'sequenceStart': first,
        'sequenceEnd': last,
        'sampleCount': samples.length,
        'samples': samples,
      },
      success: const {200, 201},
    );
    final data = payloadMapper.responseData(response);
    // The backend receipt declares this as a required boolean. Treat a missing
    // or differently typed value as an unverifiable durable acknowledgement.
    if (data['clientRunId'] != serverId ||
        data['batchId'] != batchId ||
        data['sequenceStart'] != first ||
        data['sequenceEnd'] != last ||
        data['sampleCount'] != samples.length ||
        data['durablyStored'] is! bool) {
      throw const FormatException('Run batch receipt mismatch');
    }
    return RunChunkReceipt(
      runId: serverId,
      chunkId: chunkId,
      firstSequence: first,
      lastSequence: last,
      durablyStored: data['durablyStored'] as bool,
    );
  }

  @override
  Future<void> end(
    String serverId, {
    required int totalSampleCount,
    required int lastSequence,
  }) async {
    final response = await client.request(
      'PUT',
      '/api/runs/$serverId/stream-end',
      body: {
        'type': 'RUN_METRICS_STREAM_ENDED',
        'schemaVersion': 2,
        'clientRunId': serverId,
        'totalSampleCount': totalSampleCount,
        'lastSequence': lastSequence,
      },
      success: const {200, 202},
    );
    final data = payloadMapper.responseData(response);
    // The backend success DTO declares stream_end_received as a required
    // boolean. Without an explicit true, the stream closure is not verified.
    if (data['run_id'] != serverId ||
        data['stream_end_received'] != true ||
        payloadMapper.integer(data['expected_sample_count']) !=
            totalSampleCount ||
        payloadMapper.integer(data['last_sequence']) != lastSequence) {
      throw const FormatException('Stream-end receipt mismatch');
    }
  }

  @override
  Future<RunTransferStatus> transferStatus(String serverId) async {
    final response = await client.request(
      'GET',
      '/api/runs/$serverId/transfer-status',
    );
    final data = payloadMapper.responseData(response);
    if (data['run_id'] != serverId) {
      throw const FormatException('Transfer status run id mismatch');
    }
    final streamEndReceived = data['stream_end_received'];
    final expectedSampleCount = payloadMapper.integer(
      data['expected_sample_count'],
    );
    final lastSequence = payloadMapper.integer(data['last_sequence']);
    final receivedSampleCount = payloadMapper.integer(
      data['received_unique_sample_count'],
    );
    if (streamEndReceived is! bool ||
        receivedSampleCount == null ||
        receivedSampleCount < 0) {
      throw const FormatException('Invalid transfer status counters');
    }
    final ranges = data['missing_ranges'];
    if (ranges is! List) {
      throw const FormatException('Transfer status missing ranges are invalid');
    }
    final missing = ranges
        .map((value) {
          if (value is! Map || value.keys.any((key) => key is! String)) {
            throw const FormatException('Invalid missing sample range');
          }
          final range = Map<String, dynamic>.from(value);
          final from = payloadMapper.integer(range['from']);
          final to = payloadMapper.integer(range['to']);
          if (from == null || to == null || from < 0 || to < from) {
            throw const FormatException('Invalid missing sample range');
          }
          return (from: from, to: to);
        })
        .toList(growable: false);
    final state = data['transfer_status'];
    if (state != 'COMPLETE' &&
        state != 'WAITING_FOR_SAMPLES' &&
        state != 'RECEIVING') {
      throw const FormatException('Invalid transfer status');
    }
    final complete = state == 'COMPLETE';
    final receiving = state == 'RECEIVING';
    final waitingForSamples = state == 'WAITING_FOR_SAMPLES';
    if ((streamEndReceived &&
            (expectedSampleCount == null ||
                expectedSampleCount < 1 ||
                lastSequence == null ||
                lastSequence < 0)) ||
        (!streamEndReceived &&
            (expectedSampleCount != null || lastSequence != null)) ||
        (complete && (!streamEndReceived || missing.isNotEmpty)) ||
        (waitingForSamples && (!streamEndReceived || missing.isEmpty)) ||
        (receiving && streamEndReceived)) {
      throw const FormatException('Inconsistent transfer status');
    }
    return RunTransferStatus(complete: complete, missingRanges: missing);
  }

  @override
  Future<List<Map<String, dynamic>>> newBadges(String serverId) =>
      PaceOnBackendApi(client).newBadges(serverId);

  @override
  Future<RunAiComment> aiComment(String serverId) async {
    final data = await PaceOnBackendApi(client).runComment(serverId);
    return RunAiComment.fromApi(data, runId: serverId);
  }

  @override
  Future<TestRunStatus> testRunStatus() async {
    final data = await PaceOnBackendApi(client).testRunStatus();
    return TestRunStatus.fromApi(data);
  }

  @override
  Future<NextSessionSuggestion?> nextSuggestion() async {
    final data = await PaceOnBackendApi(client).nextSuggestion();
    return NextSessionSuggestion.fromApi(data);
  }

  @override
  Future<RunRpeReceipt> rpe(String serverId, int value) async {
    if (value < 0 || value > 10) {
      throw RangeError.range(value, 0, 10, 'value');
    }
    final response = await client.request(
      'PUT',
      '/api/runs/$serverId/rpe',
      body: {'rpe_cr10': value},
      success: const {202},
    );
    final data = payloadMapper.responseData(response);
    if (data['run_id'] != serverId || data['rpe_cr10'] != value) {
      throw const FormatException('RPE receipt mismatch');
    }
    return RunRpeReceipt(
      runId: serverId,
      value: value,
      // 서버가 말하지 않으면 재처리를 기다리지 않는다. 오지 않을 리비전을
      // 기다리며 폴링을 돌릴 이유가 없다.
      reprocessing: data['reprocessing'] == true,
    );
  }

  @override
  Future<RunPhoneEventsReceipt> postPhoneEvents(
    String serverId,
    List<Map<String, dynamic>> events, {
    required String idempotencyKey,
  }) async {
    if (events.isEmpty) {
      throw const FormatException('A phone event request cannot be empty');
    }
    final response = await client.request(
      'POST',
      '/api/runs/$serverId/events',
      body: {'events': events},
      idempotencyKey: idempotencyKey,
      success: const {201},
    );
    final data = payloadMapper.responseData(response);
    final acceptedCount = payloadMapper.integer(data['accepted_count']);
    if (data['run_id'] != serverId || acceptedCount != events.length) {
      throw const FormatException('Phone event receipt mismatch');
    }
    return RunPhoneEventsReceipt(
      runId: serverId,
      acceptedCount: acceptedCount!,
    );
  }

  @override
  Future<AnalysisReport> report(String serverId) async {
    final response = await client.request('GET', '/api/runs/$serverId/report');
    final data = payloadMapper.responseData(response);
    if (data['run_id'] != serverId) {
      throw const FormatException('Report run id mismatch');
    }
    final result = payloadMapper.objectOrNull(data['result']);
    final report = payloadMapper.object(result?['report']);
    final processedAt = result?['processed_at'] as String?;
    final revision = DateTime.tryParse(processedAt ?? '')
        ?.millisecondsSinceEpoch;
    if (result != null) {
      final distance = payloadMapper.finiteDouble(result['distance_m']);
      final duration = payloadMapper.integer(result['duration_s']);
      final averagePace = payloadMapper.finiteDouble(
        result['avg_pace_sec_per_km'],
      );
      final averageHeartRate = payloadMapper.finiteDouble(result['avg_hr_bpm']);
      final resolvedAveragePace =
          averagePace ??
          (distance != null && distance > 0 && duration != null
              ? duration / (distance / 1000)
              : null);
      final existing = payloadMapper.object(report['summary']);
      report['summary'] = {
        ...existing,
        'distance_m': ?distance,
        'duration_s': ?duration,
        'avg_pace_sec_km': ?resolvedAveragePace,
        'avg_hr': ?averageHeartRate,
      };
    }
    return AnalysisReport.fromJson({
      'run_id': serverId,
      'report_status': data['report_status'],
      'report_revision': revision ?? 0,
      'report_json': report.isEmpty ? null : report,
      'error': data['error'],
    });
  }
}
