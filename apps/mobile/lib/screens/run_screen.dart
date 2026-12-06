import 'dart:async';
import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../models/run_result.dart';
import '../services/wear_sync_service.dart';
import '../theme/pace_theme.dart';
import '../widgets/pace_ui.dart';
import '../widgets/toki_animation.dart';

class RunScreen extends StatefulWidget {
  const RunScreen({
    super.key,
    required this.sessionId,
    required this.startAtEpochMs,
    required this.onClose,
    required this.onFinished,
  });

  final String sessionId;
  final int? startAtEpochMs;
  final VoidCallback onClose;
  final ValueChanged<RunResult> onFinished;

  @override
  State<RunScreen> createState() => _RunScreenState();
}

class _RunScreenState extends State<RunScreen> with WidgetsBindingObserver {
  Timer? _timer;
  Timer? _countdownTimer;
  Timer? _countdownStartTimer;
  StreamSubscription<WearSyncEvent>? _wearSubscription;
  final _metricTimers = <Timer>{};
  var _seconds = 0;
  var _running = true;
  var _hasWearMetrics = false;
  var _lastMetricSequence = -1;
  int? _countdownSeconds;
  WearMetricsEvent? _wearMetrics;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _wearSubscription = WearSyncService.instance.events.listen(
      _onWearEvent,
      onError: (_) {},
    );
    if (widget.startAtEpochMs == null) {
      _startTimer();
    } else {
      _startCountdown(widget.startAtEpochMs!);
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state != AppLifecycleState.resumed) {
      _timer?.cancel();
    } else if (_running) {
      _startTimer();
    }
  }

  void _startTimer() {
    _timer?.cancel();
    _timer = Timer.periodic(const Duration(seconds: 1), (_) {
      if (!mounted || !_running || _hasWearMetrics) return;
      setState(() => _seconds += 1);
    });
  }

  void _startCountdown(int startAtEpochMs) {
    final remainingMs = math.max(
      0,
      startAtEpochMs - DateTime.now().millisecondsSinceEpoch,
    );
    if (remainingMs == 0) {
      _startTimer();
      return;
    }

    _countdownSeconds = ((remainingMs + 999) ~/ 1000).clamp(1, 3);
    _countdownTimer = Timer.periodic(const Duration(seconds: 1), (_) {
      if (!mounted) return;
      setState(() {
        _countdownSeconds = math.max(1, (_countdownSeconds ?? 1) - 1);
      });
    });
    _countdownStartTimer = Timer(Duration(milliseconds: remainingMs), () {
      if (!mounted) return;
      _countdownTimer?.cancel();
      setState(() => _countdownSeconds = null);
      _startTimer();
    });
  }

  void _onWearEvent(WearSyncEvent event) {
    if (event.sessionId != widget.sessionId) return;

    if (event case WearMetricsEvent metrics) {
      final delayMs =
          metrics.displayAtEpochMs - DateTime.now().millisecondsSinceEpoch;
      late final Timer timer;
      timer = Timer(Duration(milliseconds: math.max(0, delayMs)), () {
        _metricTimers.remove(timer);
        if (!mounted || metrics.sequence <= _lastMetricSequence) return;
        setState(() {
          _lastMetricSequence = metrics.sequence;
          _hasWearMetrics = true;
          _wearMetrics = metrics;
          _seconds = metrics.activeDurationSeconds;
        });
      });
      _metricTimers.add(timer);
      return;
    }

    if (event case WearStateEvent state) {
      if (state.state == 'paused' && _running) {
        _timer?.cancel();
        setState(() => _running = false);
      } else if (state.state == 'running' && !_running) {
        setState(() => _running = true);
        _startTimer();
      }
    }
  }

  void _toggleRunning() {
    setState(() => _running = !_running);
    if (_running) {
      _startTimer();
      unawaited(WearSyncService.instance.resumeRun(widget.sessionId));
    } else {
      _timer?.cancel();
      unawaited(WearSyncService.instance.pauseRun(widget.sessionId));
    }
  }

  Future<bool> _confirm({required bool save}) async {
    final result = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        icon: Icon(
          save ? Icons.flag_rounded : Icons.delete_outline_rounded,
          color: save ? PaceColors.mint : PaceColors.tangerine,
        ),
        title: Text(save ? '러닝을 마칠까요?' : '러닝을 나갈까요?'),
        content: Text(
          save ? '현재 기록을 저장하고 러닝을 마쳐요.' : '지금 나가면 이번 러닝 기록은 저장되지 않아요.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('계속 달리기'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            style: FilledButton.styleFrom(
              backgroundColor: save ? PaceColors.indigo : PaceColors.tangerine,
              foregroundColor: save ? Colors.white : PaceColors.ink,
            ),
            child: Text(save ? '저장하고 종료' : '기록 버리고 나가기'),
          ),
        ],
      ),
    );
    return result ?? false;
  }

  Future<void> _finish() async {
    _timer?.cancel();
    setState(() => _running = false);
    if (await _confirm(save: true)) {
      final metrics = _wearMetrics;
      widget.onFinished(
        RunResult(
          sessionId: widget.sessionId,
          seconds: _seconds,
          distanceKm: _displayDistance,
          averagePaceMillisPerKilometer: metrics?.averagePaceMillisPerKilometer,
          averageSpeedMetersPerSecond: metrics?.averageSpeedMetersPerSecond,
          averageHeartRateBpm:
              metrics?.averageHeartRateBpm ?? metrics?.heartRateBpm,
        ),
      );
    } else if (mounted) {
      setState(() => _running = true);
      _startTimer();
    }
  }

  Future<void> _close() async {
    _timer?.cancel();
    final wasRunning = _running;
    setState(() => _running = false);
    if (await _confirm(save: false)) {
      unawaited(WearSyncService.instance.endRun(widget.sessionId));
      widget.onClose();
    } else if (mounted && wasRunning) {
      setState(() => _running = true);
      _startTimer();
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _timer?.cancel();
    _timer = null;
    _countdownTimer?.cancel();
    _countdownTimer = null;
    _countdownStartTimer?.cancel();
    _countdownStartTimer = null;
    _wearSubscription?.cancel();
    _wearSubscription = null;
    for (final timer in _metricTimers) {
      timer.cancel();
    }
    _metricTimers.clear();
    super.dispose();
  }

  double get _displayDistance => (_wearMetrics?.distanceMeters ?? 0) / 1000;

  String get _displayPace =>
      _formatPaceMillis(_wearMetrics?.paceMillisPerKilometer) ?? '—';

  String get _displayHeartRate =>
      _wearMetrics?.heartRateBpm?.round().toString() ?? '—';

  String get _displayCadence => _wearMetrics?.stepsPerMinute?.toString() ?? '—';

  String get _sensorSummary {
    final metrics = _wearMetrics;
    if (metrics == null) return '워치 센서 데이터를 기다리고 있어요.';
    if (!metrics.isMoving) return '움직임이 멈췄어요. 다시 출발하면 모모도 함께 달려요.';
    final cadence = metrics.stepsPerMinute;
    return cadence == null
        ? '움직임을 감지했어요. 지금 리듬을 유지해요.'
        : '현재 케이던스 ${cadence}spm으로 움직이고 있어요.';
  }

  bool get _isMoving => _running && (_wearMetrics?.isMoving ?? false);

  @override
  Widget build(BuildContext context) {
    final countdownSeconds = _countdownSeconds;
    if (countdownSeconds != null) {
      return ColoredBox(
        color: PaceColors.ink,
        child: Center(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const Text(
                '곧 러닝을 시작해요',
                style: TextStyle(
                  color: PaceColors.lavender,
                  fontSize: 18,
                  fontWeight: FontWeight.w800,
                ),
              ),
              const SizedBox(height: 12),
              Text(
                '$countdownSeconds',
                key: const Key('run-countdown'),
                style: const TextStyle(
                  color: Colors.white,
                  fontSize: 96,
                  height: 1,
                  fontWeight: FontWeight.w900,
                ),
              ),
              const SizedBox(height: 12),
              const Text(
                '워치와 시작 시각을 맞추고 있어요',
                style: TextStyle(color: PaceColors.textMuted),
              ),
            ],
          ),
        ),
      );
    }

    final displayDistance = _displayDistance;
    final progress = (displayDistance / 5).clamp(0.0, 1.0);
    final ringSize = math.min(
      310.0,
      math.max(0.0, MediaQuery.sizeOf(context).width - 60),
    );
    return PopScope(
      canPop: false,
      onPopInvokedWithResult: (didPop, result) {
        if (!didPop) _close();
      },
      child: SingleChildScrollView(
        padding: const EdgeInsets.fromLTRB(16, 10, 16, 28),
        child: Column(
          children: [
            Row(
              children: [
                IconButton(
                  tooltip: '러닝 나가기',
                  onPressed: _close,
                  icon: const Icon(Icons.close_rounded),
                ),
                const SizedBox(width: 4),
                const Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        '페이스 유지 · 3구간',
                        style: TextStyle(
                          fontWeight: FontWeight.w900,
                          fontSize: 17,
                        ),
                      ),
                      Text(
                        '한강공원 EASY 5K',
                        style: TextStyle(
                          color: PaceColors.textMuted,
                          fontSize: 12,
                        ),
                      ),
                    ],
                  ),
                ),
                PacePill(
                  label: _running ? 'LIVE' : 'PAUSED',
                  icon: _running
                      ? Icons.fiber_manual_record_rounded
                      : Icons.pause_rounded,
                  color: _running ? PaceColors.mint : PaceColors.tangerine,
                ),
              ],
            ),
            const SizedBox(height: 14),
            Container(
              width: double.infinity,
              padding: const EdgeInsets.fromLTRB(14, 20, 14, 16),
              decoration: BoxDecoration(
                color: PaceColors.inkRaised,
                borderRadius: BorderRadius.circular(32),
                boxShadow: [
                  BoxShadow(
                    color: PaceColors.indigo.withValues(alpha: .18),
                    blurRadius: 42,
                    offset: const Offset(0, 16),
                  ),
                  BoxShadow(
                    color: Colors.white.withValues(alpha: .09),
                    spreadRadius: .7,
                  ),
                ],
              ),
              child: Column(
                children: [
                  SizedBox(
                    width: ringSize,
                    height: ringSize,
                    child: Stack(
                      alignment: Alignment.center,
                      children: [
                        Positioned.fill(
                          child: CustomPaint(
                            painter: _ProgressTrackPainter(progress),
                          ),
                        ),
                        Column(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            const Text(
                              'DISTANCE',
                              style: TextStyle(
                                color: PaceColors.textMuted,
                                fontSize: 10,
                                fontWeight: FontWeight.w900,
                                letterSpacing: 1.5,
                              ),
                            ),
                            const SizedBox(height: 8),
                            FittedBox(
                              child: Text(
                                displayDistance.toStringAsFixed(2),
                                style: Theme.of(context).textTheme.displayLarge,
                              ),
                            ),
                            const Text(
                              '/ 5.00 km',
                              style: TextStyle(
                                color: PaceColors.lavender,
                                fontSize: 17,
                                fontWeight: FontWeight.w900,
                                fontFeatures: PaceText.tabular,
                              ),
                            ),
                            const SizedBox(height: 12),
                            Text(
                              _formatTime(_seconds),
                              style: const TextStyle(
                                color: PaceColors.textMuted,
                                fontSize: 16,
                                fontWeight: FontWeight.w800,
                                fontFeatures: PaceText.tabular,
                              ),
                            ),
                          ],
                        ),
                        Positioned(
                          right: 8,
                          bottom: 4,
                          child: TokiAnimation(
                            isMoving: _isMoving,
                            size: ringSize * .30,
                            semanticLabel: '함께 달리는 모모',
                          ),
                        ),
                      ],
                    ),
                  ),
                  Container(
                    width: double.infinity,
                    padding: const EdgeInsets.all(14),
                    decoration: BoxDecoration(
                      color: PaceColors.lavenderSoft,
                      borderRadius: BorderRadius.circular(PaceRadii.inset),
                    ),
                    child: Row(
                      children: [
                        const Icon(
                          Icons.graphic_eq_rounded,
                          color: PaceColors.lavender,
                        ),
                        const SizedBox(width: 10),
                        Expanded(
                          child: Text(
                            _sensorSummary,
                            style: const TextStyle(
                              fontWeight: FontWeight.w800,
                              height: 1.35,
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
            const SizedBox(height: 14),
            Row(
              children: [
                Expanded(
                  child: _MetricTile(
                    icon: Icons.speed_rounded,
                    label: '현재 페이스',
                    value: _displayPace,
                    unit: '/km',
                    color: PaceColors.lavender,
                  ),
                ),
                SizedBox(width: 10),
                Expanded(
                  child: _MetricTile(
                    icon: Icons.favorite_rounded,
                    label: '심박수',
                    value: _displayHeartRate,
                    unit: 'bpm',
                    color: PaceColors.mint,
                  ),
                ),
              ],
            ),
            const SizedBox(height: 10),
            SizedBox(
              width: double.infinity,
              child: _MetricTile(
                icon: Icons.directions_walk_rounded,
                label: '현재 케이던스',
                value: _displayCadence,
                unit: 'spm',
                color: PaceColors.indigo,
              ),
            ),
            const SizedBox(height: 14),
            Row(
              children: [
                Expanded(
                  child: PacePressable(
                    key: const Key('pause-run-button'),
                    onPressed: _toggleRunning,
                    label: _running ? '일시정지' : '다시 시작',
                    icon: _running
                        ? Icons.pause_rounded
                        : Icons.play_arrow_rounded,
                  ),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: PacePressable(
                    key: const Key('finish-run-button'),
                    onPressed: _finish,
                    label: '러닝 종료',
                    icon: Icons.flag_outlined,
                    outlined: true,
                    foregroundColor: PaceColors.text,
                  ),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _MetricTile extends StatelessWidget {
  const _MetricTile({
    required this.icon,
    required this.label,
    required this.value,
    required this.unit,
    required this.color,
  });

  final IconData icon;
  final String label;
  final String value;
  final String unit;
  final Color color;

  @override
  Widget build(BuildContext context) {
    return Semantics(
      label: '$label $value $unit',
      child: Container(
        padding: const EdgeInsets.all(16),
        decoration: BoxDecoration(
          color: PaceColors.paper,
          borderRadius: BorderRadius.circular(22),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Icon(icon, color: color, size: 20),
            const SizedBox(height: 12),
            Text(label, style: Theme.of(context).textTheme.bodyMedium),
            const SizedBox(height: 2),
            FittedBox(
              fit: BoxFit.scaleDown,
              alignment: Alignment.centerLeft,
              child: RichText(
                text: TextSpan(
                  children: [
                    TextSpan(
                      text: value,
                      style: const TextStyle(
                        color: PaceColors.text,
                        fontSize: 25,
                        fontWeight: FontWeight.w900,
                        fontFeatures: PaceText.tabular,
                      ),
                    ),
                    TextSpan(
                      text: ' $unit',
                      style: const TextStyle(
                        color: PaceColors.textMuted,
                        fontSize: 12,
                        fontWeight: FontWeight.w800,
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _ProgressTrackPainter extends CustomPainter {
  const _ProgressTrackPainter(this.progress);

  final double progress;

  @override
  void paint(Canvas canvas, Size size) {
    final center = size.center(Offset.zero);
    final radius = size.shortestSide * .405;
    final rect = Rect.fromCircle(center: center, radius: radius);
    canvas.drawArc(
      rect,
      -math.pi / 2,
      math.pi * 2,
      false,
      Paint()
        ..color = PaceColors.lavenderSoft
        ..style = PaintingStyle.stroke
        ..strokeWidth = 16
        ..strokeCap = StrokeCap.round,
    );
    canvas.drawArc(
      rect,
      -math.pi / 2,
      math.pi * 2 * progress,
      false,
      Paint()
        ..color = PaceColors.indigo
        ..style = PaintingStyle.stroke
        ..strokeWidth = 16
        ..strokeCap = StrokeCap.round,
    );
    for (var i = 0; i < 5; i++) {
      final angle = -math.pi / 2 + (math.pi * 2 * i / 5);
      final point = center + Offset(math.cos(angle), math.sin(angle)) * radius;
      canvas.drawCircle(
        point,
        6,
        Paint()..color = i < 3 ? PaceColors.mint : PaceColors.textMuted,
      );
    }
  }

  @override
  bool shouldRepaint(covariant _ProgressTrackPainter oldDelegate) =>
      oldDelegate.progress != progress;
}

String _formatTime(int seconds) {
  final minutes = seconds ~/ 60;
  final remaining = seconds % 60;
  return '${minutes.toString().padLeft(2, '0')}:${remaining.toString().padLeft(2, '0')}';
}

String? _formatPaceMillis(double? paceMillisPerKilometer) {
  if (paceMillisPerKilometer == null ||
      !paceMillisPerKilometer.isFinite ||
      paceMillisPerKilometer <= 0) {
    return null;
  }
  final totalSeconds = (paceMillisPerKilometer / 1000).round().clamp(0, 5999);
  final minutes = totalSeconds ~/ 60;
  final seconds = totalSeconds % 60;
  return '$minutes\'${seconds.toString().padLeft(2, '0')}″';
}
