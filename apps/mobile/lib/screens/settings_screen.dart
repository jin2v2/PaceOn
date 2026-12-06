import 'package:flutter/material.dart';

import '../controllers/running_controller.dart';
import '../theme/home_theme.dart';
import 'sensor_consent_dialog.dart';
import 'samsung_health_screen.dart';
import 'profile_screen.dart';
import 'privacy_policy_screen.dart';
import 'running_basis_screen.dart';
import '../l10n/basis_strings.dart';
import '../services/onboarding_repository.dart';
import '../services/auth_session.dart';

String _audioLabel(int meters) =>
    meters == 0 ? '꺼짐' : '켜짐 · ${meters ~/ 1000}km';

class SettingsScreen extends StatelessWidget {
  const SettingsScreen({
    super.key,
    required this.controller,
    this.onboardingRepository,
    this.authSession,
  });
  final RunningController controller;
  final OnboardingRepository? onboardingRepository;
  final AuthSessionController? authSession;

  void _open(BuildContext context, Widget page) =>
      Navigator.of(context).push<void>(MaterialPageRoute(builder: (_) => page));

  void _pending(BuildContext context, String title, String description) =>
      _open(
        context,
        _SettingsPage(
          title: title,
          children: [_panel(title: '준비 중이에요', description: description)],
        ),
      );

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: controller,
    builder: (context, _) => _SettingsPage(
      title: '설정',
      children: [
        const _Section('러닝 설정'),
        _SettingRow(
          title: '음성 안내',
          value: _audioLabel(controller.audioIntervalMeters),
          onTap: () =>
              _open(context, AudioSettingsScreen(controller: controller)),
        ),
        _SettingRow(
          title: '배터리 모드',
          value: '준비 중',
          onTap: () =>
              _pending(context, '배터리 모드', '러닝 중 배터리 사용량을 조절하는 기능을 준비하고 있어요.'),
        ),
        Material(
          color: Colors.white,
          borderRadius: BorderRadius.circular(16),
          child: const SwitchListTile(
            title: Text('자동 일시정지'),
            subtitle: Text('준비 중 · 현재 꺼짐'),
            value: false,
            onChanged: null,
          ),
        ),
        _SettingRow(
          title: '워치 연결 확인',
          value: controller.checking
              ? '확인 중'
              : controller.connected
              ? controller.connectedWatch?.displayLabel ?? '연결됨'
              : '연결 안 됨',
          onTap: () => _open(context, _WatchSettings(controller: controller)),
        ),
        _SettingRow(
          title: 'Samsung Health에 연결',
          value: '기록 가져오기',
          onTap: () => _open(context, const SamsungHealthScreen()),
        ),
        const _Section('내 계정'),
        if (onboardingRepository != null)
          _SettingRow(
            title: '내 정보',
            value: '필수 프로필 4개',
            onTap: () => _open(
              context,
              ProfileScreen(repository: onboardingRepository!),
            ),
          ),
        if (onboardingRepository != null)
          _SettingRow(
            title: '닉네임 변경',
            value: '내 정보에서 수정',
            onTap: () => _open(
              context,
              ProfileScreen(repository: onboardingRepository!),
            ),
          ),
        _SettingRow(
          title: '계정 및 데이터 관리',
          onTap: () => _open(
            context,
            _AccountSettings(controller: controller, authSession: authSession),
          ),
        ),
        _SettingRow(
          title: '권한 상태',
          onTap: () => _open(context, _ConsentSettings(controller: controller)),
        ),
        const _Section('앱 안내'),
        _SettingRow(
          title: BasisStrings.title,
          onTap: () => _open(context, const RunningBasisScreen()),
        ),
        _SettingRow(
          title: '개인정보 처리방침',
          value: '2026.09.16 시행',
          onTap: () => _open(context, const PrivacyPolicyScreen()),
        ),
        const Padding(
          padding: EdgeInsets.symmetric(vertical: 12),
          child: Text(
            'Pace On',
            style: TextStyle(fontSize: 12, color: HomeColors.secondary),
          ),
        ),
      ],
    ),
  );
}

class _SettingsPage extends StatelessWidget {
  const _SettingsPage({
    required this.title,
    required this.children,
    this.footer,
  });
  final String title;
  final List<Widget> children;
  final Widget? footer;

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(
      backgroundColor: HomeColors.background,
      surfaceTintColor: Colors.transparent,
      toolbarHeight: 64,
      titleSpacing: 0,
      leading: IconButton(
        tooltip: '뒤로',
        onPressed: () => Navigator.of(context).maybePop(),
        icon: const Text(
          '‹',
          style: TextStyle(fontSize: 28, color: HomeColors.ink),
        ),
      ),
      title: Text(
        title,
        style: const TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
      ),
    ),
    body: SafeArea(
      top: false,
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 600),
          child: Column(
            children: [
              Expanded(
                child: ListView.separated(
                  padding: const EdgeInsets.all(16),
                  itemCount: children.length,
                  separatorBuilder: (_, _) => const SizedBox(height: 12),
                  itemBuilder: (_, index) => children[index],
                ),
              ),
              if (footer != null)
                Padding(padding: const EdgeInsets.all(16), child: footer),
            ],
          ),
        ),
      ),
    ),
  );
}

class _Section extends StatelessWidget {
  const _Section(this.title);
  final String title;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(top: 8, bottom: 4),
    child: Text(
      title,
      style: const TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
    ),
  );
}

class _SettingRow extends StatelessWidget {
  const _SettingRow({required this.title, this.value, this.onTap});
  final String title;
  final String? value;
  final VoidCallback? onTap;
  @override
  Widget build(BuildContext context) => Material(
    color: Colors.white,
    shape: RoundedRectangleBorder(
      borderRadius: BorderRadius.circular(12),
      side: const BorderSide(color: HomeColors.lavender),
    ),
    clipBehavior: Clip.antiAlias,
    child: InkWell(
      onTap: onTap,
      child: ConstrainedBox(
        constraints: const BoxConstraints(minHeight: 64),
        child: Padding(
          padding: const EdgeInsets.all(16),
          child: Row(
            children: [
              Expanded(
                child: Text(
                  title,
                  style: const TextStyle(
                    fontSize: 16,
                    fontWeight: FontWeight.w600,
                  ),
                ),
              ),
              if (value != null) ...[
                const SizedBox(width: 12),
                ConstrainedBox(
                  constraints: BoxConstraints(
                    maxWidth:
                        MediaQuery.sizeOf(context).width.clamp(0, 600) * .28,
                  ),
                  child: Text(
                    value!,
                    textAlign: TextAlign.end,
                    style: const TextStyle(
                      fontSize: 14,
                      color: HomeColors.secondary,
                    ),
                  ),
                ),
              ],
              if (onTap != null)
                const Padding(
                  padding: EdgeInsets.only(left: 8),
                  child: Text(
                    '›',
                    style: TextStyle(fontSize: 22, color: HomeColors.secondary),
                  ),
                ),
            ],
          ),
        ),
      ),
    ),
  );
}

Widget _panel({
  required String title,
  required String description,
  bool highlighted = false,
}) => Container(
  padding: const EdgeInsets.all(16),
  decoration: BoxDecoration(
    color: highlighted ? HomeColors.lavender : Colors.white,
    borderRadius: BorderRadius.circular(20),
  ),
  child: Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Text(
        title,
        style: const TextStyle(fontSize: 18, fontWeight: FontWeight.w600),
      ),
      const SizedBox(height: 8),
      Text(
        description,
        style: const TextStyle(
          fontSize: 14,
          height: 1.5,
          color: HomeColors.secondary,
        ),
      ),
    ],
  ),
);

class AudioSettingsScreen extends StatefulWidget {
  const AudioSettingsScreen({super.key, required this.controller});
  final RunningController controller;
  @override
  State<AudioSettingsScreen> createState() => _AudioSettingsScreenState();
}

class _AudioSettingsScreenState extends State<AudioSettingsScreen> {
  static const _distances = [1000, 2000, 3000, 5000];
  late int _meters = widget.controller.audioIntervalMeters == 0
      ? 1000
      : widget.controller.audioIntervalMeters;
  late bool _enabled = widget.controller.audioIntervalMeters != 0;
  bool _saving = false;
  String? _error;

  Future<void> _save() async {
    setState(() {
      _saving = true;
      _error = null;
    });
    final saved = await widget.controller.setAudioInterval(
      _enabled ? _meters : 0,
    );
    if (!mounted) return;
    if (saved) {
      Navigator.of(context).pop();
      return;
    }
    setState(() {
      _saving = false;
      _error = '저장하지 못했어요. 러닝을 마친 뒤 다시 시도해 주세요.';
    });
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: widget.controller,
    builder: (context, _) {
      final locked =
          _saving || widget.controller.active || widget.controller.ended;
      return _SettingsPage(
        title: '음성 안내',
        footer: SizedBox(
          width: double.infinity,
          child: FilledButton(
            onPressed: locked ? null : _save,
            style: FilledButton.styleFrom(
              minimumSize: const Size.fromHeight(56),
            ),
            child: Text(_saving ? '저장 중…' : '저장'),
          ),
        ),
        children: [
          const Text(
            '달린 거리와 구간 전환을 알려줘요',
            style: TextStyle(
              fontSize: 24,
              height: 1.4,
              fontWeight: FontWeight.w700,
            ),
          ),
          Material(
            color: Colors.white,
            borderRadius: BorderRadius.circular(16),
            child: SwitchListTile(
              title: const Text('거리 음성 안내'),
              value: _enabled,
              onChanged: locked
                  ? null
                  : (value) => setState(() => _enabled = value),
            ),
          ),
          const _Section('안내 간격'),
          Container(
            padding: const EdgeInsets.all(16),
            decoration: BoxDecoration(
              color: Colors.white,
              borderRadius: BorderRadius.circular(20),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  _enabled ? '${_meters ~/ 1000}km마다 안내' : '거리 안내 꺼짐',
                  style: const TextStyle(
                    fontSize: 18,
                    fontWeight: FontWeight.w700,
                  ),
                ),
                Slider(
                  key: const ValueKey('settings-audio-interval-slider'),
                  value: _distances.indexOf(_meters).toDouble(),
                  min: 0,
                  max: 3,
                  divisions: 3,
                  label: '${_meters ~/ 1000}km',
                  semanticFormatterCallback: (value) =>
                      '${_distances[value.round()] ~/ 1000}km마다 안내',
                  onChanged: locked || !_enabled
                      ? null
                      : (value) =>
                            setState(() => _meters = _distances[value.round()]),
                ),
                Row(
                  children: [
                    for (final meters in _distances)
                      Expanded(
                        child: Text(
                          '${meters ~/ 1000}km',
                          textAlign: TextAlign.center,
                          style: const TextStyle(
                            fontSize: 12,
                            color: HomeColors.secondary,
                          ),
                        ),
                      ),
                  ],
                ),
              ],
            ),
          ),
          _panel(
            title: '이렇게 안내해요',
            description: _enabled
                ? '${_meters ~/ 1000}km마다 달린 거리를 음성으로 알려줘요.'
                : '거리 음성 안내를 끈 상태예요.',
            highlighted: true,
          ),
          _panel(
            title: '다음 러닝부터 적용돼요',
            description: '저장한 간격은 다음 러닝에 적용돼요. 시작·일시정지·재개·종료 안내는 별도로 제공돼요.',
          ),
          if (locked && !_saving)
            const Text('진행 중인 러닝과 결과 확인을 마친 뒤 설정을 변경할 수 있어요.'),
          if (_error != null)
            Semantics(
              liveRegion: true,
              child: Text(
                _error!,
                style: TextStyle(color: Theme.of(context).colorScheme.error),
              ),
            ),
          const Text(
            '기기에 저장된 음성으로 오프라인에서도 안내합니다.',
            style: TextStyle(fontSize: 12, color: HomeColors.secondary),
          ),
        ],
      );
    },
  );
}

class _WatchSettings extends StatelessWidget {
  const _WatchSettings({required this.controller});
  final RunningController controller;
  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: controller,
    builder: (context, _) {
      final watch = controller.connectedWatch;
      return _SettingsPage(
        title: '워치 연결 확인',
        children: [
          _panel(
            title: controller.checking
                ? '연결을 확인하고 있어요'
                : controller.connected
                ? watch?.displayLabel ?? '워치가 연결되어 있어요'
                : '연결된 워치가 없어요',
            description: watch == null
                ? '휴대폰의 웨어러블 관리 앱에서 연결을 완료한 뒤 다시 확인해 주세요. PaceOn은 연결 여부만 확인합니다.'
                : watch.id.trim().isEmpty
                ? '휴대폰에 연결된 워치입니다.'
                : '기기 ID: ${watch.id}',
            highlighted: true,
          ),
          FilledButton(
            onPressed: controller.checking ? null : controller.checkWatch,
            child: const Text('연결 다시 확인'),
          ),
        ],
      );
    },
  );
}

class _ConsentSettings extends StatelessWidget {
  const _ConsentSettings({required this.controller});
  final RunningController controller;
  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: controller,
    builder: (context, _) => _SettingsPage(
      title: '권한 및 동의',
      children: [
        _SettingRow(
          title: '센서 데이터 동의',
          value: controller.consent ? '동의함' : '동의 필요',
          onTap: () => SensorConsentDialog.show(context, controller),
        ),
        _panel(
          title: '기기 권한은 따로 관리해요',
          description: '센서 데이터 동의와 기기의 위치·신체 활동 권한은 별개예요. 위치와 운동 측정 권한은 워치의 설정에서 확인해 주세요.',
        ),
      ],
    ),
  );
}

class _AccountSettings extends StatelessWidget {
  const _AccountSettings({required this.controller, this.authSession});
  final RunningController controller;
  final AuthSessionController? authSession;

  Future<void> _logout(BuildContext context) async {
    if (await authSession!.logout() && context.mounted) {
      Navigator.of(context).popUntil((route) => route.isFirst);
    }
  }

  Future<void> _withdraw(BuildContext context) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        title: const Text('회원 탈퇴'),
        content: const Text('계정과 서버에 저장된 데이터를 삭제하시겠어요? 이 작업은 되돌릴 수 없습니다.'),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(dialogContext).pop(false),
            child: const Text('취소'),
          ),
          FilledButton(
            onPressed: () => Navigator.of(dialogContext).pop(true),
            child: const Text('탈퇴하기'),
          ),
        ],
      ),
    );
    if (confirmed != true || !context.mounted) return;
    if (await authSession!.withdraw() && context.mounted) {
      Navigator.of(context).popUntil((route) => route.isFirst);
    }
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: authSession ?? controller,
    builder: (context, _) => _SettingsPage(
      title: '계정 및 데이터',
      children: [
        const _Section('내 계정'),
        _SettingRow(
          title: 'Google 계정',
          value: authSession == null ? '계정 연결 준비 중' : '연결됨',
        ),
        _SettingRow(
          title: '동의 내역 확인',
          onTap: () => Navigator.of(context).push<void>(
            MaterialPageRoute(
              builder: (_) => _ConsentSettings(controller: controller),
            ),
          ),
        ),
        const _SettingRow(title: '위치정보 이용 내역', value: '준비 중'),
        _SettingRow(
          title: '로그아웃',
          value: authSession == null ? '계정 연결 준비 중' : null,
          onTap: authSession == null || authSession!.busy
              ? null
              : () => _logout(context),
        ),
        const _Section('데이터 관리'),
        _SettingRow(
          title: '회원 탈퇴',
          value: authSession == null ? '계정 연결 준비 중' : null,
          onTap: authSession == null || authSession!.busy
              ? null
              : () => _withdraw(context),
        ),
        if (authSession?.error case final error?)
          Text(
            error,
            style: TextStyle(color: Theme.of(context).colorScheme.error),
          ),
        const Text(
          '기기에 저장된 러닝 기록은 계정 작업 후에도 남을 수 있습니다. 프로필과 센서 데이터 동의는 계정에서 관리합니다.',
          style: TextStyle(fontSize: 12, color: HomeColors.secondary),
        ),
      ],
    ),
  );
}
