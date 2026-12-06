import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/controllers/running_controller.dart';
import 'package:pacepet_flutter/models/running_session.dart';
import 'package:pacepet_flutter/screens/running_tab.dart';
import 'package:pacepet_flutter/services/running_metronome_settings.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/running/metronome_card.dart';

import 'running_test.dart'
    show MemoryRunStore, FakeRunningWatch, MemorySensorConsentRepository;
import 'running_audio_map_test.dart' show MemoryAudioSettings;

class MemoryMetronomeSettings implements RunningMetronomeSettings {
  RunningMetronomeConfig value = const RunningMetronomeConfig();
  bool fail = false;

  @override
  Future<RunningMetronomeConfig> load() async => value;

  @override
  Future<void> save(RunningMetronomeConfig config) async {
    if (fail) throw StateError('save failed');
    value = config;
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('saved beat setting is restored for the next run', () async {
    final settings = MemoryMetronomeSettings();
    final watch = FakeRunningWatch();
    final store = MemoryRunStore();
    final consent = MemorySensorConsentRepository();
    final first = RunningController(
      watch: watch,
      store: store,
      consentRepository: consent,
      audioSettings: MemoryAudioSettings(),
      metronomeSettings: settings,
    );
    await first.initialize();
    expect(
      await first.setMetronome(
        const RunningMetronomeConfig(enabled: true, bpm: 185),
      ),
      true,
    );
    first.dispose();

    final restored = RunningController(
      watch: watch,
      store: store,
      consentRepository: consent,
      audioSettings: MemoryAudioSettings(),
      metronomeSettings: settings,
    );
    await restored.initialize();
    expect(restored.metronome.enabled, true);
    expect(restored.metronome.bpm, 185);
    restored.dispose();
    await watch.stream.close();
  });

  testWidgets('metronome switch persists and can be changed during a run', (
    tester,
  ) async {
    final settings = MemoryMetronomeSettings();
    final watch = FakeRunningWatch();
    final controller = RunningController(
      watch: watch,
      store: MemoryRunStore(),
      consentRepository: MemorySensorConsentRepository(),
      audioSettings: MemoryAudioSettings(),
      metronomeSettings: settings,
    );
    addTearDown(controller.dispose);
    addTearDown(watch.stream.close);
    await controller.initialize();
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: Scaffold(
          body: ListenableBuilder(
            listenable: controller,
            builder: (_, _) => MetronomeCard(controller: controller),
          ),
        ),
      ),
    );

    expect(controller.metronome.enabled, false);
    expect(controller.metronome.bpm, 170);
    await tester.tap(find.byKey(const Key('metronome-enabled')));
    await tester.pumpAndSettle();
    expect(settings.value.enabled, true);
    expect(tester.widget<Slider>(find.byType(Slider)).onChanged, isNotNull);

    controller.phase = RunPhase.running;
    final slider = tester.getRect(find.byType(Slider));
    await tester.tapAt(Offset(slider.right - 24, slider.center.dy));
    await tester.pumpAndSettle();
    expect(settings.value.bpm, 200);

    await tester.tap(find.byKey(const Key('metronome-enabled')));
    await tester.pumpAndSettle();
    expect(settings.value.enabled, false);
    expect(settings.value.bpm, 200);

    settings.fail = true;
    await tester.tap(find.byKey(const Key('metronome-enabled')));
    await tester.pumpAndSettle();
    expect(controller.metronome.enabled, false);
    expect(settings.value.enabled, false);

    settings.fail = false;
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: Scaffold(body: RunningTab(controller: controller)),
      ),
    );
    await tester.tap(find.byKey(const Key('metronome-quick-toggle')));
    await tester.pumpAndSettle();
    expect(settings.value.enabled, true);
  });
}
