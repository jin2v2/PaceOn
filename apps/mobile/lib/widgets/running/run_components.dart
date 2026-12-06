import 'package:flutter/material.dart';

import '../../theme/home_theme.dart';

class RunCard extends StatelessWidget {
  const RunCard({super.key, required this.child, this.color = Colors.white});
  final Widget child;
  final Color color;
  @override
  Widget build(BuildContext context) => Container(
    padding: const EdgeInsets.all(20),
    decoration: BoxDecoration(
      color: color,
      borderRadius: BorderRadius.circular(24),
    ),
    child: Material(type: MaterialType.transparency, child: child),
  );
}

class RunMetric extends StatelessWidget {
  const RunMetric(this.value, this.label, {super.key, this.icon});
  final String value, label;
  final IconData? icon;
  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      if (icon != null)
        Padding(
          padding: const EdgeInsets.only(bottom: 10),
          child: Icon(icon, color: HomeColors.primary, size: 20),
        ),
      FittedBox(
        fit: BoxFit.scaleDown,
        child: Text(value, style: homeNumber(38)),
      ),
      const SizedBox(height: 6),
      Text(
        label,
        style: const TextStyle(fontSize: 12, color: HomeColors.secondary),
      ),
    ],
  );
}

class RunButton extends StatelessWidget {
  const RunButton({
    super.key,
    required this.label,
    required this.onPressed,
    this.icon,
    this.secondary = false,
  });
  final String label;
  final VoidCallback? onPressed;
  final IconData? icon;
  final bool secondary;
  @override
  Widget build(BuildContext context) => SizedBox(
    width: double.infinity,
    child: FilledButton(
      style: FilledButton.styleFrom(
        minimumSize: const Size(48, 56),
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 16),
        backgroundColor: secondary ? Colors.white : HomeColors.primary,
        foregroundColor: secondary ? HomeColors.primary : Colors.white,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(20)),
      ),
      onPressed: onPressed,
      child: Row(
        mainAxisSize: MainAxisSize.min,
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          if (icon != null) ...[Icon(icon), const SizedBox(width: 8)],
          Flexible(
            child: Text(
              label,
              textAlign: TextAlign.center,
              style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 15),
            ),
          ),
        ],
      ),
    ),
  );
}

class RunBadge extends StatelessWidget {
  const RunBadge(this.text, {super.key});
  final String text;
  @override
  Widget build(BuildContext context) => Container(
    padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 7),
    decoration: BoxDecoration(
      color: HomeColors.lavender,
      borderRadius: BorderRadius.circular(12),
    ),
    child: Text(
      text,
      style: const TextStyle(
        color: HomeColors.primary,
        fontWeight: FontWeight.w700,
        fontSize: 11,
        letterSpacing: 1,
      ),
    ),
  );
}

Widget runNotice(String text) => Padding(
  padding: const EdgeInsets.symmetric(vertical: 12),
  child: Text(
    text,
    style: const TextStyle(
      color: HomeColors.secondary,
      fontSize: 13,
      height: 1.6,
    ),
  ),
);

class RunScrollBehavior extends MaterialScrollBehavior {
  const RunScrollBehavior();
  @override
  Widget buildOverscrollIndicator(
    BuildContext context,
    Widget child,
    ScrollableDetails details,
  ) => child;
}
