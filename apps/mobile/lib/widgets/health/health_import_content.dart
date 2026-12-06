import '../../l10n/health_strings.dart';

import 'package:flutter/material.dart';

import '../../theme/home_theme.dart';

class HealthSection extends StatelessWidget {
  const HealthSection({super.key, required this.children});
  final List<Widget> children;
  @override
  Widget build(BuildContext context) => Container(
    padding: const EdgeInsets.all(20),
    decoration: BoxDecoration(
      color: Colors.white,
      borderRadius: BorderRadius.circular(24),
    ),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: children,
    ),
  );
}

class HealthImportIntroduction extends StatelessWidget {
  const HealthImportIntroduction({super.key, required this.connected});
  final bool connected;
  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      Row(
        children: [
          Image.asset(
            'assets/home/samsung_health.jpeg',
            width: 64,
            height: 64,
            semanticLabel: HealthStrings.iconLabel,
          ),
          const SizedBox(width: 16),
          const Expanded(
            child: Text(
              'Samsung Health',
              style: TextStyle(fontSize: 19, fontWeight: FontWeight.w700),
            ),
          ),
          if (connected)
            const Icon(Icons.check_circle_rounded, color: Color(0xff19a878)),
        ],
      ),
      const SizedBox(height: 28),
      const Text(
        HealthStrings.hero,
        style: TextStyle(
          fontSize: 30,
          height: 1.3,
          fontWeight: FontWeight.w700,
          letterSpacing: -.7,
        ),
      ),
      const SizedBox(height: 14),
      const Text(
        HealthStrings.introduction,
        style: TextStyle(
          fontSize: 15,
          height: 1.6,
          color: HomeColors.secondary,
        ),
      ),
      const SizedBox(height: 28),
      HealthSection(
        children: [
          const Text(
            HealthStrings.dataTitle,
            style: TextStyle(fontSize: 18, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 20),
          for (final (icon, title, detail) in [
            (
              Icons.calendar_today_rounded,
              HealthStrings.dateTime,
              HealthStrings.dateTimeHint,
            ),
            (
              Icons.route_rounded,
              HealthStrings.distance,
              HealthStrings.distanceHint,
            ),
            (
              Icons.favorite_border_rounded,
              HealthStrings.heartRate,
              HealthStrings.heartRateHint,
            ),
          ])
            Padding(
              padding: const EdgeInsets.only(bottom: 16),
              child: Row(
                children: [
                  Icon(icon, color: HomeColors.primary, size: 24),
                  const SizedBox(width: 16),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          title,
                          style: const TextStyle(fontWeight: FontWeight.w600),
                        ),
                        const SizedBox(height: 4),
                        Text(
                          detail,
                          style: const TextStyle(
                            fontSize: 13,
                            color: HomeColors.secondary,
                          ),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
          const Text(
            HealthStrings.missingHint,
            style: TextStyle(
              fontSize: 12,
              height: 1.5,
              color: HomeColors.secondary,
            ),
          ),
        ],
      ),
      const SizedBox(height: 16),
    ],
  );
}

class SamsungPermissionNotice extends StatelessWidget {
  const SamsungPermissionNotice({super.key});
  @override
  Widget build(BuildContext context) => SafeArea(
    child: SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(24, 8, 24, 24),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        mainAxisSize: MainAxisSize.min,
        children: [
          const Text(
            HealthStrings.permissionTitle,
            style: TextStyle(
              fontSize: 26,
              height: 1.35,
              fontWeight: FontWeight.w700,
            ),
          ),
          const SizedBox(height: 20),
          const Text(
            HealthStrings.permissionDescription,
            style: TextStyle(height: 1.65),
          ),
          const SizedBox(height: 12),
          const Text(
            HealthStrings.permissionNotice,
            style: TextStyle(height: 1.65, color: HomeColors.secondary),
          ),
          const SizedBox(height: 24),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            style: FilledButton.styleFrom(
              minimumSize: const Size.fromHeight(56),
            ),
            child: const Text(HealthStrings.permissionContinue),
          ),
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text(HealthStrings.later),
          ),
        ],
      ),
    ),
  );
}
