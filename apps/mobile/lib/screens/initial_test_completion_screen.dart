import 'package:flutter/material.dart';

import '../l10n/app_strings.dart';
import '../theme/home_theme.dart';
import '../widgets/running/run_components.dart';
import '../widgets/toki_animation.dart';

class InitialTestCompletionScreen extends StatefulWidget {
  const InitialTestCompletionScreen({super.key});

  @override
  State<InitialTestCompletionScreen> createState() =>
      _InitialTestCompletionScreenState();
}

class _InitialTestCompletionScreenState
    extends State<InitialTestCompletionScreen>
    with SingleTickerProviderStateMixin {
  late final AnimationController _controller = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 1100),
  );
  late final Animation<double> _entrance = CurvedAnimation(
    parent: _controller,
    curve: Curves.easeOutBack,
  );

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (MediaQuery.disableAnimationsOf(context)) {
      _controller.value = 1;
    } else if (!_controller.isCompleted && !_controller.isAnimating) {
      _controller.forward();
    }
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    backgroundColor: HomeColors.background,
    body: SafeArea(
      child: CustomScrollView(
        key: const Key('initial-test-completion-scroll'),
        slivers: [
          SliverFillRemaining(
            hasScrollBody: false,
            child: Padding(
              padding: const EdgeInsets.fromLTRB(24, 28, 24, 20),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  const Spacer(),
                  ScaleTransition(
                    scale: _entrance,
                    child: Stack(
                      alignment: Alignment.center,
                      children: [
                        Container(
                          width: 220,
                          height: 220,
                          decoration: BoxDecoration(
                            shape: BoxShape.circle,
                            color: HomeColors.lavender,
                            border: Border.all(
                              color: HomeColors.primary.withValues(alpha: .18),
                              width: 12,
                            ),
                          ),
                        ),
                        const TokiAnimation(
                          isMoving: true,
                          size: 172,
                          semanticLabel: '테스트 완료를 축하하는 토키',
                        ),
                        const Positioned(
                          right: 48,
                          top: 18,
                          child: _CelebrationDot(size: 18),
                        ),
                        const Positioned(
                          left: 48,
                          bottom: 24,
                          child: _CelebrationDot(size: 12),
                        ),
                        Positioned(
                          right: 26,
                          bottom: 35,
                          child: Container(
                            padding: const EdgeInsets.all(8),
                            decoration: const BoxDecoration(
                              color: HomeColors.active,
                              shape: BoxShape.circle,
                            ),
                            child: const Icon(
                              Icons.check_rounded,
                              color: Colors.white,
                              size: 26,
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(height: 34),
                  FadeTransition(
                    opacity: _entrance,
                    child: const Column(
                      children: [
                        Text(
                          'INITIAL TEST COMPLETE',
                          style: TextStyle(
                            color: HomeColors.primary,
                            fontSize: 12,
                            fontWeight: FontWeight.w800,
                            letterSpacing: 1.4,
                          ),
                        ),
                        SizedBox(height: 12),
                        Text(
                          AppStrings.initialTestCompleteTitle,
                          textAlign: TextAlign.center,
                          style: TextStyle(
                            color: HomeColors.ink,
                            fontSize: 32,
                            height: 1.22,
                            fontWeight: FontWeight.w800,
                          ),
                        ),
                        SizedBox(height: 14),
                        Text(
                          AppStrings.initialTestCompleteBody,
                          textAlign: TextAlign.center,
                          style: TextStyle(
                            color: HomeColors.secondary,
                            fontSize: 16,
                            height: 1.6,
                          ),
                        ),
                      ],
                    ),
                  ),
                  const Spacer(),
                  RunButton(
                    key: const Key('prepare-first-goal'),
                    label: AppStrings.prepareFirstGoal,
                    icon: Icons.flag_rounded,
                    onPressed: () => Navigator.of(context).pop(true),
                  ),
                  const SizedBox(height: 8),
                  TextButton(
                    onPressed: () => Navigator.of(context).pop(false),
                    child: const Text(AppStrings.completionGoHome),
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

class _CelebrationDot extends StatelessWidget {
  const _CelebrationDot({required this.size});

  final double size;

  @override
  Widget build(BuildContext context) => Container(
    width: size,
    height: size,
    decoration: const BoxDecoration(
      color: Color(0xFFFFB547),
      shape: BoxShape.circle,
    ),
  );
}
