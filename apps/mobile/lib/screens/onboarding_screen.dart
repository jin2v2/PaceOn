import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_svg/flutter_svg.dart';

import '../controllers/running_controller.dart';
import '../l10n/profile_strings.dart';
import '../models/profile_field.dart';
import '../services/onboarding_repository.dart';
import '../services/paceon_api_client.dart';
import '../theme/home_theme.dart';
import '../widgets/onboarding_design.dart';
import 'samsung_health_screen.dart';
import 'sensor_consent_dialog.dart';
import 'privacy_policy_screen.dart';
import 'profile_consent_dialog.dart';

class OnboardingScreen extends StatefulWidget {
  const OnboardingScreen({
    super.key,
    required this.initial,
    required this.repository,
    required this.running,
    required this.onDone,
    this.onExit,
  });

  final OnboardingData initial;
  final OnboardingRepository repository;
  final RunningController running;
  final ValueChanged<OnboardingData> onDone;
  final Future<bool> Function()? onExit;

  @override
  State<OnboardingScreen> createState() => _OnboardingScreenState();
}

class _OnboardingScreenState extends State<OnboardingScreen> {
  late OnboardingData _data =
      !widget.initial.setupComplete &&
          widget.initial.step > 1 &&
          !widget.initial.hasCurrentProfileConsent
      ? widget.initial.copyWith(step: 1)
      : widget.initial;
  final _input = TextEditingController();
  bool _busy = false;
  bool _profileConsentOpen = false;
  bool _nicknameValid = false;
  String? _verifiedNickname;
  String? _error;

  @override
  void initState() {
    super.initState();
    _restoreInput();
  }

  @override
  void dispose() {
    _input.dispose();
    super.dispose();
  }

  void _restoreInput() {
    _input.text = switch (_data.step) {
      2 => _data.nickname ?? '',
      3 => _data.birthYear?.toString() ?? '',
      4 => _data.heightCm?.toString() ?? '',
      5 => _data.weightKg?.toString() ?? '',
      _ => '',
    };
    _nicknameValid = false;
    _verifiedNickname = null;
  }

  Future<void> _save(OnboardingData next, {bool exit = false}) async {
    if (_busy) return;
    FocusScope.of(context).unfocus();
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      await widget.repository.save(next);
      if (!mounted) return;
      setState(() {
        _data = next;
        _restoreInput();
      });
      if (exit) widget.onDone(next);
    } catch (error) {
      debugPrint(
        error is PaceOnApiException
            ? 'Onboarding save failed: HTTP ${error.statusCode} ${error.code}'
            : 'Onboarding save failed: ${error.runtimeType}',
      );
      if (mounted) {
        setState(() {
          _error = switch (error) {
            ProfileConsentRequiredException() => ProfileStrings.consentRequired,
            PaceOnApiException(statusCode: 404 || 503) =>
              '서버의 프로필 저장 기능을 사용할 수 없어요. 서버 배포 상태를 확인해주세요.',
            PaceOnApiException(statusCode: 409) =>
              '이미 사용 중인 닉네임이에요. 닉네임을 바꿔주세요.',
            _ => '설정을 저장하지 못했어요. 다시 시도해주세요.',
          };
        });
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _next() async {
    if (_busy || _profileConsentOpen) return;
    if (_data.step >= 1 && !_data.hasCurrentProfileConsent) {
      await _profileConsent(continueToProfile: true);
      return;
    }
    var next = _data;
    if (_data.step == 2) {
      final nickname = NicknameField.parse(_input.text);
      if (nickname == null) {
        setState(() {
          _nicknameValid = false;
          _verifiedNickname = null;
          _error = NicknameField.error;
        });
        return;
      }
      if (!_nicknameValid || _verifiedNickname != nickname) {
        setState(() {
          _nicknameValid = false;
          _verifiedNickname = null;
          _error = '입력 확인을 눌러 닉네임 중복 여부를 확인해주세요.';
        });
        return;
      }
      next = next.copyWith(nickname: nickname);
    } else if (_data.step >= 3 && _data.step <= 5) {
      final field = ProfileField.values[_data.step - 3];
      final value = field.parse(_input.text);
      if (value == null) {
        setState(() => _error = field.error);
        return;
      }
      next = field.update(next, value);
    }
    if (_data.step == 7) {
      if (!next.profileComplete) {
        await _save(next.copyWith(step: 2));
        if (mounted) setState(() => _error = '필수 프로필을 모두 입력해주세요.');
        return;
      }
      await _save(next.copyWith(setupComplete: true), exit: true);
    } else {
      await _save(next.copyWith(step: _data.step + 1));
    }
  }

  Future<void> _back() async {
    if (_busy || _profileConsentOpen) return;
    if (_data.step > 0) {
      await _save(_data.copyWith(step: _data.step - 1));
      return;
    }
    final onExit = widget.onExit;
    if (onExit == null) return;
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      final exited = await onExit();
      if (!exited && mounted) {
        setState(() => _error = '로그아웃하지 못했어요. 다시 시도해 주세요.');
      }
    } catch (_) {
      if (mounted) {
        setState(() => _error = '로그아웃하지 못했어요. 다시 시도해 주세요.');
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _validateNickname() async {
    final nickname = NicknameField.parse(_input.text);
    if (nickname == null) {
      setState(() {
        _nicknameValid = false;
        _verifiedNickname = null;
        _error = NicknameField.error;
      });
      return;
    }
    await _checkNicknameAvailability(nickname);
  }

  Future<bool> _checkNicknameAvailability(String nickname) async {
    final repository = widget.repository;
    if (repository is! NicknameAvailabilityRepository) {
      if (mounted) {
        setState(() {
          _nicknameValid = true;
          _verifiedNickname = nickname;
          _error = null;
        });
      }
      return true;
    }
    final availabilityRepository = repository as NicknameAvailabilityRepository;
    setState(() {
      _busy = true;
      _nicknameValid = false;
      _verifiedNickname = null;
      _error = null;
    });
    try {
      final available = await availabilityRepository.nicknameAvailable(
        nickname,
      );
      if (mounted) {
        setState(() {
          _nicknameValid = available;
          _verifiedNickname = available ? nickname : null;
          _error = available ? null : '이미 사용 중인 닉네임이에요.';
        });
      }
      return available;
    } catch (error) {
      if (mounted) {
        setState(() {
          _nicknameValid = false;
          _verifiedNickname = null;
          _error =
              error is PaceOnApiException &&
                  (error.statusCode == 404 || error.statusCode == 503)
              ? '닉네임 확인 기능을 사용할 수 없어요. 서버 배포 상태를 확인해주세요.'
              : '닉네임 중복 여부를 확인하지 못했어요. 다시 시도해주세요.';
        });
      }
      return false;
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _consent() async {
    if (_busy) return;
    setState(() => _busy = true);
    try {
      await widget.running.initialize();
      if (mounted) await SensorConsentDialog.show(context, widget.running);
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _profileConsent({bool continueToProfile = false}) async {
    if (_busy || _profileConsentOpen) return;
    _profileConsentOpen = true;
    try {
      final accepted = await ProfileConsentDialog.show(context, _data);
      if (!mounted) return;
      if (accepted != null) {
        await _save(
          accepted.copyWith(step: continueToProfile ? 2 : _data.step),
        );
      }
    } finally {
      _profileConsentOpen = false;
    }
  }

  Future<void> _checkWatch() async {
    if (_busy) return;
    await widget.running.checkWatch();
    if (mounted) setState(() {});
  }

  void _openSamsungHealth() => Navigator.of(
    context,
  ).push<void>(MaterialPageRoute(builder: (_) => const SamsungHealthScreen()));

  @override
  Widget build(BuildContext context) {
    final step = _data.step;
    return _OnboardingShell(
      step: step,
      busy: _busy,
      error: _error,
      onBack: step == 0 && widget.onExit == null ? null : _back,
      primaryLabel: step == 0
          ? '처음 시작하기'
          : step == 7
          ? '설정 마치기'
          : '다음',
      onPrimary: _next,
      secondaryLabel: null,
      onSecondary: null,
      body: switch (step) {
        0 => _IntroStep(topPadding: widget.onExit == null ? 124 : 48),
        1 => _PermissionStep(
          running: widget.running,
          busy: _busy,
          onConsent: _consent,
          profileConsented: _data.hasCurrentProfileConsent,
          onProfileConsent: _profileConsent,
        ),
        2 => _nicknameStep(),
        >= 3 && <= 5 => _profileInputStep(step),
        6 => _confirmStep(),
        _ => _WatchStep(
          running: widget.running,
          busy: _busy,
          onCheckWatch: _checkWatch,
          onSamsungHealth: _openSamsungHealth,
        ),
      },
    );
  }

  Widget _nicknameStep() => Padding(
    padding: const EdgeInsets.fromLTRB(18, 87, 18, 18),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Image.asset(
          'assets/pets/nickname_rabbit.png',
          width: 170,
          height: 175,
          fit: BoxFit.contain,
          semanticLabel: '인사하는 러닝메이트 모모',
        ),
        const SizedBox(height: 18),
        const Text(
          '닉네임을 설정해주세요',
          textAlign: TextAlign.center,
          style: TextStyle(
            color: Color(0xFF6250D8),
            fontSize: 24,
            height: 32 / 24,
            fontWeight: FontWeight.w700,
          ),
        ),
        const SizedBox(height: 6),
        const Text(
          '러닝메이트 Pace On에서 사용할 이름이에요.',
          textAlign: TextAlign.center,
          style: TextStyle(
            color: Color(0xFF5E6275),
            fontSize: 14,
            height: 20 / 14,
          ),
        ),
        const SizedBox(height: 26),
        Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Expanded(
              child: TextField(
                key: const ValueKey('profile-2'),
                controller: _input,
                enabled: !_busy,
                inputFormatters: [LengthLimitingTextInputFormatter(8)],
                textInputAction: TextInputAction.done,
                onChanged: (_) => setState(() {
                  _nicknameValid = false;
                  _verifiedNickname = null;
                  _error = null;
                }),
                onSubmitted: (_) => _validateNickname(),
                style: const TextStyle(
                  fontSize: 14,
                  fontWeight: FontWeight.w600,
                ),
                decoration: InputDecoration(
                  hintText: '닉네임 입력',
                  hintStyle: const TextStyle(
                    color: OnboardingColors.placeholder,
                    fontSize: 13,
                    fontWeight: FontWeight.w400,
                  ),
                  filled: true,
                  fillColor: Colors.white,
                  contentPadding: const EdgeInsets.symmetric(horizontal: 16),
                  suffixIcon: _input.text.isEmpty
                      ? null
                      : IconButton(
                          tooltip: '입력 지우기',
                          onPressed: _busy
                              ? null
                              : () => setState(() {
                                  _input.clear();
                                  _nicknameValid = false;
                                  _verifiedNickname = null;
                                  _error = null;
                                }),
                          icon: const Icon(Icons.cancel, size: 18),
                        ),
                  enabledBorder: OutlineInputBorder(
                    borderRadius: BorderRadius.circular(14),
                    borderSide: const BorderSide(
                      color: OnboardingColors.outline,
                    ),
                  ),
                  focusedBorder: OutlineInputBorder(
                    borderRadius: BorderRadius.circular(14),
                    borderSide: const BorderSide(
                      color: OnboardingColors.primary,
                    ),
                  ),
                ),
              ),
            ),
            const SizedBox(width: 6),
            SizedBox(
              width: 88,
              child: OnboardingOutlineButton(
                label: '입력 확인',
                onPressed: _busy ? null : _validateNickname,
              ),
            ),
          ],
        ),
        const SizedBox(height: 12),
        if (_nicknameValid)
          const Row(
            children: [
              OnboardingAsset('Success check.png', size: 18),
              SizedBox(width: 8),
              Text(
                '사용할 수 있는 닉네임이에요!',
                style: TextStyle(
                  color: OnboardingColors.success,
                  fontSize: 13,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ],
          ),
        const SizedBox(height: 8),
        const Text(
          '•  1~8자 · 한글/영문/숫자 사용 가능\n•  공백 및 특수문자는 사용할 수 없어요.',
          style: TextStyle(
            color: Color(0xFF5E6275),
            fontSize: 12,
            height: 20 / 12,
          ),
        ),
        const SizedBox(height: 12),
        Container(
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 11),
          decoration: BoxDecoration(
            color: OnboardingColors.lavender,
            borderRadius: BorderRadius.circular(10),
          ),
          child: const Row(
            children: [
              OnboardingAsset('Info icon.png', size: 16),
              SizedBox(width: 10),
              Expanded(
                child: Text(
                  '입력 확인에서 중복 여부를 확인하며, 저장은 마지막 단계에서 진행해요.',
                  style: TextStyle(
                    color: Color(0xFF5E6275),
                    fontSize: 12,
                    height: 18 / 12,
                  ),
                ),
              ),
            ],
          ),
        ),
      ],
    ),
  );

  Widget _profileInputStep(int step) {
    final field = ProfileField.values[step - 3];
    return Padding(
      padding: const EdgeInsets.fromLTRB(24, 86, 24, 24),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(
            switch (step) {
              3 => '출생연도를 알려주세요',
              4 => '키를 알려주세요',
              _ => '몸무게를 알려주세요',
            },
            style: const TextStyle(
              color: Color(0xFF1F2133),
              fontSize: 28,
              height: 38 / 28,
              fontWeight: FontWeight.w700,
            ),
          ),
          const SizedBox(height: 4),
          const Text(
            '맞춤 러닝과 기록 구분에 필요한 필수 정보예요.\n설정의 내 정보에서 언제든 수정할 수 있어요.',
            style: TextStyle(
              color: Color(0xFF33364A),
              fontSize: 14,
              height: 22 / 14,
            ),
          ),
          const SizedBox(height: 60),
          Text(
            field.label,
            style: const TextStyle(
              color: Color(0xFF474A59),
              fontSize: 12,
              height: 18 / 12,
            ),
          ),
          TextField(
            key: ValueKey('profile-$step'),
            controller: _input,
            enabled: !_busy,
            keyboardType: TextInputType.numberWithOptions(decimal: step > 3),
            inputFormatters: [
              FilteringTextInputFormatter.allow(RegExp(r'[0-9.]')),
              LengthLimitingTextInputFormatter(7),
            ],
            textInputAction: TextInputAction.next,
            onChanged: (_) {
              if (_error != null) setState(() => _error = null);
            },
            onSubmitted: (_) => _next(),
            style: const TextStyle(
              color: Color(0xFF454252),
              fontSize: 36,
              height: 44 / 36,
              fontWeight: FontWeight.w600,
            ),
            decoration: InputDecoration(
              hintText: '입력',
              hintStyle: const TextStyle(
                color: OnboardingColors.placeholder,
                fontSize: 32,
                height: 44 / 32,
                fontWeight: FontWeight.w400,
              ),
              suffixText: field.unit,
              suffixStyle: const TextStyle(
                color: Color(0xFF454252),
                fontSize: 36,
                height: 44 / 36,
                fontWeight: FontWeight.w600,
              ),
              border: const UnderlineInputBorder(),
              focusedBorder: const UnderlineInputBorder(
                borderSide: BorderSide(
                  color: OnboardingColors.primary,
                  width: 2,
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _confirmStep() => Padding(
    padding: const EdgeInsets.fromLTRB(16, 84, 16, 20),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const Padding(
          padding: EdgeInsets.symmetric(horizontal: 8),
          child: Text(
            '이 정보로 시작할까요?',
            style: TextStyle(
              color: OnboardingColors.navy,
              fontSize: 29,
              height: 38 / 29,
              fontWeight: FontWeight.w700,
            ),
          ),
        ),
        const Padding(
          padding: EdgeInsets.symmetric(horizontal: 8),
          child: Text(
            '입력하신 정보를 확인하고 다음 단계로 진행해 주세요.',
            style: TextStyle(
              color: Color(0xFF666B82),
              fontSize: 14,
              height: 22 / 14,
            ),
          ),
        ),
        const SizedBox(height: 32),
        _ProfileRow(
          icon: '출생연도 icon.png',
          label: '출생연도',
          value: _data.birthYear == null ? '미입력' : '${_data.birthYear}년',
        ),
        const SizedBox(height: 12),
        _ProfileRow(
          icon: '키 icon.png',
          label: '키',
          value: _data.heightCm == null
              ? '미입력'
              : '${_formatMeasurement(_data.heightCm!)} cm',
        ),
        const SizedBox(height: 12),
        _ProfileRow(
          icon: 'Weight icon.png',
          label: '몸무게',
          value: _data.weightKg == null
              ? '미입력'
              : '${_formatMeasurement(_data.weightKg!)} kg',
        ),
        const SizedBox(height: 26),
        Center(
          child: SizedBox(
            width: 212,
            child: OnboardingOutlineButton(
              label: '프로필 수정하기',
              onPressed: _busy ? null : () => _save(_data.copyWith(step: 2)),
            ),
          ),
        ),
        const SizedBox(height: 18),
        const Text(
          '입력한 정보는 설정의 내 정보에서 언제든 수정할 수 있어요.\n입력한 정보만으로 운동 능력이나 건강 상태를 판단하지 않아요.',
          textAlign: TextAlign.center,
          style: TextStyle(
            color: OnboardingColors.muted,
            fontSize: 12,
            height: 19 / 12,
          ),
        ),
      ],
    ),
  );

  String _formatMeasurement(double value) => value == value.truncateToDouble()
      ? value.toInt().toString()
      : value.toString();
}

class _IntroStep extends StatelessWidget {
  const _IntroStep({this.topPadding = 124});

  final double topPadding;

  @override
  Widget build(BuildContext context) => Padding(
    padding: EdgeInsets.fromLTRB(16, topPadding, 16, 20),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const Padding(
          padding: EdgeInsets.symmetric(horizontal: 8),
          child: Text(
            'Pace On',
            style: TextStyle(
              color: Color(0xFF636385),
              fontSize: 14,
              height: 20 / 14,
              fontWeight: FontWeight.w600,
            ),
          ),
        ),
        const SizedBox(height: 16),
        const Padding(
          padding: EdgeInsets.symmetric(horizontal: 8),
          child: Text(
            '나에게 맞는\n페이스로',
            style: TextStyle(
              color: OnboardingColors.ink,
              fontSize: 32,
              height: 40 / 32,
              fontWeight: FontWeight.w700,
            ),
          ),
        ),
        SizedBox(
          height: 198,
          child: Stack(
            alignment: Alignment.center,
            children: [
              const Positioned(left: -4, bottom: 8, child: _Glow(size: 126)),
              const Positioned(right: 2, top: 6, child: _Glow(size: 100)),
              Image.asset(
                'assets/pets/run_rabbit.png',
                width: 176,
                height: 176,
                fit: BoxFit.contain,
                semanticLabel: '달리는 러닝메이트 모모',
              ),
            ],
          ),
        ),
        const Padding(
          padding: EdgeInsets.symmetric(horizontal: 8),
          child: Text(
            '오늘의 컨디션에 맞춰,\n나만의 러닝을 하나씩 시작해요.',
            style: TextStyle(
              color: Color(0xFF2E334D),
              fontSize: 16,
              height: 24 / 16,
            ),
          ),
        ),
        const SizedBox(height: 12),
        const _InfoCard(
          icon: 'Guide icon.png',
          title: '한 번에 하나씩',
          body: '짧은 안내를 따라 준비해요. 초기 러닝 테스트는\n여러 날에 나눠 진행할 수 있어요.',
        ),
      ],
    ),
  );
}

class _PermissionStep extends StatelessWidget {
  const _PermissionStep({
    required this.running,
    required this.busy,
    required this.onConsent,
    required this.profileConsented,
    required this.onProfileConsent,
  });

  final RunningController running;
  final bool busy;
  final VoidCallback onConsent;
  final bool profileConsented;
  final VoidCallback onProfileConsent;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.fromLTRB(16, 10, 16, 18),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: 8),
          child: Text.rich(
            const TextSpan(
              children: [
                TextSpan(text: '러닝 기록에 필요한\n'),
                TextSpan(
                  text: '정보',
                  style: TextStyle(color: Color(0xFF664AFF)),
                ),
                TextSpan(text: '를 알려드릴게요'),
              ],
            ),
            style: const TextStyle(
              color: OnboardingColors.ink,
              fontSize: 29,
              height: 38 / 29,
              fontWeight: FontWeight.w700,
            ),
          ),
        ),
        const SizedBox(height: 2),
        const Padding(
          padding: EdgeInsets.symmetric(horizontal: 8),
          child: Text(
            '더 정확하고 의미 있는 러닝을 위해\n아래의 정보가 필요해요.',
            style: TextStyle(
              color: OnboardingColors.body,
              fontSize: 15,
              height: 23 / 15,
            ),
          ),
        ),
        const SizedBox(height: 28),
        const _InfoCard(
          icon: 'Permission icon-1.png',
          title: '키·몸무게와 건강 정보',
          body: '키·몸무게는 맞춤 러닝 안내에 사용해요.\n프로필을 입력하기 전에 별도로 동의를 받아요.',
          large: true,
        ),
        const SizedBox(height: 14),
        const _InfoCard(
          icon: 'Permission icon.png',
          title: '위치와 운동 센서',
          body: '러닝 중 경로, 거리, 심박수 등을 기록해요.\n실제 센서 권한은 러닝을 준비할 때 확인해요.',
          large: true,
        ),
        const SizedBox(height: 14),
        const _InfoCard(
          icon: 'Permission icon-1.png',
          title: '선택해서 연결해요',
          body:
              'Samsung Health의 이전 기록은 별도 동의 후 가져와요.\n사진은 러닝이 끝난 뒤 원할 때만 촬영해요.',
          large: true,
        ),
        const SizedBox(height: 20),
        OnboardingOutlineButton(
          key: const ValueKey('profile-consent-button'),
          label: profileConsented
              ? '프로필 정보 동의 완료 · 확인'
              : '프로필·민감정보 이용 안내와 동의 ›',
          selected: profileConsented,
          onPressed: busy ? null : onProfileConsent,
        ),
        const SizedBox(height: 10),
        ListenableBuilder(
          listenable: running,
          builder: (_, _) => OnboardingOutlineButton(
            key: const ValueKey('sensor-consent-button'),
            label: running.consent
                ? '심박·운동 기록 동의 완료 · 확인·변경'
                : '심박·운동 기록 이용 안내와 동의 ›',
            selected: running.consent,
            onPressed: busy ? null : onConsent,
          ),
        ),
        const SizedBox(height: 10),
        const Text(
          '프로필 동의 후 키·몸무게를 입력할 수 있어요.\n심박·운동 기록은 러닝 시작 전에 별도로 동의해요.\n위치 권한은 기기에서 따로 허용할 수 있어요.',
          textAlign: TextAlign.center,
          style: TextStyle(
            color: OnboardingColors.muted,
            fontSize: 12,
            height: 18 / 12,
          ),
        ),
        TextButton(
          onPressed: () => Navigator.of(context).push<void>(
            MaterialPageRoute(builder: (_) => const PrivacyPolicyScreen()),
          ),
          child: const Text('개인정보 처리방침 보기'),
        ),
      ],
    ),
  );
}

class _WatchStep extends StatelessWidget {
  const _WatchStep({
    required this.running,
    required this.busy,
    required this.onCheckWatch,
    required this.onSamsungHealth,
  });

  final RunningController running;
  final bool busy;
  final VoidCallback onCheckWatch;
  final VoidCallback onSamsungHealth;

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: running,
    builder: (context, _) {
      final watch = running.connectedWatch;
      final watchLabel = running.checking
          ? '워치 확인 중'
          : watch?.displayLabel ?? '연결된 워치 없음';
      final status = running.checking
          ? '연결 확인 중'
          : running.connected
          ? '워치가 연결되어 있어요'
          : '연결을 확인해주세요';
      return Padding(
        padding: const EdgeInsets.fromLTRB(16, 70, 16, 18),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            SizedBox(
              height: 116,
              child: Stack(
                children: [
                  const Positioned(
                    left: 8,
                    top: 8,
                    child: Text(
                      '연결된 워치를\n확인할게요',
                      style: TextStyle(
                        color: OnboardingColors.navy,
                        fontSize: 28,
                        height: 37 / 28,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                  ),
                  Positioned(
                    right: 8,
                    top: 8,
                    child: Image.asset(
                      'assets/pets/run_rabbit.png',
                      width: 112,
                      height: 112,
                      fit: BoxFit.contain,
                      excludeFromSemantics: true,
                    ),
                  ),
                ],
              ),
            ),
            const Padding(
              padding: EdgeInsets.symmetric(horizontal: 8),
              child: Text(
                '정확한 러닝 기록을 위해 아래 연결을 확인해주세요.',
                style: TextStyle(
                  color: Color(0xFF6B6E85),
                  fontSize: 12,
                  height: 18 / 12,
                ),
              ),
            ),
            const SizedBox(height: 18),
            Material(
              color: Colors.transparent,
              borderRadius: BorderRadius.circular(10),
              child: InkWell(
                onTap: busy || running.checking ? null : onCheckWatch,
                borderRadius: BorderRadius.circular(10),
                child: Ink(
                  height: 88,
                  decoration: BoxDecoration(
                    gradient: const LinearGradient(
                      colors: [Color(0xFF1F1C94), Color(0xFF332EBD)],
                    ),
                    borderRadius: BorderRadius.circular(10),
                    boxShadow: const [
                      BoxShadow(
                        color: Color(0x40000000),
                        blurRadius: 14,
                        offset: Offset(0, 6),
                      ),
                    ],
                  ),
                  padding: const EdgeInsets.symmetric(horizontal: 14),
                  child: Row(
                    children: [
                      Container(
                        width: 62,
                        height: 62,
                        decoration: const BoxDecoration(
                          color: Color(0xFF5650CD),
                          shape: BoxShape.circle,
                        ),
                        padding: const EdgeInsets.all(3),
                        child: const OnboardingAsset(
                          'galaxy_watch.png',
                          size: 56,
                        ),
                      ),
                      const SizedBox(width: 14),
                      Expanded(
                        child: Column(
                          mainAxisAlignment: MainAxisAlignment.center,
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              watchLabel,
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: const TextStyle(
                                color: Colors.white,
                                fontSize: 16,
                                fontWeight: FontWeight.w600,
                              ),
                            ),
                            const SizedBox(height: 4),
                            Text(
                              watch != null &&
                                      watch.name.trim().isNotEmpty &&
                                      watch.id.trim().isNotEmpty
                                  ? '$status · ID ${watch.id}'
                                  : status,
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: const TextStyle(
                                color: Color(0xFFE5E3FF),
                                fontSize: 12,
                              ),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
            const SizedBox(height: 12),
            Container(
              padding: const EdgeInsets.all(18),
              decoration: BoxDecoration(
                color: Colors.white,
                borderRadius: BorderRadius.circular(18),
                boxShadow: onboardingCardShadow,
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  const Text(
                    '워치 연결을 확인해주세요',
                    style: TextStyle(
                      color: OnboardingColors.navy,
                      fontSize: 16,
                      height: 24 / 16,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                  const SizedBox(height: 4),
                  const Text(
                    '휴대폰의 웨어러블 관리 앱에서 워치 연결을 완료한 뒤 PaceOn 워치 앱을 열어주세요. PaceOn은 연결 여부만 확인해요.',
                    style: TextStyle(
                      color: Color(0xFF5E6380),
                      fontSize: 12.5,
                      height: 19 / 12.5,
                    ),
                  ),
                  const SizedBox(height: 10),
                  Material(
                    color: const Color(0xFFF7F5FF),
                    borderRadius: BorderRadius.circular(12),
                    child: InkWell(
                      onTap: busy ? null : onSamsungHealth,
                      borderRadius: BorderRadius.circular(12),
                      child: const Padding(
                        padding: EdgeInsets.all(10),
                        child: Row(
                          children: [
                            OnboardingAsset('Samsung Health.png', size: 34),
                            SizedBox(width: 10),
                            Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Text(
                                    'Samsung Health 이전 기록 가져오기',
                                    style: TextStyle(
                                      color: OnboardingColors.navy,
                                      fontSize: 12.5,
                                      fontWeight: FontWeight.w600,
                                    ),
                                  ),
                                  Text(
                                    '기존 활동 기록을 불러와요.',
                                    style: TextStyle(
                                      color: Color(0xFF6B708A),
                                      fontSize: 10.5,
                                    ),
                                  ),
                                ],
                              ),
                            ),
                            Icon(Icons.chevron_right, size: 20),
                          ],
                        ),
                      ),
                    ),
                  ),
                  const SizedBox(height: 10),
                  Container(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 10,
                      vertical: 8,
                    ),
                    decoration: BoxDecoration(
                      color: const Color(0xFFF7F5FF),
                      borderRadius: BorderRadius.circular(10),
                    ),
                    child: const Row(
                      children: [
                        OnboardingAsset('Info icon.png', size: 18),
                        SizedBox(width: 10),
                        Expanded(
                          child: Text(
                            '연결은 나중에 해도 괜찮아요.\n남은 테스트는 폰에서 하나씩 진행해요.',
                            style: TextStyle(
                              color: Color(0xFF666B85),
                              fontSize: 10.5,
                              height: 16 / 10.5,
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
      );
    },
  );
}

class _OnboardingShell extends StatelessWidget {
  const _OnboardingShell({
    required this.step,
    required this.body,
    required this.primaryLabel,
    required this.onPrimary,
    required this.secondaryLabel,
    required this.onSecondary,
    required this.onBack,
    required this.busy,
    required this.error,
  });

  final int step;
  final Widget body;
  final String primaryLabel;
  final VoidCallback onPrimary;
  final String? secondaryLabel;
  final VoidCallback? onSecondary;
  final VoidCallback? onBack;
  final bool busy;
  final String? error;

  @override
  Widget build(BuildContext context) {
    final header = step == 0
        ? onBack == null
              ? const SizedBox.shrink()
              : Padding(
                  padding: const EdgeInsets.fromLTRB(16, 28, 16, 0),
                  child: Align(
                    alignment: Alignment.centerLeft,
                    child: IconButton(
                      tooltip: '로그인 화면으로 돌아가기',
                      onPressed: busy ? null : onBack,
                      constraints: const BoxConstraints.tightFor(
                        width: 48,
                        height: 48,
                      ),
                      icon: const Icon(
                        Icons.arrow_back_ios_new_rounded,
                        size: 18,
                        color: Color(0xFF6B7085),
                      ),
                    ),
                  ),
                )
        : Column(
            children: [
              const SizedBox(height: 28),
              OnboardingProgressHeader(step: step, onBack: onBack!, busy: busy),
            ],
          );
    final content = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        body,
        if (error != null)
          Padding(
            padding: const EdgeInsets.fromLTRB(24, 0, 24, 12),
            child: Semantics(
              liveRegion: true,
              child: Text(
                error!,
                textAlign: TextAlign.center,
                style: TextStyle(color: Theme.of(context).colorScheme.error),
              ),
            ),
          ),
      ],
    );
    final footer = Padding(
      padding: EdgeInsets.fromLTRB(16, 8, 16, secondaryLabel == null ? 64 : 20),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          OnboardingPrimaryButton(
            label: primaryLabel,
            onPressed: onPrimary,
            busy: busy,
          ),
          if (secondaryLabel != null)
            SizedBox(
              height: 44,
              child: TextButton(
                onPressed: busy ? null : onSecondary,
                child: Text(
                  secondaryLabel!,
                  style: const TextStyle(
                    color: Color(0xFF5245D9),
                    fontSize: 14,
                  ),
                ),
              ),
            ),
        ],
      ),
    );
    return PopScope(
      canPop: !busy && onBack == null,
      onPopInvokedWithResult: (didPop, _) {
        if (!didPop && !busy) onBack?.call();
      },
      child: Scaffold(
        backgroundColor: OnboardingColors.background,
        body: SafeArea(
          child: Center(
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 390),
              child: LayoutBuilder(
                builder: (context, constraints) {
                  final compact =
                      constraints.maxHeight < 360 ||
                      MediaQuery.viewInsetsOf(context).bottom > 0 ||
                      MediaQuery.textScalerOf(context).scale(1) > 1.25;
                  if (compact) {
                    return SingleChildScrollView(
                      key: ValueKey('compact-onboarding-$step'),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [header, content, footer],
                      ),
                    );
                  }
                  return Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      header,
                      Expanded(
                        child: SingleChildScrollView(
                          key: ValueKey('onboarding-$step'),
                          child: content,
                        ),
                      ),
                      footer,
                    ],
                  );
                },
              ),
            ),
          ),
        ),
      ),
    );
  }
}

class _InfoCard extends StatelessWidget {
  const _InfoCard({
    required this.icon,
    required this.title,
    required this.body,
    this.large = false,
  });

  final String icon;
  final String title;
  final String body;
  final bool large;

  @override
  Widget build(BuildContext context) => Container(
    constraints: BoxConstraints(minHeight: large ? 108 : 116),
    padding: const EdgeInsets.all(16),
    decoration: BoxDecoration(
      color: Colors.white,
      borderRadius: BorderRadius.circular(20),
      boxShadow: onboardingCardShadow,
    ),
    child: Row(
      children: [
        Container(
          width: large ? 64 : 56,
          height: large ? 64 : 56,
          decoration: BoxDecoration(
            color: OnboardingColors.iconTile,
            borderRadius: BorderRadius.circular(large ? 18 : 16),
          ),
          alignment: Alignment.center,
          child: OnboardingAsset(icon, size: large ? 38 : 28),
        ),
        const SizedBox(width: 14),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Text(
                title,
                style: const TextStyle(
                  color: Color(0xFF0F1426),
                  fontSize: 17,
                  height: 24 / 17,
                  fontWeight: FontWeight.w700,
                ),
              ),
              const SizedBox(height: 4),
              Text(
                body,
                style: TextStyle(
                  color: OnboardingColors.body,
                  fontSize: large ? 12.5 : 13,
                  height: large ? 19 / 12.5 : 20 / 13,
                ),
              ),
            ],
          ),
        ),
      ],
    ),
  );
}

class _ProfileRow extends StatelessWidget {
  const _ProfileRow({
    required this.icon,
    required this.label,
    required this.value,
  });

  final String icon;
  final String label;
  final String value;

  @override
  Widget build(BuildContext context) => Container(
    height: 70,
    padding: const EdgeInsets.symmetric(horizontal: 16),
    decoration: BoxDecoration(
      color: Colors.white,
      borderRadius: BorderRadius.circular(18),
      boxShadow: onboardingCardShadow,
    ),
    child: Row(
      children: [
        Container(
          width: 42,
          height: 42,
          decoration: const BoxDecoration(
            color: OnboardingColors.iconTile,
            shape: BoxShape.circle,
          ),
          alignment: Alignment.center,
          child: OnboardingAsset(icon, size: 24),
        ),
        const SizedBox(width: 18),
        Expanded(
          child: Text(
            label,
            style: const TextStyle(
              color: OnboardingColors.navy,
              fontSize: 16,
              height: 24 / 16,
              fontWeight: FontWeight.w700,
            ),
          ),
        ),
        Text(
          value,
          style: const TextStyle(
            color: OnboardingColors.navy,
            fontSize: 17,
            height: 24 / 17,
            fontWeight: FontWeight.w600,
          ),
        ),
      ],
    ),
  );
}

class _Glow extends StatelessWidget {
  const _Glow({required this.size});

  final double size;

  @override
  Widget build(BuildContext context) => Container(
    width: size,
    height: size,
    decoration: const BoxDecoration(
      color: Color(0xFFEDE8FF),
      shape: BoxShape.circle,
    ),
  );
}

// The initial-test flow shares these established setup primitives. Keep their
// behavior stable while the first-run onboarding receives its dedicated skin.
class OnboardingMascot extends StatelessWidget {
  const OnboardingMascot({super.key, required this.size});

  final double size;

  @override
  Widget build(BuildContext context) => SizedBox.square(
    dimension: size,
    child: Stack(
      children: [
        Positioned(
          left: size * (.0415 + .9551 * .1031),
          top: size * (.0187 + .955 * .0188),
          width: size * .9551 * .75,
          height: size * .955 * .9656,
          child: SvgPicture.asset(
            'assets/home/onboarding_momo.svg',
            fit: BoxFit.fill,
            semanticsLabel: '러닝 메이트 모모',
          ),
        ),
      ],
    ),
  );
}

class SetupCard extends StatelessWidget {
  const SetupCard({super.key, required this.title, required this.body});

  final String title;
  final String body;

  @override
  Widget build(BuildContext context) => Container(
    width: double.infinity,
    margin: const EdgeInsets.only(bottom: 16),
    padding: const EdgeInsets.all(20),
    decoration: BoxDecoration(
      color: Colors.white,
      borderRadius: BorderRadius.circular(24),
    ),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          title,
          style: const TextStyle(fontSize: 18, fontWeight: FontWeight.w700),
        ),
        const SizedBox(height: 10),
        Text(
          body,
          style: const TextStyle(
            fontSize: 15,
            height: 1.65,
            color: HomeColors.secondary,
          ),
        ),
      ],
    ),
  );
}

class SetupPage extends StatelessWidget {
  const SetupPage({
    super.key,
    required this.title,
    required this.eyebrow,
    required this.children,
    required this.primary,
    required this.onPrimary,
    required this.secondary,
    required this.onSecondary,
    this.onBack,
    this.progress = 0,
    this.busy = false,
    this.error,
  });

  final String title;
  final String eyebrow;
  final String primary;
  final String? secondary;
  final List<Widget> children;
  final VoidCallback? onPrimary;
  final VoidCallback? onSecondary;
  final VoidCallback? onBack;
  final double progress;
  final bool busy;
  final String? error;

  @override
  Widget build(BuildContext context) {
    final header = Column(
      children: [
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: 12),
          child: Row(
            children: [
              if (onBack != null)
                IconButton(
                  onPressed: busy ? null : onBack,
                  icon: const Icon(Icons.arrow_back),
                  tooltip: '이전',
                ),
              Expanded(
                child: Padding(
                  padding: const EdgeInsets.all(12),
                  child: Text(
                    eyebrow,
                    style: const TextStyle(
                      fontWeight: FontWeight.w600,
                      color: HomeColors.secondary,
                    ),
                  ),
                ),
              ),
            ],
          ),
        ),
        if (progress > 0)
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 24),
            child: LinearProgressIndicator(
              value: progress,
              minHeight: 4,
              borderRadius: BorderRadius.circular(4),
              color: HomeColors.active,
              backgroundColor: HomeColors.lavender,
              semanticsLabel: '진행 단계',
            ),
          ),
      ],
    );
    final content = Padding(
      padding: const EdgeInsets.all(24),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(
            title,
            style: const TextStyle(
              fontSize: 30,
              height: 1.3,
              fontWeight: FontWeight.w700,
            ),
          ),
          const SizedBox(height: 28),
          ...children,
          if (error != null)
            Padding(
              padding: const EdgeInsets.only(top: 12),
              child: Semantics(
                liveRegion: true,
                child: Text(
                  error!,
                  style: TextStyle(color: Theme.of(context).colorScheme.error),
                ),
              ),
            ),
        ],
      ),
    );
    final footer = Padding(
      padding: const EdgeInsets.fromLTRB(24, 8, 24, 12),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          FilledButton(
            onPressed: busy ? null : onPrimary,
            style: FilledButton.styleFrom(
              backgroundColor: HomeColors.active,
              minimumSize: const Size.fromHeight(56),
              padding: const EdgeInsets.all(16),
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(20),
              ),
            ),
            child: Text(
              busy ? '잠시만 기다려주세요' : primary,
              textAlign: TextAlign.center,
              style: const TextStyle(fontSize: 17, fontWeight: FontWeight.w600),
            ),
          ),
          if (secondary != null)
            TextButton(
              onPressed: busy ? null : onSecondary,
              child: Text(secondary!, textAlign: TextAlign.center),
            ),
        ],
      ),
    );
    return PopScope(
      canPop: !busy && onBack == null,
      onPopInvokedWithResult: (didPop, _) {
        if (!didPop && !busy) onBack?.call();
      },
      child: Scaffold(
        backgroundColor: const Color(0xFFF6F3FC),
        body: SafeArea(
          child: Center(
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 520),
              child: LayoutBuilder(
                builder: (_, constraints) {
                  if (constraints.maxHeight < 360) {
                    return SingleChildScrollView(
                      key: ValueKey('compact-$title'),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [header, content, footer],
                      ),
                    );
                  }
                  return Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      header,
                      Expanded(
                        child: SingleChildScrollView(
                          key: ValueKey(title),
                          child: content,
                        ),
                      ),
                      footer,
                    ],
                  );
                },
              ),
            ),
          ),
        ),
      ),
    );
  }
}
