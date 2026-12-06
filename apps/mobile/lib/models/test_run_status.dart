/// 서버가 판정한 초기 테스트 진행 상태.
///
/// 계약은 `GET /api/test-runs/status` 다. 앱이 워치 기록으로 계산하는 진행도와
/// 달리 이쪽은 분석까지 끝난 서버 판정이다. 기기를 바꿔도 따라오고, 목표 시간을
/// 채웠는지와 분석이 아직 도는 중인지를 구분해 준다.
library;

import 'home_data.dart';

/// 테스트 한 단계의 상태.
///
/// [processing] 과 [invalid] 를 반드시 구분해야 한다. 앞은 기다리라는 뜻이고
/// 뒤는 다시 뛰라는 뜻이어서, 사용자가 해야 할 일이 정반대다.
enum TestStepState {
  locked,
  available,
  running,
  processing,
  completed,
  invalid,
}

enum TestInitializationState { notStarted, inProgress, ready, beginnerReady }

class TestStepStatus {
  const TestStepStatus({
    required this.state,
    this.runId,
    this.reportStatus,
    this.endedAt,
  });
  final TestStepState state;
  final String? runId;
  final String? reportStatus;
  final DateTime? endedAt;

  bool get completed => state == TestStepState.completed;
  bool get waiting =>
      state == TestStepState.processing || state == TestStepState.running;
}

class TestRunStatus {
  const TestRunStatus({
    required this.initialization,
    required this.steps,
    this.nextTest,
    this.retestDueAt,
  });

  final TestInitializationState initialization;

  /// 초기 시퀀스 세 단계. 재테스트는 단계가 아니라 [nextTest] 로만 나타난다.
  final Map<InitialTest, TestStepStatus> steps;

  /// 서버가 고른 다음 테스트. 없으면 지금 할 테스트가 없다는 뜻이다.
  final InitialTest? nextTest;
  final DateTime? retestDueAt;

  int get completedCount =>
      InitialTest.initialSequence.where((t) => stepOf(t).completed).length;

  TestStepStatus stepOf(InitialTest test) =>
      steps[test] ?? const TestStepStatus(state: TestStepState.locked);

  /// 분석을 기다리는 중인 단계. 미달 종료와 구분해 안내해야 한다.
  InitialTest? get waitingTest =>
      InitialTest.initialSequence.where((t) => stepOf(t).waiting).firstOrNull;

  /// 서버가 무효로 판정한 단계.
  InitialTest? get invalidTest => InitialTest.initialSequence
      .where((t) => stepOf(t).state == TestStepState.invalid)
      .firstOrNull;

  /// The server owns test eligibility and initialization readiness.
  bool get initialSequenceDone =>
      initialization == TestInitializationState.ready;

  InitialTest? get requiredInitialTest =>
      nextTest?.isInitial == true ? nextTest : null;

  /// The first incomplete step alone can reopen. The status API includes
  /// report state and end time for that exact attempt, avoiding extra reads.
  (InitialTest?, bool) retryableTest({DateTime? now}) {
    if (requiredInitialTest != null || initialSequenceDone) {
      return (null, false);
    }
    for (final test in InitialTest.initialSequence) {
      final step = stepOf(test);
      if (step.completed) continue;
      if (step.state != TestStepState.processing || step.runId == null) {
        return (null, false);
      }
      if (step.reportStatus == 'FAILED') return (test, false);
      final endedAt = step.endedAt;
      if (step.reportStatus == 'READY' &&
          endedAt != null &&
          (now ?? DateTime.now()).difference(endedAt) >=
              const Duration(hours: 24)) {
        return (test, true);
      }
      return (null, false);
    }
    return (null, false);
  }

  static const _runTypes = {
    'TEST_EASY20': InitialTest.easy20,
    'TEST_6MIN': InitialTest.effort6,
    'TEST_12MIN': InitialTest.effort12,
    'RETEST_12MIN': InitialTest.retest12,
  };

  factory TestRunStatus.fromApi(Map<String, dynamic> data) {
    final tests = data['tests'];
    if (tests is! Map) {
      throw const FormatException('Test steps are missing');
    }
    return TestRunStatus(
      initialization: _initialization(data['initialization_status']),
      steps: Map.unmodifiable({
        InitialTest.easy20: _step(tests['r1']),
        InitialTest.effort6: _step(tests['r2']),
        InitialTest.effort12: _step(tests['r3']),
      }),
      // 서버가 아직 모르는 종류를 보내면 조용히 무시하지 않고 거부한다.
      nextTest: switch (data['next_run_type']) {
        null => null,
        final String value when _runTypes.containsKey(value) =>
          _runTypes[value],
        _ => throw const FormatException('Unknown next run type'),
      },
      retestDueAt: switch (data['retest_due_at']) {
        final String value => DateTime.tryParse(value),
        null => null,
        _ => throw const FormatException('Invalid retest due date'),
      },
    );
  }

  static TestInitializationState _initialization(Object? value) =>
      switch (value) {
        'NOT_STARTED' => TestInitializationState.notStarted,
        'IN_PROGRESS' => TestInitializationState.inProgress,
        'READY' => TestInitializationState.ready,
        'BEGINNER_READY' => TestInitializationState.beginnerReady,
        _ => throw const FormatException('Unknown initialization status'),
      };

  static TestStepStatus _step(Object? value) {
    if (value is! Map) {
      throw const FormatException('Invalid test step');
    }
    final runId = value['run_id'];
    if (runId != null && runId is! String) {
      throw const FormatException('Invalid test step run id');
    }
    return TestStepStatus(
      state: switch (value['status']) {
        'LOCKED' => TestStepState.locked,
        'AVAILABLE' => TestStepState.available,
        'RUNNING' => TestStepState.running,
        'PROCESSING' => TestStepState.processing,
        'COMPLETED' => TestStepState.completed,
        'INVALID' => TestStepState.invalid,
        _ => throw const FormatException('Unknown test step status'),
      },
      runId: runId as String?,
      reportStatus: switch (value['report_status']) {
        final String status
            when const {
              'PENDING',
              'PROCESSING',
              'READY',
              'FAILED',
            }.contains(status) =>
          status,
        _ => null,
      },
      endedAt: value['ended_at'] is String
          ? DateTime.tryParse(value['ended_at'] as String)
          : null,
    );
  }
}
