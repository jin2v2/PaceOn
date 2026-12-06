import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../../models/running_session.dart';
import '../../theme/home_theme.dart';

class RunRoutePainter extends CustomPainter {
  const RunRoutePainter(this.points, {this.color = HomeColors.primary});
  final List<RunRoutePoint> points;
  final Color color;
  @override
  void paint(Canvas canvas, Size size) {
    if (points.length < 2) return;
    final lat =
        points.map((p) => p.latitude).reduce((a, b) => a + b) / points.length;
    final cosine = math.cos(lat * math.pi / 180).abs().clamp(.01, 1.0);
    // Unwrap longitude at the dateline; screen-only projection, not measurement.
    final coords = <Offset>[];
    var lastLon = points.first.longitude;
    for (final p in points) {
      var lon = p.longitude;
      while (lon - lastLon > 180) {
        lon -= 360;
      }
      while (lon - lastLon < -180) {
        lon += 360;
      }
      lastLon = lon;
      coords.add(Offset(lon * cosine, -p.latitude));
    }
    final minX = coords.map((p) => p.dx).reduce(math.min),
        maxX = coords.map((p) => p.dx).reduce(math.max);
    final minY = coords.map((p) => p.dy).reduce(math.min),
        maxY = coords.map((p) => p.dy).reduce(math.max);
    final scale = math.min(
      (size.width - 16) / math.max(maxX - minX, .00001),
      (size.height - 16) / math.max(maxY - minY, .00001),
    );
    Offset project(Offset p) => Offset(
      (p.dx - (minX + maxX) / 2) * scale + size.width / 2,
      (p.dy - (minY + maxY) / 2) * scale + size.height / 2,
    );
    final path = Path();
    for (var i = 0; i < coords.length; i++) {
      final p = project(coords[i]);
      if (i == 0 || points[i].breakBefore) {
        path.moveTo(p.dx, p.dy);
      } else {
        path.lineTo(p.dx, p.dy);
      }
    }
    canvas.drawPath(
      path,
      Paint()
        ..color = Colors.black26
        ..style = PaintingStyle.stroke
        ..strokeWidth = 7
        ..strokeCap = StrokeCap.round
        ..strokeJoin = StrokeJoin.round,
    );
    canvas.drawPath(
      path,
      Paint()
        ..color = color
        ..style = PaintingStyle.stroke
        ..strokeWidth = 4
        ..strokeCap = StrokeCap.round
        ..strokeJoin = StrokeJoin.round,
    );
    canvas.drawCircle(project(coords.first), 4, Paint()..color = color);
    canvas.drawCircle(project(coords.last), 5, Paint()..color = color);
  }

  @override
  bool shouldRepaint(RunRoutePainter old) =>
      old.points != points || old.color != color;
}
