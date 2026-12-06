import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter/semantics.dart';

import '../../models/run_sticker.dart';
import '../../l10n/app_strings.dart';

/// Direct manipulation: drag to move, pinch to scale/rotate, or drag the corner.
/// Owns hit-testing and gesture geometry, never image export or sensor data.
class RunStickerView extends StatefulWidget {
  const RunStickerView({
    super.key,
    required this.sticker,
    required this.index,
    required this.canvasSize,
    required this.selected,
    required this.editable,
    required this.onSelected,
    required this.onChanged,
    required this.child,
  });
  final RunSticker sticker;
  final int index;
  final Size canvasSize;
  final bool selected, editable;
  final VoidCallback onSelected, onChanged;
  final Widget child;
  @override
  State<RunStickerView> createState() => _RunStickerViewState();
}

class _RunStickerViewState extends State<RunStickerView> {
  double _initialScale = 1, _initialRotation = 0;
  Offset _initialCenter = Offset.zero, _initialFocalPoint = Offset.zero;
  Offset _handleCenter = Offset.zero, _handleVector = Offset.zero;
  double _handleScale = 1, _handleRotation = 0;

  void _beginHandle(DragDownDetails details) {
    final box = context.findRenderObject() as RenderBox;
    _handleCenter = box.localToGlobal(box.size.center(Offset.zero));
    _handleVector = details.globalPosition - _handleCenter;
    _handleScale = widget.sticker.scale;
    _handleRotation = widget.sticker.rotation;
  }

  void _dragHandle(DragUpdateDetails details) {
    if (_handleVector.distance < 1) return;
    final vector = details.globalPosition - _handleCenter;
    widget.sticker.transform(
      size: _handleScale * vector.distance / _handleVector.distance,
      angle: _handleRotation + vector.direction - _handleVector.direction,
    );
    widget.onChanged();
  }

  void _accessibleTransform({double scale = 1, double rotation = 0}) {
    widget.onSelected();
    widget.sticker.transform(
      size: widget.sticker.scale * scale,
      angle: widget.sticker.rotation + rotation,
    );
    widget.onChanged();
  }

  @override
  Widget build(BuildContext context) {
    final sticker = widget.sticker;
    final canvas = widget.canvasSize;
    final size = sticker.sizeFor(canvas);
    final cosine = math.cos(sticker.rotation).abs();
    final sine = math.sin(sticker.rotation).abs();
    final transforming = widget.editable && widget.selected;
    final handleSpace = transforming ? 48.0 : 0.0;
    final hitWidth = math.max(
      48.0,
      size.width * cosine + size.height * sine + handleSpace,
    );
    final hitHeight = math.max(
      48.0,
      size.width * sine + size.height * cosine + handleSpace,
    );
    final corner = Offset(size.width / 2, size.height / 2);
    final rotatedCorner = Offset(
      corner.dx * math.cos(sticker.rotation) -
          corner.dy * math.sin(sticker.rotation),
      corner.dx * math.sin(sticker.rotation) +
          corner.dy * math.cos(sticker.rotation),
    );
    return Positioned(
      left: sticker.x * canvas.width - hitWidth / 2,
      top: sticker.y * canvas.height - hitHeight / 2,
      width: hitWidth,
      height: hitHeight,
      child: Semantics(
        selected: widget.selected,
        customSemanticsActions: !widget.editable
            ? null
            : {
                CustomSemanticsAction(label: AppStrings.enlargeSticker): () =>
                    _accessibleTransform(scale: 1.1),
                CustomSemanticsAction(label: AppStrings.shrinkSticker): () =>
                    _accessibleTransform(scale: 1 / 1.1),
                CustomSemanticsAction(
                  label: AppStrings.rotateStickerLeft,
                ): () =>
                    _accessibleTransform(rotation: -math.pi / 12),
                CustomSemanticsAction(
                  label: AppStrings.rotateStickerRight,
                ): () =>
                    _accessibleTransform(rotation: math.pi / 12),
              },
        child: Stack(
          clipBehavior: Clip.none,
          children: [
            Positioned.fill(
              child: GestureDetector(
                key: ValueKey('sticker-${widget.index}'),
                behavior: HitTestBehavior.opaque,
                onTap: widget.editable ? widget.onSelected : null,
                onScaleStart: !widget.editable
                    ? null
                    : (details) {
                        _initialScale = sticker.scale;
                        _initialRotation = sticker.rotation;
                        _initialCenter = Offset(sticker.x, sticker.y);
                        _initialFocalPoint = details.focalPoint;
                        widget.onSelected();
                      },
                onScaleUpdate: !widget.editable
                    ? null
                    : (details) {
                        if (canvas.isEmpty) return;
                        final translation =
                            details.focalPoint - _initialFocalPoint;
                        sticker.transform(
                          size: _initialScale * details.scale,
                          angle: _initialRotation + details.rotation,
                          centerX:
                              _initialCenter.dx + translation.dx / canvas.width,
                          centerY:
                              _initialCenter.dy +
                              translation.dy / canvas.height,
                        );
                        widget.onChanged();
                      },
                child: Center(
                  child: OverflowBox(
                    minWidth: size.width,
                    maxWidth: size.width,
                    minHeight: size.height,
                    maxHeight: size.height,
                    child: Transform.rotate(
                      angle: sticker.rotation,
                      child: SizedBox.fromSize(
                        size: size,
                        child: DecoratedBox(
                          decoration: BoxDecoration(
                            border: transforming
                                ? Border.all(color: Colors.white70)
                                : null,
                            borderRadius: BorderRadius.circular(8),
                          ),
                          child: Stack(
                            fit: StackFit.expand,
                            children: [
                              Padding(
                                padding: const EdgeInsets.all(8),
                                child: widget.child,
                              ),
                              if (transforming)
                                for (final alignment in [
                                  Alignment.topLeft,
                                  Alignment.topRight,
                                  Alignment.bottomLeft,
                                ])
                                  IgnorePointer(
                                    child: Align(
                                      alignment: alignment,
                                      child: Container(
                                        width: 7,
                                        height: 7,
                                        decoration: BoxDecoration(
                                          color: Colors.white,
                                          border: Border.all(
                                            color: const Color(0xFF6250D8),
                                          ),
                                        ),
                                      ),
                                    ),
                                  ),
                            ],
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
              ),
            ),
            if (transforming)
              Positioned(
                left: hitWidth / 2 + rotatedCorner.dx - 24,
                top: hitHeight / 2 + rotatedCorner.dy - 24,
                width: 48,
                height: 48,
                child: Tooltip(
                  message: AppStrings.stickerHandle,
                  child: GestureDetector(
                    key: ValueKey('sticker-transform-${widget.index}'),
                    behavior: HitTestBehavior.opaque,
                    onPanDown: _beginHandle,
                    onPanUpdate: _dragHandle,
                    child: Center(
                      child: Container(
                        width: 28,
                        height: 28,
                        decoration: BoxDecoration(
                          color: const Color(0xFF6250D8),
                          shape: BoxShape.circle,
                          border: Border.all(color: Colors.white, width: 2),
                        ),
                        child: const Icon(
                          Icons.open_in_full_rounded,
                          size: 16,
                          color: Colors.white,
                        ),
                      ),
                    ),
                  ),
                ),
              ),
          ],
        ),
      ),
    );
  }
}
