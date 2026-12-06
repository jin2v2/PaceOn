import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/services/mobile_api_configuration.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(MobileApiConfiguration.channel, null);
  });

  test('loads Android API and OAuth configuration', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(MobileApiConfiguration.channel, (call) async {
          expect(call.method, 'get');
          return {
            'apiBaseUrl': 'https://dev-api.paceon.world/',
            'googleOAuthServerClientId':
                'test-client.apps.googleusercontent.com',
          };
        });

    final configuration = await MobileApiConfiguration.load();

    expect(configuration.apiBaseUrl, 'https://dev-api.paceon.world/');
    expect(
      configuration.googleOAuthServerClientId,
      'test-client.apps.googleusercontent.com',
    );
  });

  test('handles missing native configuration channel', () async {
    final configuration = await MobileApiConfiguration.load();

    expect(configuration.apiBaseUrl, isEmpty);
    expect(configuration.googleOAuthServerClientId, isEmpty);
  });
}
