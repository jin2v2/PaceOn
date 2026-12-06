import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/services/api_sensor_consent_repository.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';
import 'package:pacepet_flutter/services/paceon_backend_api.dart';
import 'package:pacepet_flutter/services/sensor_consent_repository.dart';

class _PendingConsent implements SensorConsentRepository {
  SensorConsent? value;

  @override
  Future<SensorConsent?> load() async => value;

  @override
  Future<void> save(SensorConsent? consent) async => value = consent;
}

class _AccountTransport implements JsonApiTransport {
  bool granted = false;
  bool profileCompleted = false;
  bool fail = false;
  int requests = 0;
  String? lastMethod;
  String? lastPath;
  Object? lastBody;

  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    requests++;
    if (fail) throw StateError('offline');
    lastMethod = method;
    lastPath = uri.path;
    lastBody = body;
    if (uri.path.endsWith('/consents/heart-rate')) {
      granted = (body as Map<String, dynamic>)['granted'] as bool;
    }
    return ApiResponse(
      statusCode: 200,
      body: {
        'data': {
          'profile_completed': profileCompleted,
          'heart_rate_consent': granted,
          'consent_updated_at': '2026-09-18T00:00:00Z',
        },
      },
    );
  }
}

void main() {
  test(
    'pending consent is local, then completed consent comes from profile',
    () async {
      final transport = _AccountTransport();
      final pending = _PendingConsent();
      final repository = ApiSensorConsentRepository(
        api: PaceOnBackendApi(
          PaceOnApiClient(
            baseUri: Uri.parse('https://api.paceon.test'),
            tokenProvider: const StaticApiTokenProvider('account-token'),
            transport: transport,
          ),
        ),
        pendingConsent: pending,
      );

      expect(await repository.load(), isNull);
      final consent = SensorConsent(
        version: SensorConsent.currentVersion,
        acceptedAt: DateTime.parse('2026-09-18T00:00:00Z')
            .millisecondsSinceEpoch,
      );
      await repository.save(consent);
      expect(pending.value, same(consent));

      transport.profileCompleted = true;
      transport.granted = true;
      expect((await repository.load())?.isCurrent, isTrue);
      await repository.save(null);
      expect(transport.granted, isFalse);
      expect(transport.lastMethod, 'PATCH');
      expect(transport.lastPath, '/api/users/me/consents/heart-rate');
      expect(transport.lastBody, {'granted': false});
      expect(pending.value, isNull);
      expect(transport.requests, 5);
    },
  );

  test('confirmed consent is cached for offline startup', () async {
    final transport = _AccountTransport()
      ..profileCompleted = true
      ..granted = true;
    final pending = _PendingConsent();
    final repository = ApiSensorConsentRepository(
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse('https://api.paceon.test'),
          tokenProvider: const StaticApiTokenProvider('account-token'),
          transport: transport,
        ),
      ),
      pendingConsent: pending,
    );

    final online = await repository.load();
    expect(online?.isCurrent, isTrue);
    expect(pending.value?.acceptedAt, online?.acceptedAt);

    transport.fail = true;
    final offline = await repository.load();
    expect(offline?.acceptedAt, online?.acceptedAt);
    expect(transport.requests, 2);
  });
}
