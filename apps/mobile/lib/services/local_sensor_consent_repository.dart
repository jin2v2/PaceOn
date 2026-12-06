import 'local_account_store.dart';
import 'sensor_consent_repository.dart';

class LocalSensorConsentRepository implements SensorConsentRepository {
  LocalSensorConsentRepository(this.store);

  final LocalAccountStore store;

  @override
  Future<SensorConsent?> load() async {
    final data = await store.readJson('sensor-consent');
    if (data == null) return null;
    return SensorConsent(
      version: data['version'] as int,
      acceptedAt: data['acceptedAt'] as int,
    );
  }

  @override
  Future<void> save(SensorConsent? consent) => store.writeJson(
    'sensor-consent',
    consent == null
        ? null
        : {'version': consent.version, 'acceptedAt': consent.acceptedAt},
  );
}
