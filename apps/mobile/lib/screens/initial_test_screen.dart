import 'package:flutter/material.dart';

import '../controllers/running_controller.dart';
import '../models/home_data.dart';
import '../l10n/test_run_strings.dart';
import '../services/initial_test_progress.dart';
import '../services/onboarding_repository.dart';
import '../theme/home_theme.dart';
import 'onboarding_screen.dart';

class InitialTestScreen extends StatefulWidget {
  const InitialTestScreen({
    super.key,
    required this.running,
    required this.repository,
    required this.onStart,
    this.retest = false,
  });
  final RunningController running;
  final OnboardingRepository repository;
  final Future<void> Function(InitialTest) onStart;
  final bool retest;
  @override
  State<InitialTestScreen> createState() => _InitialTestScreenState();
}

class _InitialTestScreenState extends State<InitialTestScreen> {
  InitialTestProgress? _progress;
  bool _busy = false, _screening = false;
  bool? _ready;
  String? _error;
  InitialTest? get _selectedTest {
    final progress = _progress;
    if (progress == null) return null;
    return progress.next ??
        (widget.retest && progress.recorded >= 3 ? InitialTest.retest12 : null);
  }

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      final progress = await InitialTestProgress.load(
        widget.running.store,
        widget.running.watch,
        api: widget.running.api,
      );
      if (mounted) setState(() => _progress = progress);
    } catch (_) {
      if (mounted) setState(() => _error = '이전 테스트 기록을 확인하지 못했어요. 다시 시도해주세요.');
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _start() async {
    if (_busy || _ready != true || _selectedTest == null) {
      return;
    }
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      await widget.onStart(_selectedTest!);
      if (!mounted) return;
      setState(() {
        _screening = false;
        _ready = null;
      });
      await _load();
    } catch (_) {
      if (mounted) {
        setState(() => _error = '테스트 준비를 열지 못했어요. 현재 러닝을 확인하고 다시 시도해주세요.');
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final progress = _progress;
    final test = _selectedTest;
    final analysisPending =
        !widget.retest && progress?.waitingForAnalysis != null;
    final verdictUnavailable =
        !widget.retest && progress?.awaitingServerVerdict == true;
    final complete =
        progress != null &&
        !analysisPending &&
        !verdictUnavailable &&
        progress.initialSequenceDone;
    return SetupPage(
      title: _screening
          ? '시작하기 전,\n오늘의 몸 상태를 확인해요'
          : analysisPending
          ? '테스트 결과를\n분석하고 있어요'
          : verdictUnavailable
          ? '서버 판정을\n기다리고 있어요'
          : complete
          ? '세 번의 테스트를\n기록했어요'
          : switch (test) {
              InitialTest.retest12 => '현재 운동 능력을\n다시 확인해 볼까요?',
              InitialTest.effort6 => '오늘은 6분 테스트를\n알아볼까요?',
              InitialTest.effort12 => '마지막 12분 테스트를\n알아볼까요?',
              _ => '오늘은 20분 동안\n편안하게 움직여요',
            },
      eyebrow: _screening
          ? '초기 테스트 · 건강 확인'
          : widget.retest
          ? '월간 운동 능력 갱신 · 선택 테스트'
          : complete
          ? '초기 테스트 · 완료'
          : '초기 테스트 · ${progress?.recorded ?? 0}/3회 기록',
      progress: complete ? 1 : (progress?.recorded ?? 0) / 3,
      busy: _busy,
      error: _error,
      onBack: _screening
          ? () => setState(() {
              _screening = false;
              _ready = null;
            })
          : null,
      primary: progress == null
          ? '기록 다시 확인'
          : _screening
          ? '워치·센서 확인으로'
          : analysisPending
          ? '결과 다시 확인'
          : verdictUnavailable
          ? '기록 다시 확인'
          : complete
          ? '홈으로'
          : '이 테스트 준비하기',
      onPrimary: progress == null
          ? _load
          : _screening
          ? (_ready == true ? _start : null)
          : analysisPending
          ? _load
          : verdictUnavailable
          ? _load
          : complete
          ? () => Navigator.of(context).pop()
          : () => setState(() => _screening = true),
      secondary: '나중에 이어서 할게요',
      onSecondary: () => Navigator.of(context).pop(),
      children: [
        if (_screening) ...[
          const SetupCard(
            title: '무리하지 않고 시작해요',
            body: '6분·12분 테스트에는 높은 강도의 달리기가 포함돼요. 몸 상태가 좋지 않거나 운동 참여에 관한 추가 확인이 필요하면 테스트를 미뤄주세요.',
          ),
          if (test != null)
            SetupCard(
              title: '안전한 코스에서 시작해요',
              body: TestRunStrings.startGuide(test),
            ),
          OutlinedButton(
            onPressed: _busy
                ? null
                : () async {
                    try {
                      await widget.repository.openHealthGuide();
                    } catch (_) {
                      if (mounted) {
                        setState(
                          () =>
                              _error = '건강 확인 안내를 열지 못했어요. 인터넷과 브라우저를 확인해주세요.',
                        );
                      }
                    }
                  },
            child: const Text('공식 운동 전 건강 확인 안내 보기 (영문)'),
          ),
          const Text(
            'CSEP Get Active Questionnaire · 브라우저에서 열려요. 상세 건강 응답은 앱에 저장하지 않아요.',
            style: TextStyle(height: 1.5),
          ),
          const SizedBox(height: 16),
          _choice('건강 확인을 마쳤고, 오늘 진행할 수 있어요', true),
          _choice('추가 확인이 필요하거나, 오늘은 쉬고 싶어요', false),
          if (_ready == false)
            const SetupCard(
              title: '준비되었을 때 다시 만나요',
              body: '홈으로 돌아가도 기록은 유지돼요. 필요한 확인을 마친 뒤 이 테스트부터 다시 시작할 수 있어요.',
            ),
        ] else ...[
          if (complete || analysisPending || verdictUnavailable)
            const Center(child: OnboardingMascot(size: 120)),
          if (test != null && !analysisPending && !verdictUnavailable)
            Container(
              padding: const EdgeInsets.all(24),
              margin: const EdgeInsets.only(bottom: 24),
              decoration: BoxDecoration(
                color: HomeColors.lavender,
                borderRadius: BorderRadius.circular(24),
                border: Border.all(color: HomeColors.selected),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    test == InitialTest.retest12
                        ? '월간 갱신 테스트'
                        : '${progress!.recorded + 1}번째 테스트',
                    style: const TextStyle(
                      color: HomeColors.secondary,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  const SizedBox(height: 16),
                  Text(
                    '${initialTestMinutes(test)}:00',
                    style: const TextStyle(
                      fontFamily: 'BarlowCondensed',
                      fontSize: 64,
                      color: HomeColors.active,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  Text(
                    test.label,
                    style: const TextStyle(
                      fontSize: 20,
                      fontWeight: FontWeight.w700,
                      color: HomeColors.ink,
                    ),
                  ),
                  const SizedBox(height: 12),
                  Text(
                    test.guide,
                    style: const TextStyle(
                      height: 1.6,
                      color: HomeColors.secondary,
                    ),
                  ),
                ],
              ),
            ),
          SetupCard(
            title: analysisPending
                ? '지금 다시 뛰지 않아도 돼요'
                : verdictUnavailable
                ? '처방 상태를 확인하고 있어요'
                : complete
                ? '분석 결과는 별도로 확인해요'
                : '다음 테스트는 원하는 때에 이어가요',
            body: analysisPending
                ? '방금 기록을 서버가 확인하는 중이에요. 잠시 뒤 결과 다시 확인을 눌러주세요.'
                : verdictUnavailable
                ? '세 번의 기록이 표시되지만 서버의 처방 가능 판정은 아직 준비되지 않았어요. 연결 상태를 확인하고 기록 다시 확인을 눌러주세요.'
                : complete
                ? '각 테스트의 목표 시간 이상을 기록했어요. 센서 품질과 테스트 유효 여부는 러닝 상세의 분석 결과가 도착하면 확인해주세요.'
                : '20분 → 6분 → 12분 순서로 진행해요. 몸 상태를 확인하고 지금 연속으로 진행하거나, 충분히 쉰 뒤 원하는 때에 이어갈 수 있어요.',
          ),
          if (progress?.retryTest case final retry?)
            SetupCard(
              key: const Key('test-analysis-failed-retry'),
              title: progress!.stalledTestRetry
                  ? '${retry.label} 결과 확인이 지연되고 있어요'
                  : '${retry.label} 분석에 실패했어요',
              body: progress.stalledTestRetry
                  ? '러닝 보고서는 완료됐지만 테스트 결과가 하루 넘게 확인되지 않았어요. 같은 테스트를 다시 진행할 수 있어요.'
                  : '이전 기록은 남아 있어요. 같은 테스트를 다시 진행할 수 있습니다.',
            )
          else if (progress?.waitingForAnalysis case final waiting?)
            SetupCard(
              key: const Key('test-analysis-pending'),
              title: '${waiting.label} 결과를 분석하고 있어요',
              body: '방금 기록을 서버가 확인하는 중이에요. 잠시 뒤 이 화면을 다시 열면 결과가 반영돼요. 지금 다시 뛰지 않아도 돼요.',
            )
          else if (progress?.invalid case final invalid?)
            SetupCard(
              key: const Key('test-invalid'),
              title: '${invalid.label}을 다시 진행해야 해요',
              body: '이 테스트는 기록으로 인정되지 않았어요. 목표 시간을 채우지 못했거나 측정이 충분하지 않았을 수 있어요. 충분히 쉰 뒤 같은 테스트를 다시 진행해주세요.',
            ),
          Text(
            verdictUnavailable
                ? '맞춤 처방은 세 테스트의 유효 판정과 러너 상태가 모두 준비된 뒤 만들 수 있어요.'
                : progress?.server == null
                ? '종료된 워치 기록에서 목표 시간을 확인해 진행 상황을 표시해요. 일찍 종료했거나 최종 데이터가 아직 도착하지 않았다면 같은 테스트가 다시 안내돼요.'
                : '서버가 분석한 결과로 진행 상황을 표시해요. 목표 시간을 채우지 못한 테스트는 다시 안내돼요.',
            style: const TextStyle(color: HomeColors.secondary, height: 1.6),
          ),
        ],
      ],
    );
  }

  Widget _choice(String label, bool value) => Padding(
    padding: const EdgeInsets.only(bottom: 12),
    child: OutlinedButton(
      onPressed: _busy ? null : () => setState(() => _ready = value),
      style: OutlinedButton.styleFrom(
        padding: const EdgeInsets.all(20),
        alignment: Alignment.centerLeft,
        backgroundColor: _ready == value ? HomeColors.lavender : Colors.white,
        side: BorderSide(
          color: _ready == value ? HomeColors.active : Colors.transparent,
        ),
      ),
      child: Row(
        children: [
          Icon(
            _ready == value
                ? Icons.radio_button_checked
                : Icons.radio_button_off,
          ),
          const SizedBox(width: 12),
          Expanded(child: Text(label, style: const TextStyle(height: 1.5))),
        ],
      ),
    ),
  );
}
