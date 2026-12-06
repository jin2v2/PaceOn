import 'dart:convert';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';

/// Temporary, device-local data partitioned by the signed-in server user ID.
class LocalAccountStore {
  LocalAccountStore({
    required this.accessToken,
    Future<String?> Function(String key)? read,
    Future<void> Function(String key, String? value)? write,
    this.previewAccountId,
  }) : _read = read ?? _secureRead,
       _write = write ?? _secureWrite;

  final Future<String?> Function() accessToken;
  final Future<String?> Function(String key) _read;
  final Future<void> Function(String key, String? value) _write;
  final String? previewAccountId;

  static const _storage = FlutterSecureStorage();

  static Future<String?> _secureRead(String key) => _storage.read(key: key);

  static Future<void> _secureWrite(String key, String? value) => value == null
      ? _storage.delete(key: key)
      : _storage.write(key: key, value: value);

  Future<Map<String, dynamic>?> readJson(String name) async {
    final value = await _read(await _key(name));
    if (value == null) {
      return null;
    }
    final decoded = jsonDecode(value);
    if (decoded is! Map) {
      throw const FormatException('Invalid local account data');
    }
    return Map<String, dynamic>.from(decoded);
  }

  Future<void> writeJson(String name, Map<String, dynamic>? value) async =>
      _write(await _key(name), value == null ? null : jsonEncode(value));

  Future<String> _key(String name) async {
    final accountId = previewAccountId ?? _subject(await accessToken());
    if (accountId == null) throw StateError('A signed-in account is required');
    return 'paceon.local.account.$accountId.$name';
  }

  static String? _subject(String? token) {
    if (token == null) return null;
    final parts = token.split('.');
    if (parts.length != 3) return null;
    try {
      final claims = jsonDecode(
        utf8.decode(base64Url.decode(base64Url.normalize(parts[1]))),
      );
      final subject = claims is Map ? claims['sub'] : null;
      return subject is String && RegExp(r'^[1-9][0-9]*$').hasMatch(subject)
          ? subject
          : null;
    } catch (_) {
      return null;
    }
  }
}
