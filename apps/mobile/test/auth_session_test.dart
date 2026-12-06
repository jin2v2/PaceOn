import 'package:flutter_test/flutter_test.dart';
import 'package:google_sign_in/google_sign_in.dart';
import 'package:pacepet_flutter/services/auth_session.dart';
import 'package:pacepet_flutter/services/openapi_running_api.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';
import 'package:pacepet_flutter/services/paceon_backend_api.dart';

class _Request {
  const _Request(this.method, this.uri, this.headers, this.body);

  final String method;
  final Uri uri;
  final Map<String, String> headers;
  final Object? body;
}

class _Transport implements JsonApiTransport {
  final requests = <_Request>[];
  final responses = <ApiResponse>[];

  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    requests.add(_Request(method, uri, Map.of(headers), body));
    return responses.removeAt(0);
  }
}

class _Credentials implements AuthCredentialStore {
  String? access;
  String? refresh;
  static const device = '00000000-0000-4000-8000-000000000001';

  @override
  Future<String?> accessToken() async => access;

  @override
  Future<String?> refreshToken() async => refresh;

  @override
  Future<void> clear() async {
    access = null;
    refresh = null;
  }

  @override
  Future<String> deviceId() async => device;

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
  _Google(this.token);

  final String token;
  var calls = 0;
  Object? failure;

  @override
  Future<String> authenticate() async {
    calls += 1;
    if (failure case final error?) throw error;
    return token;
  }
}

class _RestorableGoogle extends _Google implements GoogleSessionProvider {
  _RestorableGoogle(super.token, {this.restoredToken});

  String? restoredToken;
  int restoreCalls = 0;
  int signOutCalls = 0;

  @override
  Future<String?> restoreAuthentication() async {
    restoreCalls += 1;
    return restoredToken;
  }

  @override
  Future<void> signOut() async {
    signOutCalls += 1;
    restoredToken = null;
  }
}

void main() {
  late _Transport transport;
  late _Credentials credentials;
  late _Google google;
  late AuthSessionController session;

  setUp(() {
    transport = _Transport();
    credentials = _Credentials();
    google = _Google('google-id-token');
    session = AuthSessionController(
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
  });

  test(
    'an existing authenticated account with a completed profile opens home',
    () async {
      credentials.access = 'stored-access-token';
      credentials.refresh = 'stored-refresh-token';
      transport.responses.add(
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'access_token': 'new-access-token',
              'refresh_token': 'new-refresh-token',
              'profile_completed': true,
            },
          },
        ),
      );

      await session.restore();

      expect(session.destination, AuthDestination.home);
      expect(google.calls, 0);
      expect(transport.requests.single.uri.path, '/api/auth/refresh');
      expect(
        transport.requests.single.headers,
        isNot(contains('Authorization')),
      );
      expect(credentials.access, 'new-access-token');
    },
  );

  test('saved OAuth session resumes incomplete profile setup', () async {
    credentials.access = 'stored-access-token';
    credentials.refresh = 'stored-refresh-token';
    transport.responses.add(
      const ApiResponse(
        statusCode: 200,
        body: {
          'data': {
            'access_token': 'new-access-token',
            'refresh_token': 'new-refresh-token',
            'profile_completed': false,
          },
        },
      ),
    );

    await session.restore();

    expect(session.destination, AuthDestination.onboarding);
    expect(google.calls, 0);
    expect(transport.requests.single.uri.path, '/api/auth/refresh');

    transport.responses.add(
      const ApiResponse(
        statusCode: 200,
        body: {
          'data': {
            'access_token': 'renewed-access-token',
            'refresh_token': 'renewed-refresh-token',
            'profile_completed': false,
          },
        },
      ),
    );
    expect(
      await session.refreshAccessToken('new-access-token'),
      'renewed-access-token',
    );
    expect(session.destination, AuthDestination.onboarding);
  });

  test(
    'refresh token restores the account even without an access token',
    () async {
      credentials.refresh = 'stored-refresh-token';
      transport.responses.add(
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'access_token': 'new-access-token',
              'refresh_token': 'new-refresh-token',
              'profile_completed': true,
            },
          },
        ),
      );

      await session.restore();

      expect(session.destination, AuthDestination.home);
      expect(transport.requests.single.uri.path, '/api/auth/refresh');
      expect(google.calls, 0);
    },
  );

  test(
    'previous Google session signs in before showing the login page',
    () async {
      final restorableGoogle = _RestorableGoogle(
        'interactive-token',
        restoredToken: 'restored-google-token',
      );
      session = AuthSessionController(
        api: PaceOnBackendApi(
          PaceOnApiClient(
            baseUri: Uri.parse('https://api.paceon.test'),
            tokenProvider: credentials,
            transport: transport,
          ),
        ),
        google: restorableGoogle,
        credentials: credentials,
      );
      transport.responses.add(
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'access_token': 'restored-access-token',
              'refresh_token': 'restored-refresh-token',
              'profile_completed': true,
            },
          },
        ),
      );

      await session.restore();

      expect(restorableGoogle.restoreCalls, 1);
      expect(restorableGoogle.calls, 0);
      expect(session.destination, AuthDestination.home);
      expect(transport.requests.single.uri.path, '/api/auth/google');
      expect(transport.requests.single.body, {
        'id_token': 'restored-google-token',
        'device_id': _Credentials.device,
        'platform': 'ANDROID',
      });
      expect(credentials.access, 'restored-access-token');
    },
  );

  test('no previous Google session leaves the login page available', () async {
    final restorableGoogle = _RestorableGoogle('interactive-token');
    session = AuthSessionController(
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: credentials,
          transport: transport,
        ),
      ),
      google: restorableGoogle,
      credentials: credentials,
    );

    await session.restore();

    expect(restorableGoogle.restoreCalls, 1);
    expect(session.destination, AuthDestination.login);
    expect(session.error, isNull);
    expect(transport.requests, isEmpty);
  });

  test(
    'a new Google account receives tokens then starts profile setup',
    () async {
      transport.responses.addAll([
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'access_token': 'access-token',
              'refresh_token': 'refresh-token',
              'profile_completed': false,
            },
          },
        ),
      ]);

      await session.signIn();

      expect(session.destination, AuthDestination.onboarding);
      expect(credentials.access, 'access-token');
      expect(credentials.refresh, 'refresh-token');
      expect(google.calls, 1);
      expect(transport.requests[0].uri.path, '/api/auth/google');
      expect(transport.requests[0].headers, isNot(contains('Authorization')));
      expect(transport.requests[0].body, {
        'id_token': 'google-id-token',
        'device_id': '00000000-0000-4000-8000-000000000001',
        'platform': 'ANDROID',
      });
      expect(transport.requests, hasLength(1));
    },
  );

  test(
    'a running API created before login uses signed-in and refreshed tokens',
    () async {
      const runId = '11111111-1111-4111-8111-111111111111';
      final running = OpenApiRunningApi(session.api.client);
      transport.responses.addAll([
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'access_token': 'first-access-token',
              'refresh_token': 'first-refresh-token',
              'profile_completed': false,
            },
          },
        ),
        const ApiResponse(
          statusCode: 401,
          body: {
            'error': {'code': 'TOKEN_EXPIRED'},
          },
        ),
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'access_token': 'refreshed-access-token',
              'refresh_token': 'refreshed-refresh-token',
              'profile_completed': false,
            },
          },
        ),
        const ApiResponse(
          statusCode: 201,
          body: {
            'data': {
              'run_id': runId,
              'run_type': 'TEST_6MIN',
              'status': 'CREATED',
              'created_at': '2026-09-16T00:00:00Z',
            },
          },
        ),
      ]);

      await session.signIn();
      final registered = await running.register(runId, {
        'goal': {'test': 'effort6', 'prescriptionId': null},
      });

      expect(registered, runId);
      expect(transport.requests.map((request) => request.uri.path), [
        '/api/auth/google',
        '/api/runs',
        '/api/auth/refresh',
        '/api/runs',
      ]);
      expect(
        transport.requests[1].headers['Authorization'],
        'Bearer first-access-token',
      );
      expect(
        transport.requests[3].headers['Authorization'],
        'Bearer refreshed-access-token',
      );
      expect(transport.requests[3].headers['Idempotency-Key'], runId);
    },
  );

  test(
    'restore refreshes the stored session and reads profile status',
    () async {
      credentials.access = 'expired';
      credentials.refresh = 'old-refresh';
      transport.responses.addAll([
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'access_token': 'new-access',
              'refresh_token': 'new-refresh',
              'profile_completed': true,
            },
          },
        ),
      ]);

      await session.restore();

      expect(session.destination, AuthDestination.home);
      expect(credentials.access, 'new-access');
      expect(credentials.refresh, 'new-refresh');
      expect(transport.requests.map((request) => request.uri.path), [
        '/api/auth/refresh',
      ]);
      expect(
        transport.requests.single.headers,
        isNot(contains('Authorization')),
      );
      expect(transport.requests.single.body, {
        'refresh_token': 'old-refresh',
        'device_id': _Credentials.device,
      });
    },
  );

  test('a temporary refresh failure keeps stored credentials', () async {
    credentials.access = 'stored-access';
    credentials.refresh = 'stored-refresh';
    transport.responses.add(const ApiResponse(statusCode: 503, body: null));

    await session.restore();

    expect(session.destination, AuthDestination.login);
    expect(credentials.access, 'stored-access');
    expect(credentials.refresh, 'stored-refresh');
    expect(session.error, isNotNull);
  });

  test(
    'Google configuration errors are not reported as network failures',
    () async {
      google.failure = const GoogleSignInException(
        code: GoogleSignInExceptionCode.clientConfigurationError,
      );

      await session.signIn();

      expect(session.error, contains('설정'));
      expect(transport.requests, isEmpty);
    },
  );

  test('account reauth failure is visible after the picker closes', () async {
    google.failure = const GoogleSignInException(
      code: GoogleSignInExceptionCode.canceled,
      description: '[16] Account reauth failed.',
    );

    await session.signIn();

    expect(session.error, contains('재인증에 실패'));
    expect(session.error, contains('16'));
    expect(transport.requests, isEmpty);
  });

  test('bootstrap host response explains unavailable server', () async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 200,
        body: {'service': 'paceon-api', 'status': 'bootstrap'},
      ),
    );

    await session.signIn();

    expect(session.error, contains('서버 연결'));
    expect(credentials.access, isNull);
    expect(credentials.refresh, isNull);
  });

  test('logout revokes the session before clearing local tokens', () async {
    final restorableGoogle = _RestorableGoogle(
      'interactive-token',
      restoredToken: 'restored-token',
    );
    session = AuthSessionController(
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: credentials,
          transport: transport,
        ),
      ),
      google: restorableGoogle,
      credentials: credentials,
    );
    credentials.access = 'access';
    credentials.refresh = 'refresh';
    transport.responses.add(const ApiResponse(statusCode: 204, body: null));

    expect(await session.logout(), isTrue);
    expect(transport.requests.single.uri.path, '/api/auth/logout');
    expect(transport.requests.single.headers['Authorization'], 'Bearer access');
    expect(transport.requests.single.body, {
      'refresh_token': 'refresh',
      'device_id': _Credentials.device,
    });
    expect(credentials.access, isNull);
    expect(credentials.refresh, isNull);
    expect(session.destination, AuthDestination.login);
    expect(restorableGoogle.signOutCalls, 1);
  });

  test(
    'withdrawal failure retains tokens and reuses its idempotency key',
    () async {
      credentials.access = 'access';
      credentials.refresh = 'refresh';
      transport.responses.addAll([
        const ApiResponse(statusCode: 503, body: null),
        const ApiResponse(statusCode: 204, body: null),
      ]);

      expect(await session.withdraw(), isFalse);
      expect(credentials.access, 'access');
      expect(await session.withdraw(), isTrue);
      expect(transport.requests.map((request) => request.uri.path), [
        '/api/users/me',
        '/api/users/me',
      ]);
      expect(transport.requests[0].method, 'DELETE');
      expect(
        transport.requests[0].headers['Idempotency-Key'],
        transport.requests[1].headers['Idempotency-Key'],
      );
      expect(credentials.access, isNull);
    },
  );
}
