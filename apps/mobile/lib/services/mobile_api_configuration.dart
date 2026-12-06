import 'package:flutter/services.dart';

class MobileApiConfiguration {
  const MobileApiConfiguration({
    required this.apiBaseUrl,
    required this.googleOAuthServerClientId,
  });

  final String apiBaseUrl;
  final String googleOAuthServerClientId;

  static const channel = MethodChannel('com.isixs.paceon/api-configuration');

  static Future<MobileApiConfiguration> load() async {
    const definedUrl = String.fromEnvironment('PACEON_API_BASE_URL');
    const definedClientId = String.fromEnvironment(
      'GOOGLE_OAUTH_SERVER_CLIENT_ID',
      defaultValue: String.fromEnvironment('GOOGLE_OAUTH_CLIENT_ID'),
    );
    Map<String, String>? native;
    try {
      native = await channel.invokeMapMethod<String, String>('get');
    } on MissingPluginException {
      // Widget tests and non-Android builds can use explicit Dart defines.
    }
    return MobileApiConfiguration(
      apiBaseUrl: definedUrl.isNotEmpty
          ? definedUrl
          : native?['apiBaseUrl'] ?? '',
      googleOAuthServerClientId: definedClientId.isNotEmpty
          ? definedClientId
          : native?['googleOAuthServerClientId'] ?? '',
    );
  }
}
