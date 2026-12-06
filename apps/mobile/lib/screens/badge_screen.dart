import 'package:flutter/material.dart';

import '../theme/home_theme.dart';
import '../widgets/badge_image.dart';
import '../widgets/running/run_components.dart';

class BadgeScreen extends StatelessWidget {
  const BadgeScreen({super.key, required this.badges});

  final List<Map<String, dynamic>> badges;

  @override
  Widget build(BuildContext context) {
    final earnedCount = badges.where((badge) => badge['earned'] == true).length;
    return Scaffold(
      appBar: AppBar(title: const Text('나의 뱃지')),
      body: SafeArea(
        child: ListView(
          padding: const EdgeInsets.fromLTRB(20, 12, 20, 28),
          children: [
            RunCard(
              color: HomeColors.lavender,
              child: Row(
                children: [
                  const Icon(
                    Icons.workspace_premium_rounded,
                    color: HomeColors.primary,
                    size: 34,
                  ),
                  const SizedBox(width: 14),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          '$earnedCount/${badges.length}개 획득',
                          style: Theme.of(context).textTheme.titleLarge
                              ?.copyWith(fontWeight: FontWeight.w700),
                        ),
                        const SizedBox(height: 4),
                        const Text(
                          '획득한 뱃지와 다음 획득 조건을 확인해보세요.',
                          style: TextStyle(color: HomeColors.secondary),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
            const SizedBox(height: 18),
            if (badges.isEmpty)
              const RunCard(
                child: Text(
                  '표시할 뱃지가 아직 없어요.',
                  style: TextStyle(color: HomeColors.secondary),
                ),
              )
            else
              GridView.builder(
                shrinkWrap: true,
                physics: const NeverScrollableScrollPhysics(),
                itemCount: badges.length,
                gridDelegate: const SliverGridDelegateWithMaxCrossAxisExtent(
                  maxCrossAxisExtent: 230,
                  mainAxisExtent: 250,
                  crossAxisSpacing: 12,
                  mainAxisSpacing: 12,
                ),
                itemBuilder: (context, index) =>
                    _BadgeCard(badge: badges[index], index: index),
              ),
          ],
        ),
      ),
    );
  }
}

class _BadgeCard extends StatelessWidget {
  const _BadgeCard({required this.badge, required this.index});

  final Map<String, dynamic> badge;
  final int index;

  @override
  Widget build(BuildContext context) {
    final earned = badge['earned'] == true;
    final code = badge['badge_code'] as String? ?? index.toString();
    final name = badge['name'] as String? ?? '이름 없는 뱃지';
    final supportingText = earned
        ? _earnedLabel(badge['earned_at'])
        : _condition;
    return Semantics(
      label: earned ? '$name, 획득 완료' : '$name, 미획득',
      child: Container(
        decoration: BoxDecoration(
          color: earned ? Colors.white : const Color(0xFFE5E6EC),
          borderRadius: BorderRadius.circular(22),
          border: Border.all(
            color: earned ? HomeColors.lavender : const Color(0xFFD4D5DC),
          ),
        ),
        padding: const EdgeInsets.all(16),
        child: Column(
          children: [
            Opacity(
              key: ValueKey(
                earned ? 'badge-earned-$code' : 'badge-locked-$code',
              ),
              opacity: earned ? 1 : 0.32,
              child: Container(
                width: 78,
                height: 78,
                decoration: BoxDecoration(
                  shape: BoxShape.circle,
                  gradient: earned
                      ? const LinearGradient(
                          colors: [Color(0xFF8068F4), Color(0xFF4E38C7)],
                          begin: Alignment.topLeft,
                          end: Alignment.bottomRight,
                        )
                      : null,
                  color: earned ? null : const Color(0xFF4D4F59),
                  boxShadow: earned
                      ? const [
                          BoxShadow(
                            color: Color(0x306250D8),
                            blurRadius: 12,
                            offset: Offset(0, 5),
                          ),
                        ]
                      : null,
                ),
                child: Center(
                  child: BadgeImage(
                    badgeCode: badge['badge_code'] as String?,
                    semanticLabel: name,
                    size: 64,
                  ),
                ),
              ),
            ),
            const SizedBox(height: 12),
            Text(
              name,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              textAlign: TextAlign.center,
              style: TextStyle(
                color: earned ? HomeColors.ink : const Color(0xFF666873),
                fontSize: 15,
                fontWeight: FontWeight.w700,
              ),
            ),
            const SizedBox(height: 8),
            Text(
              earned ? '획득 시기' : '획득 조건',
              style: TextStyle(
                color: earned ? HomeColors.primary : const Color(0xFF777984),
                fontSize: 11,
                fontWeight: FontWeight.w700,
              ),
            ),
            const SizedBox(height: 4),
            Expanded(
              child: Text(
                supportingText,
                maxLines: 3,
                overflow: TextOverflow.ellipsis,
                textAlign: TextAlign.center,
                style: TextStyle(
                  color: earned
                      ? HomeColors.secondary
                      : const Color(0xFF777984),
                  fontSize: 12,
                  height: 1.35,
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }

  String get _condition {
    final description = (badge['description'] as String? ?? '').trim();
    if (description.isNotEmpty) return description;
    final rawCriteria = badge['criteria_params'];
    if (rawCriteria is Map && rawCriteria.isNotEmpty) {
      return rawCriteria.entries
          .map((entry) => '${entry.key}: ${entry.value}')
          .join(' · ');
    }
    return '획득 조건을 준비하고 있어요.';
  }

  static String _earnedLabel(Object? value) {
    final parsed = DateTime.tryParse(value as String? ?? '')?.toLocal();
    if (parsed == null) return '획득 완료';
    String twoDigits(int number) => number.toString().padLeft(2, '0');
    return '${parsed.year}.${twoDigits(parsed.month)}.${twoDigits(parsed.day)} 획득';
  }
}
