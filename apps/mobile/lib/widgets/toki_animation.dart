import 'package:flutter/material.dart';

class TokiAnimation extends StatelessWidget {
  const TokiAnimation({
    super.key,
    required this.isMoving,
    this.size = 96,
    this.semanticLabel = '러닝메이트 토끼',
  });

  final bool isMoving;
  final double size;
  final String semanticLabel;

  @override
  Widget build(BuildContext context) {
    final asset = isMoving
        ? 'assets/animations/toki-running-256.gif'
        : 'assets/animations/toki-idle-256.gif';

    return Semantics(
      image: true,
      label: semanticLabel,
      child: Image.asset(
        asset,
        key: ValueKey(asset),
        width: size,
        height: size,
        fit: BoxFit.contain,
        filterQuality: FilterQuality.none,
        excludeFromSemantics: true,
      ),
    );
  }
}
