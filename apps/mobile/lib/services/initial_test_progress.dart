import '../models/home_data.dart';
import '../models/test_run_status.dart';
import 'running_repository.dart';
import 'running_watch.dart';

int initialTestMinutes(InitialTest test) => switch (test) {
  InitialTest.easy20 => 20,
  InitialTest.effort6 => 6,
  InitialTest.effort12 => 12,
  InitialTest.retest12 => 12,
};

// Keep the device-only fallback aligned with the model's duration tolerance.
const testDurationToleranceSeconds = 15;

/// 테스트 진행 상태.
///
/// 서버 판정([server])이 있으면 그것이 기준이다. 분석까지 끝난 결과이고 기기를
/// 바꿔도 따라온다. 서버를 못 읽으면 기기의 최종 워치 기록으로 계산한 값으로
/// 되돌아간다 — 이쪽은 임상적·서버적 유효 판정이 아니라 화면 전환용이며,
/// Health Connect 로 가져온 요약은 인정하지 않는다.
class InitialTestProgress {
  const InitialTestProgress({
    this.recorded = 0,
    this.server,
    this.serverStatusUnavailable = false,
    this.retryTest,
    this.stalledTestRetry = false,
  });
  final int recorded;
  final InitialTest? retryTest;
  final bool stalledTestRetry;

  /// 서버 판정. `null` 이면 미연동이거나 조회에 실패해 로컬 계산을 쓰고 있다.
  final TestRunStatus? server;
  final bool serverStatusUnavailable;

  bool get awaitingServerVerdict =>
      recorded >= InitialTest.initialSequence.length &&
      (serverStatusUnavailable ||
          (server != null && !server!.initialSequenceDone));

  InitialTest? get next {
    if (retryTest != null) return retryTest;
    final serverNext = server?.requiredInitialTest;
    if (server != null) {
      return serverNext != null && serverNext.isInitial ? serverNext : null;
    }
    return recorded < InitialTest.initialSequence.length
        ? InitialTest.initialSequence[recorded]
        : null;
  }

  /// 분석을 기다리는 테스트. 목표 시간을 채웠는지 아직 모르는 상태다.
  InitialTest? get waitingForAnalysis =>
      retryTest == null ? server?.waitingTest : null;

  /// 서버가 무효로 판정한 테스트. 다시 뛰어야 한다.
  InitialTest? get invalid => server?.invalidTest;

  /// 서버가 응답하면 서버의 초기 측정 완료 판정을 따른다.
  bool get initialSequenceDone =>
      server?.initialSequenceDone ??
      (!serverStatusUnavailable &&
          recorded >= InitialTest.initialSequence.length);

  static Future<InitialTestProgress> load(
    RunningStore store,
    RunningWatch watch, {
    RunningApi? api,
  }) async {
    final server = await _server(api);
    if (server != null) {
      final retryTest = server.retryableTest();
      return InitialTestProgress(
        recorded: server.completedCount,
        server: server,
        retryTest: retryTest.$1,
        stalledTestRetry: retryTest.$2,
      );
    }
    final local = await _local(store, watch);
    return InitialTestProgress(
      recorded: local.recorded,
      serverStatusUnavailable:
          api != null && api.configured && api is RunningTestStatusApi,
    );
  }

  /// 조회 실패는 오류로 올리지 않는다. 서버를 못 읽어도 테스트는 진행할 수 있어야
  /// 하므로 로컬 계산으로 되돌아간다.
  static Future<TestRunStatus?> _server(RunningApi? api) async {
    // configured 는 RunningApi 에 있다. 두 타입은 서로 서브타입이 아니라 검사만
    // 으로는 승격되지 않으므로 캐스트해서 쓴다.
    if (api == null || !api.configured || api is! RunningTestStatusApi) {
      return null;
    }
    final statusApi = api as RunningTestStatusApi;
    try {
      return await statusApi.testRunStatus().timeout(
        const Duration(seconds: 8),
      );
    } catch (_) {
      return null;
    }
  }

  static Future<_LocalTestProgress> _local(
    RunningStore store,
    RunningWatch watch,
  ) async {
    final records =
        (await store.all())
            .where(
              (r) =>
                  r['phase'] == 'ended' &&
                  r['startedAt'] is int &&
                  r['goal'] is Map &&
                  r['sessionId'] is String,
            )
            .toList()
          ..sort(
            (a, b) => (a['startedAt'] as int).compareTo(b['startedAt'] as int),
          );
    var count = 0;
    for (final record in records) {
      final recordedTest = InitialTest.initialSequence
          .where((test) => (record['goal'] as Map)['test'] == test.name)
          .firstOrNull;
      if (recordedTest == null) continue;
      final sessionId = record['sessionId'] as String;
      final result = await watch.result(sessionId);
      if (count == InitialTest.initialSequence.length) continue;
      final test = InitialTest.initialSequence[count];
      if (recordedTest != test) continue;
      if (result == null ||
          result.sessionId != sessionId ||
          !result.isFinal ||
          result.activeDurationSeconds <
              initialTestMinutes(test) * 60 - testDurationToleranceSeconds) {
        continue;
      }
      count++;
    }
    return _LocalTestProgress(recorded: count);
  }
}

class _LocalTestProgress {
  const _LocalTestProgress({required this.recorded});

  final int recorded;
}
