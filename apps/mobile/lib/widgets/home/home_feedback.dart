import 'package:flutter/material.dart';

import '../../theme/home_theme.dart';
import '../../l10n/app_strings.dart';
import '../home_assets.dart';

class HomeLoadState extends StatelessWidget {
  const HomeLoadState({super.key, required this.failed, required this.onRetry});
  final bool failed;
  final VoidCallback onRetry;
  @override
  Widget build(BuildContext context) => Center(
    child: Padding(
      padding: const EdgeInsets.all(24),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          const HomeCoach(size: 80),
          const SizedBox(height: 16),
          Text(
            failed ? AppStrings.homeLoadFailed : AppStrings.homeLoading,
            textAlign: TextAlign.center,
          ),
          const SizedBox(height: 16),
          if (failed)
            TextButton(onPressed: onRetry, child: const Text(AppStrings.reload))
          else
            const SizedBox.square(
              dimension: 24,
              child: CircularProgressIndicator(strokeWidth: 2),
            ),
        ],
      ),
    ),
  );
}

class HomeNotice extends StatelessWidget {
  const HomeNotice({super.key, required this.message, this.onRetry});
  final String message;
  final VoidCallback? onRetry;
  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: true,
    child: Container(
      margin: const EdgeInsets.only(bottom: 16),
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: Colors.white,
        border: Border.all(color: HomeColors.selected),
        borderRadius: BorderRadius.circular(12),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            message,
            style: const TextStyle(
              fontSize: 13,
              height: 1.5,
              color: HomeColors.secondary,
            ),
          ),
          if (onRetry != null)
            TextButton(
              onPressed: onRetry,
              child: const Text(AppStrings.checkAgain),
            ),
        ],
      ),
    ),
  );
}
