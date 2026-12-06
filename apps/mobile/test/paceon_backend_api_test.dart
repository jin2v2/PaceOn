import 'package:flutter_test/flutter_test.dart';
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

class _MutableTokenProvider implements ApiTokenProvider {
  _MutableTokenProvider(this.token);

  String? token;

  @override
  Future<String?> accessToken() async => token;
}

void main() {
  late _Transport transport;
  late PaceOnBackendApi api;

  setUp(() {
    transport = _Transport();
    api = PaceOnBackendApi(
      PaceOnApiClient(
        baseUri: Uri.parse('https://api.paceon.test/v1'),
        tokenProvider: const StaticApiTokenProvider('jwt'),
        transport: transport,
      ),
    );
  });

  test(
    'Google login is unauthenticated and follows the request schema',
    () async {
      transport.responses.add(
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'access_token': 'a',
              'refresh_token': 'r',
              'token_type': 'Bearer',
              'expires_in': 1800,
            },
          },
        ),
      );

      await api.googleLogin(idToken: 'google-token', deviceId: 'device-1');

      final request = transport.requests.single;
      expect(
        request.uri.toString(),
        'https://api.paceon.test/v1/api/auth/google',
      );
      expect(request.headers, isNot(contains('Authorization')));
      expect(request.body, {
        'id_token': 'google-token',
        'device_id': 'device-1',
        'platform': 'ANDROID',
      });
    },
  );

  test('bootstrap host response is rejected as unavailable', () async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 200,
        body: {
          'service': 'paceon-api',
          'environment': 'development',
          'status': 'bootstrap',
        },
      ),
    );

    await expectLater(
      api.googleLogin(idToken: 'google-token', deviceId: 'device-1'),
      throwsA(
        isA<PaceOnApiException>().having(
          (error) => error.code,
          'code',
          'SERVER_BOOTSTRAP',
        ),
      ),
    );
  });

  test(
    'user profile contract uses the documented endpoints and fields',
    () async {
      transport.responses.addAll([
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {'available': true},
          },
        ),
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'nickname': '러너1',
              'birth_year': 2000,
              'height_cm': 170.5,
              'weight_kg': 65.2,
              'profile_completed': true,
              'heart_rate_consent': true,
            },
          },
        ),
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {'nickname': '새러너', 'updated_at': '2026-09-19T00:00:00Z'},
          },
        ),
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'nickname': '새러너',
              'birth_year': 1999,
              'height_cm': 171.0,
              'weight_kg': 66.0,
              'profile_completed': true,
              'heart_rate_consent': true,
            },
          },
        ),
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {'granted': false, 'updated_at': '2026-09-19T00:00:00Z'},
          },
        ),
      ]);

      expect(await api.nicknameAvailable('러너1'), isTrue);
      await api.completeProfile(
        nickname: '러너1',
        birthYear: 2000,
        heightCm: 170.5,
        weightKg: 65.2,
        heartRateConsent: true,
      );
      await api.updateNickname('새러너');
      await api.updateBodyProfile(birthYear: 1999, heightCm: 171, weightKg: 66);
      await api.updateHeartRateConsent(false);

      expect(transport.requests[0].method, 'GET');
      expect(
        transport.requests[0].uri.path,
        '/v1/api/users/nickname/availability',
      );
      expect(transport.requests[0].uri.queryParameters, {'nickname': '러너1'});
      expect(transport.requests[1].method, 'PUT');
      expect(transport.requests[1].uri.path, '/v1/api/users/me/profile');
      expect(transport.requests[1].body, {
        'nickname': '러너1',
        'birth_year': 2000,
        'height_cm': 170.5,
        'weight_kg': 65.2,
        'heart_rate_consent': true,
      });
      expect(transport.requests[1].headers['Authorization'], 'Bearer jwt');
      expect(transport.requests[2].method, 'PATCH');
      expect(transport.requests[2].uri.path, '/v1/api/users/me/nickname');
      expect(transport.requests[2].body, {'nickname': '새러너'});
      expect(transport.requests[3].uri.path, '/v1/api/users/me/body-profile');
      expect(transport.requests[3].body, {
        'birth_year': 1999,
        'height_cm': 171.0,
        'weight_kg': 66.0,
      });
      expect(
        transport.requests[4].uri.path,
        '/v1/api/users/me/consents/heart-rate',
      );
      expect(transport.requests[4].body, {'granted': false});
    },
  );

  test('ranking query and bearer header are encoded', () async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 200,
        body: {
          'data': {
            'week_start': '2026-09-14T00:00:00+09:00',
            'week_end': '2026-09-20T23:59:59+09:00',
            'metric': 'PACE',
            'selected_tier': 3,
            'my_tier': 3,
            'top': <Object>[],
            'neighbors': <Object>[],
          },
        },
      ),
    );

    await api.weeklyRanking(metric: 'PACE', tier: 3);

    final request = transport.requests.single;
    expect(request.uri.path, '/v1/api/rankings/weekly/current');
    expect(request.uri.queryParameters, {'metric': 'PACE', 'tier': '3'});
    expect(request.headers['Authorization'], 'Bearer jwt');
  });

  test('destructive and event calls send idempotency keys', () async {
    transport.responses.addAll([
      const ApiResponse(statusCode: 204, body: null),
      const ApiResponse(
        statusCode: 201,
        body: {
          'data': {'run_id': 'run', 'accepted_count': 1},
        },
      ),
    ]);

    await api.withdraw(idempotencyKey: 'withdraw-1');
    await api.postPhoneEvents('run', [
      {'occurred_at_ms': 1789527600000, 'event_type': 'APP_FOREGROUND'},
    ], idempotencyKey: 'events-1');

    expect(transport.requests[0].headers['Idempotency-Key'], 'withdraw-1');
    expect(transport.requests[1].headers['Idempotency-Key'], 'events-1');
  });

  test('badge catalog is authenticated and maps progress items', () async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 200,
        body: {
          'data': {
            'items': [
              {
                'badge_code': 'FIRST_RUN',
                'category': 'DISTANCE',
                'name': '첫걸음',
                'description': '첫 유효 러닝을 완료했어요.',
                'criteria_type': 'RUN_COUNT',
                'criteria_params': {'target_value': 1, 'unit': 'COUNT'},
                'current_value': 1,
                'earned': true,
                'earned_at': '2026-09-18T01:02:03Z',
              },
            ],
          },
        },
      ),
    );

    final badges = await api.badges();

    expect(badges.single['badge_code'], 'FIRST_RUN');
    expect(badges.single['current_value'], 1);
    expect(badges.single['earned'], isTrue);
    expect(transport.requests.single.uri.path, '/v1/api/badges');
    expect(transport.requests.single.headers['Authorization'], 'Bearer jwt');
  });

  test('badge catalog reads the latest token for every request', () async {
    final tokenProvider = _MutableTokenProvider('jwt-before-refresh');
    final refreshTransport = _Transport();
    final refreshApi = PaceOnBackendApi(
      PaceOnApiClient(
        baseUri: Uri.parse('https://api.paceon.test/v1'),
        tokenProvider: tokenProvider,
        transport: refreshTransport,
      ),
    );
    const response = ApiResponse(
      statusCode: 200,
      body: {
        'data': {'items': <Object>[]},
      },
    );
    refreshTransport.responses.addAll([response, response]);

    await refreshApi.badges();
    tokenProvider.token = 'jwt-after-refresh';
    await refreshApi.badges();

    expect(
      refreshTransport.requests.map(
        (request) => request.headers['Authorization'],
      ),
      ['Bearer jwt-before-refresh', 'Bearer jwt-after-refresh'],
    );
  });

  test(
    'authenticated request refreshes a missing access token first',
    () async {
      final tokenProvider = _MutableTokenProvider(null);
      final refreshTransport = _Transport()
        ..responses.add(
          const ApiResponse(
            statusCode: 200,
            body: {
              'data': {'items': <Object>[]},
            },
          ),
        );
      final client = PaceOnApiClient(
        baseUri: Uri.parse('https://api.paceon.test/v1'),
        tokenProvider: tokenProvider,
        transport: refreshTransport,
      );
      var refreshCount = 0;
      client.refreshAccessToken = (failedToken) async {
        expect(failedToken, isEmpty);
        refreshCount += 1;
        tokenProvider.token = 'restored-jwt';
        return 'restored-jwt';
      };

      await PaceOnBackendApi(client).badges();

      expect(refreshCount, 1);
      expect(refreshTransport.requests, hasLength(1));
      expect(
        refreshTransport.requests.single.headers['Authorization'],
        'Bearer restored-jwt',
      );
    },
  );

  test('badge catalog rejects malformed progress items', () async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 200,
        body: {
          'data': {
            'items': [
              {'badge_code': 'FIRST_RUN', 'name': '첫걸음', 'earned': true},
            ],
          },
        },
      ),
    );

    await expectLater(api.badges(), throwsFormatException);
  });

  test('badge catalog rejects a missing items array', () async {
    transport.responses.add(
      const ApiResponse(statusCode: 200, body: {'data': <String, Object>{}}),
    );

    await expectLater(api.badges(), throwsFormatException);
  });

  test(
    'new run badges are authenticated and map the response contract',
    () async {
      transport.responses.add(
        const ApiResponse(
          statusCode: 200,
          body: {
            'data': {
              'run_id': 'run-150',
              'badges': [
                {
                  'badge_code': 'FIRST_RUN',
                  'name': '첫걸음',
                  'category': 'RUN',
                  'earned_at': '2026-09-18T01:02:03Z',
                },
              ],
            },
          },
        ),
      );

      final badges = await api.newBadges('run-150');

      expect(badges.single['badge_code'], 'FIRST_RUN');
      final request = transport.requests.single;
      expect(request.method, 'GET');
      expect(request.uri.path, '/v1/api/runs/run-150/badges/new');
      expect(request.headers['Authorization'], 'Bearer jwt');
      expect(request.body, isNull);
    },
  );

  test('new run badges reject a response for another run', () async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 200,
        body: {
          'data': {'run_id': 'another-run', 'badges': <Object>[]},
        },
      ),
    );

    await expectLater(api.newBadges('run-150'), throwsFormatException);
  });

  test('new run badges reject malformed badge items', () async {
    transport.responses.add(
      const ApiResponse(
        statusCode: 200,
        body: {
          'data': {
            'run_id': 'run-150',
            'badges': [
              {
                'badge_code': 'FIRST_RUN',
                'name': '첫걸음',
                'category': 'RUN',
                'earned_at': 'not-a-timestamp',
              },
            ],
          },
        },
      ),
    );

    await expectLater(api.newBadges('run-150'), throwsFormatException);
  });
}
