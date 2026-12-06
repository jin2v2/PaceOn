import 'package:flutter/material.dart';

import '../../models/home_data.dart';
import '../../theme/home_theme.dart';
import '../../l10n/app_strings.dart';
import '../home_assets.dart';

class HomeHeader extends StatelessWidget {
  const HomeHeader({
    super.key,
    required this.watch,
    required this.onDestination,
  });
  final WatchConnection watch;
  final ValueChanged<HomeDestination> onDestination;

  @override
  Widget build(BuildContext context) {
    final connected = watch == WatchConnection.connected;
    return Padding(
      padding: EdgeInsets.symmetric(
        horizontal: MediaQuery.sizeOf(context).width < 390 ? 20 : 24,
      ),
      child: ConstrainedBox(
        constraints: const BoxConstraints(
          minHeight: 56,
          minWidth: double.infinity,
        ),
        child: Wrap(
          alignment: WrapAlignment.spaceBetween,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: [
            const HomeLogo(),
            Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                TextButton(
                  onPressed: () => onDestination(HomeDestination.watch),
                  style: TextButton.styleFrom(padding: EdgeInsets.zero),
                  child: Container(
                    constraints: const BoxConstraints(minHeight: 32),
                    padding: const EdgeInsets.symmetric(
                      horizontal: 8,
                      vertical: 6,
                    ),
                    decoration: BoxDecoration(
                      color: connected
                          ? HomeColors.softTeal
                          : HomeColors.lavender,
                      borderRadius: BorderRadius.circular(999),
                    ),
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        HomeAssetIcon(
                          'watch',
                          size: 16,
                          color: connected
                              ? HomeColors.teal
                              : HomeColors.secondary,
                        ),
                        const SizedBox(width: 4),
                        Text(
                          switch (watch) {
                            WatchConnection.connected =>
                              AppStrings.watchConnectedBadge,
                            WatchConnection.disconnected =>
                              AppStrings.watchDisconnectedBadge,
                            WatchConnection.unknown =>
                              AppStrings.watchUnknownBadge,
                          },
                          style: TextStyle(
                            fontSize: 12,
                            fontWeight: FontWeight.w700,
                            height: 1.35,
                            color: connected
                                ? HomeColors.teal
                                : HomeColors.secondary,
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
                IconButton(
                  tooltip: AppStrings.settings,
                  onPressed: () => onDestination(HomeDestination.settings),
                  icon: const HomeAssetIcon('settings', size: 30),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}
