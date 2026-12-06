/// Consent state for the current account.
class SensorConsent {
  const SensorConsent({required this.version, required this.acceptedAt});
  static const currentVersion = 1;
  final int version;
  final int acceptedAt;
  bool get isCurrent => version == currentVersion;
}

abstract interface class SensorConsentRepository {
  Future<SensorConsent?> load();
  Future<void> save(SensorConsent? consent);
}

class UnconfiguredSensorConsentRepository implements SensorConsentRepository {
  const UnconfiguredSensorConsentRepository();

  @override
  Future<SensorConsent?> load() async => null;

  @override
  Future<void> save(SensorConsent? consent) =>
      Future.error(StateError('Account consent API is not configured'));
}
