import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/widgets/toki_animation.dart';

void main() {
  testWidgets('selects the GIF that matches the movement state', (
    tester,
  ) async {
    await tester.pumpWidget(
      const MaterialApp(home: TokiAnimation(isMoving: true)),
    );

    expect(_assetName(tester), 'assets/animations/toki-running-256.gif');

    await tester.pumpWidget(
      const MaterialApp(home: TokiAnimation(isMoving: false)),
    );

    expect(_assetName(tester), 'assets/animations/toki-idle-256.gif');
  });
}

String _assetName(WidgetTester tester) {
  final image = tester.widget<Image>(find.byType(Image));
  return (image.image as AssetImage).assetName;
}
