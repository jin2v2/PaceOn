import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/services/paceon_api_client.dart';

void main() {
  test('JSON request sends Korean text as UTF-8 bytes', () async {
    final server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
    addTearDown(() => server.close(force: true));
    final received = server.first.then((request) async {
      final bytes = await request.fold<List<int>>(
        <int>[],
        (buffer, chunk) => buffer..addAll(chunk),
      );
      request.response.headers.contentType = ContentType.json;
      request.response.write('{"data":{}}');
      await request.response.close();
      return utf8.decode(bytes);
    });

    final response = await IoJsonApiTransport().send(
      method: 'POST',
      uri: Uri.parse('http://127.0.0.1:${server.port}/profile'),
      headers: const {'Content-Type': 'application/json'},
      body: const {'nickname': '테스트'},
    );

    expect(response.statusCode, 200);
    expect(jsonDecode(await received), {'nickname': '테스트'});
  });
}
