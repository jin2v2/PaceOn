import 'dart:async';
import 'dart:convert';
import 'dart:io';

typedef JsonMap = Map<String, dynamic>;

abstract interface class ApiTokenProvider {
  Future<String?> accessToken();
}

class StaticApiTokenProvider implements ApiTokenProvider {
  const StaticApiTokenProvider(this.token);
  final String token;

  @override
  Future<String?> accessToken() async => token.trim().isEmpty ? null : token;
}

class ApiResponse {
  const ApiResponse({required this.statusCode, required this.body});
  final int statusCode;
  final Object? body;
}

abstract interface class JsonApiTransport {
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  });
}

class IoJsonApiTransport implements JsonApiTransport {
  IoJsonApiTransport({HttpClient? client}) : _client = client ?? HttpClient();
  final HttpClient _client;

  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    final request = await _client
        .openUrl(method, uri)
        .timeout(const Duration(seconds: 10));
    headers.forEach(request.headers.set);
    if (body != null) request.add(utf8.encode(jsonEncode(body)));
    final response = await request.close().timeout(const Duration(seconds: 20));
    final source = await response.transform(utf8.decoder).join();
    Object? decoded;
    if (source.trim().isNotEmpty) {
      try {
        decoded = jsonDecode(source);
      } on FormatException {
        decoded = source;
      }
    }
    return ApiResponse(statusCode: response.statusCode, body: decoded);
  }
}

class PaceOnApiException implements Exception {
  const PaceOnApiException({
    required this.statusCode,
    required this.code,
    required this.message,
    this.traceId,
  });
  final int statusCode;
  final String code, message;
  final String? traceId;

  @override
  String toString() => 'PaceOnApiException($statusCode, $code, $message)';
}

class PaceOnApiClient {
  PaceOnApiClient({
    required Uri baseUri,
    required this.tokenProvider,
    JsonApiTransport? transport,
  }) : baseUri = _normalizeBaseUri(baseUri),
       transport = transport ?? IoJsonApiTransport();

  factory PaceOnApiClient.fromEnvironment({
    JsonApiTransport? transport,
    ApiTokenProvider? tokenProvider,
  }) {
    const url = String.fromEnvironment('PACEON_API_BASE_URL');
    const token = String.fromEnvironment('PACEON_ACCESS_TOKEN');
    return PaceOnApiClient(
      baseUri: url.trim().isEmpty ? Uri() : Uri.parse(url),
      tokenProvider: tokenProvider ?? const StaticApiTokenProvider(token),
      transport: transport,
    );
  }

  final Uri baseUri;
  final ApiTokenProvider tokenProvider;
  final JsonApiTransport transport;
  Future<String?> Function(String failedToken)? refreshAccessToken;

  bool get configured =>
      baseUri.hasScheme &&
      (baseUri.scheme == 'https' || baseUri.scheme == 'http') &&
      baseUri.host.isNotEmpty;

  Future<JsonMap> request(
    String method,
    String path, {
    Object? body,
    String? idempotencyKey,
    bool authenticated = true,
    Set<int> success = const {200},
  }) async {
    if (!configured) throw StateError('PACEON_API_BASE_URL is not configured');
    final headers = <String, String>{'Accept': 'application/json'};
    if (body != null) headers['Content-Type'] = 'application/json';
    if (idempotencyKey != null) headers['Idempotency-Key'] = idempotencyKey;
    if (authenticated) {
      var token = await tokenProvider.accessToken();
      if ((token == null || token.isEmpty) && refreshAccessToken != null) {
        token = await refreshAccessToken!('');
      }
      if (token == null || token.isEmpty) {
        throw StateError('PaceOn access token is not available');
      }
      headers['Authorization'] = 'Bearer $token';
    }
    Future<ApiResponse> send() => transport.send(
      method: method,
      uri: _resolve(path),
      headers: headers,
      body: body,
    );
    var response = await send();
    if (authenticated &&
        response.statusCode == 401 &&
        refreshAccessToken != null) {
      final replacement = await refreshAccessToken!(
        headers['Authorization']!.substring('Bearer '.length),
      );
      if (replacement != null && replacement.isNotEmpty) {
        headers['Authorization'] = 'Bearer $replacement';
        response = await send();
      }
    }
    if (response.body case final Map bootstrap
        when bootstrap['service'] == 'paceon-api' &&
            bootstrap['status'] == 'bootstrap') {
      throw const PaceOnApiException(
        statusCode: 503,
        code: 'SERVER_BOOTSTRAP',
        message: 'The public API host is serving its bootstrap response',
      );
    }
    if (!success.contains(response.statusCode)) throw _error(response);
    if (response.body == null) return const {};
    if (response.body is! Map) {
      throw const FormatException('Expected a JSON object response');
    }
    return Map<String, dynamic>.from(response.body! as Map);
  }

  Uri _resolve(String path) {
    final normalized = path.startsWith('/') ? path.substring(1) : path;
    return baseUri.resolve(normalized);
  }

  static Uri _normalizeBaseUri(Uri uri) {
    if (!uri.hasScheme || uri.host.isEmpty) return uri;
    final path = uri.path.isEmpty
        ? '/'
        : uri.path.endsWith('/')
        ? uri.path
        : '${uri.path}/';
    return uri.replace(path: path, query: null, fragment: null);
  }

  PaceOnApiException _error(ApiResponse response) {
    final envelope = response.body is Map
        ? Map<String, dynamic>.from(response.body! as Map)
        : const <String, dynamic>{};
    final error = envelope['error'] is Map
        ? Map<String, dynamic>.from(envelope['error'] as Map)
        : const <String, dynamic>{};
    return PaceOnApiException(
      statusCode: response.statusCode,
      code: error['code'] as String? ?? 'HTTP_${response.statusCode}',
      message: error['message'] as String? ?? 'API request failed',
      traceId: envelope['trace_id'] as String?,
    );
  }
}
