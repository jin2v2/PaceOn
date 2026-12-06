import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

enum RabbitPose { standing, running, resting, cheering }

class PetSprite extends StatelessWidget {
  const PetSprite({
    super.key,
    this.pose = RabbitPose.standing,
    this.size = 120,
    this.showPaper = true,
    this.semanticLabel = '불안형 토끼 러닝메이트',
  });

  final RabbitPose pose;
  final double size;
  final bool showPaper;
  final String semanticLabel;

  static final Future<ui.Image> _image = _loadImage();

  static Future<ui.Image> _loadImage() async {
    final data = await rootBundle.load('assets/pets/anxious_rabbit.png');
    final codec = await ui.instantiateImageCodec(data.buffer.asUint8List());
    return (await codec.getNextFrame()).image;
  }

  @override
  Widget build(BuildContext context) {
    return Semantics(
      image: true,
      label: semanticLabel,
      child: Container(
        width: size,
        height: size,
        clipBehavior: Clip.antiAlias,
        decoration: BoxDecoration(
          color: showPaper ? const Color(0xFFFFF1D9) : Colors.transparent,
          borderRadius: BorderRadius.circular(size * 0.18),
          boxShadow: showPaper
              ? [
                  BoxShadow(
                    color: Colors.white.withValues(alpha: .10),
                    spreadRadius: .6,
                  ),
                ]
              : null,
        ),
        child: FutureBuilder<ui.Image>(
          future: _image,
          builder: (context, snapshot) {
            if (!snapshot.hasData) {
              return const Center(
                child: Icon(Icons.pets_outlined, color: Color(0xFF6457D8)),
              );
            }
            return CustomPaint(
              painter: _SpritePainter(snapshot.data!, _sourceRect(pose)),
            );
          },
        ),
      ),
    );
  }

  static Rect _sourceRect(RabbitPose pose) {
    return switch (pose) {
      RabbitPose.standing => const Rect.fromLTWH(62, 62, 286, 390),
      RabbitPose.running => const Rect.fromLTWH(35, 470, 320, 350),
      RabbitPose.resting => const Rect.fromLTWH(900, 465, 320, 360),
      RabbitPose.cheering => const Rect.fromLTWH(615, 850, 315, 350),
    };
  }
}

class _SpritePainter extends CustomPainter {
  const _SpritePainter(this.image, this.source);

  final ui.Image image;
  final Rect source;

  @override
  void paint(Canvas canvas, Size size) {
    final target = Rect.fromLTWH(0, 0, size.width, size.height);
    final paint = Paint()
      ..filterQuality = FilterQuality.none
      ..isAntiAlias = false;
    canvas.drawImageRect(image, source, target, paint);
  }

  @override
  bool shouldRepaint(covariant _SpritePainter oldDelegate) =>
      image != oldDelegate.image || source != oldDelegate.source;
}
