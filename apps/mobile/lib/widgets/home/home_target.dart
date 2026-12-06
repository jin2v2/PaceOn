import 'dart:async';
import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../../models/home_data.dart';
import '../../theme/home_theme.dart';
import '../../l10n/app_strings.dart';
import '../home_assets.dart';

class HomeTarget extends StatefulWidget {
  const HomeTarget({
    super.key,
    required this.data,
    required this.onTap,
    this.onTestTap,
    this.onPageChanged,
  });
  final HomeData data;
  final VoidCallback onTap;
  final VoidCallback? onTestTap;
  final ValueChanged<bool>? onPageChanged;
  @override
  State<HomeTarget> createState() => _HomeTargetState();
}

class _HomeTargetState extends State<HomeTarget> with WidgetsBindingObserver {
  final _pages = PageController();
  Timer? _timer;
  int _page = 0;
  bool _manual = false, _resumed = true;
  InitialTest? get _test =>
      widget.data.nextTest == null ? widget.data.pendingTest : null;
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _schedule();
  }

  @override
  void didUpdateWidget(covariant HomeTarget oldWidget) {
    super.didUpdateWidget(oldWidget);
    if ((oldWidget.data.nextTest == null ? oldWidget.data.pendingTest : null) !=
        _test) {
      _manual = false;
      if (_test == null && _page != 0) {
        _page = 0;
        WidgetsBinding.instance.addPostFrameCallback((_) {
          if (mounted) {
            if (_pages.hasClients) _pages.jumpToPage(0);
            widget.onPageChanged?.call(false);
          }
        });
      }
      _schedule();
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    _resumed = state == AppLifecycleState.resumed;
    _schedule();
  }

  void _schedule() {
    _timer?.cancel();
    if (_manual ||
        !_resumed ||
        _test == null ||
        MediaQuery.disableAnimationsOf(context) ||
        MediaQuery.accessibleNavigationOf(context)) {
      return;
    }
    _timer = Timer.periodic(const Duration(seconds: 6), (_) {
      if (!_pages.hasClients ||
          !TickerMode.valuesOf(context).enabled ||
          ModalRoute.of(context)?.isCurrent == false) {
        return;
      }
      _pages.animateToPage(
        1 - _page,
        duration: const Duration(milliseconds: 450),
        curve: Curves.easeInOutCubic,
      );
    });
  }

  void _pause() {
    _manual = true;
    _timer?.cancel();
  }

  void _select(int page) {
    _pause();
    if (MediaQuery.disableAnimationsOf(context)) {
      _pages.jumpToPage(page);
      return;
    }
    _pages.animateToPage(
      page,
      duration: const Duration(milliseconds: 300),
      curve: Curves.easeOutCubic,
    );
  }

  @override
  void dispose() {
    _timer?.cancel();
    _pages.dispose();
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    if (widget.data.nextTest case final requiredTest?) {
      return _TestTargetCard(test: requiredTest);
    }
    if (_test == null) {
      return _TargetContent(data: widget.data, onTap: widget.onTap);
    }
    final test = _test!;
    final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
    return LayoutBuilder(
      builder: (context, constraints) {
        double textHeight(String text, TextStyle style, {double inset = 0}) {
          final painter = TextPainter(
            text: TextSpan(
              text: text,
              style: DefaultTextStyle.of(context).style.merge(style),
            ),
            textDirection: Directionality.of(context),
            textScaler: MediaQuery.textScalerOf(context),
          )..layout(maxWidth: math.max(1, constraints.maxWidth - 44 - inset));
          final height = painter.height;
          painter.dispose();
          return height;
        }

        final cardHeight =
            44 +
            20 +
            12 +
            24 +
            textHeight(
              '월간 운동 능력 갱신',
              const TextStyle(fontSize: 16, fontWeight: FontWeight.w600),
            ) +
            textHeight(
              test.label,
              const TextStyle(
                fontSize: 28,
                height: 1.3,
                fontWeight: FontWeight.w700,
              ),
            ) +
            textHeight(
              '현재 운동 능력을 다시 확인해요.\n나중에 해도 목표 러닝은 계속 이용할 수 있어요.',
              const TextStyle(fontSize: 14, height: 1.6),
            ) +
            math.max(
              24,
              textHeight(
                '${test.code} 테스트 알아보기',
                const TextStyle(fontWeight: FontWeight.w600),
                inset: 36,
              ),
            );
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            SizedBox(
              height: math.max(
                300 + (scale - 1).clamp(0, 4) * 800,
                cardHeight.ceilToDouble(),
              ),
              child: Listener(
                onPointerDown: (_) => _pause(),
                child: PageView(
                  key: const Key('home-running-carousel'),
                  controller: _pages,
                  onPageChanged: (page) {
                    setState(() => _page = page);
                    widget.onPageChanged?.call(page == 1);
                  },
                  children: [
                    Align(
                      alignment: Alignment.topLeft,
                      child: InkWell(
                        onTap: widget.onTap,
                        borderRadius: BorderRadius.circular(20),
                        child: _TargetContent(
                          data: widget.data,
                          onTap: widget.onTap,
                        ),
                      ),
                    ),
                    Semantics(
                      button: true,
                      label: '선택 테스트, ${test.label}',
                      child: InkWell(
                        onTap: widget.onTestTap ?? widget.onTap,
                        borderRadius: BorderRadius.circular(24),
                        child: Container(
                          padding: const EdgeInsets.all(22),
                          decoration: BoxDecoration(
                            color: HomeColors.lavender,
                            borderRadius: BorderRadius.circular(24),
                          ),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                '월간 운동 능력 갱신 · 선택',
                                style: const TextStyle(
                                  fontSize: 16,
                                  fontWeight: FontWeight.w600,
                                  color: HomeColors.primary,
                                ),
                              ),
                              const SizedBox(height: 20),
                              Text(
                                test.label,
                                style: const TextStyle(
                                  fontSize: 28,
                                  height: 1.3,
                                  fontWeight: FontWeight.w700,
                                ),
                              ),
                              const SizedBox(height: 12),
                              const Text(
                                '현재 운동 능력을 다시 확인해요.\n나중에 해도 목표 러닝은 계속 이용할 수 있어요.',
                                style: TextStyle(
                                  fontSize: 14,
                                  height: 1.6,
                                  color: HomeColors.secondary,
                                ),
                              ),
                              const SizedBox(height: 24),
                              Row(
                                children: [
                                  Expanded(
                                    child: Text(
                                      '${test.code} 테스트 알아보기',
                                      style: const TextStyle(
                                        fontWeight: FontWeight.w600,
                                        color: HomeColors.primary,
                                      ),
                                    ),
                                  ),
                                  const SizedBox(width: 12),
                                  const Icon(
                                    Icons.arrow_forward_rounded,
                                    color: HomeColors.primary,
                                  ),
                                ],
                              ),
                            ],
                          ),
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            ),
            Row(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                for (var i = 0; i < 2; i++)
                  Semantics(
                    selected: _page == i,
                    child: IconButton(
                      tooltip: i == 0 ? '오늘의 러닝 보기' : '남은 테스트 보기',
                      onPressed: () => _select(i),
                      icon: AnimatedContainer(
                        duration: const Duration(milliseconds: 200),
                        width: _page == i ? 20 : 6,
                        height: 6,
                        decoration: BoxDecoration(
                          color: _page == i
                              ? HomeColors.primary
                              : HomeColors.primary.withValues(alpha: .2),
                          borderRadius: BorderRadius.circular(10),
                        ),
                      ),
                    ),
                  ),
              ],
            ),
          ],
        );
      },
    );
  }
}

class _TestTargetCard extends StatelessWidget {
  const _TestTargetCard({required this.test});

  final InitialTest test;

  @override
  Widget build(BuildContext context) => Container(
    constraints: const BoxConstraints(minHeight: 248),
    padding: const EdgeInsets.all(22),
    decoration: BoxDecoration(
      color: HomeColors.lavender,
      borderRadius: BorderRadius.circular(24),
    ),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          '남은 테스트 ${test.remainingCount}/3',
          style: const TextStyle(
            fontSize: 16,
            fontWeight: FontWeight.w600,
            color: HomeColors.primary,
          ),
        ),
        const SizedBox(height: 20),
        Text(
          test.label,
          style: const TextStyle(
            fontSize: 28,
            height: 1.3,
            fontWeight: FontWeight.w700,
          ),
        ),
        const SizedBox(height: 12),
        const Text(
          '목표 러닝을 시작하기 전에 내 운동 능력을 확인해요.\n총 세 번, 준비되면 이어서 진행해요.',
          style: TextStyle(
            fontSize: 14,
            height: 1.6,
            color: HomeColors.secondary,
          ),
        ),
      ],
    ),
  );
}

class _TargetContent extends StatelessWidget {
  const _TargetContent({required this.data, required this.onTap});
  final HomeData data;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final goal = data.prescription;
    return ConstrainedBox(
      constraints: const BoxConstraints(minHeight: 176),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            AppStrings.todayRunning,
            style: const TextStyle(
              fontSize: 16,
              height: 1.5,
              fontWeight: FontWeight.w600,
            ),
          ),
          if (goal == null) ...[
            const SizedBox(height: 20),
            const Text(
              AppStrings.homeGoalUnset,
              style: TextStyle(
                fontSize: 32,
                height: 1.25,
                fontWeight: FontWeight.w700,
                letterSpacing: -.8,
              ),
            ),
            const SizedBox(height: 12),
            const Text(
              AppStrings.homeGoalPrompt,
              key: Key('home-goal-helper'),
              style: TextStyle(
                fontSize: 14,
                height: 1.5,
                color: HomeColors.secondary,
              ),
            ),
          ] else ...[
            InkWell(
              onTap: onTap,
              borderRadius: BorderRadius.circular(16),
              child: Row(
                children: [
                  Expanded(
                    child: Wrap(
                      crossAxisAlignment: WrapCrossAlignment.end,
                      spacing: 8,
                      children: [
                        Text(
                          goal.distanceKm.toStringAsFixed(1),
                          style: homeNumber(112),
                        ),
                        Padding(
                          padding: const EdgeInsets.only(bottom: 9),
                          child: Text(
                            'km',
                            style: homeNumber(24)
                                .copyWith(color: HomeColors.secondary),
                          ),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(
                    width: 24,
                    height: 48,
                    child: Center(
                      child: RotatedBox(
                        quarterTurns: 3,
                        child: HomeAssetIcon('chevron', size: 16),
                      ),
                    ),
                  ),
                ],
              ),
            ),
            Wrap(
              spacing: 8,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                const Text(
                  AppStrings.averageTargetPace,
                  style: TextStyle(fontSize: 14, color: HomeColors.secondary),
                ),
                Text(
                  formatHomePace(goal.averagePaceSecKm),
                  style: homeNumber(24),
                ),
                if (goal.averagePaceSecKm != null)
                  const Text(
                    '/km',
                    style: TextStyle(fontSize: 14, color: HomeColors.secondary),
                  )
                else
                  const Text(
                    AppStrings.calculationPending,
                    style: TextStyle(fontSize: 12, color: HomeColors.secondary),
                  ),
              ],
            ),
          ],
        ],
      ),
    );
  }
}
