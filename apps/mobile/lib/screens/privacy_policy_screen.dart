import 'package:flutter/material.dart';

import '../theme/home_theme.dart';

class PrivacyPolicyScreen extends StatelessWidget {
  const PrivacyPolicyScreen({super.key});

  static const effectiveDate = '2026년 9월 16일';

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(
      backgroundColor: HomeColors.background,
      surfaceTintColor: Colors.transparent,
      title: const Text('개인정보 처리방침'),
    ),
    body: SafeArea(
      top: false,
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 720),
          child: SelectionArea(
            child: ListView(
              key: const ValueKey('privacy-policy-scroll'),
              padding: const EdgeInsets.fromLTRB(20, 20, 20, 40),
              children: const [
                _PolicyIntro(),
                SizedBox(height: 20),
                _SummaryCard(),
                _PolicySection(
                  number: 1,
                  title: '개인정보의 처리 목적',
                  children: [
                    _Body(
                      '팀 isixs는 PaceOn의 러닝 기록과 맞춤 안내를 제공하기 위해 필요한 범위에서만 개인정보를 처리합니다.',
                    ),
                    _Bullets([
                      '닉네임과 신체 프로필을 이용한 사용자 구분 및 러닝 목표·페이스 안내',
                      '연결된 워치에서 측정한 러닝 기록, 심박과 경로의 저장·표시·분석',
                      '사용자가 요청한 Samsung Health 러닝 기록 가져오기',
                      '러닝 결과 사진과 경로 스티커 제작',
                      '센서 동의, 음성 안내 등 앱 설정의 저장과 관리',
                      'Google Maps를 이용한 러닝 경로 지도 표시',
                    ]),
                    _Body('수집 목적이 바뀌면 관계 법령에 따라 별도 동의를 받거나 이 처리방침을 변경해 안내합니다.'),
                  ],
                ),
                _PolicySection(
                  number: 2,
                  title: '처리하는 개인정보 항목과 수집 방법',
                  children: [
                    _DataGroup(
                      label: '필수 · Google 로그인',
                      items: '로그인 계정 식별정보, 인증 토큰',
                      purpose: '사용자 인증과 계정별 프로필·기록 연결',
                    ),
                    _DataGroup(
                      label: '필수 · 사용자가 직접 입력',
                      items: '닉네임, 출생연도, 키, 몸무게',
                      purpose: '프로필 구성과 맞춤 러닝 안내',
                    ),
                    _DataGroup(
                      label: '선택 · 워치 센서와 위치 권한',
                      items: '러닝 시작·종료 시각, 운동 시간, 거리, 속도, 페이스, 심박수, 케이던스·걸음 수, 위치 좌표, GPS 정확도 정보',
                      purpose: '러닝 기록·분석과 경로 표시',
                    ),
                    _DataGroup(
                      label: '선택 · 사용자가 입력하거나 촬영',
                      items: '러닝 목표, 체감 강도(RPE), 러닝 결과 사진',
                      purpose: '러닝 평가와 결과 사진 제작',
                    ),
                    _DataGroup(
                      label: '선택 · Samsung Health 또는 Health Connect',
                      items: '운동 종류와 시각, 운동 시간, 거리, 평균 심박수, 기록 출처',
                      purpose: '사용자가 선택한 과거 러닝 기록 가져오기',
                    ),
                    _DataGroup(
                      label: '자동 생성 · 앱 내부',
                      items: '개인정보·건강 관련 프로필 동의 시각과 안내 버전, 센서 동의 여부와 동의 시각, 음성 안내 설정, 기록 저장·동기화 상태',
                      purpose: '동의와 앱 설정 유지, 기록 동기화',
                    ),
                    _Body(
                      'PaceOn은 Google 로그인으로 회원 계정을 구분합니다. 광고 식별자, 연락처 목록, 결제정보는 수집하지 않습니다. Google Maps SDK가 자동으로 처리하는 정보는 제8조에서 별도로 안내합니다.',
                    ),
                  ],
                ),
                _PolicySection(
                  number: 3,
                  title: '민감정보와 개인위치정보의 처리',
                  children: [
                    _Body(
                      '키·몸무게는 건강 분석에 활용하는 신체정보이므로, 입력 전에 닉네임·출생연도에 대한 개인정보 수집·이용 동의와 구분하여 건강 관련 민감정보 수집·이용 동의를 받습니다. 이용 목적은 신체 프로필 구성과 맞춤 러닝 목표·페이스 안내입니다. 동의를 거부할 수 있으나 현재 서비스에서는 필수 프로필 입력과 가입 설정을 완료할 수 없습니다.',
                    ),
                    _Body(
                      '심박수와 운동 기록은 러닝 기록 저장·표시와 운동 강도 분석을 위해 별도의 심박·운동 기록 민감정보 동의를 받은 뒤 처리합니다. 이 동의를 거부해도 프로필 설정과 일반 화면을 이용할 수 있으나, 센서를 이용한 러닝 기록·분석은 시작할 수 없습니다. 기기의 위치 권한과 이 동의는 별개입니다.',
                    ),
                    _Body(
                      '위치 좌표는 사용자가 위치 권한을 허용하고 러닝을 시작한 동안 경로를 기록하기 위해 사용합니다. 위치 권한을 거절하면 경로 없이 러닝을 기록할 수 있습니다. 팀 isixs는 개인위치정보를 제3자에게 제공하지 않습니다.',
                    ),
                    _Body(
                      '센서 데이터 동의는 설정 > 권한 상태 > 센서 데이터 동의에서 철회할 수 있습니다. 철회하면 이후 러닝의 센서 수집과 추가 서버 전송을 중단하며, 이미 저장된 기록은 자동 삭제하지 않습니다. 서버 정보 삭제는 제12조의 연락처로 요청할 수 있습니다.',
                    ),
                    _Body(
                      '프로필 정보 동의 철회와 개인정보 삭제 요청은 제12조의 연락처로 접수할 수 있습니다. 프로필 동의 기록은 현재 기기의 로그인 계정별 보안 저장소에 동의 항목별 시각과 안내 버전을 보관합니다. 다른 기기 또는 앱 데이터 삭제 후에는 다시 동의를 받습니다.',
                    ),
                  ],
                ),
                _PolicySection(
                  number: 4,
                  title: '처리 및 보유 기간',
                  children: [
                    _Retention(
                      data: '프로필·앱 설정·센서 동의 내역',
                      period: '서비스 이용 기간 및 동의 철회·삭제 요청 처리 완료 시까지. 기기의 임시 프로필·동의 기록은 앱 데이터 삭제 시까지',
                    ),
                    _Retention(
                      data: '러닝 기록·심박·경로',
                      period: '삭제 요청 처리 완료 시까지. 기기 기록은 기록 삭제 또는 앱 데이터 삭제 시까지',
                    ),
                    _Retention(
                      data: '가져온 Samsung Health 기록',
                      period: '가져온 기록 삭제 기능을 사용하거나 앱 데이터 삭제 또는 앱 삭제 시까지',
                    ),
                    _Retention(
                      data: '러닝 결과 사진',
                      period: '사용자가 기기 사진 앱에서 삭제할 때까지',
                    ),
                    _Body(
                      '인증된 계정의 프로필과 심박 동의는 서비스 서버에 저장합니다. 러닝 기록은 휴대전화와 워치에 보관하며, 서버 연결 시 기록·분석 API로 전송될 수 있습니다. 앱 삭제나 기기 데이터 삭제만으로 서버 정보가 삭제되지는 않습니다. 현재 회원 탈퇴 기능은 계정을 비활성화하므로 서버 정보 삭제는 제12조의 연락처로 별도 요청할 수 있습니다.',
                    ),
                  ],
                ),
                _PolicySection(
                  number: 5,
                  title: '개인정보의 제3자 제공',
                  children: [
                    _Body(
                      '팀 isixs는 개인정보를 제3자에게 제공하지 않습니다. 정보주체의 별도 동의가 있거나 법률에 특별한 규정이 있는 경우에만 필요한 범위에서 제공합니다.',
                    ),
                    _Body(
                      'Samsung Health와 Health Connect의 기록은 사용자가 가져오기를 실행했을 때 PaceOn이 읽는 정보입니다. PaceOn이 러닝 기록을 Samsung Health 또는 다른 앱에 제공하거나 수정하지 않습니다.',
                    ),
                  ],
                ),
                _PolicySection(
                  number: 6,
                  title: '처리업무 위탁과 국외 처리',
                  children: [
                    _DataGroup(
                      label: 'Google LLC · Google Maps SDK',
                      items: 'IP 주소, 기기·OS·SDK 정보, Maps SDK 식별자, SDK 충돌 정보, 지도 이동·확대 같은 상호작용 정보',
                      purpose: '러닝 경로 지도 제공과 Google Maps 서비스 유지·개선. 지도 화면을 열 때 암호화된 네트워크로 미국 등 Google 데이터센터 소재 국가에 전송되며, Google 개인정보처리방침에 따라 삭제 또는 익명화됩니다.',
                    ),
                    _Body(
                      'Google Maps 지도 사용을 원하지 않으면 경로 지도 화면을 열지 않거나 기기의 네트워크 연결을 차단할 수 있습니다. 이 경우 지도 배경 표시가 제한될 수 있습니다. 자세한 내용은 Google 개인정보처리방침(policies.google.com/privacy)과 Maps SDK 데이터 공개 안내(developers.google.com/maps/documentation/android-sdk/play-data-disclosure)에서 확인할 수 있습니다.',
                    ),
                    _Body(
                      '그 밖의 개인정보 처리업무를 외부 업체에 위탁하지 않습니다. 위탁처가 추가되면 업체명과 업무 내용을 이 처리방침에 공개합니다.',
                    ),
                  ],
                ),
                _PolicySection(
                  number: 7,
                  title: '개인정보의 파기 절차와 방법',
                  children: [
                    _Body(
                      '보유 기간이 끝나거나 처리 목적을 달성한 개인정보는 지체 없이 파기합니다. 기기 내부 데이터는 앱의 삭제 기능, Android의 앱 데이터 삭제 또는 앱 삭제로 복구하기 어렵게 제거됩니다. 임시 촬영 파일과 전송이 끝난 원시 센서 데이터는 처리 완료 후 삭제합니다.',
                    ),
                    _Body(
                      '사진 앱에 저장한 결과 사진은 PaceOn 앱을 삭제해도 남을 수 있으므로 사용자가 사진 앱에서 직접 삭제해야 합니다. 법령에 따라 보존해야 하는 정보가 생기면 다른 정보와 분리해 정해진 기간만 보관합니다.',
                    ),
                  ],
                ),
                _PolicySection(
                  number: 8,
                  title: '자동 수집 장치와 SDK',
                  children: [
                    _Body(
                      'PaceOn은 쿠키나 광고 식별자를 사용하지 않으며 맞춤형 광고를 제공하지 않습니다. Google Maps SDK는 지도 기능을 제공하는 과정에서 제6조의 기술정보를 자동 수집할 수 있습니다.',
                    ),
                    _Body(
                      'PaceOn은 이용자의 법적 권리나 계약에 중대한 영향을 주는 자동화된 결정을 하지 않습니다. 러닝 추천과 분석 결과는 운동 참고 정보이며 의료 진단이나 치료 판단이 아닙니다.',
                    ),
                  ],
                ),
                _PolicySection(
                  number: 9,
                  title: '정보주체와 법정대리인의 권리 및 행사 방법',
                  children: [
                    _Bullets([
                      '개인정보 열람, 정정·삭제, 처리정지와 동의 철회를 요청할 수 있습니다.',
                      '프로필은 설정 > 내 정보에서 수정할 수 있습니다.',
                      '센서 동의는 설정 > 권한 상태에서 철회할 수 있습니다.',
                      'Samsung Health에서 가져온 기록은 연결 화면의 삭제 기능으로 지울 수 있습니다.',
                      '기기 내부의 전체 앱 데이터는 Android 설정에서 PaceOn의 저장공간을 삭제하거나 앱을 삭제해 지울 수 있습니다.',
                    ]),
                    _Body(
                      '이메일 contact@example.org 또는 전화 010-0000-0000로 요청할 수 있습니다. 팀 isixs는 요청자의 본인 또는 정당한 대리인 여부를 확인한 뒤 관계 법령에서 정한 기간 안에 처리 결과를 안내합니다. 우편 접수처는 운영하지 않습니다.',
                    ),
                  ],
                ),
                _PolicySection(
                  number: 10,
                  title: '만 14세 미만 아동의 개인정보 처리',
                  children: [
                    _Body(
                      '만 14세 미만 아동은 법정대리인의 동의를 확인한 뒤 PaceOn을 이용할 수 있습니다. 법정대리인은 contact@example.org 또는 010-0000-0000로 동의를 신청할 수 있으며, 팀 isixs는 법정대리인의 신원과 아동과의 관계를 확인하고 이메일 또는 서면 동의를 받은 뒤 이용 절차를 안내합니다.',
                    ),
                    _Body(
                      '동의 확인을 위해 법정대리인의 이름, 아동과의 관계, 연락처와 동의 기록을 최소한으로 처리할 수 있습니다. 확인에 사용한 증빙자료는 확인 후 지체 없이 삭제하고 동의 기록은 아동의 개인정보 보유 기간까지 보관합니다.',
                    ),
                    _Body(
                      '현재 앱은 법정대리인 동의가 확인되지 않은 만 14세 미만 사용자의 프로필 등록을 완료하지 않습니다. 법정대리인은 아동의 개인정보에 대해 제9조의 권리를 대신 행사할 수 있습니다.',
                    ),
                  ],
                ),
                _PolicySection(
                  number: 11,
                  title: '안전성 확보 조치',
                  children: [
                    _Bullets([
                      'Android 앱 전용 저장소와 데이터베이스에 기록을 보관하고 앱 백업을 허용하지 않습니다.',
                      '센서·위치·건강 권한을 기능 수행에 필요한 시점에 요청하고 권한 철회 상태를 확인합니다.',
                      '휴대전화와 워치 사이 동기화가 끝난 원시 데이터는 정리하고 중복 전송을 방지합니다.',
                      'Google Maps 통신은 SDK가 제공하는 암호화된 연결을 사용합니다.',
                      '개인정보 접근 범위를 필요한 팀원으로 제한합니다.',
                    ]),
                  ],
                ),
                _PolicySection(
                  number: 12,
                  title: '개인정보 보호책임자와 열람청구 접수',
                  children: [
                    _ContactCard(),
                    _Body(
                      '개인정보 열람청구, 동의 철회, 고충처리와 만 14세 미만 법정대리인 동의 신청은 위 연락처로 접수합니다. 별도의 우편 접수처는 운영하지 않습니다.',
                    ),
                  ],
                ),
                _PolicySection(
                  number: 13,
                  title: '권익침해 구제 방법',
                  children: [
                    _Body('개인정보 침해에 관한 상담이나 분쟁 해결은 아래 기관에 신청할 수 있습니다.'),
                    _Bullets([
                      '개인정보분쟁조정위원회: 1833-6972 · www.kopico.go.kr',
                      '개인정보침해 신고센터: 국번 없이 118 · privacy.kisa.or.kr',
                      '대검찰청: 국번 없이 1301 · www.spo.go.kr',
                      '경찰청: 국번 없이 182 · ecrm.police.go.kr',
                    ]),
                  ],
                ),
                _PolicySection(
                  number: 14,
                  title: '처리방침의 변경',
                  children: [
                    _Body(
                      '이 처리방침의 내용이 바뀌면 시행일 7일 전부터 앱에서 안내합니다. 이용자 권리에 중대한 변경이 있거나 추가 동의가 필요한 경우에는 30일 전에 알리고 필요한 동의를 다시 받습니다.',
                    ),
                    _Bullets([
                      '공고일: 2026년 9월 16일',
                      '시행일: 2026년 9월 16일',
                      '개정 이력: 2026년 9월 16일 최초 제정',
                    ]),
                  ],
                ),
              ],
            ),
          ),
        ),
      ),
    ),
  );
}

class _PolicyIntro extends StatelessWidget {
  const _PolicyIntro();

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Text(
        'PaceOn 개인정보 처리방침',
        style: Theme.of(context).textTheme.headlineMedium
            ?.copyWith(fontWeight: FontWeight.w800, height: 1.25),
      ),
      const SizedBox(height: 12),
      const Text(
        '팀 isixs는 이용자의 개인정보를 소중히 다루며, 개인정보 보호법 등 관계 법령을 준수합니다. 이 처리방침은 PaceOn 모바일·워치 앱에서 어떤 정보를 왜 처리하는지 설명합니다.',
        style: TextStyle(fontSize: 16, height: 1.65),
      ),
      const SizedBox(height: 12),
      const Text(
        '최초 시행 · ${PrivacyPolicyScreen.effectiveDate}',
        style: TextStyle(
          color: HomeColors.secondary,
          fontWeight: FontWeight.w600,
        ),
      ),
    ],
  );
}

class _SummaryCard extends StatelessWidget {
  const _SummaryCard();

  @override
  Widget build(BuildContext context) => Container(
    padding: const EdgeInsets.all(20),
    decoration: BoxDecoration(
      color: HomeColors.lavender,
      borderRadius: BorderRadius.circular(24),
    ),
    child: const Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          '한눈에 보기',
          style: TextStyle(fontSize: 20, fontWeight: FontWeight.w800),
        ),
        SizedBox(height: 12),
        _SummaryRow(label: '저장 위치', value: '휴대전화·워치와 연결된 서비스 서버'),
        _SummaryRow(label: '주요 정보', value: '프로필, 러닝·심박·경로, 선택한 사진'),
        _SummaryRow(label: '제3자 제공', value: '없음'),
        _SummaryRow(label: '맞춤 광고', value: '없음'),
        _SummaryRow(label: '문의', value: 'contact@example.org'),
      ],
    ),
  );
}

class _SummaryRow extends StatelessWidget {
  const _SummaryRow({required this.label, required this.value});
  final String label, value;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 5),
    child: Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        SizedBox(
          width: 88,
          child: Text(
            label,
            style: const TextStyle(fontWeight: FontWeight.w700),
          ),
        ),
        Expanded(child: Text(value, style: const TextStyle(height: 1.45))),
      ],
    ),
  );
}

class _PolicySection extends StatelessWidget {
  const _PolicySection({
    required this.number,
    required this.title,
    required this.children,
  });
  final int number;
  final String title;
  final List<Widget> children;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(top: 32),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Semantics(
          header: true,
          child: Text(
            '제$number조 $title',
            style: Theme.of(context).textTheme.titleLarge
                ?.copyWith(fontWeight: FontWeight.w800, height: 1.35),
          ),
        ),
        const SizedBox(height: 14),
        ...children,
      ],
    ),
  );
}

class _Body extends StatelessWidget {
  const _Body(this.text);
  final String text;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(bottom: 12),
    child: Text(text, style: const TextStyle(fontSize: 15, height: 1.7)),
  );
}

class _Bullets extends StatelessWidget {
  const _Bullets(this.items);
  final List<String> items;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(bottom: 12),
    child: Column(
      children: [
        for (final item in items)
          Padding(
            padding: const EdgeInsets.only(bottom: 8),
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Padding(
                  padding: EdgeInsets.only(top: 7, right: 10),
                  child: DecoratedBox(
                    decoration: BoxDecoration(
                      color: HomeColors.primary,
                      shape: BoxShape.circle,
                    ),
                    child: SizedBox.square(dimension: 5),
                  ),
                ),
                Expanded(
                  child: Text(
                    item,
                    style: const TextStyle(fontSize: 15, height: 1.6),
                  ),
                ),
              ],
            ),
          ),
      ],
    ),
  );
}

class _DataGroup extends StatelessWidget {
  const _DataGroup({
    required this.label,
    required this.items,
    required this.purpose,
  });
  final String label, items, purpose;

  @override
  Widget build(BuildContext context) => _InfoCard(
    children: [
      Text(
        label,
        style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w800),
      ),
      const SizedBox(height: 8),
      Text(items, style: const TextStyle(height: 1.6)),
      const SizedBox(height: 8),
      Text(
        '이용 목적 · $purpose',
        style: const TextStyle(color: HomeColors.secondary, height: 1.55),
      ),
    ],
  );
}

class _Retention extends StatelessWidget {
  const _Retention({required this.data, required this.period});
  final String data, period;

  @override
  Widget build(BuildContext context) => _InfoCard(
    children: [
      Text(
        data,
        style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w800),
      ),
      const SizedBox(height: 8),
      Text(period, style: const TextStyle(height: 1.6)),
    ],
  );
}

class _InfoCard extends StatelessWidget {
  const _InfoCard({required this.children});
  final List<Widget> children;

  @override
  Widget build(BuildContext context) => Container(
    width: double.infinity,
    margin: const EdgeInsets.only(bottom: 12),
    padding: const EdgeInsets.all(16),
    decoration: BoxDecoration(
      color: Colors.white,
      borderRadius: BorderRadius.circular(18),
      border: Border.all(color: HomeColors.lavender),
    ),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: children,
    ),
  );
}

class _ContactCard extends StatelessWidget {
  const _ContactCard();

  @override
  Widget build(BuildContext context) => const _InfoCard(
    children: [
      Text(
        '개인정보 보호책임자',
        style: TextStyle(fontSize: 18, fontWeight: FontWeight.w800),
      ),
      SizedBox(height: 12),
      Text('성명 · 정시영', style: TextStyle(height: 1.7)),
      Text('직책 · 팀원', style: TextStyle(height: 1.7)),
      Text('운영 주체 · 팀 isixs', style: TextStyle(height: 1.7)),
      Text('전화 · 010-0000-0000', style: TextStyle(height: 1.7)),
      Text('이메일 · contact@example.org', style: TextStyle(height: 1.7)),
    ],
  );
}
