import 'package:flutter/material.dart';

import '../controllers/running_controller.dart';
import '../l10n/app_strings.dart';

class SensorConsentDialog extends StatelessWidget {
  const SensorConsentDialog({super.key, required this.controller});
  final RunningController controller;
  static bool _open = false;

  static Future<bool> show(
    BuildContext context,
    RunningController controller,
  ) async {
    if (_open || controller.active) return false;
    _open = true;
    try {
      return await showDialog<bool>(
            context: context,
            barrierDismissible: false,
            builder: (_) => SensorConsentDialog(controller: controller),
          ) ??
          false;
    } finally {
      _open = false;
    }
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: controller,
    builder: (context, _) => PopScope(
      canPop: !controller.savingConsent,
      child: AlertDialog(
        scrollable: true,
        title: const Text(AppStrings.consentTitle),
        content: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text(AppStrings.consentBody),
            if (controller.consent) ...[
              const SizedBox(height: 16),
              const Text(AppStrings.consentRevokeNote),
            ],
            if (controller.message == AppStrings.consentSaveFailed ||
                controller.message == AppStrings.consentServerUnavailable)
              Padding(
                padding: const EdgeInsets.only(top: 12),
                child: Text(controller.message!),
              ),
          ],
        ),
        actions: [
          TextButton(
            onPressed: controller.savingConsent
                ? null
                : () => Navigator.pop(context, false),
            child: Text(
              controller.consent ? AppStrings.close : AppStrings.cancel,
            ),
          ),
          FilledButton(
            onPressed: controller.savingConsent
                ? null
                : () async {
                    final granting = !controller.consent;
                    final saved = await controller.setConsent(granting);
                    if (saved && context.mounted) {
                      Navigator.pop(context, granting);
                    }
                  },
            child: Text(
              controller.savingConsent
                  ? AppStrings.saving
                  : controller.consent
                  ? AppStrings.consentRevoke
                  : AppStrings.consentAccept,
            ),
          ),
        ],
      ),
    ),
  );
}
