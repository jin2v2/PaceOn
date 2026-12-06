import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../theme/home_theme.dart';
import '../theme/pace_theme.dart';
import 'home_assets.dart';
import '../l10n/app_strings.dart';

class PaceDestination {
  const PaceDestination(this.label, this.icon, this.selectedIcon);

  final String label;
  final IconData icon;
  final IconData selectedIcon;
}

const homeDestinationIndex = 1;

const paceDestinations = [
  PaceDestination(
    AppStrings.ranking,
    Icons.emoji_events_outlined,
    Icons.emoji_events_rounded,
  ),
  PaceDestination(AppStrings.home, Icons.home_outlined, Icons.home_rounded),
  PaceDestination(
    AppStrings.my,
    Icons.person_outline_rounded,
    Icons.person_rounded,
  ),
];

class AdaptiveShell extends StatelessWidget {
  const AdaptiveShell({
    super.key,
    required this.index,
    required this.onDestinationSelected,
    required this.child,
    this.hideNavigation = false,
    this.homeStyle = false,
  });

  final int index;
  final ValueChanged<int> onDestinationSelected;
  final Widget child;
  final bool hideNavigation;
  final bool homeStyle;

  @override
  Widget build(BuildContext context) {
    final inheritedTheme = Theme.of(context);
    final pageTheme = homeStyle ? buildHomeTheme() : inheritedTheme;
    final overlay = SystemUiOverlayStyle(
      statusBarColor: Colors.transparent,
      systemNavigationBarColor: Colors.transparent,
      statusBarIconBrightness: homeStyle ? Brightness.dark : Brightness.light,
      systemNavigationBarIconBrightness: homeStyle
          ? Brightness.dark
          : Brightness.light,
    );
    return AnnotatedRegion<SystemUiOverlayStyle>(
      value: overlay,
      child: Theme(
        data: pageTheme,
        child: LayoutBuilder(
          builder: (context, constraints) {
            final useRail = constraints.maxWidth >= 600;
            final duration = MediaQuery.disableAnimationsOf(context)
                ? Duration.zero
                : const Duration(milliseconds: 220);
            final pageContent = homeStyle
                ? Center(
                    child: ConstrainedBox(
                      constraints: const BoxConstraints(maxWidth: 600),
                      child: child,
                    ),
                  )
                : Stack(
                    children: [
                      const Positioned.fill(
                        child: IgnorePointer(
                          child: CustomPaint(painter: _LaneGrid()),
                        ),
                      ),
                      Center(
                        child: ConstrainedBox(
                          constraints: const BoxConstraints(maxWidth: 760),
                          child: child,
                        ),
                      ),
                    ],
                  );
            final content = AnimatedSwitcher(
              duration: duration,
              switchInCurve: Curves.easeOutCubic,
              switchOutCurve: Curves.easeInCubic,
              layoutBuilder: (currentChild, previousChildren) => Stack(
                alignment: Alignment.topCenter,
                children: [
                  for (final previous in previousChildren)
                    ExcludeSemantics(child: IgnorePointer(child: previous)),
                  ?currentChild,
                ],
              ),
              transitionBuilder: (transitionChild, animation) {
                final offset = Tween<Offset>(
                  begin: const Offset(0, .025),
                  end: Offset.zero,
                ).animate(animation);
                return FadeTransition(
                  opacity: animation,
                  child: SlideTransition(
                    position: offset,
                    child: transitionChild,
                  ),
                );
              },
              child: Theme(
                key: ValueKey('shell-page-$index'),
                data: pageTheme,
                child: ColoredBox(
                  color: pageTheme.scaffoldBackgroundColor,
                  child: pageContent,
                ),
              ),
            );

            if (useRail && !hideNavigation) {
              return Scaffold(
                body: SafeArea(
                  child: Row(
                    children: [
                      NavigationRail(
                        selectedIndex: index,
                        onDestinationSelected: onDestinationSelected,
                        labelType: NavigationRailLabelType.all,
                        groupAlignment: homeStyle ? 0 : -.2,
                        leading: homeStyle
                            ? null
                            : const Padding(
                                padding: EdgeInsets.only(top: 12, bottom: 24),
                                child: _BrandMark(),
                              ),
                        destinations: [
                          for (var i = 0; i < homeDestinations.length; i++)
                            NavigationRailDestination(
                              icon: homeStyle
                                  ? HomeAssetIcon(homeDestinations[i].$2)
                                  : Icon(paceDestinations[i].icon),
                              selectedIcon: homeStyle
                                  ? HomeAssetIcon(homeDestinations[i].$2)
                                  : Icon(paceDestinations[i].selectedIcon),
                              label: Text(homeDestinations[i].$1),
                            ),
                        ],
                      ),
                      if (!homeStyle)
                        VerticalDivider(
                          width: 1,
                          color: Colors.white.withValues(alpha: .07),
                        ),
                      Expanded(child: content),
                    ],
                  ),
                ),
              );
            }

            return Scaffold(
              extendBody: !homeStyle && !hideNavigation,
              body: SafeArea(bottom: hideNavigation, child: content),
              bottomNavigationBar: hideNavigation
                  ? null
                  : SafeArea(
                      top: false,
                      minimum: const EdgeInsets.only(bottom: 8),
                      child: AnimatedPadding(
                        duration: duration,
                        curve: Curves.easeOutCubic,
                        padding: EdgeInsets.symmetric(
                          horizontal: homeStyle ? 24 : 12,
                        ),
                        child: HomeNavigation(
                          index: index,
                          light: homeStyle,
                          onSelected: onDestinationSelected,
                        ),
                      ),
                    ),
            );
          },
        ),
      ),
    );
  }
}

const homeDestinations = [
  (AppStrings.ranking, 'ranking'),
  (AppStrings.home, 'home'),
  (AppStrings.my, 'my_page'),
];

class HomeNavigation extends StatelessWidget {
  const HomeNavigation({
    super.key,
    required this.index,
    required this.onSelected,
    this.light = true,
  });
  final int index;
  final ValueChanged<int> onSelected;
  final bool light;

  @override
  Widget build(BuildContext context) {
    final reduceMotion = MediaQuery.disableAnimationsOf(context);
    final duration = reduceMotion
        ? Duration.zero
        : const Duration(milliseconds: 220);
    final background = light ? Colors.white : PaceColors.inkRaised;
    final indicator = light
        ? HomeColors.selected
        : PaceColors.indigo.withValues(alpha: .22);
    final active = light ? HomeColors.active : PaceColors.lavender;
    final muted = light ? HomeColors.muted : PaceColors.textMuted;
    final safeIndex = index.clamp(0, homeDestinations.length - 1);
    return LayoutBuilder(
      builder: (context, constraints) {
        final itemWidth = (constraints.maxWidth - 16) / homeDestinations.length;
        var labelHeight = 18.0;
        for (final destination in homeDestinations) {
          final painter = TextPainter(
            text: TextSpan(
              text: destination.$1,
              style: const TextStyle(
                fontFamily: 'Pretendard',
                fontSize: 13,
                height: 18 / 13,
                fontWeight: FontWeight.w800,
              ),
            ),
            textDirection: Directionality.of(context),
            textScaler: MediaQuery.textScalerOf(context),
          )..layout(maxWidth: itemWidth);
          if (painter.height > labelHeight) labelHeight = painter.height;
          painter.dispose();
        }
        final navigationHeight = 64 + labelHeight - 18;
        return AnimatedContainer(
          duration: duration,
          curve: Curves.easeOutCubic,
          height: navigationHeight,
          padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
          decoration: BoxDecoration(
            color: background,
            borderRadius: BorderRadius.circular(28),
            boxShadow: [
              BoxShadow(
                color: light
                    ? const Color(0x1F332666)
                    : Colors.black.withValues(alpha: .34),
                blurRadius: light ? 10 : 28,
                offset: Offset(0, light ? 3 : 10),
              ),
            ],
          ),
          child: LayoutBuilder(
            builder: (context, constraints) {
              final itemWidth = constraints.maxWidth / homeDestinations.length;
              return Stack(
                children: [
                  AnimatedPositioned(
                    key: const Key('bottom-nav-indicator'),
                    duration: duration,
                    curve: Curves.easeOutCubic,
                    left: itemWidth * safeIndex,
                    top: 0,
                    bottom: 0,
                    width: itemWidth,
                    child: Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 2),
                      child: AnimatedContainer(
                        duration: duration,
                        curve: Curves.easeOutCubic,
                        decoration: BoxDecoration(
                          color: indicator,
                          borderRadius: BorderRadius.circular(22),
                        ),
                      ),
                    ),
                  ),
                  Row(
                    children: [
                      for (var i = 0; i < homeDestinations.length; i++)
                        Expanded(
                          child: Semantics(
                            selected: i == index,
                            button: true,
                            child: Material(
                              color: Colors.transparent,
                              child: InkWell(
                                onTap: () => onSelected(i),
                                borderRadius: BorderRadius.circular(22),
                                child: Padding(
                                  padding: const EdgeInsets.symmetric(
                                    vertical: 4,
                                  ),
                                  child: Column(
                                    mainAxisAlignment: MainAxisAlignment.center,
                                    children: [
                                      AnimatedScale(
                                        duration: duration,
                                        curve: Curves.easeOutBack,
                                        scale: i == index ? 1.08 : 1,
                                        child: HomeAssetIcon(
                                          homeDestinations[i].$2,
                                          color: i == index ? active : muted,
                                        ),
                                      ),
                                      const SizedBox(height: 3),
                                      AnimatedDefaultTextStyle(
                                        duration: duration,
                                        curve: Curves.easeOutCubic,
                                        style: TextStyle(
                                          fontFamily: 'Pretendard',
                                          fontSize: 13,
                                          height: 18 / 13,
                                          fontWeight: i == index
                                              ? FontWeight.w800
                                              : FontWeight.w600,
                                          color: i == index ? active : muted,
                                        ),
                                        child: Text(
                                          homeDestinations[i].$1,
                                          textAlign: TextAlign.center,
                                        ),
                                      ),
                                    ],
                                  ),
                                ),
                              ),
                            ),
                          ),
                        ),
                    ],
                  ),
                ],
              );
            },
          ),
        );
      },
    );
  }
}

class _BrandMark extends StatelessWidget {
  const _BrandMark();

  @override
  Widget build(BuildContext context) {
    return Semantics(
      image: true,
      label: 'PacePet',
      child: Container(
        width: 48,
        height: 48,
        alignment: Alignment.center,
        decoration: BoxDecoration(
          color: PaceColors.indigo,
          borderRadius: BorderRadius.circular(16),
          boxShadow: [
            BoxShadow(
              color: PaceColors.indigo.withValues(alpha: .32),
              blurRadius: 20,
            ),
          ],
        ),
        child: const Icon(Icons.pets_rounded, color: Colors.white),
      ),
    );
  }
}

class _LaneGrid extends CustomPainter {
  const _LaneGrid();

  @override
  void paint(Canvas canvas, Size size) {
    final line = Paint()
      ..color = Colors.white.withValues(alpha: .025)
      ..strokeWidth = 1;
    for (double y = 12; y < size.height; y += 44) {
      canvas.drawLine(Offset.zero.translate(0, y), Offset(size.width, y), line);
    }
    final accent = Paint()
      ..color = PaceColors.indigo.withValues(alpha: .045)
      ..style = PaintingStyle.stroke
      ..strokeWidth = 24;
    final path = Path()
      ..moveTo(size.width * .92, -40)
      ..cubicTo(
        size.width * .58,
        size.height * .2,
        size.width * 1.12,
        size.height * .46,
        size.width * .78,
        size.height * .72,
      );
    canvas.drawPath(path, accent);
  }

  @override
  bool shouldRepaint(covariant CustomPainter oldDelegate) => false;
}
