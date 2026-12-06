import '../../l10n/app_strings.dart';

import 'package:flutter/material.dart';

import '../../models/running_session.dart';
import '../../services/wear_sync_service.dart';
import 'run_components.dart';

class CurrentPaceMetric extends StatefulWidget {
  const CurrentPaceMetric({super.key, required this.metrics});
  final WearMetricsEvent? metrics;
  @override
  State<CurrentPaceMetric> createState() => _CurrentPaceMetricState();
}

class _CurrentPaceMetricState extends State<CurrentPaceMetric> {
  bool average = false;
  @override
  Widget build(BuildContext context) => Semantics(
    button: true,
    label: AppStrings.paceToggle,
    child: InkWell(
      borderRadius: BorderRadius.circular(12),
      onTap: () => setState(() => average = !average),
      child: RunMetric(
        runPace(
          average
              ? widget.metrics?.averagePaceMillisPerKilometer
              : widget.metrics?.paceMillisPerKilometer,
        ),
        average ? AppStrings.averagePaceToggle : AppStrings.currentPaceToggle,
      ),
    ),
  );
}
