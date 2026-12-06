import 'package:flutter/material.dart';

import '../../controllers/running_controller.dart';
import '../../l10n/app_strings.dart';
import '../../models/running_session.dart';
import '../../services/running_metronome_settings.dart';
import '../../theme/home_theme.dart';
import 'run_components.dart';

class MetronomeCard extends StatefulWidget {
  const MetronomeCard({super.key, required this.controller});

  final RunningController controller;

  @override
  State<MetronomeCard> createState() => _MetronomeCardState();
}

class _MetronomeCardState extends State<MetronomeCard> {
  int? _pendingBpm;
  bool _saving = false;

  Future<void> _save(RunningMetronomeConfig value) async {
    if (_saving) return;
    setState(() => _saving = true);
    await widget.controller.setMetronome(value);
    if (mounted) {
      setState(() {
        _saving = false;
        _pendingBpm = null;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final config = widget.controller.metronome;
    final bpm = _pendingBpm ?? config.bpm;
    final locked =
        _saving ||
        widget.controller.savingMetronome ||
        widget.controller.ended ||
        widget.controller.phase == RunPhase.ending;
    return RunCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              const Icon(Icons.music_note_outlined, color: HomeColors.primary),
              const SizedBox(width: 8),
              const Expanded(
                child: Text(
                  AppStrings.metronomeTitle,
                  style: TextStyle(fontSize: 16, fontWeight: FontWeight.w700),
                ),
              ),
              Switch(
                key: const Key('metronome-enabled'),
                value: config.enabled,
                onChanged: locked
                    ? null
                    : (enabled) => _save(
                        RunningMetronomeConfig(
                          enabled: enabled,
                          bpm: config.bpm,
                        ),
                      ),
              ),
            ],
          ),
          Text(
            AppStrings.metronomeBpm(bpm),
            key: const Key('metronome-bpm'),
            style: const TextStyle(fontSize: 18, fontWeight: FontWeight.w700),
          ),
          Slider(
            key: const Key('metronome-slider'),
            value: bpm.toDouble(),
            min: RunningMetronomeSettings.minBpm.toDouble(),
            max: RunningMetronomeSettings.maxBpm.toDouble(),
            divisions:
                (RunningMetronomeSettings.maxBpm -
                    RunningMetronomeSettings.minBpm) ~/
                5,
            label: AppStrings.metronomeBpm(bpm),
            onChanged: locked || !config.enabled
                ? null
                : (value) =>
                      setState(() => _pendingBpm = (value / 5).round() * 5),
            onChangeEnd: locked || !config.enabled
                ? null
                : (value) => _save(
                    RunningMetronomeConfig(
                      enabled: true,
                      bpm: (value / 5).round() * 5,
                    ),
                  ),
          ),
          const Text(
            AppStrings.metronomeHint,
            style: TextStyle(
              color: HomeColors.secondary,
              fontSize: 12,
              height: 1.5,
            ),
          ),
        ],
      ),
    );
  }
}
