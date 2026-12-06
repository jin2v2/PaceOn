import 'dart:math' as math;
import 'dart:ui';

enum RunStickerKind { route, distance, time, pace, speed, summary }

/// Canvas-normalized placement, independent from screen/export resolution.
class RunSticker {
  RunSticker(
    this.kind, {
    this.x = .5,
    this.y = .4,
    this.scale = 1,
    this.rotation = 0,
  });
  static const minimumScale = .15;
  static const maximumScale = 4.0;
  final RunStickerKind kind;
  double x, y, scale, rotation;

  double get aspectRatio => switch (kind) {
    RunStickerKind.route => .75,
    RunStickerKind.summary => .64,
    _ => .48,
  };

  Size sizeFor(Size canvas) {
    final width = canvas.width * .58 * scale;
    return Size(width, width * aspectRatio);
  }

  void transform({
    double? centerX,
    double? centerY,
    double? size,
    double? angle,
  }) {
    // Keep the center selectable even when a large sticker is cropped at edges.
    if (centerX != null && centerX.isFinite) x = centerX.clamp(.05, .95);
    if (centerY != null && centerY.isFinite) y = centerY.clamp(.05, .95);
    if (size != null && size.isFinite) {
      scale = size.clamp(minimumScale, maximumScale);
    }
    if (angle != null && angle.isFinite) {
      rotation = (angle + math.pi) % (2 * math.pi) - math.pi;
    }
  }

  void resetTransform() {
    scale = 1;
    rotation = 0;
  }
}
