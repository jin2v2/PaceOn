import 'dart:async';

import 'package:flutter/material.dart';

import '../../controllers/running_controller.dart';
import '../../models/run_history_entry.dart';
import '../../services/health_import_repository.dart';
import '../../services/paceon_backend_api.dart';
import '../../services/run_history_repository.dart';
import 'imported_run_detail_screen.dart';
import 'run_history_list_screen.dart';

final _openArchives = Expando<bool>();

Future<void> showRunningHistory(
  BuildContext context,
  RunningController controller, {
  FutureOr<void> Function()? onSelected,
  HealthImportRepository healthRepository =
      const NativeHealthImportRepository(),
  HealthImportRepository samsungRepository =
      const NativeSamsungHealthImportRepository(),
  PaceOnBackendApi? api,
}) async {
  final navigator = Navigator.of(context);
  if (_openArchives[navigator] == true || controller.active) return;
  _openArchives[navigator] = true;
  try {
    await navigator.push<void>(
      MaterialPageRoute(
        builder: (listContext) => RunHistoryListScreen(
          repository: RunHistoryRepository(
            store: controller.store,
            watch: controller.watch,
            health: healthRepository,
            samsung: samsungRepository,
            api: api,
          ),
          onSelected: (RunHistoryEntry entry) async {
            if (entry.imported case final run?) {
              await Navigator.of(listContext).push<void>(
                MaterialPageRoute(
                  builder: (_) => ImportedRunDetailScreen(run: run),
                ),
              );
            } else {
              await controller.openHistory(entry.id, serverEntry: entry);
              if (!listContext.mounted) return;
              if (onSelected != null) {
                await onSelected();
              } else {
                Navigator.of(listContext).pop();
              }
            }
          },
        ),
      ),
    );
  } finally {
    _openArchives[navigator] = false;
  }
}
