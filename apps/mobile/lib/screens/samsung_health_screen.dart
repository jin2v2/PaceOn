import '../l10n/health_strings.dart';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../models/imported_run.dart';
import '../services/health_import_repository.dart';
import '../theme/home_theme.dart';
import '../widgets/health/health_import_content.dart';
import 'health_connect_screen.dart';
import 'running/imported_run_detail_screen.dart';

class SamsungHealthScreen extends StatefulWidget {
  const SamsungHealthScreen({
    super.key,
    this.repository = const NativeSamsungHealthImportRepository(),
  });
  final HealthImportRepository repository;
  @override
  State<SamsungHealthScreen> createState() => _SamsungHealthScreenState();
}

class _SamsungHealthScreenState extends State<SamsungHealthScreen>
    with WidgetsBindingObserver {
  HealthConnectionStatus? _status;
  List<ImportedRun> _runs = [];
  bool _busy = false;
  bool _prompting = false;
  int _days = 0;
  String? _message;
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _perform(_load);
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed && !_busy) _perform(_load);
  }

  Future<void> _load() async {
    // Load the cache independently so a disconnected provider cannot hide it.
    await Future.wait([
      widget.repository.status().then((status) {
        if (mounted) setState(() => _status = status);
      }),
      widget.repository.listRuns().then((runs) {
        if (mounted) setState(() => _runs = runs);
      }),
    ]);
  }

  Future<void> _perform(Future<void> Function() action) async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _message = null;
    });
    try {
      await action();
    } catch (error) {
      if (mounted) {
        setState(
          () => _message =
              error is PlatformException && error.code == 'PERMISSION_REQUIRED'
              ? HealthStrings.permissionRequired
              : error is PlatformException &&
                    error.code == 'SAMSUNG_PARTNERREQUIRED'
              ? HealthStrings.partnerDenied
              : HealthStrings.readFailed,
        );
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _import() => _perform(() async {
    final result = await widget.repository.importRuns(_days);
    await _load();
    if (mounted) {
      setState(
        () => _message = result.read == 0
            ? HealthStrings.noRecords
            : '${result.read}건 확인 · ${result.added}건 추가 · ${result.updated}건 갱신 · ${result.removed}건 삭제 반영',
      );
    }
  });
  Future<void> _clear() async {
    if (_busy || _prompting) return;
    _prompting = true;
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text(HealthStrings.clearTitle),
        content: const Text(HealthStrings.clearDescription),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text(HealthStrings.cancel),
          ),
          TextButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text(HealthStrings.delete),
          ),
        ],
      ),
    ).whenComplete(() => _prompting = false);
    if (confirmed == true && mounted) {
      await _perform(() async {
        await widget.repository.clear();
        await _load();
      });
    }
  }

  String get _statusText => switch (_status?.availability) {
    null => HealthStrings.checking,
    'available' =>
      _status!.exercise
          ? HealthStrings.connected
          : HealthStrings.permissionNeeded,
    'installRequired' => HealthStrings.installNeeded,
    'setupRequired' => HealthStrings.setupNeeded,
    'partnerRequired' => HealthStrings.accessDenied,
    'unavailable' => HealthStrings.unsupported,
    _ => HealthStrings.connectionFailed,
  };

  Future<void> _connect() async {
    if (_busy || _prompting) return;
    _prompting = true;
    final accepted = await showModalBottomSheet<bool>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (_) => const SamsungPermissionNotice(),
    ).whenComplete(() => _prompting = false);
    if (accepted != true || !mounted) return;
    await _perform(() async {
      final status = await widget.repository.requestPermissions(history: false);
      if (mounted) {
        setState(() {
          _status = status;
          _message = status.exercise
              ? HealthStrings.connectionReady
              : HealthStrings.permissionHint;
        });
      }
    });
  }

  void _openRun(ImportedRun run) => Navigator.push<void>(
    context,
    MaterialPageRoute(builder: (_) => ImportedRunDetailScreen(run: run)),
  );

  void _openHealthConnect() => Navigator.push<void>(
    context,
    MaterialPageRoute(builder: (_) => const HealthConnectScreen()),
  );

  void _allRuns() => showModalBottomSheet<void>(
    context: context,
    isScrollControlled: true,
    showDragHandle: true,
    builder: (context) => SafeArea(
      child: SizedBox(
        height: MediaQuery.sizeOf(context).height * .7,
        child: Column(
          children: [
            Padding(
              padding: const EdgeInsets.all(16),
              child: Text(
                '가져온 러닝 ${_runs.length}건',
                style: const TextStyle(
                  fontSize: 22,
                  fontWeight: FontWeight.w700,
                ),
              ),
            ),
            Expanded(
              child: ListView.builder(
                itemCount: _runs.length,
                itemBuilder: (_, i) => _runTile(_runs[i]),
              ),
            ),
          ],
        ),
      ),
    ),
  );

  Widget _runTile(ImportedRun run) => ListTile(
    contentPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 5),
    leading: const CircleAvatar(
      backgroundColor: HomeColors.lavender,
      child: Icon(Icons.directions_run_rounded, color: HomeColors.primary),
    ),
    title: Text(run.displayTitle),
    subtitle: Text(run.dateLabel),
    trailing: const Icon(Icons.chevron_right_rounded),
    onTap: () => _openRun(run),
  );

  @override
  Widget build(BuildContext context) {
    final connected = _status?.available == true && _status?.exercise == true;
    final install = _status?.availability == 'installRequired';
    final partnerRequired = _status?.availability == 'partnerRequired';
    return Scaffold(
      appBar: AppBar(
        title: const Text(HealthStrings.title),
        backgroundColor: HomeColors.background,
        surfaceTintColor: Colors.transparent,
      ),
      bottomNavigationBar: SafeArea(
        top: false,
        child: Padding(
          padding: const EdgeInsets.fromLTRB(24, 12, 24, 16),
          child: FilledButton(
            key: const Key('samsung-import'),
            onPressed: _busy
                ? null
                : install
                ? () => _perform(widget.repository.openSamsungHealth)
                : connected
                ? _import
                : partnerRequired
                ? _openHealthConnect
                : _status?.available == true
                ? _connect
                : null,
            style: FilledButton.styleFrom(
              minimumSize: const Size.fromHeight(56),
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(16),
              ),
            ),
            child: Text(
              _busy
                  ? HealthStrings.busy
                  : install
                  ? HealthStrings.install
                  : connected
                  ? HealthStrings.importRuns
                  : partnerRequired
                  ? HealthStrings.useHealthConnect
                  : HealthStrings.title,
            ),
          ),
        ),
      ),
      body: SafeArea(
        bottom: false,
        child: Center(
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 600),
            child: ListView(
              padding: const EdgeInsets.fromLTRB(24, 24, 24, 28),
              children: [
                HealthImportIntroduction(connected: connected),
                if (partnerRequired)
                  HealthSection(
                    children: [
                      const Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Icon(
                            Icons.health_and_safety_outlined,
                            color: HomeColors.primary,
                          ),
                          SizedBox(width: 12),
                          Expanded(
                            child: Text(
                              HealthStrings.directAccessUnavailable,
                              style: TextStyle(height: 1.5),
                            ),
                          ),
                        ],
                      ),
                      const SizedBox(height: 16),
                      FilledButton.tonal(
                        onPressed: _openHealthConnect,
                        child: const Text(HealthStrings.useHealthConnect),
                      ),
                    ],
                  ),
                HealthSection(
                  children: [
                    Row(
                      children: [
                        Icon(
                          connected
                              ? Icons.link_rounded
                              : Icons.link_off_rounded,
                          color: connected
                              ? const Color(0xff19a878)
                              : HomeColors.secondary,
                        ),
                        const SizedBox(width: 10),
                        Expanded(
                          child: Text(
                            _statusText,
                            style: const TextStyle(
                              fontWeight: FontWeight.w600,
                              height: 1.5,
                            ),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 18),
                    DropdownButtonFormField<int>(
                      initialValue: _days,
                      decoration: const InputDecoration(
                        labelText: HealthStrings.period,
                        border: OutlineInputBorder(),
                      ),
                      items: [
                        for (final days in [0, 30, 90, 365])
                          DropdownMenuItem(
                            value: days,
                            child: Text(
                              days == 0 ? HealthStrings.allTime : '최근 $days일',
                            ),
                          ),
                      ],
                      onChanged: _busy
                          ? null
                          : (value) => setState(() => _days = value ?? 0),
                    ),
                    if (_status?.lastSync case final date?)
                      Padding(
                        padding: const EdgeInsets.only(top: 12),
                        child: Text(
                          '마지막 가져오기 ${date.toLocal().toString().substring(0, 16)}',
                          style: const TextStyle(
                            fontSize: 12,
                            color: HomeColors.secondary,
                          ),
                        ),
                      ),
                  ],
                ),
                if (_busy)
                  const Padding(
                    padding: EdgeInsets.only(top: 16),
                    child: LinearProgressIndicator(),
                  ),
                if (_message != null)
                  Padding(
                    padding: const EdgeInsets.symmetric(vertical: 16),
                    child: Semantics(
                      liveRegion: true,
                      child: Text(
                        _message!,
                        style: const TextStyle(height: 1.5),
                      ),
                    ),
                  ),
                const SizedBox(height: 24),
                Row(
                  children: [
                    Expanded(
                      child: Text(
                        '가져온 러닝 ${_runs.length}건',
                        style: const TextStyle(
                          fontSize: 20,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                    ),
                    if (_runs.length > 3)
                      TextButton(
                        onPressed: _allRuns,
                        child: const Text(HealthStrings.viewAll),
                      ),
                  ],
                ),
                const SizedBox(height: 12),
                if (_runs.isEmpty)
                  HealthSection(
                    children: [
                      const Icon(
                        Icons.directions_run_rounded,
                        color: HomeColors.secondary,
                        size: 32,
                      ),
                      const SizedBox(height: 12),
                      const Text(
                        HealthStrings.empty,
                        textAlign: TextAlign.center,
                        style: TextStyle(fontWeight: FontWeight.w600),
                      ),
                      const SizedBox(height: 8),
                      const Text(
                        HealthStrings.emptyHint,
                        textAlign: TextAlign.center,
                        style: TextStyle(color: HomeColors.secondary),
                      ),
                    ],
                  )
                else
                  Material(
                    color: Colors.white,
                    borderRadius: BorderRadius.circular(24),
                    child: Column(
                      children: [
                        for (final run in _runs.take(3)) _runTile(run),
                      ],
                    ),
                  ),
                const SizedBox(height: 20),
                ExpansionTile(
                  tilePadding: EdgeInsets.zero,
                  title: const Text(
                    HealthStrings.manage,
                    style: TextStyle(fontSize: 16, fontWeight: FontWeight.w600),
                  ),
                  children: [
                    ListTile(
                      title: const Text(HealthStrings.openApp),
                      trailing: const Icon(Icons.open_in_new_rounded),
                      onTap: _busy
                          ? null
                          : () => _perform(widget.repository.openSamsungHealth),
                    ),
                    ListTile(
                      title: Text(
                        partnerRequired
                            ? HealthStrings.healthConnectPermissions
                            : HealthStrings.permissions,
                      ),
                      subtitle: Text(
                        partnerRequired
                            ? HealthStrings.healthConnectPermissionsHint
                            : HealthStrings.permissionsHint,
                      ),
                      onTap: _busy
                          ? null
                          : partnerRequired
                          ? _openHealthConnect
                          : _status?.available == true
                          ? _connect
                          : null,
                    ),
                    const Padding(
                      padding: EdgeInsets.symmetric(horizontal: 16),
                      child: Text(
                        HealthStrings.revokeHint,
                        style: TextStyle(
                          fontSize: 12,
                          height: 1.5,
                          color: HomeColors.secondary,
                        ),
                      ),
                    ),
                    ListTile(
                      title: const Text(HealthStrings.refresh),
                      onTap: _busy ? null : () => _perform(_load),
                    ),
                    ListTile(
                      title: const Text(HealthStrings.rationale),
                      onTap: _busy
                          ? null
                          : () => _perform(widget.repository.showRationale),
                    ),
                    if (_runs.isNotEmpty)
                      ListTile(
                        title: const Text(HealthStrings.clear),
                        subtitle: const Text(HealthStrings.clearHint),
                        onTap: _busy ? null : _clear,
                      ),
                    ListTile(
                      title: const Text(HealthStrings.healthConnect),
                      subtitle: const Text(HealthStrings.duplicateHint),
                      onTap: _busy ? null : _openHealthConnect,
                    ),
                  ],
                ),
                const SizedBox(height: 16),
                const Text(
                  HealthStrings.storageHint,
                  style: TextStyle(
                    fontSize: 12,
                    height: 1.7,
                    color: HomeColors.secondary,
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
