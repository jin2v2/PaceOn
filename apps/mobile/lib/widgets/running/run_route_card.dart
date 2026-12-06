import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:google_maps_flutter/google_maps_flutter.dart';

import '../../l10n/app_strings.dart';
import '../../models/run_route_geometry.dart';
import '../../models/running_session.dart';
import '../../theme/home_theme.dart';
import '../run_photo/run_route_painter.dart';
import 'run_components.dart';

class RunRouteCard extends StatefulWidget {
  const RunRouteCard({
    super.key,
    required this.points,
    required this.status,
    this.onRefresh,
  });
  final List<RunRoutePoint> points;
  final RunRouteStatus status;
  final VoidCallback? onRefresh;
  @override
  State<RunRouteCard> createState() => _RunRouteCardState();
}

class _RunRouteCardState extends State<RunRouteCard> {
  late final Future<bool> _available = _mapAvailable();
  bool _opening = false;
  Future<bool> _mapAvailable() async {
    if (kIsWeb || defaultTargetPlatform != TargetPlatform.android) return false;
    try {
      return await const MethodChannel('com.isixs.paceon/maps')
              .invokeMethod<bool>('isConfigured') ??
          false;
    } catch (_) {
      return false;
    }
  }

  Future<void> _expand() async {
    if (_opening) return;
    _opening = true;
    try {
      await Navigator.push(
        context,
        MaterialPageRoute<void>(
          builder: (_) => Theme(
            data: buildHomeTheme(),
            child: Scaffold(
              appBar: AppBar(title: const Text(AppStrings.runRoute)),
              body: SafeArea(
                child: _RouteMap(points: widget.points, interactive: true),
              ),
            ),
          ),
        ),
      );
    } finally {
      _opening = false;
    }
  }

  @override
  Widget build(BuildContext context) {
    final usable = RunRouteGeometry(widget.points).points.isNotEmpty;
    return RunCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const Text(
            AppStrings.runRoute,
            style: TextStyle(fontWeight: FontWeight.w700, fontSize: 16),
          ),
          const SizedBox(height: 12),
          if (!usable) ...[
            Text(
              widget.status.message,
              style: const TextStyle(height: 1.5, color: HomeColors.secondary),
            ),
            if (widget.onRefresh != null)
              Align(
                alignment: Alignment.centerLeft,
                child: TextButton.icon(
                  onPressed: widget.onRefresh,
                  icon: const Icon(Icons.refresh),
                  label: const Text(AppStrings.checkAgain),
                ),
              ),
          ] else
            FutureBuilder<bool>(
              future: _available,
              builder: (context, snapshot) => Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  ClipRRect(
                    borderRadius: BorderRadius.circular(12),
                    child: SizedBox(
                      height: 220,
                      child: snapshot.data == true
                          ? _RouteMap(points: widget.points)
                          : ColoredBox(
                              color: HomeColors.lavender,
                              child: Padding(
                                padding: const EdgeInsets.all(20),
                                child: CustomPaint(
                                  painter: RunRoutePainter(widget.points),
                                ),
                              ),
                            ),
                    ),
                  ),
                  const SizedBox(height: 8),
                  Text(
                    widget.status == RunRouteStatus.ready
                        ? snapshot.data == true
                              ? AppStrings.mapSource
                              : AppStrings.mapUnavailable
                        : AppStrings.mapPartial,
                    style: const TextStyle(
                      fontSize: 12,
                      height: 1.5,
                      color: HomeColors.secondary,
                    ),
                  ),
                  if (snapshot.data == true) ...[
                    Align(
                      alignment: Alignment.centerLeft,
                      child: TextButton.icon(
                        onPressed: _expand,
                        icon: const Icon(Icons.open_in_full, size: 18),
                        label: const Text(AppStrings.mapExpand),
                      ),
                    ),
                    const Text(
                      AppStrings.mapConnectionHint,
                      style: TextStyle(
                        fontSize: 11,
                        color: HomeColors.secondary,
                      ),
                    ),
                  ],
                ],
              ),
            ),
        ],
      ),
    );
  }
}

class _RouteMap extends StatefulWidget {
  const _RouteMap({required this.points, this.interactive = false});
  final List<RunRoutePoint> points;
  final bool interactive;
  @override
  State<_RouteMap> createState() => _RouteMapState();
}

class _RouteMapState extends State<_RouteMap> {
  GoogleMapController? _controller;
  Future<void> _fit() async {
    final geometry = RunRouteGeometry(widget.points);
    if (_controller == null || geometry.points.isEmpty) return;
    final bounds = geometry.bounds!;
    try {
      await _controller!.moveCamera(
        bounds.southwest == bounds.northeast
            ? CameraUpdate.newLatLngZoom(geometry.points.first, 17)
            : CameraUpdate.newLatLngBounds(bounds, 40),
      );
    } on PlatformException {
      // The native map may have been disposed while a resize was queued.
    }
  }

  @override
  void didUpdateWidget(covariant _RouteMap oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.points != widget.points) _fit();
  }

  @override
  Widget build(BuildContext context) {
    final geometry = RunRouteGeometry(widget.points);
    return Stack(
      children: [
        GoogleMap(
          initialCameraPosition: CameraPosition(
            target: geometry.points.first,
            zoom: 15,
          ),
          onMapCreated: (controller) {
            _controller = controller;
            _fit();
          },
          myLocationEnabled: false,
          myLocationButtonEnabled: false,
          mapToolbarEnabled: false,
          zoomControlsEnabled: false,
          scrollGesturesEnabled: widget.interactive,
          zoomGesturesEnabled: widget.interactive,
          rotateGesturesEnabled: widget.interactive,
          tiltGesturesEnabled: false,
          polylines: {
            for (final segment in geometry.segments.indexed)
              if (segment.$2.length >= 2)
                Polyline(
                  polylineId: PolylineId('route-${segment.$1}'),
                  points: segment.$2,
                  color: HomeColors.primary,
                  width: 5,
                  startCap: Cap.roundCap,
                  endCap: Cap.roundCap,
                ),
          },
          markers: {
            Marker(
              markerId: const MarkerId('start'),
              position: geometry.points.first,
              infoWindow: const InfoWindow(title: AppStrings.mapStart),
              icon: BitmapDescriptor.defaultMarkerWithHue(
                BitmapDescriptor.hueGreen,
              ),
            ),
            if (geometry.points.length > 1)
              Marker(
                markerId: const MarkerId('end'),
                position: geometry.points.last,
                infoWindow: const InfoWindow(title: AppStrings.mapEnd),
              ),
          },
        ),
        if (widget.interactive)
          Positioned(
            right: 16,
            top: 16,
            child: FloatingActionButton.small(
              heroTag: null,
              onPressed: _fit,
              tooltip: AppStrings.mapFitRoute,
              child: const Icon(Icons.center_focus_strong),
            ),
          ),
      ],
    );
  }
}
