import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/screens/my_page_screen.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';
import 'package:pacepet_flutter/services/paceon_backend_api.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/badge_image.dart';

class _BadgeScreenTransport implements JsonApiTransport {
  _BadgeScreenTransport(this.badgeName);

  final String badgeName;
  final requests = <({Uri uri, Map<String, String> headers})>[];

  @override
  Future<ApiResponse> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    Object? body,
  }) async {
    requests.add((uri: uri, headers: Map.of(headers)));
    final data = switch (uri.path) {
      '/v1/api/users/me' => <String, Object>{
        'nickname': '페이스러너',
        'profile_completed': true,
      },
      '/v1/api/runner-state' => <String, Object>{'state': <String, Object>{}},
      '/v1/api/badges' => <String, Object>{
        'items': [
          {
            'badge_code': 'FIRST_RUN',
            'category': 'ONBOARDING',
            'name': badgeName,
            'description': '첫 유효 러닝을 완료했어요.',
            'criteria_type': 'RUN_COUNT',
            'criteria_params': {'target_value': 1, 'unit': 'COUNT'},
            'current_value': 1,
            'earned': true,
            'earned_at': '2026-09-18T01:02:03Z',
          },
        ],
      },
      _ => throw StateError('Unexpected request: $uri'),
    };
    return ApiResponse(statusCode: 200, body: {'data': data});
  }
}

({PaceOnBackendApi api, _BadgeScreenTransport transport}) _backend(
  String badgeName,
  String token,
) {
  final transport = _BadgeScreenTransport(badgeName);
  return (
    api: PaceOnBackendApi(
      PaceOnApiClient(
        baseUri: Uri.parse('https://api.paceon.test/v1'),
        tokenProvider: StaticApiTokenProvider(token),
        transport: transport,
      ),
    ),
    transport: transport,
  );
}

Widget _subject(PaceOnBackendApi api) => MaterialApp(
  theme: buildHomeTheme(),
  home: Scaffold(
    body: MyPageScreen(
      api: api,
      onOpenRunningHistory: () {},
      onOpenSettings: () {},
    ),
  ),
);

void main() {
  testWidgets('my page reloads badges when the authenticated API changes', (
    tester,
  ) async {
    final beforeLogin = _backend('첫걸음', 'jwt-before');
    final afterLogin = _backend('꾸준한 러너', 'jwt-after');

    await tester.pumpWidget(_subject(beforeLogin.api));
    await tester.pumpAndSettle();

    expect(find.text('나의 뱃지 1/1'), findsOneWidget);
    expect(
      beforeLogin.transport.requests
          .where((request) => request.uri.path == '/v1/api/badges')
          .single
          .headers['Authorization'],
      'Bearer jwt-before',
    );

    await tester.pumpWidget(_subject(afterLogin.api));
    await tester.pumpAndSettle();

    expect(find.text('나의 뱃지 1/1'), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('my-badges-open')));
    await tester.pumpAndSettle();

    expect(find.text('첫걸음'), findsNothing);
    expect(find.text('꾸준한 러너'), findsOneWidget);
    final image = tester.widget<Image>(
      find.descendant(
        of: find.byType(BadgeImage),
        matching: find.byType(Image),
      ),
    );
    expect(
      (image.image as AssetImage).assetName,
      BadgeAssets.pathFor('FIRST_RUN'),
    );
    expect(
      afterLogin.transport.requests
          .where((request) => request.uri.path == '/v1/api/badges')
          .single
          .headers['Authorization'],
      'Bearer jwt-after',
    );
    expect(tester.takeException(), isNull);
  });
}
