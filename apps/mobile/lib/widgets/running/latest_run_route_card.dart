import 'package:flutter/material.dart';

import '../../controllers/running_controller.dart';
import '../../models/running_session.dart';
import '../../services/run_route_repository.dart';
import 'run_route_card.dart';

/// Read-only archive projection: opening My Page never changes the active run.
class LatestRunRouteCard extends StatefulWidget {
  const LatestRunRouteCard({super.key, required this.controller});
  final RunningController controller;
  @override
  State<LatestRunRouteCard> createState() => _LatestRunRouteCardState();
}

class _LatestRunRouteCardState extends State<LatestRunRouteCard> {
  late Future<RunRouteData?> _route = _load();
  Future<RunRouteData?> _load() async {
    final history =
        (await widget.controller.store.all())
            .where((document) => document['phase'] == 'ended')
            .toList()
          ..sort(
            (a, b) => ((b['startedAt'] as num?) ?? 0).compareTo(
              (a['startedAt'] as num?) ?? 0,
            ),
          );
    if (history.isEmpty) return null;
    return loadStoredRunRoute(
      widget.controller.store,
      history.first['sessionId'] as String,
    );
  }

  @override
  Widget build(BuildContext context) => FutureBuilder<RunRouteData?>(
    future: _route,
    builder: (context, snapshot) {
      if (snapshot.connectionState == ConnectionState.done &&
          !snapshot.hasError &&
          snapshot.data == null) {
        return const SizedBox.shrink();
      }
      return Padding(
        padding: const EdgeInsets.only(bottom: 18),
        child: RunRouteCard(
          points: snapshot.data?.points ?? const [],
          status: snapshot.hasError
              ? RunRouteStatus.failed
              : snapshot.data?.status ?? RunRouteStatus.loading,
          onRefresh: snapshot.connectionState == ConnectionState.waiting
              ? null
              : () => setState(() => _route = _load()),
        ),
      );
    },
  );
}
