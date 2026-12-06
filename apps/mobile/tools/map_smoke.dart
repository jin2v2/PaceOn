// Explicit debug-only map integration check. Never writes a running record.
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/running/run_route_card.dart';

void main() {
  if (!kDebugMode) throw StateError('Debug-only map smoke test');
  runApp(
    MaterialApp(
      theme: buildHomeTheme(),
      home: Scaffold(
        appBar: AppBar(title: const Text('지도 연결 테스트 · 예시 경로')),
        body: const SingleChildScrollView(
          padding: EdgeInsets.all(20),
          child: Column(
            children: [
              Text('아래 좌표는 지도 SDK 확인용 예시이며 실제 러닝 기록이 아닙니다.'),
              SizedBox(height: 16),
              RunRouteCard(
                points: [
                  RunRoutePoint(37.5205, 127.1210, 1),
                  RunRoutePoint(37.5215, 127.1220, 2),
                  RunRoutePoint(37.5220, 127.1230, 3),
                  RunRoutePoint(37.5210, 127.1240, 4),
                ],
                status: RunRouteStatus.ready,
              ),
            ],
          ),
        ),
      ),
    ),
  );
}
