import 'package:flutter/material.dart';

import '../services/onboarding_repository.dart';
import 'privacy_policy_screen.dart';

class ProfileConsentDialog extends StatefulWidget {
  const ProfileConsentDialog({super.key, required this.initial});

  final OnboardingData initial;

  static Future<OnboardingData?> show(
    BuildContext context,
    OnboardingData initial,
  ) => showDialog<OnboardingData>(
    context: context,
    barrierDismissible: false,
    builder: (_) => ProfileConsentDialog(initial: initial),
  );

  @override
  State<ProfileConsentDialog> createState() => _ProfileConsentDialogState();
}

class _ProfileConsentDialogState extends State<ProfileConsentDialog> {
  late bool _personal;
  late bool _health;

  @override
  void initState() {
    super.initState();
    _personal = widget.initial.hasCurrentPersonalDataConsent;
    _health = widget.initial.hasCurrentHealthProfileConsent;
  }

  @override
  Widget build(BuildContext context) => AlertDialog(
    scrollable: true,
    title: const Text('프로필 정보 수집·이용 동의'),
    content: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const Text(
          '팀 isixs가 PaceOn의 프로필과 맞춤 러닝 안내를 위해 아래 정보를 처리합니다. 각 항목을 확인하고 따로 선택해주세요.',
        ),
        const SizedBox(height: 16),
        const Text('개인정보 수집·이용', style: TextStyle(fontWeight: FontWeight.bold)),
        const Text(
          '항목: 닉네임, 출생연도\n목적: 사용자 프로필 구성, 나이에 맞춘 러닝 안내\n보유 기간: 회원 탈퇴 또는 삭제 요청에 따른 처리 완료 시까지. 기기의 임시 프로필은 앱 데이터 삭제 시까지 보관합니다.',
        ),
        CheckboxListTile(
          key: const ValueKey('personal-data-consent'),
          contentPadding: EdgeInsets.zero,
          controlAffinity: ListTileControlAffinity.leading,
          title: const Text('개인정보 수집·이용에 동의합니다'),
          value: _personal,
          onChanged: (value) => setState(() => _personal = value == true),
        ),
        const SizedBox(height: 12),
        const Text(
          '건강 관련 민감정보 수집·이용',
          style: TextStyle(fontWeight: FontWeight.bold),
        ),
        const Text(
          '항목: 키, 몸무게\n목적: 신체 프로필 구성과 맞춤 러닝 목표·페이스 안내\n보유 기간: 회원 탈퇴 또는 삭제 요청에 따른 처리 완료 시까지. 기기의 임시 프로필은 앱 데이터 삭제 시까지 보관합니다.\n키·몸무게를 건강 분석에 활용하므로 일반 개인정보 동의와 구분하여 동의를 받습니다.',
        ),
        CheckboxListTile(
          key: const ValueKey('health-profile-consent'),
          contentPadding: EdgeInsets.zero,
          controlAffinity: ListTileControlAffinity.leading,
          title: const Text('건강 관련 민감정보 수집·이용에 동의합니다'),
          value: _health,
          onChanged: (value) => setState(() => _health = value == true),
        ),
        const Text(
          '동의를 거부할 수 있습니다. 현재 맞춤 러닝 서비스는 위 프로필을 필요로 하므로, 동의하지 않으면 프로필 입력과 가입 설정을 완료할 수 없습니다. 심박·운동 기록 동의와 위치 권한은 별도로 선택합니다.\n동의 철회와 삭제 요청은 설정의 개인정보 처리방침에 안내된 연락처로 접수할 수 있습니다.',
        ),
        TextButton(
          onPressed: () => Navigator.of(context).push<void>(
            MaterialPageRoute(builder: (_) => const PrivacyPolicyScreen()),
          ),
          child: const Text('개인정보 처리방침 보기'),
        ),
      ],
    ),
    actions: [
      TextButton(
        onPressed: () => Navigator.pop(context),
        child: const Text('취소'),
      ),
      FilledButton(
        key: const ValueKey('profile-consent-accept'),
        onPressed: _personal && _health
            ? () {
                final now = DateTime.now().millisecondsSinceEpoch;
                Navigator.pop(
                  context,
                  widget.initial.copyWith(
                    profileConsentVersion:
                        OnboardingData.currentProfileConsentVersion,
                    personalDataConsentedAt:
                        widget.initial.hasCurrentPersonalDataConsent
                        ? widget.initial.personalDataConsentedAt
                        : now,
                    healthProfileConsentedAt:
                        widget.initial.hasCurrentHealthProfileConsent
                        ? widget.initial.healthProfileConsentedAt
                        : now,
                  ),
                );
              }
            : null,
        child: const Text('동의하고 계속'),
      ),
    ],
  );
}
