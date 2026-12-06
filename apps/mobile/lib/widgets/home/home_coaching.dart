import 'package:flutter/material.dart';

import '../../models/home_data.dart';
import '../../theme/home_theme.dart';
import '../../l10n/app_strings.dart';
import '../home_assets.dart';

class HomeCoachCard extends StatelessWidget {
  const HomeCoachCard({super.key, required this.data, required this.departing});
  final HomeData data;
  final bool departing;

  @override
  Widget build(BuildContext context) {
    final message = data.localSource
        ? AppStrings.homeLocalCoaching
        : data.nextTest != null
        ? AppStrings.homeTestCoaching
        : data.prescription == null
        ? AppStrings.homeUnsetCoaching
        : AppStrings.homePrescribedCoaching;
    return Container(
      decoration: BoxDecoration(
        color: HomeColors.lavender,
        borderRadius: BorderRadius.circular(16),
      ),
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
      child: Row(
        children: [
          AnimatedSlide(
            offset: departing ? const Offset(12 / 56, -4 / 56) : Offset.zero,
            duration: MediaQuery.disableAnimationsOf(context)
                ? Duration.zero
                : const Duration(milliseconds: 240),
            curve: Curves.easeOutCubic,
            child: const HomeCoach(),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Text(
              message,
              style: const TextStyle(fontSize: 14, height: 20 / 14),
            ),
          ),
        ],
      ),
    );
  }
}

class HomeDisclosure extends StatelessWidget {
  const HomeDisclosure({
    super.key,
    required this.label,
    required this.expanded,
    required this.onTap,
  });
  final String label;
  final bool expanded;
  final VoidCallback onTap;
  @override
  Widget build(BuildContext context) => Semantics(
    expanded: expanded,
    child: Align(
      alignment: Alignment.centerLeft,
      child: TextButton(
        onPressed: onTap,
        style: TextButton.styleFrom(padding: EdgeInsets.zero),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Flexible(
              child: Text(
                label,
                style: const TextStyle(
                  fontSize: 14,
                  color: HomeColors.secondary,
                ),
              ),
            ),
            const SizedBox(width: 4),
            RotatedBox(
              quarterTurns: expanded ? 2 : 0,
              child: const HomeAssetIcon('chevron', size: 16),
            ),
          ],
        ),
      ),
    ),
  );
}

class HomeGoalExplanation extends StatelessWidget {
  const HomeGoalExplanation({super.key, required this.prescription});
  final HomePrescription prescription;
  @override
  Widget build(BuildContext context) => Container(
    padding: const EdgeInsets.all(16),
    decoration: BoxDecoration(
      color: Colors.white,
      borderRadius: BorderRadius.circular(16),
    ),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const Text(
          AppStrings.goalExplanationTitle,
          style: TextStyle(fontSize: 14, fontWeight: FontWeight.w600),
        ),
        for (final line in prescription.explanation)
          Padding(
            padding: const EdgeInsets.only(top: 8),
            child: Text(
              line,
              style: const TextStyle(
                fontSize: 13,
                height: 1.5,
                color: HomeColors.secondary,
              ),
            ),
          ),
      ],
    ),
  );
}

class HomeRunnerSummary extends StatelessWidget {
  const HomeRunnerSummary({
    super.key,
    required this.runner,
    required this.onTap,
  });
  final HomeRunnerState runner;
  final VoidCallback onTap;
  @override
  Widget build(BuildContext context) => Material(
    color: HomeColors.lavender,
    borderRadius: BorderRadius.circular(16),
    child: InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(16),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              AppStrings.todayCondition(runner.message),
              style: const TextStyle(
                fontSize: 14,
                height: 1.4,
                fontWeight: FontWeight.w600,
              ),
            ),
            const SizedBox(height: 6),
            Text(
              AppStrings.runnerSchedule(runner.testSchedule),
              style: const TextStyle(
                fontSize: 12,
                height: 1.5,
                color: HomeColors.secondary,
              ),
            ),
          ],
        ),
      ),
    ),
  );
}
