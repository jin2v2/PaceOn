import 'dart:async';

import 'package:flutter/material.dart';

import '../l10n/account_strings.dart';
import '../l10n/app_strings.dart';
import '../services/paceon_api_client.dart';
import '../services/paceon_backend_api.dart';
import '../theme/home_theme.dart';
import '../widgets/running/run_components.dart';

enum _RankingMetric { distance, pace }

extension on _RankingMetric {
  String get apiValue => this == _RankingMetric.distance ? 'DISTANCE' : 'PACE';

  String get label => this == _RankingMetric.distance
      ? AppStrings.distanceRanking
      : AppStrings.paceRanking;
}

class RankingScreen extends StatefulWidget {
  const RankingScreen({super.key, this.api});

  final PaceOnBackendApi? api;

  @override
  State<RankingScreen> createState() => _RankingScreenState();
}

class _RankingScreenState extends State<RankingScreen> {
  PaceOnBackendApi? _fallbackApi;
  _RankingMetric _metric = _RankingMetric.distance;
  _WeeklyRanking? _ranking;
  _WeeklyRanking? _myRanking;
  Object? _error;
  bool _loading = false;
  int? _selectedTier;
  int? _myTier;
  int _requestId = 0;

  PaceOnBackendApi get _api =>
      widget.api ?? (_fallbackApi ??= PaceOnBackendApi.fromEnvironment());

  @override
  void initState() {
    super.initState();
    if (_api.configured) unawaited(_load());
  }

  @override
  void didUpdateWidget(covariant RankingScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.api, widget.api)) {
      _requestId++;
      _fallbackApi = null;
      _ranking = null;
      _myRanking = null;
      _error = null;
      _selectedTier = null;
      _myTier = null;
      if (_api.configured) unawaited(_load());
    }
  }

  Future<void> _load({int? tier, bool refreshMine = true}) async {
    if (!_api.configured) return;
    final requestId = ++_requestId;
    final metric = _metric;
    final targetTier = tier ?? _selectedTier;
    var loadingMine = refreshMine || _myRanking == null;
    setState(() {
      _loading = true;
      _ranking = null;
      _error = null;
      if (tier != null) _selectedTier = tier;
    });
    try {
      if (loadingMine) {
        // Omitting the filter always returns my current tier, including after
        // the weekly tier assignment changes.
        final mine = _WeeklyRanking.fromJson(
          await _api.weeklyRanking(metric: metric.apiValue),
        );
        if (!mounted || requestId != _requestId) return;
        setState(() {
          _myRanking = mine;
          _myTier = mine.myTier;
        });
        loadingMine = false;
        if (targetTier == null || targetTier == mine.myTier) {
          setState(() {
            _ranking = mine;
            _selectedTier = mine.selectedTier;
            _loading = false;
          });
          return;
        }
      }
      final response = await _api.weeklyRanking(
        metric: metric.apiValue,
        tier: targetTier,
      );
      final ranking = _WeeklyRanking.fromJson(response);
      if (!mounted || requestId != _requestId) return;
      final mine = _myRanking;
      if (mine != null &&
          (mine.weekStart != ranking.weekStart ||
              mine.myTier != ranking.myTier)) {
        setState(() => _myRanking = null);
        // A tier-only request can cross the weekly boundary. Refresh both
        // once, but let the existing retry UI handle inconsistent responses.
        if (refreshMine) {
          throw const FormatException('Inconsistent weekly ranking response');
        }
        await _load(tier: ranking.selectedTier);
        return;
      }
      setState(() {
        _ranking = ranking;
        _selectedTier = ranking.selectedTier;
        _myTier = ranking.myTier;
        if (ranking.selectedTier == ranking.myTier) _myRanking = ranking;
        _loading = false;
      });
    } catch (error) {
      if (!mounted || requestId != _requestId) return;
      setState(() {
        if (loadingMine) _myRanking = null;
        _error = error;
        _loading = false;
      });
    }
  }

  void _selectMetric(_RankingMetric metric) {
    if (_metric == metric) return;
    setState(() {
      _metric = metric;
      _myRanking = null;
    });
    unawaited(_load(tier: _selectedTier));
  }

  @override
  Widget build(BuildContext context) => RefreshIndicator(
    onRefresh: _api.configured ? () => _load(tier: _selectedTier) : () async {},
    child: ListView(
      key: const PageStorageKey('ranking-scroll'),
      physics: const AlwaysScrollableScrollPhysics(),
      padding: const EdgeInsets.fromLTRB(22, 24, 22, 24),
      children: [
        Text(
          AppStrings.weeklyRanking,
          style: Theme.of(context).textTheme.headlineMedium
              ?.copyWith(fontWeight: FontWeight.w700),
        ),
        const SizedBox(height: 10),
        const Text(
          AppStrings.rankingDescription,
          style: TextStyle(color: HomeColors.secondary, height: 1.6),
        ),
        const SizedBox(height: 24),
        Wrap(
          spacing: 10,
          runSpacing: 8,
          children: [
            ChoiceChip(
              label: const Text(AppStrings.distanceRanking),
              selected: _metric == _RankingMetric.distance,
              onSelected: (_) => _selectMetric(_RankingMetric.distance),
            ),
            ChoiceChip(
              label: const Text(AppStrings.paceRanking),
              selected: _metric == _RankingMetric.pace,
              onSelected: (_) => _selectMetric(_RankingMetric.pace),
            ),
          ],
        ),
        const SizedBox(height: 16),
        Text(
          _metric == _RankingMetric.pace
              ? AppStrings.paceRankingHint
              : AppStrings.distanceRankingHint,
          style: const TextStyle(color: HomeColors.secondary, height: 1.6),
        ),
        if (_api.configured) ...[
          if (_myRanking case final mine?) ...[
            const SizedBox(height: 24),
            _RankingSummary(ranking: mine, metric: _metric),
          ],
          const SizedBox(height: 22),
          _TierLane(
            selectedTier: _selectedTier,
            myTier: _myTier,
            enabled: !_loading,
            onSelected: (tier) =>
                unawaited(_load(tier: tier, refreshMine: false)),
          ),
        ],
        const SizedBox(height: 24),
        _buildContent(),
      ],
    ),
  );

  Widget _buildContent() {
    if (!_api.configured) return const _PendingRanking();
    if (_loading) return const _RankingLoading();
    if (_error case PaceOnApiException(code: 'RANKING_NOT_READY')) {
      return const _PendingRanking();
    }
    if (_error != null) {
      return _RankingError(
        onRetry: () => unawaited(_load(tier: _selectedTier)),
      );
    }
    final ranking = _ranking;
    if (ranking == null) return const _RankingLoading();
    return _RankingContent(ranking: ranking, metric: _metric);
  }
}

class _TierLane extends StatelessWidget {
  const _TierLane({
    required this.selectedTier,
    required this.myTier,
    required this.enabled,
    required this.onSelected,
  });

  final int? selectedTier;
  final int? myTier;
  final bool enabled;
  final ValueChanged<int> onSelected;

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Text(
        AppStrings.selectRankingTier,
        style: Theme.of(context).textTheme.titleMedium
            ?.copyWith(fontWeight: FontWeight.w700),
      ),
      const SizedBox(height: 10),
      Container(
        key: const ValueKey('ranking-tier-selector-frame'),
        padding: const EdgeInsets.all(4),
        decoration: BoxDecoration(
          border: Border.all(color: const Color(0x406250D8)),
          borderRadius: BorderRadius.circular(20),
        ),
        child: Row(
          children: [
            for (var tier = 1; tier <= 5; tier++)
              Expanded(
                child: Semantics(
                  button: true,
                  selected: selectedTier == tier,
                  label: AppStrings.rankingTierSemantics(
                    tier,
                    isMine: myTier == tier,
                  ),
                  child: InkWell(
                    key: ValueKey('ranking-tier-$tier'),
                    onTap: enabled && selectedTier != tier
                        ? () => onSelected(tier)
                        : null,
                    borderRadius: BorderRadius.circular(16),
                    child: SizedBox(
                      height: 52,
                      child: Center(
                        child: Container(
                          key: ValueKey('ranking-tier-token-$tier'),
                          width: 52,
                          height: 52,
                          alignment: Alignment.center,
                          decoration: selectedTier == tier
                              ? BoxDecoration(
                                  color: HomeColors.primary,
                                  borderRadius: BorderRadius.circular(16),
                                )
                              : null,
                          child: Text(
                            'T$tier',
                            style: homeNumber(22).copyWith(
                              color: selectedTier == tier
                                  ? Colors.white
                                  : HomeColors.primary,
                            ),
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
              ),
          ],
        ),
      ),
      if (selectedTier case final tier?) ...[
        const SizedBox(height: 8),
        Text(
          AppStrings.rankingTierCriteria(tier),
          key: const ValueKey('ranking-tier-criteria'),
          style: const TextStyle(
            color: HomeColors.secondary,
            fontSize: 12,
            height: 1.5,
          ),
        ),
        const SizedBox(height: 4),
        const Text(
          AppStrings.rankingTierAssignmentHint,
          style: TextStyle(
            color: HomeColors.secondary,
            fontSize: 12,
            height: 1.5,
          ),
        ),
      ],
    ],
  );
}

class _RankingContent extends StatelessWidget {
  const _RankingContent({required this.ranking, required this.metric});

  final _WeeklyRanking ranking;
  final _RankingMetric metric;

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Row(
        children: [
          Expanded(
            child: Text(
              AppStrings.topRanking,
              style: Theme.of(context).textTheme.titleLarge
                  ?.copyWith(fontWeight: FontWeight.w700),
            ),
          ),
          Text(
            metric.label,
            style: const TextStyle(color: HomeColors.secondary, fontSize: 12),
          ),
        ],
      ),
      const SizedBox(height: 12),
      if (ranking.top.isEmpty)
        const SizedBox(
          key: ValueKey('ranking-empty-card'),
          width: double.infinity,
          child: _EmptyRanking(),
        )
      else
        RunCard(
          child: Column(
            children: [
              for (var index = 0; index < ranking.top.length; index++) ...[
                _RankingRow(entry: ranking.top[index], metric: metric),
                if (index != ranking.top.length - 1)
                  const Divider(height: 25, color: Color(0xFFE7E8EF)),
              ],
            ],
          ),
        ),
      if (ranking.me != null && ranking.me!.rank > 100) ...[
        const SizedBox(height: 24),
        Text(
          AppStrings.nearMyRanking,
          style: Theme.of(context).textTheme.titleLarge
              ?.copyWith(fontWeight: FontWeight.w700),
        ),
        const SizedBox(height: 12),
        RunCard(
          child: Column(
            children: [
              for (
                var index = 0;
                index < ranking.neighbors.length;
                index++
              ) ...[
                _RankingRow(entry: ranking.neighbors[index], metric: metric),
                if (index != ranking.neighbors.length - 1)
                  const Divider(height: 25, color: Color(0xFFE7E8EF)),
              ],
            ],
          ),
        ),
      ],
    ],
  );
}

class _RankingSummary extends StatelessWidget {
  const _RankingSummary({required this.ranking, required this.metric});

  final _WeeklyRanking ranking;
  final _RankingMetric metric;

  @override
  Widget build(BuildContext context) {
    final me = ranking.me;
    return SizedBox(
      key: const ValueKey('ranking-my-summary'),
      width: double.infinity,
      child: RunCard(
        key: me == null ? null : const ValueKey('ranking-my-row'),
        color: HomeColors.lavender,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Wrap(
              spacing: 12,
              runSpacing: 8,
              alignment: WrapAlignment.spaceBetween,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                Container(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 10,
                    vertical: 6,
                  ),
                  decoration: BoxDecoration(
                    color: Colors.white,
                    borderRadius: BorderRadius.circular(12),
                  ),
                  child: Text(
                    AppStrings.rankingTier(ranking.myTier),
                    style: const TextStyle(
                      color: HomeColors.primary,
                      fontSize: 12,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                ),
                Text(
                  ranking.weekLabel,
                  style: const TextStyle(
                    color: HomeColors.secondary,
                    fontSize: 12,
                  ),
                ),
              ],
            ),
            const SizedBox(height: 18),
            if (me != null) ...[
              Text(
                AppStrings.myRanking,
                style: const TextStyle(
                  color: HomeColors.secondary,
                  fontWeight: FontWeight.w600,
                ),
              ),
              const SizedBox(height: 5),
              Row(
                crossAxisAlignment: CrossAxisAlignment.end,
                children: [
                  Text('${me.rank}', style: homeNumber(48)),
                  const Padding(
                    padding: EdgeInsets.only(bottom: 4, left: 3),
                    child: Text(
                      '위',
                      style: TextStyle(
                        fontSize: 18,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                  ),
                  const Spacer(),
                  Flexible(
                    child: Text(
                      me.valueLabel(metric),
                      textAlign: TextAlign.end,
                      style: const TextStyle(
                        color: HomeColors.primary,
                        fontSize: 16,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                  ),
                ],
              ),
            ] else ...[
              Text(
                AppStrings.noMyRanking,
                style: Theme.of(context).textTheme.titleMedium
                    ?.copyWith(fontWeight: FontWeight.w700),
              ),
              const SizedBox(height: 6),
              Text(
                AppStrings.noMyRankingHint,
                style: const TextStyle(
                  color: HomeColors.secondary,
                  height: 1.5,
                ),
              ),
            ],
          ],
        ),
      ),
    );
  }
}

class _RankingRow extends StatelessWidget {
  const _RankingRow({required this.entry, required this.metric});

  final _RankingEntry entry;
  final _RankingMetric metric;

  @override
  Widget build(BuildContext context) => Semantics(
    label: AppStrings.rankingEntrySemantics(
      entry.rank,
      entry.nickname,
      entry.valueLabel(metric),
      isMe: entry.isMe,
    ),
    child: Row(
      children: [
        SizedBox(
          width: 42,
          child: Text(
            '${entry.rank}',
            style: homeNumber(entry.rank <= 3 ? 28 : 23).copyWith(
              color: entry.rank <= 3 ? HomeColors.primary : HomeColors.ink,
            ),
          ),
        ),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Flexible(
                    child: Text(
                      entry.nickname,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        fontWeight: entry.isMe
                            ? FontWeight.w700
                            : FontWeight.w600,
                      ),
                    ),
                  ),
                  if (entry.isMe) ...[
                    const SizedBox(width: 7),
                    const RunBadge(AppStrings.me),
                  ],
                ],
              ),
              const SizedBox(height: 3),
              Text(
                entry.valueLabel(metric),
                style: TextStyle(
                  color: entry.isMe ? HomeColors.primary : HomeColors.secondary,
                  fontWeight: FontWeight.w700,
                ),
              ),
            ],
          ),
        ),
      ],
    ),
  );
}

class _RankingLoading extends StatelessWidget {
  const _RankingLoading();

  @override
  Widget build(BuildContext context) => const RunCard(
    child: Padding(
      padding: EdgeInsets.symmetric(vertical: 28),
      child: Column(
        children: [
          CircularProgressIndicator(),
          SizedBox(height: 18),
          Text(
            AppStrings.rankingLoading,
            style: TextStyle(
              color: HomeColors.secondary,
              fontWeight: FontWeight.w600,
            ),
          ),
        ],
      ),
    ),
  );
}

class _RankingError extends StatelessWidget {
  const _RankingError({required this.onRetry});

  final VoidCallback onRetry;

  @override
  Widget build(BuildContext context) => RunCard(
    child: Padding(
      padding: const EdgeInsets.symmetric(vertical: 16),
      child: Column(
        children: [
          const Icon(
            Icons.cloud_off_outlined,
            size: 42,
            color: HomeColors.secondary,
          ),
          const SizedBox(height: 14),
          const Text(
            AccountStrings.rankingLoadFailed,
            textAlign: TextAlign.center,
            style: TextStyle(fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 12),
          OutlinedButton(
            onPressed: onRetry,
            child: const Text(AccountStrings.retry),
          ),
        ],
      ),
    ),
  );
}

class _EmptyRanking extends StatelessWidget {
  const _EmptyRanking();

  @override
  Widget build(BuildContext context) => const RunCard(
    child: Padding(
      padding: EdgeInsets.symmetric(vertical: 18),
      child: Column(
        children: [
          Icon(Icons.directions_run_rounded, size: 42, color: HomeColors.muted),
          SizedBox(height: 14),
          Text(
            AccountStrings.noWeeklyRanking,
            textAlign: TextAlign.center,
            style: TextStyle(fontWeight: FontWeight.w700),
          ),
          SizedBox(height: 6),
          Text(
            AppStrings.emptyRankingHint,
            textAlign: TextAlign.center,
            style: TextStyle(color: HomeColors.secondary, height: 1.5),
          ),
        ],
      ),
    ),
  );
}

class _PendingRanking extends StatelessWidget {
  const _PendingRanking();

  @override
  Widget build(BuildContext context) => RunCard(
    child: Padding(
      padding: const EdgeInsets.symmetric(vertical: 28),
      child: Column(
        children: [
          const Icon(
            Icons.emoji_events_outlined,
            size: 48,
            color: HomeColors.primary,
          ),
          const SizedBox(height: 20),
          Text(
            AppStrings.rankingPending,
            textAlign: TextAlign.center,
            style: Theme.of(context).textTheme.titleMedium
                ?.copyWith(fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 10),
          const Text(
            AppStrings.rankingPendingHint,
            textAlign: TextAlign.center,
            style: TextStyle(color: HomeColors.secondary, height: 1.6),
          ),
        ],
      ),
    ),
  );
}

class _WeeklyRanking {
  const _WeeklyRanking({
    required this.weekStart,
    required this.weekEnd,
    required this.selectedTier,
    required this.myTier,
    required this.top,
    required this.me,
    required this.neighbors,
  });

  final DateTime weekStart;
  final DateTime weekEnd;
  final int selectedTier;
  final int myTier;
  final List<_RankingEntry> top;
  final _RankingEntry? me;
  final List<_RankingEntry> neighbors;

  String get weekLabel {
    const koreaOffset = Duration(hours: 9);
    final start = weekStart.toUtc().add(koreaOffset);
    final end = weekEnd
        .toUtc()
        .add(koreaOffset)
        .subtract(const Duration(days: 1));
    return '${start.month}.${start.day} - ${end.month}.${end.day}';
  }

  factory _WeeklyRanking.fromJson(Map<String, dynamic> json) {
    final weekStart = DateTime.tryParse(json['week_start'] as String? ?? '');
    final weekEnd = DateTime.tryParse(json['week_end'] as String? ?? '');
    final selectedTier = _wholeNumber(json['selected_tier']);
    final myTier = _wholeNumber(json['my_tier']);
    final top = _entries(json['top']);
    final neighbors = _entries(json['neighbors']);
    final meValue = json['me'];
    if (weekStart == null ||
        weekEnd == null ||
        selectedTier == null ||
        myTier == null ||
        selectedTier < 1 ||
        selectedTier > 5 ||
        myTier < 1 ||
        myTier > 5 ||
        top == null ||
        neighbors == null ||
        (meValue != null && meValue is! Map)) {
      throw const FormatException('Invalid weekly ranking response');
    }
    return _WeeklyRanking(
      weekStart: weekStart,
      weekEnd: weekEnd,
      selectedTier: selectedTier,
      myTier: myTier,
      top: top,
      me: meValue == null
          ? null
          : _RankingEntry.fromJson(Map<String, dynamic>.from(meValue as Map)),
      neighbors: neighbors,
    );
  }

  static List<_RankingEntry>? _entries(Object? value) {
    if (value is! List) return null;
    return value
        .map((item) {
          if (item is! Map) {
            throw const FormatException('Invalid ranking entry');
          }
          return _RankingEntry.fromJson(Map<String, dynamic>.from(item));
        })
        .toList(growable: false);
  }
}

class _RankingEntry {
  const _RankingEntry({
    required this.rank,
    required this.nickname,
    required this.tier,
    required this.distanceM,
    required this.best1KmPaceS,
    required this.isMe,
  });

  final int rank;
  final String nickname;
  final int tier;
  final int distanceM;
  final int? best1KmPaceS;
  final bool isMe;

  factory _RankingEntry.fromJson(Map<String, dynamic> json) {
    final rank = _wholeNumber(json['rank']);
    final tier = _wholeNumber(json['tier']);
    final distanceM = _wholeNumber(json['distance_m']);
    final paceValue = json['best_1km_pace_s'];
    final pace = paceValue == null ? null : _wholeNumber(paceValue);
    final nickname = json['nickname'];
    final isMe = json['is_me'];
    if (rank == null ||
        rank < 1 ||
        tier == null ||
        tier < 1 ||
        tier > 5 ||
        distanceM == null ||
        distanceM < 0 ||
        (paceValue != null && (pace == null || pace <= 0)) ||
        nickname is! String ||
        nickname.trim().isEmpty ||
        isMe is! bool) {
      throw const FormatException('Invalid ranking entry');
    }
    return _RankingEntry(
      rank: rank,
      nickname: nickname,
      tier: tier,
      distanceM: distanceM,
      best1KmPaceS: pace,
      isMe: isMe,
    );
  }

  String valueLabel(_RankingMetric metric) {
    if (metric == _RankingMetric.distance) {
      final km = distanceM / 1000;
      final digits = distanceM % 1000 == 0 ? 1 : 2;
      return '${km.toStringAsFixed(digits)} km';
    }
    final seconds = best1KmPaceS;
    if (seconds == null) return AppStrings.noPaceRecord;
    final minute = seconds ~/ 60;
    final second = (seconds % 60).toString().padLeft(2, '0');
    return '$minute\ubd84 $second\ucd08/km';
  }
}

int? _wholeNumber(Object? value) {
  if (value is! num || !value.isFinite || value != value.toInt()) return null;
  return value.toInt();
}
