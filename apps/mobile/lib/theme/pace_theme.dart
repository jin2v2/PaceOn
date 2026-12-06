import 'package:flutter/material.dart';

abstract final class PaceColors {
  static const lilacPaper = Color(0xFF11101C);
  static const paper = Color(0xFF201C34);
  static const ink = Color(0xFF151426);
  static const inkRaised = Color(0xFF25213B);
  static const indigo = Color(0xFF8B7CFF);
  static const lavender = Color(0xFFC7B6FF);
  static const lavenderSoft = Color(0xFF302A50);
  static const tangerine = Color(0xFFFF8D68);
  static const mint = Color(0xFF65D6B5);
  static const petPaper = Color(0xFFFFEFD7);
  static const line = Color(0xFF40385D);
  static const text = Color(0xFFF8F5FF);
  static const textMuted = Color(0xFFAAA3BE);
}

abstract final class PaceRadii {
  static const double panel = 28;
  static const double inset = 18;
  static const double control = 16;
}

abstract final class PaceText {
  static const tabular = <FontFeature>[FontFeature.tabularFigures()];
}

ThemeData buildPaceTheme(Brightness brightness) {
  final scheme = const ColorScheme.dark(
    primary: PaceColors.indigo,
    onPrimary: Colors.white,
    secondary: PaceColors.tangerine,
    onSecondary: PaceColors.ink,
    tertiary: PaceColors.mint,
    onTertiary: PaceColors.ink,
    surface: PaceColors.paper,
    onSurface: PaceColors.text,
    error: Color(0xFFFF6F7D),
  );
  final base = ThemeData(
    useMaterial3: true,
    brightness: Brightness.dark,
    colorScheme: scheme,
    fontFamily: 'Pretendard',
    scaffoldBackgroundColor: PaceColors.lilacPaper,
    splashFactory: InkSparkle.splashFactory,
  );
  return base.copyWith(
    textTheme: base.textTheme
        .copyWith(
          displayLarge: const TextStyle(
            fontSize: 58,
            height: .94,
            fontWeight: FontWeight.w900,
            color: PaceColors.text,
            letterSpacing: -3,
            fontFeatures: PaceText.tabular,
          ),
          headlineLarge: const TextStyle(
            fontSize: 32,
            height: 1.08,
            fontWeight: FontWeight.w900,
            color: PaceColors.text,
            letterSpacing: -1.4,
          ),
          headlineMedium: const TextStyle(
            fontSize: 24,
            height: 1.18,
            fontWeight: FontWeight.w900,
            color: PaceColors.text,
            letterSpacing: -.7,
          ),
          titleLarge: const TextStyle(
            fontSize: 20,
            height: 1.25,
            fontWeight: FontWeight.w800,
            color: PaceColors.text,
            letterSpacing: -.35,
          ),
          titleMedium: const TextStyle(
            fontSize: 16,
            height: 1.35,
            fontWeight: FontWeight.w700,
            color: PaceColors.text,
          ),
          bodyLarge: const TextStyle(
            fontSize: 16,
            height: 1.5,
            color: PaceColors.text,
          ),
          bodyMedium: const TextStyle(
            fontSize: 14,
            height: 1.48,
            color: PaceColors.textMuted,
          ),
          labelLarge: const TextStyle(
            fontSize: 14,
            height: 1.2,
            fontWeight: FontWeight.w800,
            color: PaceColors.text,
          ),
        )
        .apply(fontFamily: 'Pretendard'),
    cardTheme: CardThemeData(
      color: PaceColors.paper,
      elevation: 0,
      margin: EdgeInsets.zero,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(PaceRadii.panel),
      ),
    ),
    dividerColor: Colors.white.withValues(alpha: .08),
    iconTheme: const IconThemeData(color: PaceColors.text, size: 24),
    navigationBarTheme: NavigationBarThemeData(
      height: 68,
      elevation: 0,
      backgroundColor: PaceColors.inkRaised,
      indicatorColor: PaceColors.indigo.withValues(alpha: .22),
      labelBehavior: NavigationDestinationLabelBehavior.alwaysShow,
      labelTextStyle: const WidgetStatePropertyAll(
        TextStyle(fontSize: 11, fontWeight: FontWeight.w800),
      ),
    ),
    navigationRailTheme: NavigationRailThemeData(
      backgroundColor: PaceColors.ink,
      indicatorColor: PaceColors.indigo.withValues(alpha: .22),
      selectedIconTheme: const IconThemeData(color: PaceColors.lavender),
      selectedLabelTextStyle: const TextStyle(
        color: PaceColors.lavender,
        fontWeight: FontWeight.w800,
      ),
    ),
    filledButtonTheme: FilledButtonThemeData(
      style: FilledButton.styleFrom(
        minimumSize: const Size(48, 56),
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(PaceRadii.control),
        ),
        textStyle: const TextStyle(fontSize: 16, fontWeight: FontWeight.w900),
      ),
    ),
    outlinedButtonTheme: OutlinedButtonThemeData(
      style: OutlinedButton.styleFrom(
        minimumSize: const Size(48, 56),
        side: const BorderSide(color: PaceColors.line),
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(PaceRadii.control),
        ),
        textStyle: const TextStyle(fontSize: 15, fontWeight: FontWeight.w800),
      ),
    ),
    switchTheme: SwitchThemeData(
      thumbColor: WidgetStateProperty.resolveWith(
        (states) => states.contains(WidgetState.selected)
            ? PaceColors.text
            : PaceColors.textMuted,
      ),
      trackColor: WidgetStateProperty.resolveWith(
        (states) => states.contains(WidgetState.selected)
            ? PaceColors.indigo
            : PaceColors.line,
      ),
    ),
    dialogTheme: DialogThemeData(
      backgroundColor: PaceColors.inkRaised,
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(28)),
    ),
  );
}
