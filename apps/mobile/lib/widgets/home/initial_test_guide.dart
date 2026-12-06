import 'package:flutter/material.dart';
import 'package:flutter_svg/flutter_svg.dart';

import '../../models/home_data.dart';
import '../../l10n/app_strings.dart';
import '../home_assets.dart';

class InitialTestGuide extends StatelessWidget {
  const InitialTestGuide({super.key, required this.test});
  final InitialTest test;

  @override
  Widget build(BuildContext context) => Dialog(
    backgroundColor: Colors.transparent,
    insetPadding: const EdgeInsets.symmetric(horizontal: 20, vertical: 24),
    child: ConstrainedBox(
      constraints: const BoxConstraints(maxWidth: 362),
      child: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Align(
              alignment: Alignment.centerRight,
              child: TextButton(
                onPressed: () => Navigator.pop(context),
                style: TextButton.styleFrom(foregroundColor: Colors.white),
                child: const Text(AppStrings.close),
              ),
            ),
            LayoutBuilder(
              builder: (context, constraints) {
                final scale = constraints.maxWidth / 362;
                return SizedBox(
                  width: constraints.maxWidth,
                  height: 252 * scale,
                  child: Stack(
                    children: [
                      // The original export includes its stroke and shadow bounds.
                      SvgPicture.asset(
                        'assets/home/coach_bubble.svg',
                        width: constraints.maxWidth,
                        height: 252 * scale,
                        excludeFromSemantics: true,
                      ),
                      Positioned(
                        left: 34 * scale,
                        right: 34 * scale,
                        top: 24 * scale,
                        bottom: 66 * scale,
                        child: Scrollbar(
                          child: SingleChildScrollView(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                const Text(
                                  'COACH BUDDY',
                                  style: TextStyle(
                                    fontSize: 13,
                                    fontWeight: FontWeight.w700,
                                    letterSpacing: 1,
                                  ),
                                ),
                                const SizedBox(height: 12),
                                Text(
                                  '${test.code} · ${test.label}',
                                  style: const TextStyle(
                                    fontSize: 16,
                                    height: 1.4,
                                    fontWeight: FontWeight.w700,
                                  ),
                                ),
                                const SizedBox(height: 8),
                                Text(
                                  test.guide,
                                  style: const TextStyle(
                                    fontSize: 14,
                                    height: 1.5,
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ),
                      ),
                    ],
                  ),
                );
              },
            ),
            const HomeCoach(size: 172),
          ],
        ),
      ),
    ),
  );
}
