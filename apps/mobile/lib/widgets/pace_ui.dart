import 'package:flutter/material.dart';

import '../theme/pace_theme.dart';

class PacePressable extends StatefulWidget {
  const PacePressable({
    super.key,
    required this.onPressed,
    required this.label,
    this.icon,
    this.backgroundColor = PaceColors.indigo,
    this.foregroundColor = Colors.white,
    this.outlined = false,
  });

  final VoidCallback? onPressed;
  final String label;
  final IconData? icon;
  final Color backgroundColor;
  final Color foregroundColor;
  final bool outlined;

  @override
  State<PacePressable> createState() => _PacePressableState();
}

class _PacePressableState extends State<PacePressable> {
  var _pressed = false;

  @override
  Widget build(BuildContext context) {
    final enabled = widget.onPressed != null;
    return Semantics(
      button: true,
      enabled: enabled,
      label: widget.label,
      excludeSemantics: true,
      child: AnimatedScale(
        scale: _pressed ? .96 : 1,
        duration: MediaQuery.of(context).disableAnimations
            ? Duration.zero
            : const Duration(milliseconds: 120),
        curve: Curves.easeOut,
        child: Material(
          color: widget.outlined
              ? Colors.transparent
              : enabled
              ? widget.backgroundColor
              : PaceColors.line,
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(PaceRadii.control),
            side: widget.outlined
                ? const BorderSide(color: PaceColors.line)
                : BorderSide.none,
          ),
          clipBehavior: Clip.antiAlias,
          child: InkWell(
            onTap: widget.onPressed,
            onHighlightChanged: enabled
                ? (value) => setState(() => _pressed = value)
                : null,
            child: ConstrainedBox(
              constraints: const BoxConstraints(minHeight: 58),
              child: Padding(
                padding: EdgeInsets.only(
                  left: widget.icon == null ? 18 : 16,
                  right: widget.icon == null ? 18 : 14,
                ),
                child: Row(
                  mainAxisAlignment: MainAxisAlignment.center,
                  children: [
                    if (widget.icon != null) ...[
                      Icon(
                        widget.icon,
                        color: enabled
                            ? widget.foregroundColor
                            : PaceColors.textMuted,
                      ),
                      const SizedBox(width: 9),
                    ],
                    Flexible(
                      child: Text(
                        widget.label,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          color: enabled
                              ? widget.foregroundColor
                              : PaceColors.textMuted,
                          fontWeight: FontWeight.w900,
                          fontSize: 16,
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}

class PacePill extends StatelessWidget {
  const PacePill({
    super.key,
    required this.label,
    this.icon,
    this.color = PaceColors.lavender,
  });

  final String label;
  final IconData? icon;
  final Color color;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 8),
      decoration: BoxDecoration(
        color: color.withValues(alpha: .13),
        borderRadius: BorderRadius.circular(999),
        boxShadow: [
          BoxShadow(color: color.withValues(alpha: .24), spreadRadius: .6),
        ],
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          if (icon != null) ...[
            Icon(icon, size: 16, color: color),
            const SizedBox(width: 6),
          ],
          Text(
            label,
            style: TextStyle(
              color: color,
              fontSize: 12,
              height: 1,
              fontWeight: FontWeight.w900,
              letterSpacing: .25,
            ),
          ),
        ],
      ),
    );
  }
}
