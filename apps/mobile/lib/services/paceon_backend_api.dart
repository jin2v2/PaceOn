import 'paceon_api_client.dart';

/// Calls every user-facing endpoint in PaceOn API v1.0.0. UI repositories
/// consume this boundary so transport and envelope handling stay in one place.
class PaceOnBackendApi {
  PaceOnBackendApi(this.client);

  factory PaceOnBackendApi.fromEnvironment({JsonApiTransport? transport}) =>
      PaceOnBackendApi(PaceOnApiClient.fromEnvironment(transport: transport));

  final PaceOnApiClient client;
  bool get configured => client.configured;

  Future<Map<String, dynamic>> googleLogin({
    required String idToken,
    required String deviceId,
  }) => _data(
    client.request(
      'POST',
      '/api/auth/google',
      authenticated: false,
      body: {'id_token': idToken, 'device_id': deviceId, 'platform': 'ANDROID'},
    ),
  );

  Future<Map<String, dynamic>> refresh({
    required String refreshToken,
    required String deviceId,
  }) => _data(
    client.request(
      'POST',
      '/api/auth/refresh',
      authenticated: false,
      body: {'refresh_token': refreshToken, 'device_id': deviceId},
    ),
  );

  Future<void> logout({
    required String refreshToken,
    required String deviceId,
  }) async {
    await client.request(
      'POST',
      '/api/auth/logout',
      body: {'refresh_token': refreshToken, 'device_id': deviceId},
      success: const {204},
    );
  }

  Future<Map<String, dynamic>> profile() =>
      _data(client.request('GET', '/api/users/me'));

  Future<void> withdraw({required String idempotencyKey}) async {
    await client.request(
      'DELETE',
      '/api/users/me',
      idempotencyKey: idempotencyKey,
      success: const {204},
    );
  }

  Future<Map<String, dynamic>> completeProfile({
    required String nickname,
    required int birthYear,
    required double heightCm,
    required double weightKg,
    required bool heartRateConsent,
  }) => _data(
    client.request(
      'PUT',
      '/api/users/me/profile',
      body: {
        'nickname': nickname,
        'birth_year': birthYear,
        'height_cm': heightCm,
        'weight_kg': weightKg,
        'heart_rate_consent': heartRateConsent,
      },
    ),
  );

  Future<bool> nicknameAvailable(String nickname) async {
    final encoded = Uri.encodeQueryComponent(nickname);
    final data = await _data(
      client.request(
        'GET',
        '/api/users/nickname/availability?nickname=$encoded',
      ),
    );
    return data['available'] == true;
  }

  Future<Map<String, dynamic>> updateNickname(String nickname) => _data(
    client.request(
      'PATCH',
      '/api/users/me/nickname',
      body: {'nickname': nickname},
    ),
  );

  Future<Map<String, dynamic>> updateBodyProfile({
    int? birthYear,
    double? heightCm,
    double? weightKg,
  }) => _data(
    client.request(
      'PATCH',
      '/api/users/me/body-profile',
      body: {
        'birth_year': ?birthYear,
        'height_cm': ?heightCm,
        'weight_kg': ?weightKg,
      },
    ),
  );

  Future<Map<String, dynamic>> updateHeartRateConsent(bool granted) => _data(
    client.request(
      'PATCH',
      '/api/users/me/consents/heart-rate',
      body: {'granted': granted},
    ),
  );

  Future<Map<String, dynamic>> runnerState() =>
      _data(client.request('GET', '/api/runner-state'));

  Future<Map<String, dynamic>> createPrescription({
    required String zone,
    required int availableMinutes,
    required String idempotencyKey,
  }) => _data(
    client.request(
      'POST',
      '/api/prescriptions',
      body: {'requested_zone': zone, 'available_min': availableMinutes},
      idempotencyKey: idempotencyKey,
      success: const {201},
    ),
  );

  Future<Map<String, dynamic>> prescription(int id) =>
      _data(client.request('GET', '/api/prescriptions/$id'));

  Future<Map<String, dynamic>> testRunStatus() =>
      _data(client.request('GET', '/api/test-runs/status'));

  Future<Map<String, dynamic>> listRuns({
    String? cursor,
    int size = 20,
    String? runType,
  }) {
    final query = <String, String>{
      'size': size.clamp(1, 50).toString(),
      'cursor': ?cursor,
      'run_type': ?runType,
    };
    return _data(client.request('GET', _uri('/api/runs', query)));
  }

  Future<Map<String, dynamic>> transferStatus(String runId) =>
      _data(client.request('GET', '/api/runs/$runId/transfer-status'));

  Future<Map<String, dynamic>> postPhoneEvents(
    String runId,
    List<Map<String, dynamic>> events, {
    required String idempotencyKey,
  }) => _data(
    client.request(
      'POST',
      '/api/runs/$runId/events',
      body: {'events': events},
      idempotencyKey: idempotencyKey,
      success: const {201},
    ),
  );

  Future<Map<String, dynamic>> weeklyReports({int weeks = 8}) => _data(
    client.request('GET', '/api/reports/weekly?weeks=${weeks.clamp(1, 12)}'),
  );

  Future<Map<String, dynamic>> weeklyRanking({
    String metric = 'DISTANCE',
    int? tier,
  }) => _data(
    client.request(
      'GET',
      _uri('/api/rankings/weekly/current', {
        'metric': metric,
        if (tier != null) 'tier': tier.clamp(1, 5).toString(),
      }),
    ),
  );

  /// 러닝 하나의 AI 해설. 아직 만들어지지 않았으면 `PENDING` 으로 돌아온다.
  Future<Map<String, dynamic>> runComment(String runId) =>
      _data(client.request('GET', '/api/runs/$runId/comment'));

  /// 다음 세션 제안. 제안이 없으면 `next_suggestion` 이 `null` 이다.
  ///
  /// 경로가 `/api/runs/` 아래가 아닌 이유는 `{run_id}` 가 UUID 라 고정
  /// 문자열과 부딪히기 때문이다.
  Future<Map<String, dynamic>> nextSuggestion() =>
      _data(client.request('GET', '/api/suggestions/next'));

  Future<List<Map<String, dynamic>>> badges() async {
    final data = await _data(client.request('GET', '/api/badges'));
    final items = data['items'];
    if (items is! List) {
      throw const FormatException('Badge items are missing');
    }
    return items
        .map((value) {
          if (value is! Map) {
            throw const FormatException('Invalid badge item');
          }
          final badge = Map<String, dynamic>.from(value);
          final code = badge['badge_code'];
          final category = badge['category'];
          final name = badge['name'];
          final description = badge['description'];
          final criteriaType = badge['criteria_type'];
          final criteriaParams = badge['criteria_params'];
          final currentValue = badge['current_value'];
          final earned = badge['earned'];
          final earnedAt = badge['earned_at'];
          if (code is! String ||
              code.isEmpty ||
              category is! String ||
              name is! String ||
              name.isEmpty ||
              description is! String ||
              criteriaType is! String ||
              criteriaParams is! Map ||
              currentValue is! num ||
              !currentValue.isFinite ||
              currentValue != currentValue.toInt() ||
              earned is! bool ||
              (earnedAt != null && earnedAt is! String)) {
            throw const FormatException('Invalid badge item');
          }
          return badge;
        })
        .toList(growable: false);
  }

  Future<List<Map<String, dynamic>>> newBadges(String runId) async {
    final data = await _data(
      client.request('GET', '/api/runs/$runId/badges/new'),
    );
    if (data['run_id'] != runId) {
      throw const FormatException('New badge run id mismatch');
    }
    final badges = data['badges'];
    if (badges is! List) {
      throw const FormatException('New badge items are missing');
    }
    return badges
        .map((value) {
          if (value is! Map) {
            throw const FormatException('Invalid new badge item');
          }
          final badge = Map<String, dynamic>.from(value);
          final code = badge['badge_code'];
          final name = badge['name'];
          final category = badge['category'];
          final earnedAt = badge['earned_at'];
          if (code is! String ||
              code.isEmpty ||
              name is! String ||
              name.isEmpty ||
              category is! String ||
              category.isEmpty ||
              earnedAt is! String ||
              DateTime.tryParse(earnedAt) == null) {
            throw const FormatException('Invalid new badge item');
          }
          return badge;
        })
        .toList(growable: false);
  }

  static Future<Map<String, dynamic>> _data(
    Future<Map<String, dynamic>> response,
  ) async {
    final envelope = await response;
    final data = envelope['data'];
    if (data is! Map) throw const FormatException('API data is missing');
    return Map<String, dynamic>.from(data);
  }

  static String _uri(String path, Map<String, String> query) =>
      Uri(path: path, queryParameters: query).toString();
}
