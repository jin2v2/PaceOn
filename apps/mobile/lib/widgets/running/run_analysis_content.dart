import 'package:flutter/material.dart';

import '../../l10n/run_report_strings.dart';
import '../../models/analysis_report.dart';
import '../../models/running_session.dart';
import '../../theme/home_theme.dart';
import 'run_components.dart';

class RunAnalysisContent extends StatelessWidget {
  const RunAnalysisContent({super.key, required this.report});
  final AnalysisReport report;

  @override
  Widget build(BuildContext context) {
    final condition = report.condition;
    final conditionLabel = condition['label'] as String?;
    final conditionReason = RunReportStrings.reasons[condition['reason_key']];
    final level = report.level;
    final next = report.next;
    final notes = report.dataNotes
        .map((key) => RunReportStrings.reasons[key])
        .whereType<String>()
        .toSet();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (report.verdictLabel != null)
          _Section(
            title: report.verdictLabel!,
            color: HomeColors.lavender,
            children: [
              for (final key in report.verdictReasons.toSet().difference(
                report.verdictTags.toSet(),
              ))
                if (RunReportStrings.reasons[key] case final text?) Text(text),
              Wrap(
                spacing: 6,
                runSpacing: 6,
                children: [
                  for (final key in report.verdictTags.toSet())
                    if (RunReportStrings.reasons[key] case final text?)
                      RunBadge(text),
                ],
              ),
            ],
          ),
        if (conditionLabel != null || conditionReason != null)
          _Section(
            title: RunReportStrings.condition,
            children: [
              if (conditionLabel != null)
                Text(
                  conditionLabel,
                  style: const TextStyle(
                    fontSize: 22,
                    fontWeight: FontWeight.w700,
                  ),
                ),
              if (conditionReason != null) Text(conditionReason),
              if (condition['excluded_from_vdot'] == true ||
                  conditionLabel == '높음')
                const Text(RunReportStrings.conditionExcluded),
            ],
          ),
        if (level.isNotEmpty)
          _Section(
            title: RunReportStrings.level,
            children: [
              if (level['changed'] == false)
                const RunBadge(RunReportStrings.levelUnchanged),
              for (final entry in const {'5k': '5km', '10k': '10km'}.entries)
                if (reportNumber(
                      reportObject(level['race_equiv_after'])[entry.key],
                    )
                    case final after?)
                  Text(
                    RunReportStrings.raceChange(
                      entry.value,
                      reportNumber(
                                reportObject(
                                  level['race_equiv_before'],
                                )[entry.key],
                              ) ==
                              null
                          ? '—'
                          : runTime(
                              reportNumber(
                                reportObject(
                                  level['race_equiv_before'],
                                )[entry.key],
                              )!.round(),
                            ),
                      runTime(after.round()),
                    ),
                  ),
              const Text(
                RunReportStrings.levelHint,
                style: TextStyle(fontSize: 12, color: HomeColors.secondary),
              ),
            ],
          ),
        if (report.verdictLabel != null && report.segments.isNotEmpty)
          _Section(
            title: RunReportStrings.segments,
            children: [
              for (final segment in report.segments)
                Padding(
                  padding: const EdgeInsets.symmetric(vertical: 8),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        RunReportStrings.segmentLabels[segment.label] ??
                            segment.label,
                        style: const TextStyle(fontWeight: FontWeight.w700),
                      ),
                      const SizedBox(height: 6),
                      Text(
                        RunReportStrings.plannedActual(
                          _pace(segment.plannedPace),
                          _pace(segment.actualPace),
                        ),
                      ),
                      if (segment.allowedPaces.length == 2)
                        Text(
                          RunReportStrings.tolerance(
                            _pace(segment.allowedPaces[0]),
                            _pace(segment.allowedPaces[1]),
                          ),
                        ),
                      const SizedBox(height: 6),
                      RunBadge(switch (segment.passed) {
                        true => RunReportStrings.passed,
                        false => RunReportStrings.notPassed,
                        null => RunReportStrings.notEvaluated,
                      }),
                    ],
                  ),
                ),
            ],
          ),
        if (next.isNotEmpty)
          _Section(
            title: RunReportStrings.next,
            children: [
              if (reportNumber(next['max_session_km']) case final km?)
                Text(RunReportStrings.maxDistance(km)),
              if (reportNumber(next['week_km']) case final km?)
                Text(RunReportStrings.weekDistance(km)),
              if (reportNumber(next['week_sessions']) case final count?)
                Text(RunReportStrings.weekSessions(count.toInt())),
              if (reportNumber(next['days_to_test']) case final days?)
                Text(RunReportStrings.testCountdown(days.toInt())),
            ],
          ),
        if (notes.isNotEmpty)
          _Section(
            title: RunReportStrings.notes,
            children: [for (final note in notes) Text(note)],
          ),
      ],
    );
  }

  static String _pace(double? seconds) =>
      runPace(seconds == null ? null : seconds * 1000);
}

class _Section extends StatelessWidget {
  const _Section({
    required this.title,
    required this.children,
    this.color = Colors.white,
  });
  final String title;
  final List<Widget> children;
  final Color color;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(bottom: 14),
    child: RunCard(
      color: color,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            title,
            style: const TextStyle(fontSize: 18, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 12),
          for (final child in children)
            Padding(padding: const EdgeInsets.only(bottom: 8), child: child),
        ],
      ),
    ),
  );
}
