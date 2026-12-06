import 'package:flutter/material.dart';

abstract final class OnboardingColors {
  static const background = Color(0xFFF7F8FC);
  static const ink = Color(0xFF0E1221);
  static const navy = Color(0xFF081A33);
  static const body = Color(0xFF595C75);
  static const muted = Color(0xFF6E708A);
  static const placeholder = Color(0xFF9999A3);
  static const primary = Color(0xFF6E41F0);
  static const primaryStart = Color(0xFF634AFF);
  static const primaryEnd = Color(0xFF8F59FF);
  static const lavender = Color(0xFFEAE5FF);
  static const iconTile = Color(0xFFF2EDFF);
  static const success = Color(0xFF2CC6A0);
  static const outline = Color(0xFFDDE0EA);
}

class OnboardingLogo extends StatelessWidget {
  const OnboardingLogo({super.key, this.width = 260});

  final double width;

  @override
  Widget build(BuildContext context) {
    final height = width * 76.75 / 260;
    return Semantics(
      image: true,
      label: 'Pace On',
      child: SizedBox(
        width: width,
        height: height,
        child: ClipRect(
          child: Stack(
            children: [
              Positioned(
                left: width * -.2762,
                top: height * -.8507,
                width: width * 1.5571,
                height: height * 2.8788,
                child: Image.asset(
                  'assets/home/logo.png',
                  fit: BoxFit.fill,
                  excludeFromSemantics: true,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class OnboardingPrimaryButton extends StatelessWidget {
  const OnboardingPrimaryButton({
    super.key,
    required this.label,
    required this.onPressed,
    this.busy = false,
  });

  final String label;
  final VoidCallback? onPressed;
  final bool busy;

  @override
  Widget build(BuildContext context) {
    final enabled = onPressed != null && !busy;
    return Semantics(
      button: true,
      enabled: enabled,
      label: busy ? '잠시만 기다려주세요' : label,
      excludeSemantics: true,
      child: DecoratedBox(
        decoration: BoxDecoration(
          gradient: enabled
              ? const LinearGradient(
                  colors: [
                    OnboardingColors.primaryStart,
                    OnboardingColors.primaryEnd,
                  ],
                )
              : const LinearGradient(
                  colors: [Color(0xFFC9C5D8), Color(0xFFD4D1DF)],
                ),
          borderRadius: BorderRadius.circular(28),
          boxShadow: enabled
              ? const [
                  BoxShadow(
                    color: Color(0x2E5233BF),
                    blurRadius: 16,
                    offset: Offset(0, 8),
                  ),
                ]
              : null,
        ),
        child: Material(
          color: Colors.transparent,
          borderRadius: BorderRadius.circular(28),
          clipBehavior: Clip.antiAlias,
          child: InkWell(
            onTap: enabled ? onPressed : null,
            child: SizedBox(
              height: 56,
              child: Center(
                child: busy
                    ? const SizedBox.square(
                        dimension: 22,
                        child: CircularProgressIndicator(
                          color: Colors.white,
                          strokeWidth: 2.2,
                        ),
                      )
                    : Text(
                        label,
                        style: const TextStyle(
                          color: Colors.white,
                          fontSize: 17,
                          height: 24 / 17,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}

class OnboardingOutlineButton extends StatelessWidget {
  const OnboardingOutlineButton({
    super.key,
    required this.label,
    required this.onPressed,
    this.height = 48,
    this.selected = false,
  });

  final String label;
  final VoidCallback? onPressed;
  final double height;
  final bool selected;

  @override
  Widget build(BuildContext context) => Semantics(
    selected: selected,
    child: ConstrainedBox(
      constraints: BoxConstraints(minHeight: height),
      child: OutlinedButton(
        onPressed: onPressed,
        style: OutlinedButton.styleFrom(
          foregroundColor: OnboardingColors.primary,
          backgroundColor: selected ? OnboardingColors.lavender : null,
          side: BorderSide(
            color: selected
                ? OnboardingColors.primary
                : const Color(0xFF6B4FFF),
            width: selected ? 1.6 : 1.2,
          ),
          shape: const StadiumBorder(),
          minimumSize: Size(0, height),
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 12),
          textStyle: const TextStyle(
            fontFamily: 'Pretendard',
            fontSize: 14,
            fontWeight: FontWeight.w600,
          ),
        ),
        child: selected
            ? Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  const Icon(Icons.check_circle_rounded, size: 18),
                  const SizedBox(width: 7),
                  Flexible(child: Text(label, textAlign: TextAlign.center)),
                ],
              )
            : Text(label, textAlign: TextAlign.center),
      ),
    ),
  );
}

class OnboardingProgressHeader extends StatelessWidget {
  const OnboardingProgressHeader({
    super.key,
    required this.step,
    required this.onBack,
    required this.busy,
  });

  final int step;
  final VoidCallback onBack;
  final bool busy;

  @override
  Widget build(BuildContext context) => SizedBox(
    height: 64,
    child: Padding(
      padding: const EdgeInsets.symmetric(horizontal: 22),
      child: Column(
        children: [
          SizedBox(
            height: 44,
            child: Row(
              children: [
                SizedBox.square(
                  dimension: 32,
                  child: IconButton(
                    padding: EdgeInsets.zero,
                    tooltip: '이전',
                    onPressed: busy ? null : onBack,
                    icon: const Icon(
                      Icons.arrow_back_ios_new_rounded,
                      size: 18,
                      color: Color(0xFF6B7085),
                    ),
                  ),
                ),
                const SizedBox(width: 2),
                Expanded(
                  child: Text(
                    '처음 시작하기 · $step/7',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(
                      color: Color(0xFF565868),
                      fontSize: 14,
                      height: 20 / 14,
                    ),
                  ),
                ),
              ],
            ),
          ),
          ClipRRect(
            borderRadius: BorderRadius.circular(2),
            child: LinearProgressIndicator(
              minHeight: 4,
              value: step / 7,
              backgroundColor: const Color(0xFFE7DFFF),
              color: OnboardingColors.primary,
              semanticsLabel: '처음 시작하기 $step/7',
            ),
          ),
        ],
      ),
    ),
  );
}

class OnboardingAsset extends StatelessWidget {
  const OnboardingAsset(this.name, {super.key, required this.size});

  final String name;
  final double size;

  @override
  Widget build(BuildContext context) => SizedBox.square(
    dimension: size,
    child: Image.asset(
      'assets/onboard/$name',
      width: size,
      height: size,
      fit: BoxFit.contain,
      excludeFromSemantics: true,
    ),
  );
}

const onboardingCardShadow = [
  BoxShadow(color: Color(0x0F332680), blurRadius: 16, offset: Offset(0, 7)),
];
