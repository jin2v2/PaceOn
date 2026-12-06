import 'package:flutter/material.dart';

import '../../l10n/basis_strings.dart';
import '../../theme/home_theme.dart';

/// A read-only sequence of model stages, without button-like icon tiles.
class BasisDiagram extends StatelessWidget {
  const BasisDiagram({super.key, required this.section});

  final String section;

  @override
  Widget build(BuildContext context) {
    final labels = BasisStrings.diagramLabels[section] ?? BasisStrings.steps;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 18),
      decoration: BoxDecoration(
        color: HomeColors.lavender,
        borderRadius: BorderRadius.circular(24),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          for (var index = 0; index < labels.length; index++) ...[
            if (index > 0) const Divider(height: 22, color: Color(0xFFDCD6F2)),
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                SizedBox(
                  width: 36,
                  child: Text(
                    '${index + 1}'.padLeft(2, '0'),
                    style: const TextStyle(
                      color: HomeColors.primary,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                ),
                Expanded(
                  child: Text(
                    labels[index],
                    style: const TextStyle(
                      color: HomeColors.ink,
                      fontWeight: FontWeight.w600,
                      height: 1.4,
                    ),
                  ),
                ),
                if (section == 'zones')
                  Text(
                    '${index + 1}/5',
                    style: const TextStyle(color: HomeColors.secondary),
                  ),
              ],
            ),
          ],
        ],
      ),
    );
  }
}
