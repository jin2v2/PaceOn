import 'package:flutter/material.dart';

import '../services/api_onboarding_repository.dart';
import '../services/onboarding_repository.dart';
import '../services/paceon_api_client.dart';
import '../theme/home_theme.dart';
import '../l10n/profile_strings.dart';
import '../models/profile_field.dart';
import 'profile_consent_dialog.dart';

class ProfileScreen extends StatefulWidget {
  const ProfileScreen({super.key, required this.repository});
  final OnboardingRepository repository;
  @override
  State<ProfileScreen> createState() => _ProfileScreenState();
}

class _ProfileScreenState extends State<ProfileScreen> {
  OnboardingData? _data;
  String? _error;
  bool _editing = false;
  int _loadId = 0;
  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    final request = ++_loadId;
    try {
      final data = await widget.repository.load();
      if (mounted && request == _loadId) {
        setState(() {
          _data = data;
          _error = null;
        });
      }
    } catch (_) {
      if (mounted && request == _loadId) {
        setState(() => _error = ProfileStrings.loadFailed);
      }
    }
  }

  Future<void> _edit(int index) async {
    if (_data == null || _editing) return;
    _editing = true;
    try {
      if (!_data!.hasCurrentProfileConsent) {
        final accepted = await ProfileConsentDialog.show(context, _data!);
        if (accepted == null || !mounted) return;
        if (!accepted.hasCurrentProfileConsent) {
          throw const ProfileConsentRequiredException();
        }
        await widget.repository.save(accepted);
        if (!mounted) return;
        setState(() => _data = accepted);
      }
      await Navigator.push<void>(
        context,
        MaterialPageRoute(
          builder: (_) => _ProfileFieldScreen(
            initial: _data!,
            index: index,
            repository: widget.repository,
          ),
        ),
      );
      if (mounted) await _load();
    } catch (error) {
      if (mounted) {
        setState(
          () => _error = error is ProfileConsentRequiredException
              ? ProfileStrings.consentRequired
              : ProfileStrings.saveFailed,
        );
      }
    } finally {
      _editing = false;
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text(ProfileStrings.title)),
    body: ListView(
      padding: const EdgeInsets.all(24),
      children: [
        const Text(
          ProfileStrings.hero,
          style: TextStyle(
            fontSize: 28,
            fontWeight: FontWeight.w700,
            height: 1.35,
          ),
        ),
        const SizedBox(height: 12),
        const Text(
          ProfileStrings.description,
          style: TextStyle(color: HomeColors.secondary, height: 1.5),
        ),
        const SizedBox(height: 28),
        if (_data == null && _error == null)
          const Center(child: CircularProgressIndicator()),
        if (_data case final data?)
          Material(
            color: Colors.white,
            borderRadius: BorderRadius.circular(24),
            child: Column(
              children: [
                for (final (i, label, value) in [
                  (
                    0,
                    ProfileStrings.nickname,
                    data.nickname ?? ProfileStrings.enter,
                  ),
                  (
                    1,
                    ProfileStrings.birthYear,
                    data.birthYear == null
                        ? ProfileStrings.enter
                        : '${data.birthYear}년',
                  ),
                  (
                    2,
                    ProfileStrings.height,
                    data.heightCm == null
                        ? ProfileStrings.enter
                        : '${data.heightCm}cm',
                  ),
                  (
                    3,
                    ProfileStrings.weight,
                    data.weightKg == null
                        ? ProfileStrings.enter
                        : '${data.weightKg}kg',
                  ),
                ])
                  ListTile(
                    contentPadding: const EdgeInsets.symmetric(
                      horizontal: 20,
                      vertical: 10,
                    ),
                    title: Text(label),
                    subtitle: Text(value),
                    trailing: const Icon(Icons.chevron_right),
                    onTap: () => _edit(i),
                  ),
              ],
            ),
          ),
        if (_error != null) ...[
          Text(_error!),
          TextButton(onPressed: _load, child: const Text(ProfileStrings.retry)),
        ],
        const SizedBox(height: 24),
        Text(
          widget.repository is ApiOnboardingRepository
              ? ProfileStrings.retainedServer
              : ProfileStrings.retainedLocal,
          style: const TextStyle(color: HomeColors.secondary, height: 1.6),
        ),
      ],
    ),
  );
}

class _ProfileFieldScreen extends StatefulWidget {
  const _ProfileFieldScreen({
    required this.initial,
    required this.index,
    required this.repository,
  });
  final OnboardingData initial;
  final int index;
  final OnboardingRepository repository;
  @override
  State<_ProfileFieldScreen> createState() => _ProfileFieldScreenState();
}

class _ProfileFieldScreenState extends State<_ProfileFieldScreen> {
  late final _input = TextEditingController(
    text: switch (widget.index) {
      0 => widget.initial.nickname ?? '',
      1 => widget.initial.birthYear?.toString() ?? '',
      2 => widget.initial.heightCm?.toString() ?? '',
      _ => widget.initial.weightKg?.toString() ?? '',
    },
  );
  bool _busy = false;
  String? _error;
  @override
  void dispose() {
    _input.dispose();
    super.dispose();
  }

  Future<void> _save() async {
    if (_busy) return;
    final nickname = widget.index == 0
        ? NicknameField.parse(_input.text)
        : null;
    final field = widget.index == 0
        ? null
        : ProfileField.values[widget.index - 1];
    final value = field?.parse(_input.text);
    if ((widget.index == 0 && nickname == null) ||
        (widget.index != 0 && value == null)) {
      setState(
        () => _error = widget.index == 0 ? NicknameField.error : field!.error,
      );
      return;
    }
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      // Reload before applying one field so unrelated saved settings survive.
      final latest = await widget.repository.load();
      if (!latest.hasCurrentProfileConsent) {
        throw const ProfileConsentRequiredException();
      }
      if (nickname != null && nickname != latest.nickname) {
        final repository = widget.repository;
        if (repository is NicknameAvailabilityRepository) {
          final availabilityRepository =
              repository as NicknameAvailabilityRepository;
          final available = await availabilityRepository.nicknameAvailable(
            nickname,
          );
          if (!available) {
            if (mounted) setState(() => _error = '이미 사용 중인 닉네임이에요.');
            return;
          }
        }
      }
      final next = widget.index == 0
          ? latest.copyWith(nickname: nickname)
          : field!.update(latest, value!);
      await widget.repository.save(next);
      if (mounted) Navigator.pop(context);
    } catch (error) {
      if (mounted) {
        setState(() {
          _error = switch (error) {
            ProfileConsentRequiredException() => ProfileStrings.consentRequired,
            PaceOnApiException(code: 'NICKNAME_ALREADY_IN_USE') =>
              '이미 사용 중인 닉네임이에요.',
            _ => ProfileStrings.saveFailed,
          };
        });
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final label = [
      ProfileStrings.nickname,
      ProfileStrings.birthYear,
      ProfileStrings.height,
      ProfileStrings.weight,
    ][widget.index];
    return PopScope(
      canPop: !_busy,
      child: Scaffold(
        appBar: AppBar(title: Text(ProfileStrings.edit(label))),
        body: SafeArea(
          child: ListView(
            padding: const EdgeInsets.all(24),
            children: [
              Text(
                ProfileStrings.prompt(label),
                style: const TextStyle(
                  fontSize: 28,
                  fontWeight: FontWeight.w700,
                ),
              ),
              const SizedBox(height: 36),
              TextField(
                controller: _input,
                enabled: !_busy,
                autofocus: true,
                keyboardType: widget.index == 0
                    ? TextInputType.text
                    : TextInputType.numberWithOptions(
                        decimal: widget.index > 1,
                      ),
                decoration: InputDecoration(
                  labelText: label,
                  suffixText: [null, '년', 'cm', 'kg'][widget.index],
                  errorText: _error,
                ),
                onSubmitted: (_) => _save(),
              ),
              const SizedBox(height: 32),
              FilledButton(
                onPressed: _busy ? null : _save,
                style: FilledButton.styleFrom(
                  minimumSize: const Size.fromHeight(56),
                ),
                child: Text(
                  _busy ? ProfileStrings.saving : ProfileStrings.save,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
