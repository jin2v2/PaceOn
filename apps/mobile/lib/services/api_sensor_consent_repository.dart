import 'paceon_backend_api.dart';
import 'sensor_consent_repository.dart';

class ApiSensorConsentRepository implements SensorConsentRepository {
  ApiSensorConsentRepository({required this.api, required this.pendingConsent});

  final PaceOnBackendApi api;
  final SensorConsentRepository pendingConsent;

  @override
  Future<SensorConsent?> load() async {
    try {
      final profile = await api.profile();
      if (profile['profile_completed'] != true) {
        return await pendingConsent.load();
      }
      final consent = _fromProfile(profile);
      await _cache(consent);
      return consent;
    } catch (error, stackTrace) {
      try {
        return await pendingConsent.load();
      } catch (_) {
        Error.throwWithStackTrace(error, stackTrace);
      }
    }
  }

  SensorConsent? _fromProfile(Map<String, dynamic> profile) {
    if (profile['heart_rate_consent'] != true) return null;
    final updated = DateTime.tryParse(
      profile['consent_updated_at'] as String? ?? '',
    );
    return SensorConsent(
      version: SensorConsent.currentVersion,
      acceptedAt:
          updated?.millisecondsSinceEpoch ??
          DateTime.now().millisecondsSinceEpoch,
    );
  }

  Future<void> _cache(SensorConsent? consent) async {
    try {
      await pendingConsent.save(consent);
    } catch (_) {
      // A secure-storage failure must not hide an authoritative API result.
    }
  }

  @override
  Future<void> save(SensorConsent? consent) async {
    final profile = await api.profile();
    if (profile['profile_completed'] == true) {
      await api.updateHeartRateConsent(consent != null);
      await _cache(consent);
      return;
    }
    await pendingConsent.save(consent);
  }
}
