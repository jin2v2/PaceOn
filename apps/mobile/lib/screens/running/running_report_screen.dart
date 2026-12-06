import 'package:flutter/material.dart';

import '../../controllers/running_controller.dart';
import '../../l10n/app_strings.dart';
import '../../theme/home_theme.dart';
import '../running_tab.dart';

/// History and live completion use the same reactive result presentation.
class RunningReportScreen extends StatelessWidget {
  const RunningReportScreen({super.key, required this.controller});
  final RunningController controller;
  @override
  Widget build(BuildContext context) => Theme(
    data: buildHomeTheme(),
    child: Scaffold(
      appBar: AppBar(title: const Text(AppStrings.runReport)),
      body: SafeArea(child: RunningTab(controller: controller)),
    ),
  );
}
