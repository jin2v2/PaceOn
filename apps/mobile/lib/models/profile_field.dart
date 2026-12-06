import '../l10n/profile_strings.dart';
import '../services/onboarding_repository.dart';

enum ProfileField {
  birthYear(ProfileStrings.birthYear, '년', 1900, 2100),
  height(ProfileStrings.height, 'cm', 50, 250),
  weight(ProfileStrings.weight, 'kg', 10, 300);

  const ProfileField(this.label, this.unit, this.min, this.max);
  final String label, unit;
  final int min, max;
  double? parse(String input) {
    final value = double.tryParse(input.trim());
    if (value == null ||
        !value.isFinite ||
        value < min ||
        value > effectiveMax ||
        (this == birthYear && value != value.roundToDouble()) ||
        (this != birthYear && !_hasAtMostOneDecimalPlace(value))) {
      return null;
    }
    return value;
  }

  static bool _hasAtMostOneDecimalPlace(double value) {
    final tenths = value * 10;
    return (tenths - tenths.round()).abs() < 0.000000001;
  }

  int get effectiveMax => this == birthYear ? DateTime.now().year : max;

  String get error => this == birthYear
      ? '$min~$effectiveMax 사이의 연도를 입력해주세요.'
      : '$min~$effectiveMax 사이의 값을 소수점 첫째 자리까지 입력해주세요.';
  num? value(OnboardingData data) => switch (this) {
    birthYear => data.birthYear,
    height => data.heightCm,
    weight => data.weightKg,
  };
  String input(OnboardingData data) => value(data)?.toString() ?? '';
  OnboardingData update(OnboardingData data, double value) => switch (this) {
    birthYear => data.copyWith(birthYear: value.toInt()),
    height => data.copyWith(heightCm: value),
    weight => data.copyWith(weightKg: value),
  };
}

abstract final class NicknameField {
  static final _pattern = RegExp(r'^[가-힣A-Za-z0-9]{1,8}$');
  static String? parse(String input) {
    final value = input.trim();
    return _pattern.hasMatch(value) ? value : null;
  }

  static const error = '한글·영문·숫자를 사용해 1~8자로 입력해주세요.';
}
