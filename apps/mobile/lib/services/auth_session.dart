import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:google_sign_in/google_sign_in.dart';

import 'api_identifiers.dart';
import 'paceon_api_client.dart';
import 'paceon_backend_api.dart';

enum AuthDestination { login, onboarding, home }

/// Minimal boundary around the Google SDK so authentication flow tests do not
/// depend on a device account or platform channel.
abstract interface class GoogleIdTokenProvider {
  Future<String> authenticate();
}

abstract interface class GoogleSessionProvider {
  Future<String?> restoreAuthentication();
  Future<void> signOut();
}

class GoogleSignInIdTokenProvider
    implements GoogleIdTokenProvider, GoogleSessionProvider {
  GoogleSignInIdTokenProvider(this.serverClientId);

  final String serverClientId;
  Future<void>? _initialized;

  Future<GoogleSignIn> _google() async {
    if (serverClientId.trim().isEmpty) {
      throw StateError('GOOGLE_OAUTH_SERVER_CLIENT_ID is not configured');
    }
    final google = GoogleSignIn.instance;
    await (_initialized ??= google.initialize(serverClientId: serverClientId));
    return google;
  }

  static String _idToken(GoogleSignInAccount account) {
    final idToken = account.authentication.idToken;
    if (idToken == null || idToken.isEmpty) {
      throw StateError('Google did not return an ID token');
    }
    return idToken;
  }

  @override
  Future<String> authenticate() async {
    final google = await _google();
    if (!google.supportsAuthenticate()) {
      throw UnsupportedError('Google sign-in is unavailable on this platform');
    }
    return _idToken(await google.authenticate());
  }

  @override
  Future<String?> restoreAuthentication() async {
    final google = await _google();
    final attempt = google.attemptLightweightAuthentication();
    if (attempt == null) return null;
    final account = await attempt;
    return account == null ? null : _idToken(account);
  }

  @override
  Future<void> signOut() async {
    final google = await _google();
    await google.signOut();
  }
}

abstract interface class AuthCredentialStore implements ApiTokenProvider {
  Future<String> deviceId();
  Future<String?> refreshToken();
  Future<void> save({
    required String accessToken,
    required String refreshToken,
  });
  Future<void> clear();
}

class SecureAuthCredentialStore implements AuthCredentialStore {
  SecureAuthCredentialStore({FlutterSecureStorage? storage})
    : _storage = storage ?? const FlutterSecureStorage();

  static const _accessTokenKey = 'paceon.auth.access_token';
  static const _refreshTokenKey = 'paceon.auth.refresh_token';
  static const _deviceIdKey = 'paceon.auth.device_id';
  final FlutterSecureStorage _storage;

  @override
  Future<String?> accessToken() => _storage.read(key: _accessTokenKey);

  @override
  Future<String?> refreshToken() => _storage.read(key: _refreshTokenKey);

  @override
  Future<String> deviceId() async {
    final existing = await _storage.read(key: _deviceIdKey);
    if (existing != null && isUuid(existing)) return existing;
    final generated = newUuidV4();
    await _storage.write(key: _deviceIdKey, value: generated);
    return generated;
  }

  @override
  Future<void> save({
    required String accessToken,
    required String refreshToken,
  }) async {
    if (accessToken.trim().isEmpty || refreshToken.trim().isEmpty) {
      throw const FormatException('Authentication tokens are required');
    }
    await _storage.write(key: _accessTokenKey, value: accessToken);
    await _storage.write(key: _refreshTokenKey, value: refreshToken);
  }

  @override
  Future<void> clear() async {
    await _storage.delete(key: _accessTokenKey);
    await _storage.delete(key: _refreshTokenKey);
  }
}

class AuthSessionController extends ChangeNotifier {
  AuthSessionController({
    required this.api,
    required this.google,
    required this.credentials,
  }) {
    api.client.refreshAccessToken = refreshAccessToken;
  }

  factory AuthSessionController.fromEnvironment() {
    const serverClientId = String.fromEnvironment(
      'GOOGLE_OAUTH_SERVER_CLIENT_ID',
      defaultValue: String.fromEnvironment('GOOGLE_OAUTH_CLIENT_ID'),
    );
    const apiBaseUrl = String.fromEnvironment('PACEON_API_BASE_URL');
    return AuthSessionController.fromConfiguration(
      apiBaseUrl: apiBaseUrl,
      serverClientId: serverClientId,
    );
  }

  factory AuthSessionController.fromConfiguration({
    required String apiBaseUrl,
    required String serverClientId,
  }) {
    final credentials = SecureAuthCredentialStore();
    return AuthSessionController(
      api: PaceOnBackendApi(
        PaceOnApiClient(
          baseUri: Uri.parse(apiBaseUrl),
          tokenProvider: credentials,
        ),
      ),
      google: GoogleSignInIdTokenProvider(serverClientId),
      credentials: credentials,
    );
  }

  final PaceOnBackendApi api;
  final GoogleIdTokenProvider google;
  final AuthCredentialStore credentials;

  bool _busy = false;
  bool _initialized = false;
  AuthDestination _destination = AuthDestination.login;
  String? _error;
  Future<String?>? _refreshing;
  String? _withdrawalKey;

  bool get busy => _busy;
  bool get initialized => _initialized;
  AuthDestination get destination => _destination;
  String? get error => _error;
  bool get configured => api.configured;

  Future<void> restore() async {
    if (_initialized || _busy) return;
    _busy = true;
    _error = null;
    notifyListeners();
    try {
      final refreshToken = await credentials.refreshToken();
      if (refreshToken != null && refreshToken.isNotEmpty) {
        await _refresh();
      } else if (google case final GoogleSessionProvider session) {
        final idToken = await session.restoreAuthentication();
        if (idToken != null) await _signInWithIdToken(idToken);
      }
    } on PaceOnApiException catch (error) {
      if (error.statusCode == 401 || error.statusCode == 403) {
        await credentials.clear();
      }
      _destination = AuthDestination.login;
      _error = '계정 정보를 불러오지 못했어요. 다시 시도해 주세요.';
    } catch (_) {
      _destination = AuthDestination.login;
      _error = '계정 정보를 불러오지 못했어요. 다시 시도해 주세요.';
    } finally {
      _busy = false;
      _initialized = true;
      notifyListeners();
    }
  }

  Future<String?> refreshAccessToken(String failedToken) async {
    final current = await credentials.accessToken();
    if (current != null && current != failedToken) return current;
    return _refreshing ??= _refresh().whenComplete(() => _refreshing = null);
  }

  Future<String?> _refresh() async {
    final token = await credentials.refreshToken();
    if (token == null || token.isEmpty) return null;
    try {
      final response = await api.refresh(
        refreshToken: token,
        deviceId: await credentials.deviceId(),
      );
      final access = _requiredString(response, 'access_token');
      final destination = _destinationFromAuthResponse(response);
      await credentials.save(
        accessToken: access,
        refreshToken: _requiredString(response, 'refresh_token'),
      );
      _destination = destination;
      return access;
    } on PaceOnApiException catch (error) {
      if (error.statusCode == 400 ||
          error.statusCode == 401 ||
          error.statusCode == 403) {
        await credentials.clear();
        _destination = AuthDestination.login;
        notifyListeners();
      }
      rethrow;
    }
  }

  Future<bool> logout() async {
    if (_busy) return false;
    _busy = true;
    _error = null;
    notifyListeners();
    try {
      final token = await credentials.refreshToken();
      if (token == null) throw StateError('No refresh token');
      final device = await credentials.deviceId();
      try {
        await api.logout(refreshToken: token, deviceId: device);
      } on PaceOnApiException {
        final rotated = await credentials.refreshToken();
        if (rotated == null || rotated == token) rethrow;
        await api.logout(refreshToken: rotated, deviceId: device);
      }
      if (google case final GoogleSessionProvider session) {
        try {
          await session.signOut();
        } catch (error) {
          if (kDebugMode) {
            debugPrint('Google sign-out failed: ${error.runtimeType}');
          }
        }
      }
      await credentials.clear();
      _withdrawalKey = null;
      _destination = AuthDestination.login;
      return true;
    } catch (_) {
      _error = '로그아웃하지 못했어요. 다시 시도해 주세요.';
      return false;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  void completeOnboarding() {
    if (_destination != AuthDestination.onboarding) return;
    _destination = AuthDestination.home;
    notifyListeners();
  }

  Future<bool> withdraw() async {
    if (_busy) return false;
    _busy = true;
    _error = null;
    notifyListeners();
    try {
      await api.withdraw(idempotencyKey: _withdrawalKey ??= newUuidV4());
      if (google case final GoogleSessionProvider session) {
        try {
          await session.signOut();
        } catch (error) {
          if (kDebugMode) {
            debugPrint('Google sign-out failed: ${error.runtimeType}');
          }
        }
      }
      await credentials.clear();
      _withdrawalKey = null;
      _destination = AuthDestination.login;
      return true;
    } catch (_) {
      _error = '회원 탈퇴를 완료하지 못했어요. 다시 시도해 주세요.';
      return false;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  Future<void> signIn() async {
    if (_busy) return;
    var tokensSaved = false;
    var stage = 'google';
    _busy = true;
    _error = null;
    notifyListeners();
    try {
      final idToken = await google.authenticate();
      stage = 'server';
      final response = await _googleLogin(idToken);
      stage = 'response';
      final destination = response.destination;
      stage = 'storage';
      await credentials.save(
        accessToken: response.accessToken,
        refreshToken: response.refreshToken,
      );
      tokensSaved = true;
      _withdrawalKey = null;
      _destination = destination;
    } on GoogleSignInException catch (error) {
      if (kDebugMode) {
        debugPrint(
          'Google sign-in failed: ${error.code.name}; ${error.description ?? ''}',
        );
      }
      _error = switch (error.code) {
        GoogleSignInExceptionCode.canceled =>
          error.description?.contains('Account reauth failed') == true
              ? 'Google 계정 재인증에 실패했어요. 다시 시도해 주세요. 계속되면 앱 관리자에게 알려주세요. (오류 16)'
              : 'Google 로그인이 취소됐어요. 다시 시도해주세요.',
        GoogleSignInExceptionCode.clientConfigurationError =>
          'Google 로그인 설정을 확인하지 못했어요. 앱 관리자에게 알려주세요.',
        GoogleSignInExceptionCode.providerConfigurationError =>
          '기기의 Google 로그인 서비스를 사용할 수 없어요. Google Play 서비스를 확인해주세요.',
        _ => 'Google 계정 인증을 완료하지 못했어요. 다시 시도해주세요.',
      };
    } on UnsupportedError {
      _error = '이 기기에서는 Google 로그인을 사용할 수 없어요.';
    } on StateError catch (error) {
      _error = error.message.toString();
    } on FormatException catch (error) {
      if (kDebugMode) {
        debugPrint('Google login format error at $stage: ${error.message}');
      }
      if (!tokensSaved) await credentials.clear();
      _error = stage == 'storage'
          ? '로그인 정보를 기기에 저장하지 못했어요. 다시 시도해주세요.'
          : '서버 로그인 응답을 확인하지 못했어요. 앱 관리자에게 알려주세요.';
    } on PaceOnApiException catch (error) {
      if (!tokensSaved || error.statusCode == 401 || error.statusCode == 403) {
        await credentials.clear();
      }
      _error = error.code == 'SERVER_BOOTSTRAP'
          ? '서버 연결이 아직 준비되지 않았어요. 잠시 후 다시 시도해주세요.'
          : '계정 인증에 실패했어요. 다시 시도해주세요.';
    } on SocketException {
      _error = 'Google 로그인을 완료하지 못했어요. 네트워크를 확인한 뒤 다시 시도해주세요.';
    } on PlatformException catch (error) {
      if (kDebugMode) debugPrint('Google login platform error: ${error.code}');
      _error = '기기 로그인 정보를 처리하지 못했어요. 다시 시도해주세요.';
    } catch (error) {
      if (kDebugMode) {
        debugPrint('Google login unexpected error: ${error.runtimeType}');
      }
      _error = '로그인을 완료하지 못했어요. 다시 시도해주세요.';
    } finally {
      _busy = false;
      _initialized = true;
      notifyListeners();
    }
  }

  Future<void> _signInWithIdToken(String idToken) async {
    final response = await _googleLogin(idToken);
    await credentials.save(
      accessToken: response.accessToken,
      refreshToken: response.refreshToken,
    );
    _withdrawalKey = null;
    _destination = response.destination;
  }

  Future<
    ({String accessToken, String refreshToken, AuthDestination destination})
  >
  _googleLogin(String idToken) async {
    final response = await api.googleLogin(
      idToken: idToken,
      deviceId: await credentials.deviceId(),
    );
    return (
      accessToken: _requiredString(response, 'access_token'),
      refreshToken: _requiredString(response, 'refresh_token'),
      destination: _destinationFromAuthResponse(response),
    );
  }

  static AuthDestination _destinationFromAuthResponse(
    Map<String, dynamic> response,
  ) {
    final completed = response['profile_completed'];
    if (completed is! bool) {
      throw const FormatException('Missing profile_completed');
    }
    return completed ? AuthDestination.home : AuthDestination.onboarding;
  }

  static String _requiredString(Map<String, dynamic> source, String key) {
    final value = source[key];
    if (value is! String || value.trim().isEmpty) {
      throw FormatException('Missing $key');
    }
    return value;
  }
}
