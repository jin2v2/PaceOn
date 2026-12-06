import 'package:flutter/material.dart';
import 'package:flutter_svg/flutter_svg.dart';

class HomeAssetIcon extends StatelessWidget {
  const HomeAssetIcon(this.name, {super.key, this.size = 24, this.color});
  final String name;
  final double size;
  final Color? color;

  @override
  Widget build(BuildContext context) {
    // Navigation exports contain just the inner glyph; preserve its original
    // placement inside the 24dp icon container from Figma.
    final geometry = switch (name) {
      'home' => const Rect.fromLTWH(2.1, 2.1, 19.8, 19.8),
      'run' => const Rect.fromLTWH(4.1, 3.1, 15.8003, 19.8002),
      'pet' => const Rect.fromLTWH(2.85, .1, 20.55, 21.8334),
      'records' => const Rect.fromLTWH(3.1, 2.1, 18.8, 19.8),
      _ => null,
    };
    Widget asset(double width, double height) => SvgPicture.asset(
      'assets/home/$name.svg',
      width: width,
      height: height,
      excludeFromSemantics: true,
      colorFilter: color == null
          ? null
          : ColorFilter.mode(color!, BlendMode.srcIn),
    );
    return SizedBox.square(
      dimension: size,
      child: geometry == null
          ? asset(size, size)
          : FittedBox(
              child: SizedBox.square(
                dimension: 24,
                child: Stack(
                  children: [
                    Positioned.fromRect(
                      rect: geometry,
                      child: asset(geometry.width, geometry.height),
                    ),
                  ],
                ),
              ),
            ),
    );
  }
}

class HomeCoach extends StatelessWidget {
  const HomeCoach({super.key, this.size = 56});
  final double size;

  @override
  Widget build(BuildContext context) => Image.asset(
    'assets/home/coach.png',
    width: size,
    height: size,
    fit: BoxFit.contain,
    filterQuality: FilterQuality.none,
    excludeFromSemantics: true,
  );
}

class HomeLogo extends StatelessWidget {
  const HomeLogo({super.key});

  @override
  Widget build(BuildContext context) => Semantics(
    label: 'PaceOn',
    image: true,
    child: SizedBox(
      width: 123,
      height: 25,
      child: ClipRect(
        child: Stack(
          children: [
            Positioned(
              left: -39.4584,
              top: -37.5325,
              width: 202.827,
              height: 110.9125,
              child: Image.asset(
                'assets/home/logo.png',
                fit: BoxFit.fill,
                excludeFromSemantics: true,
              ),
            ),
          ],
        ),
      ),
    ),
  );
}
