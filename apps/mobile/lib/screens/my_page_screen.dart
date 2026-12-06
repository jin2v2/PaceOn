import 'package:flutter/material.dart';

import '../l10n/app_strings.dart';
import '../l10n/account_strings.dart';
import '../l10n/history_strings.dart';
import '../models/run_history_entry.dart';
import '../services/paceon_backend_api.dart';
import '../services/onboarding_repository.dart';
import '../theme/home_theme.dart';
import '../widgets/running/run_components.dart';
import 'badge_screen.dart';

typedef _MyPageData = ({
  Map<String, dynamic> profile,
  Map<String, dynamic> runner,
  List<Map<String, dynamic>> badges,
  bool local,
});

class MyPageScreen extends StatefulWidget {
  const MyPageScreen({
    super.key,
    required this.onOpenRunningHistory,
    required this.onOpenSettings,
    this.api,
    this.localProfile,
    this.recentHistoryLoader,
    this.onOpenRecentHistory,
  });

  final VoidCallback onOpenRunningHistory;
  final VoidCallback onOpenSettings;
  final PaceOnBackendApi? api;
  final OnboardingRepository? localProfile;
  final Future<RunHistoryResult> Function()? recentHistoryLoader;
  final ValueChanged<RunHistoryEntry>? onOpenRecentHistory;

  @override
  State<MyPageScreen> createState() => _MyPageScreenState();
}

class _MyPageScreenState extends State<MyPageScreen> {
  PaceOnBackendApi? _fallbackApi;
  Future<_MyPageData>? _data;
  late final Future<RunHistoryResult> _recentHistory;

  PaceOnBackendApi get _api =>
      widget.api ?? (_fallbackApi ??= PaceOnBackendApi.fromEnvironment());

  @override
  void initState() {
    super.initState();
    if (_api.configured || widget.localProfile != null) _data = _load();
    _recentHistory =
        widget.recentHistoryLoader?.call() ??
        Future.value(const RunHistoryResult([]));
  }

  @override
  void didUpdateWidget(covariant MyPageScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.api, widget.api)) {
      _data = _api.configured || widget.localProfile != null ? _load() : null;
    }
  }

  Future<_MyPageData> _load() async {
    if (widget.localProfile case final repository?) {
      final local = await repository.load();
      return (
        profile: {
          'nickname': local.nickname,
          'profile_completed': local.setupComplete,
        },
        runner: <String, dynamic>{},
        badges: <Map<String, dynamic>>[],
        local: true,
      );
    }
    final profile = await _api.profile();
    final runner = await _api.runnerState().catchError(
      (_) => <String, dynamic>{},
    );
    final badges = await _api.badges().catchError(
      (_) => <Map<String, dynamic>>[],
    );
    return (profile: profile, runner: runner, badges: badges, local: false);
  }

  void _retry() => setState(() => _data = _load());

  @override
  Widget build(BuildContext context) => ListView(
    key: const PageStorageKey('my-page-scroll'),
    padding: const EdgeInsets.fromLTRB(22, 24, 22, 24),
    children: [
      Row(
        children: [
          Expanded(
            child: Text(
              AppStrings.myPage,
              style: Theme.of(context).textTheme.headlineMedium
                  ?.copyWith(fontWeight: FontWeight.w700),
            ),
          ),
          IconButton(
            tooltip: AppStrings.settings,
            onPressed: widget.onOpenSettings,
            icon: const Icon(
              Icons.settings_outlined,
              color: HomeColors.secondary,
            ),
          ),
        ],
      ),
      const SizedBox(height: 20),
      if (_data == null)
        const _ProfileCard()
      else
        FutureBuilder<_MyPageData>(
          future: _data,
          builder: (context, snapshot) {
            if (snapshot.connectionState != ConnectionState.done) {
              return const RunCard(
                child: Center(
                  child: Padding(
                    padding: EdgeInsets.all(24),
                    child: CircularProgressIndicator(),
                  ),
                ),
              );
            }
            if (snapshot.hasError || snapshot.data == null) {
              return RunCard(
                child: Column(
                  children: [
                    const Text(AccountStrings.profileLoadFailed),
                    const SizedBox(height: 12),
                    OutlinedButton(
                      onPressed: _retry,
                      child: const Text(AccountStrings.retry),
                    ),
                  ],
                ),
              );
            }
            if (snapshot.data!.local &&
                snapshot.data!.profile['profile_completed'] != true) {
              return Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    AccountStrings.localProfileTitle,
                    style: Theme.of(context).textTheme.titleLarge
                        ?.copyWith(fontWeight: FontWeight.w700),
                  ),
                  const SizedBox(height: 8),
                  const Text(
                    AccountStrings.localProfileMissing,
                    style: TextStyle(color: HomeColors.secondary),
                  ),
                  Align(
                    alignment: Alignment.centerRight,
                    child: TextButton.icon(
                      onPressed: widget.onOpenSettings,
                      icon: const Icon(Icons.arrow_forward_rounded),
                      iconAlignment: IconAlignment.end,
                      label: const Text(AccountStrings.openSettings),
                    ),
                  ),
                ],
              );
            }
            return _ServerProfile(data: snapshot.data!);
          },
        ),
      const SizedBox(height: 20),
      Row(
        children: [
          Expanded(
            child: InkWell(
              onTap: widget.onOpenRunningHistory,
              child: Text(
                AppStrings.myRunHistory,
                style: Theme.of(context).textTheme.titleLarge
                    ?.copyWith(fontWeight: FontWeight.w700),
              ),
            ),
          ),
          TextButton(
            onPressed: widget.onOpenRunningHistory,
            child: const Text(HistoryStrings.more),
          ),
        ],
      ),
      const SizedBox(height: 10),
      FutureBuilder<RunHistoryResult>(
        future: _recentHistory,
        builder: (context, snapshot) {
          if (!snapshot.hasData && !snapshot.hasError) {
            return const RunCard(
              child: Center(child: CircularProgressIndicator()),
            );
          }
          final result = snapshot.data;
          final entries =
              result?.entries.take(3).toList() ?? const <RunHistoryEntry>[];
          if (entries.isEmpty) {
            return RunCard(
              child: Text(
                snapshot.hasError
                    ? HistoryStrings.partial
                    : HistoryStrings.empty,
                style: const TextStyle(color: HomeColors.secondary),
              ),
            );
          }
          return RunCard(
            child: Column(
              children: [
                for (var index = 0; index < entries.length; index++) ...[
                  if (index > 0) const Divider(height: 1),
                  _RecentHistoryRow(
                    entry: entries[index],
                    onTap: () => widget.onOpenRecentHistory == null
                        ? widget.onOpenRunningHistory()
                        : widget.onOpenRecentHistory!(entries[index]),
                  ),
                ],
                if (result?.partial == true)
                  const Padding(
                    padding: EdgeInsets.only(top: 8),
                    child: Text(HistoryStrings.partial),
                  ),
              ],
            ),
          );
        },
      ),
      if (_data == null) ...[
        const SizedBox(height: 20),
        const _PendingStatus(),
      ],
    ],
  );
}

class _ProfileCard extends StatelessWidget {
  const _ProfileCard();

  @override
  Widget build(BuildContext context) => RunCard(
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          AppStrings.myRunning,
          style: Theme.of(context).textTheme.titleLarge,
        ),
        const SizedBox(height: 6),
        const Text(
          AccountStrings.profileSummary,
          style: TextStyle(color: HomeColors.secondary, height: 1.5),
        ),
      ],
    ),
  );
}

class _RecentHistoryRow extends StatelessWidget {
  const _RecentHistoryRow({required this.entry, required this.onTap});

  final RunHistoryEntry entry;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) => ListTile(
    key: ValueKey('recent-${entry.source.name}-${entry.id}'),
    contentPadding: EdgeInsets.zero,
    onTap: onTap,
    title: Text(
      entry.title,
      maxLines: 1,
      overflow: TextOverflow.ellipsis,
      style: const TextStyle(fontWeight: FontWeight.w700),
    ),
    subtitle: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const SizedBox(height: 4),
        Text(
          entry.startedAt == null
              ? HistoryStrings.unknownDate
              : HistoryStrings.date(entry.startedAt!),
          style: const TextStyle(color: HomeColors.secondary),
        ),
        const SizedBox(height: 4),
        Text(
          '${entry.source.label} · ${entry.distanceLabel} · ${entry.durationLabel}',
          style: const TextStyle(color: HomeColors.secondary),
        ),
      ],
    ),
    trailing: const Icon(Icons.chevron_right_rounded),
  );
}

class _ServerProfile extends StatelessWidget {
  const _ServerProfile({required this.data});
  final _MyPageData data;

  @override
  Widget build(BuildContext context) {
    final state = data.runner['state'] is Map
        ? Map<String, dynamic>.from(data.runner['state'] as Map)
        : const <String, dynamic>{};
    final earned = data.badges
        .where((badge) => badge['earned'] == true)
        .toList();
    return Column(
      children: [
        // 아래 뱃지 카드와 같은 Row 구조를 쓴다. 텍스트 두 줄만 있던 이전 카드는
        // 같은 목록에서 유일하게 가벼워 떠 보였다.
        RunCard(
          child: Padding(
            padding: const EdgeInsets.symmetric(vertical: 2),
            child: Row(
              children: [
                Container(
                  width: 48,
                  height: 48,
                  decoration: const BoxDecoration(
                    color: HomeColors.lavender,
                    shape: BoxShape.circle,
                  ),
                  child: const Icon(
                    Icons.person_rounded,
                    color: HomeColors.primary,
                  ),
                ),
                const SizedBox(width: 14),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        data.profile['nickname'] as String? ??
                            AppStrings.myRunning,
                        style: Theme.of(context).textTheme.titleMedium
                            ?.copyWith(fontWeight: FontWeight.w700),
                      ),
                      const SizedBox(height: 4),
                      Text(
                        data.local
                            ? AccountStrings.localProfileNotice
                            : state['tier'] == null
                            ? AccountStrings.runnerStatePending
                            : AccountStrings.runnerTier(state['tier']),
                        style: const TextStyle(
                          color: HomeColors.secondary,
                          height: 1.5,
                        ),
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ),
        if (!data.local) ...[
          const SizedBox(height: 20),
          RunCard(
            child: InkWell(
              key: const ValueKey('my-badges-open'),
              borderRadius: BorderRadius.circular(18),
              onTap: () => Navigator.of(context).push<void>(
                MaterialPageRoute(
                  builder: (_) => BadgeScreen(badges: data.badges),
                ),
              ),
              child: Padding(
                padding: const EdgeInsets.symmetric(vertical: 2),
                child: Row(
                  children: [
                    Container(
                      width: 48,
                      height: 48,
                      decoration: const BoxDecoration(
                        color: HomeColors.lavender,
                        shape: BoxShape.circle,
                      ),
                      child: const Icon(
                        Icons.workspace_premium_rounded,
                        color: HomeColors.primary,
                      ),
                    ),
                    const SizedBox(width: 14),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            '${AppStrings.myBadges} ${earned.length}/${data.badges.length}',
                            style: Theme.of(context).textTheme.titleMedium
                                ?.copyWith(fontWeight: FontWeight.w700),
                          ),
                          const SizedBox(height: 4),
                          const Text(
                            '획득 현황과 뱃지 조건 보기',
                            style: TextStyle(color: HomeColors.secondary),
                          ),
                        ],
                      ),
                    ),
                    const Icon(Icons.chevron_right_rounded),
                  ],
                ),
              ),
            ),
          ),
        ],
      ],
    );
  }
}

class _PendingStatus extends StatelessWidget {
  const _PendingStatus();

  @override
  Widget build(BuildContext context) => RunCard(
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          AppStrings.myBadges,
          style: Theme.of(context).textTheme.titleMedium,
        ),
        const SizedBox(height: 8),
        const Text(
          AppStrings.badgesPending,
          style: TextStyle(color: HomeColors.secondary, height: 1.6),
        ),
      ],
    ),
  );
}
