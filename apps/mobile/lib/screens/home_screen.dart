import 'package:flutter/material.dart';

import '../controllers/home_controller.dart';
import '../models/home_data.dart';
import '../l10n/app_strings.dart';
import '../theme/home_theme.dart';
import '../widgets/home/home_header.dart';
import '../widgets/home/home_target.dart';
import '../widgets/home/weekly_activity.dart';
import '../widgets/home/home_coaching.dart';
import '../widgets/home/home_primary_button.dart';
import '../widgets/home/home_feedback.dart';
import '../widgets/home/initial_test_guide.dart';

class HomeScreen extends StatefulWidget {
  const HomeScreen({
    super.key,
    required this.controller,
    required this.onDestination,
  });
  final HomeController controller;
  final ValueChanged<HomeDestination> onDestination;

  @override
  State<HomeScreen> createState() => _HomeScreenState();
}

class _HomeScreenState extends State<HomeScreen> {
  bool _expanded = false;
  bool _departing = false;
  bool _guideOpen = false;
  bool _showingTest = false;
  String? _contentKey;

  Future<void> _primary(HomeData data) async {
    if (_departing) return;
    final destination =
        data.initialTestsInProgress || data.nextTest != null || _showingTest
        ? HomeDestination.testPreparation
        : data.prescription == null
        ? HomeDestination.goalSetup
        : HomeDestination.runPreparation;
    setState(() => _departing = true);
    await Future<void>.delayed(
      MediaQuery.disableAnimationsOf(context)
          ? Duration.zero
          : const Duration(milliseconds: 240),
    );
    if (!mounted) return;
    widget.onDestination(destination);
    setState(() => _departing = false);
  }

  Future<void> _showGuide(InitialTest test) async {
    if (_guideOpen) return;
    _guideOpen = true;
    await showDialog<void>(
      context: context,
      barrierColor: HomeColors.ink.withValues(alpha: .64),
      builder: (context) => InitialTestGuide(test: test),
    );
    _guideOpen = false;
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: widget.controller,
    builder: (context, _) {
      final controller = widget.controller;
      final data = controller.data;
      final contentKey =
          '${data?.nextTest}:${data?.pendingTest}:${data?.prescription?.id}';
      if (_contentKey != contentKey) {
        _contentKey = contentKey;
        _expanded = false;
        _showingTest = false;
      }
      return Column(
        children: [
          HomeHeader(
            watch: data?.watch ?? WatchConnection.unknown,
            onDestination: widget.onDestination,
          ),
          Expanded(
            child: data == null
                ? HomeLoadState(
                    failed: controller.failed,
                    onRetry: controller.refresh,
                  )
                : RefreshIndicator(
                    onRefresh: controller.refresh,
                    color: HomeColors.primary,
                    backgroundColor: Colors.white,
                    elevation: 1,
                    child: LayoutBuilder(
                      builder: (context, constraints) {
                        final padding = constraints.maxWidth < 390
                            ? 20.0
                            : 24.0;
                        return ScrollConfiguration(
                          behavior: const _HomeScrollBehavior(),
                          child: SingleChildScrollView(
                            key: const PageStorageKey('home-scroll'),
                            physics: const AlwaysScrollableScrollPhysics(),
                            padding: EdgeInsets.fromLTRB(
                              padding,
                              16,
                              padding,
                              24,
                            ),
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.stretch,
                              children: [
                                if (controller.failed)
                                  HomeNotice(
                                    message: AppStrings.homeStale,
                                    onRetry: controller.refresh,
                                  ),
                                if (data.stalledTestRetry)
                                  const HomeNotice(
                                    message: AppStrings.homeTestAnalysisStalled,
                                  ),
                                if (data.reportStatus != HomeReportStatus.none)
                                  HomeNotice(
                                    message:
                                        data.reportStatus ==
                                            HomeReportStatus.processing
                                        ? AppStrings.homeAnalysisProcessing
                                        : AppStrings.homeAnalysisFailed,
                                    onRetry:
                                        data.reportStatus ==
                                            HomeReportStatus.failed
                                        ? controller.refresh
                                        : null,
                                  ),
                                HomeTarget(
                                  data: data,
                                  onPageChanged: (test) =>
                                      setState(() => _showingTest = test),
                                  onTestTap: () => widget.onDestination(
                                    HomeDestination.testPreparation,
                                  ),
                                  onTap: () => widget.onDestination(
                                    data.initialTestsInProgress ||
                                            data.nextTest != null
                                        ? HomeDestination.testPreparation
                                        : data.prescription == null
                                        ? HomeDestination.goalSetup
                                        : HomeDestination.prescription,
                                  ),
                                ),
                                const SizedBox(height: 10),
                                WeeklyActivity(data: data),
                                const SizedBox(height: 18),
                                HomeCoachCard(
                                  data: data,
                                  departing: _departing,
                                ),
                                if (data.nextTest != null)
                                  HomeDisclosure(
                                    label: AppStrings.showTestGuide,
                                    expanded: false,
                                    onTap: () => _showGuide(data.nextTest!),
                                  )
                                else if (data.prescription != null) ...[
                                  HomeDisclosure(
                                    label: _expanded
                                        ? AppStrings.hideGoalGuide
                                        : AppStrings.showGoalGuide,
                                    expanded: _expanded,
                                    onTap: () =>
                                        setState(() => _expanded = !_expanded),
                                  ),
                                  if (_expanded)
                                    Padding(
                                      padding: const EdgeInsets.only(
                                        bottom: 12,
                                      ),
                                      child: HomeGoalExplanation(
                                        prescription: data.prescription!,
                                      ),
                                    ),
                                ] else
                                  const SizedBox(height: 16),
                                if (data.runner != null &&
                                    !data.initialTestsInProgress) ...[
                                  HomeRunnerSummary(
                                    runner: data.runner!,
                                    onTap: () => widget.onDestination(
                                      HomeDestination.runnerState,
                                    ),
                                  ),
                                  const SizedBox(height: 12),
                                ],
                                HomePrimaryButton(
                                  label:
                                      data.initialTestsInProgress &&
                                          data.nextTest == null
                                      ? AppStrings.testAnalysisPending
                                      : data.nextTest != null || _showingTest
                                      ? AppStrings.startTest
                                      : AppStrings.startRun,
                                  busy: _departing,
                                  onPressed: () => _primary(data),
                                ),
                                if (data.watch ==
                                    WatchConnection.disconnected) ...[
                                  const SizedBox(height: 12),
                                  const Text(
                                    AppStrings.homeWatchDisconnected,
                                    style: TextStyle(
                                      fontSize: 12,
                                      height: 1.5,
                                      color: HomeColors.secondary,
                                    ),
                                  ),
                                ],
                              ],
                            ),
                          ),
                        );
                      },
                    ),
                  ),
          ),
        ],
      );
    },
  );
}

class _HomeScrollBehavior extends ScrollBehavior {
  const _HomeScrollBehavior();

  @override
  Widget buildOverscrollIndicator(
    BuildContext context,
    Widget child,
    ScrollableDetails details,
  ) => child;
}
