import 'dart:async';

import 'package:flutter/material.dart';

import '../../controllers/running_controller.dart';
import '../../l10n/app_strings.dart';
import '../../l10n/run_report_strings.dart';
import '../../models/run_ai_comment.dart';
import '../../models/running_session.dart';
import '../../theme/home_theme.dart';
import '../../widgets/running/run_components.dart';

bool _goalSheetOpen = false;

Future<bool?> showRunningGoal(
  BuildContext context,
  RunningController controller,
) async {
  if (_goalSheetOpen || controller.active || controller.ended) return null;
  _goalSheetOpen = true;
  try {
    await controller.initialize();
    if (!context.mounted || controller.active || controller.ended) return null;
    final test = controller.goal.test;
    // 제안은 이미 만들어져 있어 지연이 없다. 없으면 기존 기본값 설문이 뜬다.
    if (test == null) unawaited(controller.loadNextSuggestion());
    return await showModalBottomSheet<bool>(
      context: context,
      isScrollControlled: true,
      useSafeArea: true,
      backgroundColor: HomeColors.background,
      constraints: const BoxConstraints(maxWidth: 600),
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(28)),
      ),
      clipBehavior: Clip.antiAlias,
      // The caller can be above AdaptiveShell's light Theme. Apply the theme
      // to the sheet itself so controls and text never inherit the dark shell.
      builder: (_) => Theme(
        data: buildHomeTheme(),
        child: test == null
            ? _GoalSheet(controller: controller)
            : SafeArea(
                child: SingleChildScrollView(
                  padding: const EdgeInsets.all(24),
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      Text(
                        test.label,
                        style: const TextStyle(
                          fontSize: 24,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                      const SizedBox(height: 16),
                      Text(
                        test.guide,
                        style: const TextStyle(height: 1.7, fontSize: 17),
                      ),
                      const SizedBox(height: 20),
                      Builder(
                        builder: (context) => RunButton(
                          label: AppStrings.close,
                          onPressed: () => Navigator.pop(context),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
      ),
    );
  } finally {
    _goalSheetOpen = false;
  }
}

class _GoalSheet extends StatefulWidget {
  const _GoalSheet({required this.controller});
  final RunningController controller;

  @override
  State<_GoalSheet> createState() => _GoalSheetState();
}

class _GoalSheetState extends State<_GoalSheet> {
  late int _minutes = widget.controller.goal.minutes.clamp(10, 90);
  late String _zone =
      AppStrings.intensityLabels.containsKey(widget.controller.goal.zone)
      ? widget.controller.goal.zone
      : 'Z2';
  bool _saving = false;
  String? _error;

  /// 제안을 목표에 반영한다. 존 라벨이 앱의 강도와 맞지 않으면 시간만 맞춘다.
  void _applySuggestion(NextSessionSuggestion suggestion) {
    final zone = _zoneOf(suggestion);
    setState(() {
      _minutes = suggestion.minutes.clamp(10, 90);
      if (zone != null) _zone = zone;
    });
  }

  /// 적용 여부를 플래그로 기억하지 않는다. 적용한 뒤 사용자가 시간이나 강도를
  /// 바꾸면 더 이상 제안과 같은 목표가 아닌데, 플래그는 그대로 남는다.
  bool _matchesSuggestion(NextSessionSuggestion suggestion) {
    final zone = _zoneOf(suggestion);
    return _minutes == suggestion.minutes.clamp(10, 90) &&
        (zone == null || _zone == zone);
  }

  /// 앱이 아는 강도로 옮길 수 있는 제안인지. 모르는 라벨이면 시간만 다룬다.
  static String? _zoneOf(NextSessionSuggestion suggestion) {
    final zone = suggestion.zoneCode;
    return zone != null && AppStrings.intensityLabels.containsKey(zone)
        ? zone
        : null;
  }

  Future<void> _save() async {
    if (_saving) return;
    setState(() {
      _saving = true;
      _error = null;
    });
    final saved = await widget.controller.setGoal(
      RunningGoal(minutes: _minutes, zone: _zone),
    );
    if (!mounted) return;
    if (saved) {
      Navigator.pop(context, true);
    } else {
      setState(() {
        _saving = false;
        _error = widget.controller.message ?? AppStrings.runSaveFailed;
      });
    }
  }

  @override
  Widget build(BuildContext context) => PopScope(
    canPop: !_saving,
    child: FractionallySizedBox(
      heightFactor: .94,
      child: SafeArea(
        top: false,
        child: Column(
          key: const Key('running-goal-sheet'),
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Center(
              child: Container(
                margin: const EdgeInsets.only(top: 12, bottom: 4),
                width: 36,
                height: 4,
                decoration: BoxDecoration(
                  color: HomeColors.muted.withValues(alpha: .3),
                  borderRadius: BorderRadius.circular(2),
                ),
              ),
            ),
            Padding(
              padding: const EdgeInsets.only(left: 22, right: 12, bottom: 8),
              child: Row(
                children: [
                  const Expanded(
                    child: Text(
                      AppStrings.goalSetup,
                      style: TextStyle(
                        fontSize: 22,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                  ),
                  IconButton(
                    tooltip: AppStrings.close,
                    onPressed: _saving ? null : () => Navigator.pop(context),
                    icon: const Icon(Icons.close_rounded),
                  ),
                ],
              ),
            ),
            Expanded(
              child: ListView(
                key: const Key('goal-scroll'),
                padding: const EdgeInsets.fromLTRB(22, 4, 22, 20),
                children: [
                  // 제안은 시트를 연 뒤에 도착할 수 있다. 그때 카드가 나타나야
                  // 하므로 이 자리만 컨트롤러를 듣는다.
                  ListenableBuilder(
                    listenable: widget.controller,
                    builder: (context, _) =>
                        switch (widget.controller.nextSuggestion) {
                          final suggestion? => Padding(
                            padding: const EdgeInsets.only(bottom: 16),
                            child: _SuggestionCard(
                              suggestion: suggestion,
                              matched: _matchesSuggestion(suggestion),
                              onApply: _saving
                                  ? null
                                  : () => _applySuggestion(suggestion),
                            ),
                          ),
                          null => const SizedBox.shrink(),
                        },
                  ),
                  RunCard(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        Row(
                          children: [
                            const Expanded(
                              child: Text(
                                AppStrings.goalDuration,
                                style: TextStyle(
                                  fontSize: 16,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                            ),
                            Text(
                              AppStrings.minutes(_minutes),
                              style: homeNumber(40),
                            ),
                          ],
                        ),
                        Slider(
                          key: const Key('goal-duration'),
                          value: _minutes.toDouble(),
                          min: 10,
                          max: 90,
                          divisions: 16,
                          activeColor: HomeColors.primary,
                          inactiveColor: HomeColors.lavender,
                          label: AppStrings.minutes(_minutes),
                          semanticFormatterCallback: (value) =>
                              AppStrings.minutes(value.round()),
                          onChanged: _saving
                              ? null
                              : (value) =>
                                    setState(() => _minutes = value.round()),
                        ),
                        const Text(
                          AppStrings.goalTimeRange,
                          style: TextStyle(
                            fontSize: 12,
                            color: HomeColors.secondary,
                          ),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(height: 24),
                  const Text(
                    AppStrings.goalStyleQuestion,
                    style: TextStyle(fontSize: 22, fontWeight: FontWeight.w700),
                  ),
                  const SizedBox(height: 8),
                  const Text(
                    AppStrings.goalStyleHint,
                    style: TextStyle(color: HomeColors.secondary, height: 1.5),
                  ),
                  const SizedBox(height: 16),
                  for (final entry in AppStrings.intensityLabels.entries)
                    Padding(
                      padding: const EdgeInsets.only(bottom: 12),
                      child: _IntensityOption(
                        zone: entry.key,
                        label: entry.value,
                        selected: _zone == entry.key,
                        onSelected: _saving
                            ? null
                            : () => setState(() => _zone = entry.key),
                      ),
                    ),
                  const SizedBox(height: 4),
                  const Text(
                    AppStrings.goalLocalHint,
                    style: TextStyle(
                      color: HomeColors.secondary,
                      height: 1.6,
                      fontSize: 13,
                    ),
                  ),
                ],
              ),
            ),
            Container(
              padding: const EdgeInsets.fromLTRB(22, 12, 22, 16),
              decoration: const BoxDecoration(
                color: HomeColors.background,
                border: Border(top: BorderSide(color: HomeColors.lavender)),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  if (_error != null)
                    Padding(
                      padding: const EdgeInsets.only(bottom: 8),
                      child: Text(
                        _error!,
                        style: TextStyle(
                          color: Theme.of(context).colorScheme.error,
                        ),
                      ),
                    ),
                  Text(
                    AppStrings.goalSummary(
                      _minutes,
                      AppStrings.intensityLabel(_zone),
                    ),
                    key: const Key('goal-selection-summary'),
                    textAlign: TextAlign.center,
                    style: const TextStyle(
                      color: HomeColors.secondary,
                      fontSize: 13,
                    ),
                  ),
                  const SizedBox(height: 10),
                  RunButton(
                    label: _saving ? AppStrings.saving : AppStrings.confirmGoal,
                    onPressed: _saving ? null : _save,
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    ),
  );
}

/// 러닝 시작 화면의 다음 세션 제안.
///
/// 제안은 권유일 뿐 강제가 아니다. 눌러야 목표에 반영되고, 무시하면 기존
/// 설문이 그대로 남는다.
class _SuggestionCard extends StatelessWidget {
  const _SuggestionCard({
    required this.suggestion,
    required this.matched,
    required this.onApply,
  });
  final NextSessionSuggestion suggestion;

  /// 현재 목표가 제안과 같은지. 눌렀는지가 아니라 지금 값이 기준이다.
  final bool matched;
  final VoidCallback? onApply;

  @override
  Widget build(BuildContext context) => RunCard(
    key: const Key('next-suggestion-card'),
    color: HomeColors.lavender,
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const Text(
          RunReportStrings.nextSuggestion,
          style: TextStyle(fontSize: 13, fontWeight: FontWeight.w700),
        ),
        const SizedBox(height: 8),
        Text(suggestion.message, style: const TextStyle(height: 1.7)),
        const SizedBox(height: 12),
        Row(
          children: [
            Expanded(
              child: Text(
                RunReportStrings.nextSuggestionGoal(
                  suggestion.zoneLabel,
                  suggestion.minutes,
                ),
                style: const TextStyle(
                  fontWeight: FontWeight.w700,
                  color: HomeColors.primary,
                ),
              ),
            ),
            if (matched)
              const Text(
                RunReportStrings.nextSuggestionMatched,
                style: TextStyle(fontSize: 13, color: HomeColors.secondary),
              )
            else
              TextButton(
                key: const Key('apply-next-suggestion'),
                onPressed: onApply,
                child: const Text(RunReportStrings.nextSuggestionApply),
              ),
          ],
        ),
      ],
    ),
  );
}

class _IntensityOption extends StatelessWidget {
  const _IntensityOption({
    required this.zone,
    required this.label,
    required this.selected,
    required this.onSelected,
  });
  final String zone;
  final String label;
  final bool selected;
  final VoidCallback? onSelected;

  @override
  Widget build(BuildContext context) {
    final guide = AppStrings.intensityGuides[zone]!;
    return Semantics(
      selected: selected,
      inMutuallyExclusiveGroup: true,
      child: Material(
        color: selected ? HomeColors.lavender : Colors.white,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(20),
          side: BorderSide(
            color: selected ? HomeColors.primary : Colors.transparent,
            width: 1.5,
          ),
        ),
        clipBehavior: Clip.antiAlias,
        child: InkWell(
          key: ValueKey('goal-intensity-$zone'),
          onTap: onSelected,
          child: Padding(
            padding: const EdgeInsets.all(18),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Row(
                  children: [
                    Expanded(
                      child: Text(
                        label,
                        style: const TextStyle(
                          fontSize: 17,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                    ),
                    const SizedBox(width: 12),
                    Icon(
                      selected
                          ? Icons.check_circle_rounded
                          : Icons.radio_button_unchecked,
                      color: selected ? HomeColors.primary : HomeColors.muted,
                      size: 22,
                    ),
                  ],
                ),
                const SizedBox(height: 6),
                Text(
                  guide.feeling,
                  style: const TextStyle(
                    color: HomeColors.secondary,
                    height: 1.5,
                    fontSize: 14,
                  ),
                ),
                if (selected) ...[
                  const Divider(height: 28, color: Colors.white),
                  const Text(
                    AppStrings.goalWhen,
                    style: TextStyle(
                      color: HomeColors.primary,
                      fontWeight: FontWeight.w700,
                      fontSize: 12,
                    ),
                  ),
                  const SizedBox(height: 4),
                  Text(
                    guide.when,
                    style: const TextStyle(height: 1.5, fontSize: 14),
                  ),
                  const SizedBox(height: 12),
                  const Text(
                    AppStrings.goalStructureGuide,
                    style: TextStyle(
                      color: HomeColors.primary,
                      fontWeight: FontWeight.w700,
                      fontSize: 12,
                    ),
                  ),
                  const SizedBox(height: 4),
                  Text(
                    guide.session,
                    style: const TextStyle(height: 1.5, fontSize: 14),
                  ),
                ],
              ],
            ),
          ),
        ),
      ),
    );
  }
}
