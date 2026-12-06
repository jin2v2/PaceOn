import 'package:flutter/material.dart';

import '../../l10n/history_strings.dart';
import '../../models/run_history_entry.dart';
import '../../services/run_history_repository.dart';
import '../../theme/home_theme.dart';
import '../../widgets/running/run_history_card.dart';

class RunHistoryListScreen extends StatefulWidget {
  const RunHistoryListScreen({
    super.key,
    required this.repository,
    required this.onSelected,
  });
  final RunHistoryRepository repository;
  final Future<void> Function(RunHistoryEntry) onSelected;
  @override
  State<RunHistoryListScreen> createState() => _RunHistoryListScreenState();
}

class _RunHistoryListScreenState extends State<RunHistoryListScreen> {
  RunHistoryResult? _result;
  RunHistorySource? _source;
  bool _loading = false, _opening = false;
  int _request = 0;
  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    if (_loading) return;
    final request = ++_request;
    setState(() => _loading = true);
    RunHistoryResult result;
    try {
      result = await widget.repository.load(
        isCurrent: () => mounted && request == _request,
      );
    } catch (_) {
      result = RunHistoryResult(_result?.entries ?? [], partial: true);
    }
    if (mounted && request == _request) {
      setState(() {
        _result = result;
        _loading = false;
      });
    }
  }

  Future<void> _open(RunHistoryEntry entry) async {
    if (_opening) return;
    setState(() => _opening = true);
    try {
      await widget.onSelected(entry);
    } catch (_) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text(HistoryStrings.openFailed)),
        );
      }
    } finally {
      if (mounted) setState(() => _opening = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final records =
        _result?.entries
            .where((e) => _source == null || e.source == _source)
            .toList() ??
        [];
    return Scaffold(
      appBar: AppBar(
        title: const Text(HistoryStrings.title),
        actions: [
          IconButton(
            tooltip: HistoryStrings.sourceInfo,
            icon: const Icon(Icons.info_outline),
            onPressed: () => showDialog<void>(
              context: context,
              builder: (context) => AlertDialog(
                title: const Text(HistoryStrings.sourceInfo),
                content: const Text(HistoryStrings.sourceHelp),
                actions: [
                  TextButton(
                    onPressed: () => Navigator.pop(context),
                    child: const Text(HistoryStrings.close),
                  ),
                ],
              ),
            ),
          ),
        ],
      ),
      body: SafeArea(
        child: RefreshIndicator(
          onRefresh: _load,
          child: CustomScrollView(
            physics: const AlwaysScrollableScrollPhysics(),
            slivers: [
              SliverPadding(
                padding: const EdgeInsets.fromLTRB(24, 12, 24, 16),
                sliver: SliverToBoxAdapter(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Text(
                        HistoryStrings.subtitle,
                        style: TextStyle(
                          fontSize: 26,
                          fontWeight: FontWeight.w700,
                          height: 1.35,
                        ),
                      ),
                      const SizedBox(height: 18),
                      Wrap(
                        spacing: 8,
                        runSpacing: 8,
                        children: [
                          ChoiceChip(
                            label: const Text(HistoryStrings.all),
                            selected: _source == null,
                            onSelected: (_) => setState(() => _source = null),
                          ),
                          for (final source in RunHistorySource.values)
                            ChoiceChip(
                              label: Text(source.label),
                              selected: _source == source,
                              onSelected: (_) =>
                                  setState(() => _source = source),
                            ),
                        ],
                      ),
                      const SizedBox(height: 14),
                      Text(
                        HistoryStrings.count(records.length),
                        style: const TextStyle(color: HomeColors.secondary),
                      ),
                      if (_loading)
                        const Padding(
                          padding: EdgeInsets.only(top: 12),
                          child: LinearProgressIndicator(
                            semanticsLabel: HistoryStrings.loading,
                          ),
                        ),
                      if (_result?.partial == true) ...[
                        const SizedBox(height: 12),
                        const Text(HistoryStrings.partial),
                        TextButton(
                          onPressed: _loading ? null : _load,
                          child: const Text(HistoryStrings.retry),
                        ),
                      ],
                    ],
                  ),
                ),
              ),
              if (!_loading && records.isEmpty)
                SliverToBoxAdapter(
                  child: Padding(
                    padding: const EdgeInsets.all(32),
                    child: Column(
                      children: [
                        const Icon(
                          Icons.directions_run_rounded,
                          size: 64,
                          color: HomeColors.primary,
                        ),
                        const SizedBox(height: 20),
                        Text(
                          _source == null
                              ? HistoryStrings.empty
                              : HistoryStrings.filterEmpty,
                          style: const TextStyle(
                            fontSize: 20,
                            fontWeight: FontWeight.w700,
                          ),
                          textAlign: TextAlign.center,
                        ),
                        const SizedBox(height: 10),
                        const Text(
                          HistoryStrings.emptyHint,
                          textAlign: TextAlign.center,
                          style: TextStyle(
                            height: 1.6,
                            color: HomeColors.secondary,
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
              SliverPadding(
                padding: const EdgeInsets.fromLTRB(20, 0, 20, 24),
                sliver: SliverList.builder(
                  itemCount: records.length,
                  itemBuilder: (_, i) {
                    final entry = records[i];
                    final month = entry.startedAt == null
                        ? HistoryStrings.unknownDate
                        : HistoryStrings.month(entry.startedAt!);
                    final previous = i == 0 ? null : records[i - 1].startedAt;
                    final showMonth =
                        i == 0 ||
                        entry.startedAt?.year != previous?.year ||
                        entry.startedAt?.month != previous?.month;
                    return Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        if (showMonth)
                          Padding(
                            padding: const EdgeInsets.fromLTRB(4, 12, 4, 12),
                            child: Text(
                              month,
                              style: const TextStyle(
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                          ),
                        Padding(
                          padding: const EdgeInsets.only(bottom: 12),
                          child: RunHistoryCard(
                            entry: entry,
                            onTap: _opening ? null : () => _open(entry),
                          ),
                        ),
                      ],
                    );
                  },
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
