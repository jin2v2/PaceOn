import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/app.dart';
import 'package:pacepet_flutter/models/home_data.dart';
import 'package:pacepet_flutter/screens/google_login_screen.dart';
import 'package:pacepet_flutter/screens/onboarding_screen.dart';
import 'package:pacepet_flutter/screens/home_screen.dart';
import 'package:pacepet_flutter/services/auth_session.dart';
import 'package:pacepet_flutter/services/home_repository.dart';
import 'package:pacepet_flutter/services/onboarding_repository.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';
import 'package:pacepet_flutter/services/paceon_backend_api.dart';

class _Credentials implements AuthCredentialStore {
  _Credentials({bool hasSession = true})
    : access = hasSession ? 'access' : null,
      refresh = hasSession ? 'refresh' : null;

  String? access;
  String? refresh;

  @override
  Future<String?> accessToken() async => access;

  @override
  Future<String?> refreshToken() async => refresh;

  @override
  Future<String> deviceId() async => 'device';

  @override
  Future<void> clear() async {
    access = null;
    refresh = null;
  }

  @override
  Future<void> save({
    required String accessToken,
    required String refreshToken,
  }) async {
    access = accessToken;
    refresh = refreshToken;
  }
}

class _Google implements GoogleIdTokenProvider {
  @override
  Future<String> authenticate() async => 'google';
}

class _RestorableGoogle
    implements GoogleIdTokenProvider, GoogleSessionProvider {
  int signOutCalls = 0;

  @override
  Future<String> authenticate() async => 'interactive-google';

  @override
  Future<String?> restoreAuthentication() async => 'restored-google';

  @override
  Future<void> signOut() async {
    signOutCalls++;
  }
}

class _AuthTransport implements JsonApiTransport {
  _AuthTransport({this.profileCompleted = false});

  final bool profileCompleted;
  int logoutStatusCode = 204;
  int logoutCalls = 0;
  Completer<void>? pendingLogout;

  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    if (uri.path == '/api/auth/logout') {
      logoutCalls++;
      await pendingLogout?.future;
      return ApiResponse(statusCode: logoutStatusCode, body: const {});
    }
    if (uri.path == '/api/auth/refresh' || uri.path == '/api/auth/google') {
      return ApiResponse(
        statusCode: 200,
        body: {
          'data': <String, dynamic>{
            'access_token': 'access',
            'refresh_token': 'refresh',
            'profile_completed': profileCompleted,
          },
        },
      );
    }
    return const ApiResponse(
      statusCode: 404,
      body: {
        'error': {'code': 'NOT_FOUND'},
      },
    );
  }
}

class _SetupRepository implements OnboardingRepository {
  OnboardingData data = const OnboardingData();
  int writes = 0;

  @override
  Future<OnboardingData> load() async => data;

  @override
  Future<void> save(OnboardingData value) async {
    data = value;
    writes++;
  }

  @override
  Future<void> openHealthGuide() async {}
}

class _CountingHomeRepository implements HomeRepository {
  int loads = 0;

  @override
  Future<HomeData> load() async {
    loads++;
    return HomeData(
      localDate: DateTime(2026, 9, 19),
      weeklyDistanceKm: 0,
      activityDates: const [],
      runner: null,
    );
  }
}

void _stubNativeChannels(WidgetTester tester) {
  final messenger = tester.binding.defaultBinaryMessenger;
  for (final name in [
    'com.isixs.paceon/running',
    'com.isixs.paceon/preferences',
    'com.isixs.paceon/run-audio',
    'com.isixs.paceon/wear-methods',
    'com.isixs.paceon/wear-events',
  ]) {
    final channel = MethodChannel(name);
    messenger.setMockMethodCallHandler(
      channel,
      (call) async => switch (call.method) {
        'isWatchConnected' => false,
        'loadInterval' => 1000,
        'listRuns' => <String>[],
        _ => null,
      },
    );
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
  }
}

void main() {
  Future<
    ({
      AuthSessionController session,
      _Credentials credentials,
      _RestorableGoogle google,
      _AuthTransport transport,
      _SetupRepository setup,
    })
  >
  openWelcome(WidgetTester tester) async {
    _stubNativeChannels(tester);
    final credentials = _Credentials();
    final google = _RestorableGoogle();
    final transport = _AuthTransport();
    final setup = _SetupRepository();
    final session = AuthSessionController(
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: credentials,
          transport: transport,
        ),
      ),
      google: google,
      credentials: credentials,
    );
    await tester.pumpWidget(
      PacePetApp(
        authSession: session,
        onboardingRepository: setup,
        homeRepository: SampleHomeRepository(scenario: HomeScenario.ready),
      ),
    );
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip('이전'));
    await tester.pumpAndSettle();
    expect(find.text('처음 시작하기'), findsOneWidget);
    expect(session.destination, AuthDestination.onboarding);
    expect(transport.logoutCalls, 0);
    return (
      session: session,
      credentials: credentials,
      google: google,
      transport: transport,
      setup: setup,
    );
  }

  for (final systemBack in [false, true]) {
    testWidgets(
      'welcome ${systemBack ? 'system back' : 'back button'} signs out and returns to login',
      (tester) async {
        final flow = await openWelcome(tester);

        if (systemBack) {
          await tester.binding.handlePopRoute();
        } else {
          await tester.tap(find.byTooltip('로그인 화면으로 돌아가기'));
        }
        await tester.pumpAndSettle();

        expect(find.byType(GoogleLoginScreen), findsOneWidget);
        expect(find.text('Google 로그인'), findsOneWidget);
        expect(find.byType(OnboardingScreen), findsNothing);
        expect(find.byType(HomeScreen), findsNothing);
        expect(flow.session.destination, AuthDestination.login);
        expect(flow.credentials.access, isNull);
        expect(flow.credentials.refresh, isNull);
        expect(flow.google.signOutCalls, 1);
        expect(flow.transport.logoutCalls, 1);
        expect(flow.setup.writes, 1);
        expect(flow.setup.data.setupComplete, isFalse);

        await tester.tap(find.text('Google 로그인'));
        await tester.pumpAndSettle();
        expect(flow.session.destination, AuthDestination.onboarding);
        expect(find.byType(OnboardingScreen), findsOneWidget);
        expect(find.byType(HomeScreen), findsNothing);
      },
    );
  }

  testWidgets(
    'welcome logout blocks repeated actions and allows retry on failure',
    (tester) async {
      final flow = await openWelcome(tester);
      flow.transport.logoutStatusCode = 503;
      flow.transport.pendingLogout = Completer<void>();
      await tester.tap(find.byTooltip('로그인 화면으로 돌아가기'));
      await tester.pump();
      expect(
        tester
            .widget<IconButton>(
              find.widgetWithIcon(IconButton, Icons.arrow_back_ios_new_rounded),
            )
            .onPressed,
        isNull,
      );
      await tester.binding.handlePopRoute();
      await tester.tap(find.byType(InkWell).last);
      await tester.pump();
      expect(flow.transport.logoutCalls, 1);
      expect(flow.setup.writes, 1);

      flow.transport.pendingLogout!.complete();
      await tester.pumpAndSettle();
      expect(find.text('로그아웃하지 못했어요. 다시 시도해 주세요.'), findsOneWidget);
      expect(flow.session.destination, AuthDestination.onboarding);
      expect(flow.credentials.access, 'access');
      expect(flow.credentials.refresh, 'refresh');
      expect(flow.google.signOutCalls, 0);

      flow.transport.logoutStatusCode = 204;
      await tester.tap(find.byTooltip('로그인 화면으로 돌아가기'));
      await tester.pumpAndSettle();
      expect(find.byType(GoogleLoginScreen), findsOneWidget);
      expect(flow.transport.logoutCalls, 2);
      expect(flow.google.signOutCalls, 1);
    },
  );

  testWidgets(
    'new OAuth account opens setup despite incompatible device data',
    (tester) async {
      _stubNativeChannels(tester);
      final credentials = _Credentials(hasSession: false);
      final session = AuthSessionController(
        api: PaceOnBackendApi(
          PaceOnApiClient(
            baseUri: Uri.parse('https://api.paceon.test'),
            tokenProvider: credentials,
            transport: _AuthTransport(),
          ),
        ),
        google: _Google(),
        credentials: credentials,
      );

      await tester.pumpWidget(
        PacePetApp(
          authSession: session,
          homeRepository: SampleHomeRepository(scenario: HomeScenario.ready),
        ),
      );
      await tester.pumpAndSettle();
      expect(session.destination, AuthDestination.login);

      await session.signIn();
      await tester.pumpAndSettle();

      expect(find.byType(OnboardingScreen), findsOneWidget);
      expect(find.text('처음 시작하기 · 1/7'), findsOneWidget);
      expect(
        find.text('처음 설정을 불러오지 못했어요. 저장된 정보를 유지한 채 다시 시도해주세요.'),
        findsNothing,
      );
    },
  );

  testWidgets(
    'saved OAuth session resumes setup while server profile is pending',
    (tester) async {
      _stubNativeChannels(tester);
      final credentials = _Credentials();
      final session = AuthSessionController(
        api: PaceOnBackendApi(
          PaceOnApiClient(
            baseUri: Uri.parse('https://api.paceon.test'),
            tokenProvider: credentials,
            transport: _AuthTransport(),
          ),
        ),
        google: _Google(),
        credentials: credentials,
      );

      await tester.pumpWidget(
        PacePetApp(
          authSession: session,
          homeRepository: SampleHomeRepository(scenario: HomeScenario.ready),
        ),
      );
      await tester.pumpAndSettle();

      expect(session.destination, AuthDestination.onboarding);
      expect(find.byType(HomeScreen), findsNothing);
      expect(find.byType(OnboardingScreen), findsOneWidget);
    },
  );

  testWidgets('completed OAuth account opens home after a fresh sign-in', (
    tester,
  ) async {
    _stubNativeChannels(tester);
    final credentials = _Credentials(hasSession: false);
    final session = AuthSessionController(
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: credentials,
          transport: _AuthTransport(profileCompleted: true),
        ),
      ),
      google: _Google(),
      credentials: credentials,
    );

    await tester.pumpWidget(
      PacePetApp(
        authSession: session,
        homeRepository: SampleHomeRepository(scenario: HomeScenario.ready),
      ),
    );
    await tester.pumpAndSettle();
    await session.signIn();
    await tester.pumpAndSettle();

    expect(session.destination, AuthDestination.home);
    expect(find.byType(HomeScreen), findsOneWidget);
    expect(find.byType(OnboardingScreen), findsNothing);
  });

  testWidgets('previous Google session bypasses the login page', (
    tester,
  ) async {
    _stubNativeChannels(tester);
    final credentials = _Credentials(hasSession: false);
    final session = AuthSessionController(
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: credentials,
          transport: _AuthTransport(profileCompleted: true),
        ),
      ),
      google: _RestorableGoogle(),
      credentials: credentials,
    );

    await tester.pumpWidget(
      PacePetApp(
        authSession: session,
        homeRepository: SampleHomeRepository(scenario: HomeScenario.ready),
      ),
    );
    await tester.pumpAndSettle();

    expect(session.destination, AuthDestination.home);
    expect(find.byType(GoogleLoginScreen), findsNothing);
    expect(find.byType(HomeScreen), findsOneWidget);
  });

  testWidgets('restored authentication refreshes initially local home data', (
    tester,
  ) async {
    _stubNativeChannels(tester);
    final credentials = _Credentials();
    final home = _CountingHomeRepository();
    final session = AuthSessionController(
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: credentials,
          transport: _AuthTransport(profileCompleted: true),
        ),
      ),
      google: _Google(),
      credentials: credentials,
    );

    await tester.pumpWidget(
      PacePetApp(authSession: session, homeRepository: home),
    );
    await tester.pumpAndSettle();

    expect(session.destination, AuthDestination.home);
    expect(home.loads, greaterThanOrEqualTo(2));
  });
}
