import 'package:flutter/material.dart';

import '../../l10n/history_strings.dart';
import '../../models/run_history_entry.dart';
import '../../theme/home_theme.dart';

class RunHistoryCard extends StatelessWidget {
  const RunHistoryCard({super.key, required this.entry, required this.onTap});
  final RunHistoryEntry entry;
  final VoidCallback? onTap;
  @override
  Widget build(BuildContext context) => Material(
    color: Colors.white,
    borderRadius: BorderRadius.circular(24),
    child: InkWell(
      borderRadius: BorderRadius.circular(24),
      onTap: onTap,
      child: Padding(
        padding: const EdgeInsets.all(20),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                _SourceIcon(source: entry.source, test: entry.testCode != null),
                const SizedBox(width: 12),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        entry.startedAt == null
                            ? HistoryStrings.unknownDate
                            : HistoryStrings.date(entry.startedAt!),
                        style: const TextStyle(
                          fontWeight: FontWeight.w700,
                          height: 1.4,
                        ),
                      ),
                      const SizedBox(height: 4),
                      Text(
                        entry.source.label,
                        style: const TextStyle(
                          fontSize: 12,
                          color: HomeColors.secondary,
                        ),
                      ),
                    ],
                  ),
                ),
                const Icon(
                  Icons.chevron_right_rounded,
                  color: HomeColors.secondary,
                ),
              ],
            ),
            const SizedBox(height: 16),
            Text(
              entry.title,
              style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w600),
            ),
            const SizedBox(height: 16),
            Wrap(
              spacing: 24,
              runSpacing: 14,
              children: [
                _Metric(
                  label: HistoryStrings.distance,
                  value: entry.distanceLabel,
                  primary: true,
                ),
                _Metric(label: entry.timeLabel, value: entry.durationLabel),
                if (entry.paceMillis != null)
                  _Metric(label: HistoryStrings.pace, value: entry.paceLabel),
              ],
            ),
          ],
        ),
      ),
    ),
  );
}

class _SourceIcon extends StatelessWidget {
  const _SourceIcon({required this.source, required this.test});
  final RunHistorySource source;
  final bool test;
  @override
  Widget build(BuildContext context) => Container(
    width: 44,
    height: 44,
    padding: const EdgeInsets.all(7),
    decoration: BoxDecoration(
      color: HomeColors.lavender,
      borderRadius: BorderRadius.circular(14),
    ),
    child: source == RunHistorySource.samsung
        ? Image.asset(
            'assets/home/samsung_health.jpeg',
            excludeFromSemantics: true,
          )
        : Icon(
            test
                ? Icons.flag_rounded
                : source == RunHistorySource.healthConnect
                ? Icons.favorite_rounded
                : Icons.directions_run_rounded,
            color: HomeColors.primary,
          ),
  );
}

class _Metric extends StatelessWidget {
  const _Metric({
    required this.label,
    required this.value,
    this.primary = false,
  });
  final String label, value;
  final bool primary;
  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Text(
        label,
        style: const TextStyle(fontSize: 12, color: HomeColors.secondary),
      ),
      const SizedBox(height: 5),
      Text(
        value,
        style: TextStyle(
          fontSize: primary ? 24 : 20,
          fontWeight: FontWeight.w700,
          color: primary ? HomeColors.primary : HomeColors.ink,
        ),
      ),
    ],
  );
}
