import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../models/imported_run.dart';
import '../services/health_import_repository.dart';
import '../theme/home_theme.dart';
import '../widgets/running/run_components.dart';
import 'running/imported_run_detail_screen.dart';

class HealthConnectScreen extends StatefulWidget {
  const HealthConnectScreen({
    super.key,
    this.repository = const NativeHealthImportRepository(),
  });
  final HealthImportRepository repository;
  @override
  State<HealthConnectScreen> createState() => _HealthConnectScreenState();
}

class _HealthConnectScreenState extends State<HealthConnectScreen>
    with WidgetsBindingObserver {
  HealthConnectionStatus? _status;
  List<ImportedRun> _runs = [];
  bool _busy = false;
  String? _message;
  int _days = 30;
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _refresh();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed && !_busy) _refresh();
  }

  Future<void> _load() async {
    final status = await widget.repository.status();
    final runs = await widget.repository.listRuns();
    if (mounted) {
      setState(() {
        _status = status;
        _runs = runs;
        if (!status.historySupported) _days = 30;
      });
    }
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
              ? '운동 읽기 권한과 선택한 기간의 권한을 확인해 주세요. 기존 기록은 유지돼요.'
              : '처리하지 못했어요. Health Connect 연결과 권한을 확인하고 다시 시도해 주세요.',
        );
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _refresh() => _perform(_load);
  Future<void> _connect() => _perform(() async {
    final status = await widget.repository.requestPermissions(
      history: _days > 30,
    );
    if (mounted) {
      setState(() {
        _status = status;
        _message = !status.exercise
            ? '러닝 기록을 가져오려면 운동 읽기를 허용해 주세요.'
            : _days > 30 && !status.history
            ? '선택한 기간을 가져오려면 이전 기록 읽기도 허용해 주세요. 최근 30일은 가져올 수 있어요.'
            : '연결했어요. 선택한 기간의 기록을 가져올 수 있어요.';
      });
    }
  });
  Future<void> _import() => _perform(() async {
    final result = await widget.repository.importRuns(_days);
    await _load();
    if (mounted) {
      setState(
        () => _message = result.read == 0
            ? '선택한 기간에 공유된 러닝 기록이 없어요. Samsung Health의 Health Connect 공유 설정을 확인해 주세요.'
            : '${result.read}건 확인 · ${result.added}건 추가 · ${result.updated}건 갱신${result.removed > 0 ? ' · 원본에서 삭제된 ${result.removed}건 반영' : ''}',
      );
    }
  });
  Future<void> _clear() async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('가져온 기록을 삭제할까요?'),
        content: const Text('PaceOn에 저장한 복사본만 삭제해요. Samsung Health의 원본은 유지돼요.'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('취소'),
          ),
          TextButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('삭제'),
          ),
        ],
      ),
    );
    if (confirmed == true && mounted) {
      await _perform(() async {
        await widget.repository.clear();
        await _load();
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final status = _status;
    final canImport =
        status?.available == true &&
        status!.exercise &&
        (_days == 30 || status.history);
    return Scaffold(
      appBar: AppBar(title: const Text('Samsung Health에 연결')),
      body: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          const Text(
            '이전 러닝을 가져오세요',
            style: TextStyle(fontSize: 24, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 12),
          const Text(
            'Samsung Health가 Health Connect에 공유한 러닝의 날짜·시간·거리·평균 심박을 가져와요. 가져온 기록은 이 기기에 보관해요.',
            style: TextStyle(height: 1.6),
          ),
          const SizedBox(height: 16),
          RunCard(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  status == null
                      ? '연결 확인 중'
                      : !status.available
                      ? status.availability == 'installRequired'
                            ? 'Health Connect 설치 또는 업데이트가 필요해요'
                            : '이 기기에서는 Health Connect를 사용할 수 없어요'
                      : status.exercise
                      ? '운동 읽기 연결됨'
                      : '권한 연결이 필요해요',
                  style: const TextStyle(fontWeight: FontWeight.w700),
                ),
                if (status?.available == true) ...[
                  const SizedBox(height: 8),
                  Text(
                    '거리: ${status!.distance ? '허용' : '미허용'} · 심박: ${status.heartRate ? '허용' : '미허용'}',
                  ),
                  const SizedBox(height: 8),
                  Text(
                    '이전 기록 읽기: ${status.history
                        ? '허용'
                        : status.historySupported
                        ? '추가 권한 필요'
                        : '최근 30일만 지원'}',
                  ),
                ],
                const SizedBox(height: 8),
                Text(
                  status?.lastSync == null
                      ? '아직 가져온 적이 없어요'
                      : '마지막 가져오기: ${status!.lastSync!.toLocal().toString().substring(0, 16)}',
                ),
              ],
            ),
          ),
          const SizedBox(height: 16),
          const Text(
            'Samsung Health > 설정 > Health Connect에서 운동·거리·심박 공유를 먼저 허용해 주세요. 이전 기록 전체가 공유되지 않을 수 있어요.',
            style: TextStyle(height: 1.6, color: HomeColors.secondary),
          ),
          if (status?.availability != 'unavailable') ...[
            TextButton(
              onPressed: _busy
                  ? null
                  : () => _perform(widget.repository.openSamsungHealth),
              child: const Text('Samsung Health 열기'),
            ),
            TextButton(
              onPressed: _busy
                  ? null
                  : () => _perform(widget.repository.openSettings),
              child: Text(
                status?.availability == 'installRequired'
                    ? 'Health Connect 설치 / 업데이트'
                    : 'Health Connect 권한 관리',
              ),
            ),
          ],
          const SizedBox(height: 8),
          DropdownButtonFormField<int>(
            key: ValueKey('health-period-${status?.historySupported}'),
            initialValue: _days,
            decoration: const InputDecoration(labelText: '가져올 기간'),
            items: [
              for (final days in [30, 90, 365])
                DropdownMenuItem(
                  value: days,
                  enabled: days == 30 || status?.historySupported == true,
                  child: Text(
                    '최근 $days일${days > 30 && status?.historySupported != true ? ' (기기 미지원)' : ''}',
                  ),
                ),
            ],
            onChanged: _busy
                ? null
                : (days) => setState(() => _days = days ?? 30),
          ),
          const SizedBox(height: 12),
          OutlinedButton(
            onPressed: _busy || status?.available != true ? null : _connect,
            child: const Text('연결 / 읽기 권한 허용'),
          ),
          FilledButton(
            key: const Key('health-import'),
            onPressed: _busy || !canImport ? null : _import,
            child: Text(_busy ? '처리 중…' : '러닝 기록 가져오기'),
          ),
          if (_busy) const LinearProgressIndicator(),
          if (_message != null)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 12),
              child: Semantics(liveRegion: true, child: Text(_message!)),
            ),
          TextButton(
            onPressed: _busy ? null : _refresh,
            child: const Text('연결 상태 새로고침'),
          ),
          if (status?.available == true)
            TextButton(
              onPressed: _busy
                  ? null
                  : () => _perform(() async {
                      await widget.repository.disconnect();
                      await _load();
                    }),
              child: const Text('연결 해제'),
            ),
          if (status?.available == true)
            TextButton(
              onPressed: _busy
                  ? null
                  : () => _perform(widget.repository.showRationale),
              child: const Text('데이터 사용 및 보관 안내'),
            ),
          const Divider(height: 32),
          Text(
            '가져온 러닝 ${_runs.length}건',
            style: const TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
          ),
          for (final run in _runs)
            ListTile(
              contentPadding: EdgeInsets.zero,
              title: Text(run.displayTitle),
              subtitle: Text(run.dateLabel),
              trailing: const Icon(Icons.chevron_right),
              onTap: () => Navigator.push<void>(
                context,
                MaterialPageRoute(
                  builder: (_) => ImportedRunDetailScreen(run: run),
                ),
              ),
            ),
          if (_runs.isNotEmpty)
            TextButton(
              onPressed: _busy ? null : _clear,
              child: const Text('가져온 기록 삭제'),
            ),
        ],
      ),
    );
  }
}
