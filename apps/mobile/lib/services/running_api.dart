import '../l10n/app_strings.dart';

import '../models/analysis_report.dart';
import '../models/run_ai_comment.dart';
import '../models/test_run_status.dart';
import '../models/running_session.dart';

/// Authenticated running API boundary. Implementations must never fake success.
abstract interface class RunningApi {
  bool get configured;
  Future<String> register(String localId, Map<String, dynamic> metadata);
  Future<void> upload(
    String serverId,
    String chunkId,
    List<Map<String, dynamic>> raw,
  );
  Future<void> end(
    String serverId, {
    required int totalSampleCount,
    required int lastSequence,
  });
  Future<RunRpeReceipt> rpe(String serverId, int value);
  Future<AnalysisReport> report(String serverId);
}

abstract interface class RunningPrescriptionApi {
  Future<RunningGoal> createPrescription(
    RunningGoal requested, {
    required String idempotencyKey,
  });
}

abstract interface class RunningPrescriptionDetailApi {
  Future<RunningGoal> prescription(String prescriptionId);
}

abstract interface class RunningPhoneEventsApi {
  Future<RunPhoneEventsReceipt> postPhoneEvents(
    String serverId,
    List<Map<String, dynamic>> events, {
    required String idempotencyKey,
  });
}

/// RPE 등록 영수증.
///
/// 서버는 이미 분석 결과가 있는 러닝에 체감 강도가 들어오면 커밋 뒤에 재처리를
/// 발행하고 그 사실을 [reprocessing] 으로 알려 준다. 재처리는 비동기라서 바로
/// 이어 받는 리포트는 아직 이 값이 반영되지 않은 리비전이다. 이 신호를 버리면
/// 앱은 설문값이 빠진 분석을 계속 보여 준다.
class RunRpeReceipt {
  const RunRpeReceipt({
    required this.runId,
    required this.value,
    required this.reprocessing,
  });

  final String runId;
  final int value;
  final bool reprocessing;
}

class RunPhoneEventsReceipt {
  const RunPhoneEventsReceipt({
    required this.runId,
    required this.acceptedCount,
  });

  final String runId;
  final int acceptedCount;
}

class RunTransferStatus {
  const RunTransferStatus({
    required this.complete,
    required this.missingRanges,
  });
  final bool complete;
  final List<({int from, int to})> missingRanges;
}

abstract interface class RunningTransferStatusApi {
  Future<RunTransferStatus> transferStatus(String serverId);
}

/// 서버가 판정한 테스트 진행 상태 조회.
///
/// 앱의 워치 기록 계산과 달리 분석까지 끝난 판정이다. 미연동 환경에서는
/// 호출하지 않고 로컬 계산으로 되돌아간다.
abstract interface class RunningTestStatusApi {
  Future<TestRunStatus> testRunStatus();
}

/// AI 해설 조회. 리포트 조회와 분리해 해설이 없어도 리포트는 그대로 뜬다.
abstract interface class RunningAiCommentApi {
  Future<RunAiComment> aiComment(String serverId);
}

/// 다음 세션 제안 조회. 제안이 없으면 `null` 이다. 오류가 아니다.
abstract interface class RunningSuggestionApi {
  Future<NextSessionSuggestion?> nextSuggestion();
}

abstract interface class RunningBadgeApi {
  Future<List<Map<String, dynamic>>> newBadges(String serverId);
}

class UnconfiguredRunningApi implements RunningApi {
  const UnconfiguredRunningApi();
  @override
  bool get configured => false;
  Never _missing() => throw StateError(AppStrings.apiUnavailable);
  @override
  Future<String> register(
    String localId,
    Map<String, dynamic> metadata,
  ) async => _missing();
  @override
  Future<void> upload(
    String serverId,
    String chunkId,
    List<Map<String, dynamic>> raw,
  ) async => _missing();
  @override
  Future<void> end(
    String serverId, {
    required int totalSampleCount,
    required int lastSequence,
  }) async => _missing();
  @override
  Future<RunRpeReceipt> rpe(String serverId, int value) async => _missing();
  @override
  Future<AnalysisReport> report(String serverId) async => _missing();
}
