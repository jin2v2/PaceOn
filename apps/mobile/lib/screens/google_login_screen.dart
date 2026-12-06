import 'package:flutter/material.dart';
import 'package:flutter_svg/flutter_svg.dart';

import '../services/auth_session.dart';
import '../widgets/onboarding_design.dart';

class GoogleLoginScreen extends StatelessWidget {
  const GoogleLoginScreen({super.key, required this.session});

  final AuthSessionController session;

  @override
  Widget build(BuildContext context) => Scaffold(
    backgroundColor: OnboardingColors.background,
    body: SafeArea(
      child: LayoutBuilder(
        builder: (context, constraints) => SingleChildScrollView(
          child: Center(
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 390),
              child: ConstrainedBox(
                constraints: BoxConstraints(minHeight: constraints.maxHeight),
                child: Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 26),
                  child: Column(
                    mainAxisAlignment: MainAxisAlignment.center,
                    children: [
                      const SizedBox(height: 54),
                      const OnboardingLogo(),
                      const SizedBox(height: 28),
                      Image.asset(
                        'assets/pets/run_rabbit.png',
                        width: 238,
                        height: 238,
                        fit: BoxFit.contain,
                        semanticLabel: '달리는 러닝메이트 모모',
                      ),
                      const SizedBox(height: 18),
                      Text.rich(
                        const TextSpan(
                          children: [
                            TextSpan(text: '나에게 맞는 '),
                            TextSpan(
                              text: '페이스로',
                              style: TextStyle(color: Color(0xFF654AFF)),
                            ),
                          ],
                        ),
                        textAlign: TextAlign.center,
                        style: const TextStyle(
                          color: OnboardingColors.ink,
                          fontSize: 30,
                          height: 40 / 30,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                      const SizedBox(height: 14),
                      const Text(
                        '달린 기록이 다음 목표가 되는\n나의 러닝메이트, Pace On',
                        textAlign: TextAlign.center,
                        style: TextStyle(
                          color: Color(0xFF4D4F66),
                          fontSize: 16,
                          height: 24 / 16,
                        ),
                      ),
                      const SizedBox(height: 40),
                      if (session.error case final error?) ...[
                        Semantics(
                          liveRegion: true,
                          child: Text(
                            error,
                            textAlign: TextAlign.center,
                            style: TextStyle(
                              color: Theme.of(context).colorScheme.error,
                            ),
                          ),
                        ),
                        const SizedBox(height: 12),
                      ],
                      _GoogleLoginButton(session: session),
                      const SizedBox(height: 32),
                    ],
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    ),
  );
}

class _GoogleLoginButton extends StatelessWidget {
  const _GoogleLoginButton({required this.session});

  final AuthSessionController session;

  @override
  Widget build(BuildContext context) => Semantics(
    button: true,
    enabled: !session.busy,
    child: Material(
      color: Colors.white,
      borderRadius: BorderRadius.circular(32),
      child: InkWell(
        key: const Key('google-login-button'),
        onTap: session.busy ? null : session.signIn,
        borderRadius: BorderRadius.circular(32),
        child: Container(
          height: 64,
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(32),
            boxShadow: const [
              BoxShadow(
                color: Color(0x1F4D33B2),
                blurRadius: 18,
                offset: Offset(0, 8),
              ),
            ],
          ),
          child: Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              if (session.busy)
                const SizedBox.square(
                  dimension: 24,
                  child: CircularProgressIndicator(strokeWidth: 2),
                )
              else
                SvgPicture.asset(
                  'assets/onboard/google_g.svg',
                  width: 26,
                  height: 26,
                  semanticsLabel: 'Google',
                ),
              const SizedBox(width: 12),
              Text(
                session.busy ? 'Google 계정 확인 중' : 'Google 로그인',
                style: const TextStyle(
                  color: Color(0xFF0F1424),
                  fontSize: 18,
                  height: 26 / 18,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ],
          ),
        ),
      ),
    ),
  );
}
