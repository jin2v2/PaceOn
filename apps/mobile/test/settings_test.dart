import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/services/auth_session.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';
import 'package:pacepet_flutter/services/paceon_backend_api.dart';
import 'package:pacepet_flutter/screens/settings_screen.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';

import 'running_test.dart'
    show MemoryRunStore, FakeRunningWatch, MemorySensorConsentRepository;
import 'running_audio_map_test.dart' show MemoryAudioSettings;
import 'support/completed_onboarding_repository.dart';

class _AccountCredentials implements AuthCredentialStore {
  String? access = 'access', refresh = 'refresh';
  @override
  Future<String?> accessToken() async => access;
  @override
  Future<String?> refreshToken() async => refresh;
  @override
  Future<String> deviceId() async => '00000000-0000-4000-8000-000000000001';
  @override
  Future<void> save({
    required String accessToken,
    required String refreshToken,
  }) async {
    access = accessToken;
    refresh = refreshToken;
  }

  @override
  Future<void> clear() async {
    access = null;
    refresh = null;
  }
}

class _AccountTransport implements JsonApiTransport {
  final paths = <String>[];
  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    paths.add('$method ${uri.path}');
    return const ApiResponse(statusCode: 204, body: null);
  }
}

class _UnusedGoogle implements GoogleIdTokenProvider {
  @override
  Future<String> authenticate() async => throw StateError('unused');
}

void main() {
  late RunningController controller;
  late MemoryAudioSettings audio;
  setUpAll(() async {
    await (FontLoader(
      'Pretendard',
    )..addFont(rootBundle.load('assets/fonts/Pretendard-Regular.otf'))).load();
    await (FontLoader(
      'MaterialIcons',
    )..addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'))).load();
  });
  Future<void> open(
    WidgetTester tester, {
    Size size = const Size(412, 892),
    double scale = 1,
    AuthSessionController? authSession,
  }) async {
    audio = MemoryAudioSettings();
    final watch = FakeRunningWatch();
    controller = RunningController(
      watch: watch,
      store: MemoryRunStore(),
      audioSettings: audio,
      consentRepository: MemorySensorConsentRepository(),
    );
    await controller.initialize();
    addTearDown(controller.dispose);
    addTearDown(watch.stream.close);
    await tester.binding.setSurfaceSize(size);
    tester.platformDispatcher.textScaleFactorTestValue = scale;
    addTearDown(() {
      tester.binding.setSurfaceSize(null);
      tester.platformDispatcher.clearTextScaleFactorTestValue();
    });
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: SettingsScreen(
          controller: controller,
          authSession: authSession,
          onboardingRepository: CompletedOnboardingRepository(),
        ),
      ),
    );
    await tester.pumpAndSettle();
  }

  testWidgets('account settings calls logout and confirms withdrawal', (
    tester,
  ) async {
    final transport = _AccountTransport();
    final credentials = _AccountCredentials();
    final auth = AuthSessionController(
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: credentials,
          transport: transport,
        ),
      ),
      google: _UnusedGoogle(),
      credentials: credentials,
    );
    addTearDown(auth.dispose);
    await open(tester, authSession: auth);
    await tester.tap(find.text('계정 및 데이터 관리'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('회원 탈퇴'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('취소'));
    await tester.pumpAndSettle();
    expect(transport.paths, isEmpty);
    await tester.tap(find.text('로그아웃'));
    await tester.pumpAndSettle();
    expect(transport.paths, ['POST /api/auth/logout']);
    expect(credentials.access, isNull);

    credentials.access = 'access';
    credentials.refresh = 'refresh';
    await tester.tap(find.text('계정 및 데이터 관리'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('회원 탈퇴'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('탈퇴하기'));
    await tester.pumpAndSettle();
    expect(transport.paths.last, 'DELETE /api/users/me');
    expect(credentials.access, isNull);
  });

  Future<void> selectInterval(WidgetTester tester, int index) async {
    final slider = find.byKey(const ValueKey('settings-audio-interval-slider'));
    final rect = tester.getRect(slider);
    await tester.tapAt(
      Offset(rect.left + 24 + (rect.width - 48) * index / 3, rect.center.dy),
    );
    await tester.pumpAndSettle();
  }

  testWidgets('settings and audio visuals', (tester) async {
    await open(tester);
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/settings.png'),
    );
    await tester.tap(find.text('음성 안내'));
    await tester.pumpAndSettle();
    await expectLater(
      find.byType(Scaffold).last,
      matchesGoldenFile('goldens/settings_audio.png'),
    );
  });

  testWidgets('audio draft is discarded on back and persisted on save', (
    tester,
  ) async {
    await open(tester);
    await tester.tap(find.text('음성 안내'));
    await tester.pumpAndSettle();
    await selectInterval(tester, 2);
    expect(controller.audioIntervalMeters, 1000);
    await tester.tap(find.byTooltip('뒤로'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('음성 안내'));
    await tester.pumpAndSettle();
    await selectInterval(tester, 3);
    await tester.tap(find.text('저장'));
    await tester.pumpAndSettle();
    expect(controller.audioIntervalMeters, 5000);
    expect(find.text('켜짐 · 5km'), findsOneWidget);
    await tester.tap(find.text('음성 안내'));
    await tester.pumpAndSettle();
    await tester.tap(find.byType(Switch));
    await tester.pumpAndSettle();
    await tester.tap(find.text('저장'));
    await tester.pumpAndSettle();
    expect(controller.audioIntervalMeters, 0);
  });

  testWidgets('privacy policy is linked and contains required disclosures', (
    tester,
  ) async {
    await open(tester);
    await tester.scrollUntilVisible(find.text('개인정보 처리방침'), 240);
    await tester.tap(find.text('개인정보 처리방침'));
    await tester.pumpAndSettle();

    expect(find.text('PaceOn 개인정보 처리방침'), findsOneWidget);
    final policyScroll = find.byType(Scrollable).last;
    await tester.scrollUntilVisible(
      find.textContaining('Google LLC'),
      500,
      scrollable: policyScroll,
    );
    expect(find.textContaining('Google LLC'), findsOneWidget);
    await tester.scrollUntilVisible(
      find.textContaining('만 14세 미만 아동의 개인정보 처리'),
      500,
      scrollable: policyScroll,
    );
    expect(find.textContaining('만 14세 미만 아동의 개인정보 처리'), findsOneWidget);
    await tester.scrollUntilVisible(
      find.text('성명 · 정시영'),
      500,
      scrollable: policyScroll,
    );
    expect(find.text('성명 · 정시영'), findsOneWidget);
    await tester.scrollUntilVisible(
      find.textContaining('2026년 9월 16일 최초 제정'),
      500,
      scrollable: policyScroll,
    );
    expect(find.textContaining('2026년 9월 16일 최초 제정'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'privacy policy remains readable on a small screen with large text',
    (tester) async {
      await open(tester, size: const Size(320, 568), scale: 1.5);
      await tester.scrollUntilVisible(find.text('개인정보 처리방침'), 240);
      await tester.tap(find.text('개인정보 처리방침'));
      await tester.pumpAndSettle();
      await tester.scrollUntilVisible(
        find.textContaining('제12조 개인정보 보호책임자'),
        500,
        scrollable: find.byType(Scrollable).last,
      );
      expect(find.textContaining('010-0000-0000'), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets('failed audio save preserves preference and allows retry', (
    tester,
  ) async {
    await open(tester);
    await tester.tap(find.text('음성 안내'));
    await tester.pumpAndSettle();
    await selectInterval(tester, 2);
    audio.fail = true;
    await tester.tap(find.text('저장'));
    await tester.pumpAndSettle();
    expect(controller.audioIntervalMeters, 1000);
    expect(find.textContaining('저장하지 못했어요'), findsOneWidget);
    audio.fail = false;
    await tester.tap(find.text('저장'));
    await tester.pumpAndSettle();
    expect(audio.value, 3000);
    expect(find.text('켜짐 · 3km'), findsOneWidget);
  });

  for (final size in [const Size(320, 568), const Size(740, 360)]) {
    testWidgets('settings accessible at $size with large text', (tester) async {
      await open(tester, size: size, scale: 1.5);
      await tester.scrollUntilVisible(find.text('권한 상태'), 200);
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.text('권한 상태'));
      await tester.tap(find.text('권한 상태'));
      await tester.pumpAndSettle();
      expect(find.text('센서 데이터 동의'), findsOneWidget);
      expect(tester.takeException(), isNull);
      await tester.tap(find.byTooltip('뒤로'));
      await tester.pumpAndSettle();
      await tester.scrollUntilVisible(find.text('음성 안내'), -200);
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.text('음성 안내'));
      await tester.tap(find.text('음성 안내'));
      await tester.pumpAndSettle();
      await tester.scrollUntilVisible(
        find.text('5km'),
        160,
        scrollable: find.byType(Scrollable).last,
      );
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
    });
  }
}
