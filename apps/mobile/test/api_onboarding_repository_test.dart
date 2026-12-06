import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/services/api_onboarding_repository.dart';
import 'package:pacepet_flutter/services/onboarding_repository.dart';
import 'package:pacepet_flutter/services/local_account_store.dart';
import 'package:pacepet_flutter/services/local_onboarding_repository.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';
import 'package:pacepet_flutter/services/paceon_backend_api.dart';

class _OfflineTransport implements JsonApiTransport {
  int requests = 0;

  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    requests++;
    throw StateError('offline');
  }
}

class _ProfileTransport implements JsonApiTransport {
  _ProfileTransport({this.completed = true});
  final bool completed;
  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async => ApiResponse(
    statusCode: 200,
    body: {
      'data': {
        'profile_completed': completed,
        'nickname': 'runner',
        'birth_year': 1997,
        'height_cm': 170,
        'weight_kg': 65,
      },
    },
  );
}

class _UpdatingProfileTransport implements JsonApiTransport {
  String nickname = 'runner';
  int birthYear = 1997;
  double heightCm = 170;
  double weightKg = 65;
  final requests = <String>[];
  final bodies = <Map<String, dynamic>?>[];

  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    requests.add('$method ${uri.path}');
    final json = body as Map<String, dynamic>?;
    bodies.add(json);
    if (uri.path.endsWith('/nickname')) nickname = json!['nickname'] as String;
    if (uri.path.endsWith('/body-profile')) {
      birthYear = json!['birth_year'] as int? ?? birthYear;
      heightCm = json['height_cm'] as double? ?? heightCm;
      weightKg = json['weight_kg'] as double? ?? weightKg;
    }
    return ApiResponse(
      statusCode: 200,
      body: {
        'data': {
          'profile_completed': true,
          'nickname': nickname,
          'birth_year': birthYear,
          'height_cm': heightCm,
          'weight_kg': weightKg,
        },
      },
    );
  }
}

LocalOnboardingRepository _pendingProfile() {
  final values = <String, String>{};
  return LocalOnboardingRepository(
    LocalAccountStore(
      accessToken: () async => null,
      previewAccountId: 'test',
      read: (key) async => values[key],
      write: (key, value) async {
        if (value == null) {
          values.remove(key);
        } else {
          values[key] = value;
        }
      },
    ),
  );
}

OnboardingData _accepted(OnboardingData data) => data.copyWith(
  profileConsentVersion: OnboardingData.currentProfileConsentVersion,
  personalDataConsentedAt: 12345,
  healthProfileConsentedAt: 12346,
);

void main() {
  test(
    'new account visits consent and resumes only a consented draft',
    () async {
      final pending = _pendingProfile();
      final repository = ApiOnboardingRepository(
        api: PaceOnBackendApi(
          PaceOnApiClient(
            baseUri: Uri.parse('https://api.paceon.test'),
            tokenProvider: const StaticApiTokenProvider('token'),
            transport: _ProfileTransport(completed: false),
          ),
        ),
        heartRateConsent: () => false,
        pendingProfile: pending,
      );
      expect((await repository.load()).step, 1);
      await repository.save(_accepted(const OnboardingData(step: 4)));
      final resumed = await repository.load();
      expect(resumed.step, 4);
      expect(resumed.hasCurrentProfileConsent, isTrue);
      expect(resumed.healthProfileConsentedAt, 12346);
      expect(resumed.setupComplete, isFalse);
    },
  );

  test(
    'unconsented profile cannot send body information to the server',
    () async {
      final transport = _OfflineTransport();
      final repository = ApiOnboardingRepository(
        api: PaceOnBackendApi(
          PaceOnApiClient(
            baseUri: Uri.parse('https://api.paceon.test'),
            tokenProvider: const StaticApiTokenProvider('token'),
            transport: transport,
          ),
        ),
        heartRateConsent: () => true,
        pendingProfile: _pendingProfile(),
      );
      await expectLater(
        repository.save(
          const OnboardingData(
            setupComplete: true,
            nickname: 'runner',
            birthYear: 1997,
            heightCm: 170,
            weightKg: 65,
          ),
        ),
        throwsA(isA<ProfileConsentRequiredException>()),
      );
      expect(transport.requests, 0);
    },
  );

  test('failed server save cannot complete an account profile', () async {
    final transport = _OfflineTransport();
    final repository = ApiOnboardingRepository(
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: const StaticApiTokenProvider('token'),
          transport: transport,
        ),
      ),
      heartRateConsent: () => true,
      pendingProfile: _pendingProfile(),
    );
    const profile = OnboardingData(
      step: 7,
      setupComplete: true,
      nickname: '페이스온',
      birthYear: 1997,
      heightCm: 170,
      weightKg: 65,
    );

    await expectLater(repository.save(_accepted(profile)), throwsStateError);

    await expectLater(repository.save(_accepted(profile)), throwsStateError);
    expect(transport.requests, 2);
  });

  test('account profile load requires the server', () async {
    final repository = ApiOnboardingRepository(
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: const StaticApiTokenProvider('token'),
          transport: _OfflineTransport(),
        ),
      ),
      heartRateConsent: () => false,
      pendingProfile: _pendingProfile(),
    );

    await expectLater(repository.load(), throwsStateError);
  });

  test('account profile is loaded directly from the server', () async {
    final repository = ApiOnboardingRepository(
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: const StaticApiTokenProvider('token'),
          transport: _ProfileTransport(),
        ),
      ),
      heartRateConsent: () => false,
      pendingProfile: _pendingProfile(),
    );

    final profile = await repository.load();
    expect(profile.nickname, 'runner');
    expect(profile.setupComplete, isTrue);
  });

  test('completed account profile updates are saved and reloaded', () async {
    final transport = _UpdatingProfileTransport();
    final repository = ApiOnboardingRepository(
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: const StaticApiTokenProvider('token'),
          transport: transport,
        ),
      ),
      heartRateConsent: () => true,
      pendingProfile: _pendingProfile(),
    );

    final current = await repository.load();
    await repository.save(
      _accepted(current).copyWith(nickname: 'newrunner', weightKg: 66.5),
    );
    final reloaded = await repository.load();

    expect(reloaded.nickname, 'newrunner');
    expect(reloaded.weightKg, 66.5);
    expect(transport.requests, [
      'GET /api/users/me',
      'PATCH /api/users/me/nickname',
      'PATCH /api/users/me/body-profile',
      'GET /api/users/me',
    ]);
    expect(transport.bodies[2], {'weight_kg': 66.5});
  });
}
