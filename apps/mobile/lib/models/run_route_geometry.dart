import 'dart:math' as math;

import 'package:google_maps_flutter/google_maps_flutter.dart';

import 'running_session.dart';

/// Map-only geometry. Never estimates distance or fills missing GPS samples.
class RunRouteGeometry {
  RunRouteGeometry(List<RunRoutePoint> source) {
    var segment = <LatLng>[];
    for (final point in source) {
      if (!point.latitude.isFinite ||
          !point.longitude.isFinite ||
          point.latitude.abs() > 90 ||
          point.longitude.abs() > 180) {
        segment = [];
        continue;
      }
      if (segment.isEmpty || point.breakBefore) {
        segment = [];
        segments.add(segment);
      }
      final coordinate = LatLng(point.latitude, point.longitude);
      segment.add(coordinate);
      points.add(coordinate);
    }
  }
  final List<LatLng> points = [];
  final List<List<LatLng>> segments = [];

  LatLngBounds? get bounds {
    if (points.isEmpty) return null;
    final latitudes = points.map((p) => p.latitude);
    // Exclude the largest gap on the longitude circle to fit dateline runs.
    final longitudes = points.map((p) => p.longitude).toList()..sort();
    var largestGap = -1.0, gapIndex = 0;
    for (var i = 0; i < longitudes.length; i++) {
      final next = i == longitudes.length - 1
          ? longitudes.first + 360
          : longitudes[i + 1];
      if (next - longitudes[i] > largestGap) {
        largestGap = next - longitudes[i];
        gapIndex = i;
      }
    }
    return LatLngBounds(
      southwest: LatLng(
        latitudes.reduce(math.min),
        longitudes[(gapIndex + 1) % longitudes.length],
      ),
      northeast: LatLng(latitudes.reduce(math.max), longitudes[gapIndex]),
    );
  }
}
