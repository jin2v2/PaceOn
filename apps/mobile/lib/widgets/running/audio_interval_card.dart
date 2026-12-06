import 'package:flutter/material.dart';

import '../../controllers/running_controller.dart';
import '../../l10n/app_strings.dart';
import '../../services/running_audio_settings.dart';
import '../../theme/home_theme.dart';
import 'run_components.dart';

class AudioIntervalCard extends StatefulWidget {
  const AudioIntervalCard({super.key, required this.controller});
  final RunningController controller;

  @override
  State<AudioIntervalCard> createState() => _AudioIntervalCardState();
}

class _AudioIntervalCardState extends State<AudioIntervalCard> {
  static final _distances = RunningAudioSettings.intervals
      .where((meters) => meters > 0)
      .toList(growable: false);
  bool _previewing = false;
  bool _saving = false;
  int? _pendingMeters;
  int _lastEnabledMeters = RunningAudioSettings.defaultIntervalMeters;

  Future<void> _save(int meters) async {
    if (_saving) return;
    setState(() {
      _saving = true;
      _pendingMeters = meters;
    });
    final saved = await widget.controller.setAudioInterval(meters);
    if (!mounted) return;
    setState(() {
      if (saved && meters > 0) _lastEnabledMeters = meters;
      _pendingMeters = null;
      _saving = false;
    });
  }

  Future<void> _preview() async {
    if (_previewing) return;
    setState(() => _previewing = true);
    try {
      final played = await widget.controller.audioSettings.preview(
        widget.controller.audioIntervalMeters,
      );
      if (!played) throw StateError('audio unavailable');
    } catch (_) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text(AppStrings.audioPreviewFailed)),
        );
      }
    } finally {
      if (mounted) setState(() => _previewing = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final committed = widget.controller.audioIntervalMeters;
    if (committed > 0) _lastEnabledMeters = committed;
    final meters = _pendingMeters ?? committed;
    final enabled = meters > 0;
    final locked =
        _saving ||
        _previewing ||
        widget.controller.savingAudioSettings ||
        widget.controller.active ||
        widget.controller.ended;
    final index = _distances.indexOf(enabled ? meters : _lastEnabledMeters);
    return RunCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              const Icon(Icons.volume_up_outlined, color: HomeColors.primary),
              const SizedBox(width: 8),
              const Expanded(
                child: Text(
                  AppStrings.audioIntervalTitle,
                  style: TextStyle(fontSize: 16, fontWeight: FontWeight.w700),
                ),
              ),
              Semantics(
                label: AppStrings.audioIntervalTitle,
                child: Switch(
                  key: const ValueKey('audio-interval-enabled'),
                  value: enabled,
                  onChanged: locked
                      ? null
                      : (value) => _save(value ? _lastEnabledMeters : 0),
                ),
              ),
            ],
          ),
          const SizedBox(height: 12),
          Text(
            AppStrings.audioInterval(meters),
            key: const ValueKey('audio-interval-value'),
            style: const TextStyle(fontSize: 18, fontWeight: FontWeight.w700),
          ),
          Slider(
            key: const ValueKey('audio-interval-slider'),
            value: index.clamp(0, _distances.length - 1).toDouble(),
            min: 0,
            max: (_distances.length - 1).toDouble(),
            divisions: _distances.length - 1,
            label: AppStrings.audioInterval(
              _distances[index.clamp(0, _distances.length - 1)],
            ),
            semanticFormatterCallback: (value) =>
                AppStrings.audioInterval(_distances[value.round()]),
            onChanged: locked || !enabled
                ? null
                : (value) => setState(
                    () => _pendingMeters = _distances[value.round()],
                  ),
            onChangeEnd: locked || !enabled
                ? null
                : (value) => _save(_distances[value.round()]),
          ),
          Row(
            children: [
              for (final distance in _distances)
                Expanded(
                  child: Text(
                    '${distance ~/ 1000}km',
                    textAlign: TextAlign.center,
                    style: const TextStyle(
                      color: HomeColors.secondary,
                      fontSize: 12,
                    ),
                  ),
                ),
            ],
          ),
          const SizedBox(height: 8),
          const Text(
            AppStrings.audioIntervalHint,
            style: TextStyle(
              color: HomeColors.secondary,
              fontSize: 12,
              height: 1.5,
            ),
          ),
          TextButton.icon(
            onPressed: locked || _pendingMeters != null ? null : _preview,
            icon: const Icon(Icons.play_circle_outline, size: 20),
            label: const Text(AppStrings.audioPreview),
          ),
        ],
      ),
    );
  }
}
