import 'package:flutter/material.dart';

import '../../controllers/running_controller.dart';
import '../../l10n/app_strings.dart';
import '../../l10n/run_report_strings.dart';
import '../../models/home_data.dart';
import '../../theme/home_theme.dart';
import 'run_components.dart';

bool _rpeSheetOpen = false;

Future<void> showRunRpeSheet(
  BuildContext context,
  RunningController controller,
) async {
  if (_rpeSheetOpen ||
      controller.viewingHistory ||
      controller.rpe != null ||
      !controller.ended) {
    return;
  }
  _rpeSheetOpen = true;
  final id = controller.sessionId;
  try {
    await showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (sheetContext) => Theme(
        data: buildHomeTheme(),
        child: SafeArea(
          child: SingleChildScrollView(
            child: RpeCard(
              controller: controller,
              onAnswered: () {
                if (sheetContext.mounted) Navigator.pop(sheetContext);
              },
            ),
          ),
        ),
      ),
    );
    if (controller.sessionId == id && !controller.rpeAnswered) {
      await controller.answerRpe(null);
    }
  } finally {
    _rpeSheetOpen = false;
  }
}

/// Prompt once on a newly ended run; opening history does not interrupt reading.
class RunRpePrompt extends StatefulWidget {
  const RunRpePrompt({super.key, required this.controller});
  final RunningController controller;
  @override
  State<RunRpePrompt> createState() => _RunRpePromptState();
}

class _RunRpePromptState extends State<RunRpePrompt> {
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted &&
          ModalRoute.of(context)?.isCurrent == true &&
          !widget.controller.rpeAnswered &&
          !widget.controller.viewingHistory) {
        showRunRpeSheet(context, widget.controller);
      }
    });
  }

  @override
  Widget build(BuildContext context) => const SizedBox.shrink();
}

class RpeCard extends StatefulWidget {
  const RpeCard({super.key, required this.controller, this.onAnswered});
  final RunningController controller;
  final VoidCallback? onAnswered;
  @override
  State<RpeCard> createState() => _RpeCardState();
}

class _RpeCardState extends State<RpeCard> {
  bool saving = false;
  int selectedRpe = 5;

  Future<void> _answer(int? value) async {
    if (saving) return;
    setState(() => saving = true);
    final saved = await widget.controller.answerRpe(value);
    if (!mounted) return;
    setState(() => saving = false);
    if (saved) {
      widget.onAnswered?.call();
    } else {
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(const SnackBar(content: Text(AppStrings.runSaveFailed)));
    }
  }

  @override
  Widget build(BuildContext context) {
    final choice = RunReportStrings.rpeChoices[selectedRpe]!;
    final effortTest = [
      InitialTest.effort6,
      InitialTest.effort12,
      InitialTest.retest12,
    ].contains(widget.controller.goal.test);
    return RunCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            effortTest
                ? RunReportStrings.rpeTestQuestion
                : AppStrings.rpeQuestion,
            style: const TextStyle(fontSize: 22, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 8),
          const Text(
            AppStrings.rpeDescription,
            style: TextStyle(color: HomeColors.secondary, fontSize: 12),
          ),
          const SizedBox(height: 8),
          const Text(
            AppStrings.rpeScale,
            style: TextStyle(color: HomeColors.secondary, fontSize: 12),
          ),
          const SizedBox(height: 16),
          const Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              Text('0', style: TextStyle(fontWeight: FontWeight.w700)),
              Text('5', style: TextStyle(fontWeight: FontWeight.w700)),
              Text('10', style: TextStyle(fontWeight: FontWeight.w700)),
            ],
          ),
          SliderTheme(
            data: SliderTheme.of(context).copyWith(
              trackHeight: 5,
              activeTrackColor: HomeColors.primary,
              inactiveTrackColor: HomeColors.selected,
              thumbColor: HomeColors.primary,
              activeTickMarkColor: HomeColors.lavender,
              inactiveTickMarkColor: HomeColors.muted,
            ),
            child: Slider(
              key: const ValueKey('rpe-slider'),
              value: selectedRpe.toDouble(),
              min: 0,
              max: 10,
              divisions: 10,
              label: '$selectedRpe',
              onChanged: saving || widget.controller.preparingNextRun
                  ? null
                  : (value) => setState(() => selectedRpe = value.round()),
              semanticFormatterCallback: (value) =>
                  '${value.round()}, ${RunReportStrings.rpeChoices[value.round()]!.$1}',
            ),
          ),
          const SizedBox(height: 4),
          Text(
            '$selectedRpe/10 · ${choice.$1}',
            key: const ValueKey('rpe-description'),
            style: const TextStyle(fontSize: 17, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 4),
          Text(choice.$2, style: const TextStyle(color: HomeColors.secondary)),
          const SizedBox(height: 20),
          RunButton(
            label: saving ? AppStrings.saving : '체감 강도 $selectedRpe/10 저장',
            onPressed: saving || widget.controller.preparingNextRun
                ? null
                : () => _answer(selectedRpe),
          ),
          const SizedBox(height: 12),
          if (effortTest)
            const Text(
              RunReportStrings.rpeTestHint,
              style: TextStyle(fontSize: 12, color: HomeColors.secondary),
            ),
          Center(
            child: TextButton(
              onPressed: saving || widget.controller.preparingNextRun
                  ? null
                  : () => _answer(null),
              child: Text(saving ? AppStrings.saving : AppStrings.rpeSkip),
            ),
          ),
        ],
      ),
    );
  }
}
