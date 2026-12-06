import 'package:flutter/material.dart';

abstract final class HomeColors {
  static const background = Color(0xFFF7F8FC);
  static const ink = Color(0xFF202337);
  static const secondary = Color(0xFF5E6275);
  static const primary = Color(0xFF6250D8);
  static const lavender = Color(0xFFEAE5FF);
  static const teal = Color(0xFF216C61);
  static const softTeal = Color(0xFFE6F1ED);
  static const selected = Color(0xFFE5DCFB);
  static const active = Color(0xFF654AFF);
  static const muted = Color(0xFF887BAE);

  /// 차트 계열 전용. 본문 teal(0xFF216C61)은 채도가 낮아 선으로 그리면 회색으로
  /// 읽힌다. 이 값은 primary 와의 색약 분리(ΔE 8.7 tritan)와 채도 하한을 함께
  /// 통과한 값이다.
  static const chartPace = primary;
  static const chartHeartRate = Color(0xFF0F8A74);
}

ThemeData buildHomeTheme() {
  final base = ThemeData(
    useMaterial3: true,
    fontFamily: 'Pretendard',
    colorScheme: ColorScheme.fromSeed(
      seedColor: HomeColors.primary,
      surface: HomeColors.background,
    ),
    scaffoldBackgroundColor: HomeColors.background,
  );
  return base.copyWith(
    textTheme: base.textTheme.apply(
      bodyColor: HomeColors.ink,
      displayColor: HomeColors.ink,
    ),
    textButtonTheme: TextButtonThemeData(
      style: TextButton.styleFrom(
        minimumSize: const Size(48, 48),
        foregroundColor: HomeColors.primary,
      ),
    ),
    snackBarTheme: const SnackBarThemeData(behavior: SnackBarBehavior.floating),
  );
}

TextStyle homeNumber(double size) => TextStyle(
  fontFamily: 'BarlowCondensed',
  fontFamilyFallback: const ['Pretendard'],
  fontSize: size,
  height: 1,
  fontWeight: FontWeight.w600,
  color: HomeColors.ink,
  fontFeatures: const [FontFeature.tabularFigures()],
);
