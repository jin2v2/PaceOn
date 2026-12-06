import 'package:flutter/material.dart';

import '../../theme/home_theme.dart';
import '../home_assets.dart';

class HomePrimaryButton extends StatefulWidget {
  const HomePrimaryButton({
    super.key,
    required this.label,
    required this.busy,
    required this.onPressed,
  });
  final String label;
  final bool busy;
  final VoidCallback onPressed;
  @override
  State<HomePrimaryButton> createState() => _HomePrimaryButtonState();
}

class _HomePrimaryButtonState extends State<HomePrimaryButton> {
  bool _pressed = false;
  @override
  Widget build(BuildContext context) => AnimatedContainer(
    duration: MediaQuery.disableAnimationsOf(context)
        ? Duration.zero
        : const Duration(milliseconds: 120),
    decoration: BoxDecoration(
      color: _pressed ? const Color(0xFF4E3EBA) : HomeColors.primary,
      borderRadius: BorderRadius.circular(_pressed ? 16 : 28),
    ),
    child: Material(
      color: Colors.transparent,
      child: InkWell(
        key: const Key('home-primary-button'),
        borderRadius: BorderRadius.circular(_pressed ? 16 : 28),
        onTap: widget.busy ? null : widget.onPressed,
        onHighlightChanged: (value) => setState(() => _pressed = value),
        child: ConstrainedBox(
          constraints: const BoxConstraints(minHeight: 56),
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
            child: Row(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                Flexible(
                  child: Text(
                    widget.label,
                    textAlign: TextAlign.center,
                    style: const TextStyle(
                      fontSize: 18,
                      height: 24 / 18,
                      fontWeight: FontWeight.w600,
                      color: Colors.white,
                    ),
                  ),
                ),
                const SizedBox(width: 8),
                const HomeAssetIcon('arrow'),
              ],
            ),
          ),
        ),
      ),
    ),
  );
}
