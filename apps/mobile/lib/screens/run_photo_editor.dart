import 'dart:async';
import 'dart:io';
import 'dart:math' as math;
import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';

import '../controllers/running_controller.dart';
import '../models/running_session.dart';
import '../theme/home_theme.dart';
import '../models/run_sticker.dart';
import '../l10n/app_strings.dart';
import '../widgets/run_photo/run_sticker_view.dart';
import '../widgets/run_photo/run_route_painter.dart';
export '../models/run_sticker.dart';
export '../widgets/run_photo/run_route_painter.dart';

class RunPhotoEditor extends StatefulWidget {
  const RunPhotoEditor({
    super.key,
    required this.controller,
    required this.photoPath,
  });
  final RunningController controller;
  final String photoPath;
  static const channel = MethodChannel('com.isixs.paceon/run-photo');
  static bool _opening = false;

  /// Capture first. Cancellation leaves the caller on its original screen.
  static Future<void> open(
    BuildContext context,
    RunningController controller,
  ) async {
    if (_opening || controller.preparingNextRun) return;
    _opening = true;
    final sessionId = controller.sessionId;
    unawaited(controller.loadFinal());
    try {
      final path = await channel.invokeMethod<String>('capture');
      if (!context.mounted ||
          path == null ||
          controller.sessionId != sessionId) {
        return;
      }
      await Navigator.push<void>(
        context,
        MaterialPageRoute(
          builder: (_) =>
              RunPhotoEditor(controller: controller, photoPath: path),
        ),
      );
      await controller.completePostRunIfReady(sessionId);
    } catch (_) {
      if (context.mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text(AppStrings.cameraOpenFailed)),
        );
      }
    } finally {
      _opening = false;
    }
  }

  @override
  State<RunPhotoEditor> createState() => _RunPhotoEditorState();
}

class _RunPhotoEditorState extends State<RunPhotoEditor> {
  bool _closing = false;
  static const channel = RunPhotoEditor.channel;
  final boundary = GlobalKey();
  final stickers = <RunSticker>[];
  RunPhotoSnapshot? snapshot;
  String? path, error;
  late final String? sessionId;
  RunSticker? selected;
  bool busy = false,
      preview = false,
      dirty = false,
      allowPop = false,
      saved = false;
  @override
  void initState() {
    super.initState();
    path = widget.photoPath;
    sessionId = widget.controller.sessionId;
    dirty = true;
    snapshot = widget.controller.photo;
    widget.controller.addListener(_recordReady);
  }

  void _recordReady() {
    if (!mounted || busy) return;
    final latest = widget.controller.photo;
    // Also rebuild status-only changes, and fill late metrics without changing
    // existing numeric stickers or a route already placed on the photo.
    setState(() {
      final frozen = snapshot;
      if (frozen == null) {
        snapshot = latest;
      } else if (latest != null && latest.sessionId == frozen.sessionId) {
        final routePlaced = stickers.any((s) => s.kind == RunStickerKind.route);
        snapshot = RunPhotoSnapshot(
          sessionId: frozen.sessionId,
          seconds: frozen.seconds,
          distanceMeters: frozen.distanceMeters,
          paceMillis: frozen.paceMillis ?? latest.paceMillis,
          speedMps: frozen.speedMps ?? latest.speedMps,
          heartRate: frozen.heartRate ?? latest.heartRate,
          route: routePlaced ? frozen.route : latest.route,
        );
        if (stickers.isNotEmpty &&
            (snapshot!.paceMillis != frozen.paceMillis ||
                snapshot!.speedMps != frozen.speedMps)) {
          dirty = true;
          saved = false;
        }
      }
    });
  }

  @override
  void dispose() {
    widget.controller.removeListener(_recordReady);
    super.dispose();
  }

  Future<void> _capture() async {
    if (busy) return;
    setState(() {
      busy = true;
      error = null;
    });
    try {
      final picked = await channel.invokeMethod<String>('capture');
      if (!mounted) return;
      if (picked != null) {
        setState(() {
          path = picked;
          dirty = true;
          saved = false;
        });
      }
    } on PlatformException catch (e) {
      if (mounted) {
        setState(() => error = e.message ?? AppStrings.photoOpenFailed);
      }
    } on MissingPluginException {
      if (mounted) setState(() => error = AppStrings.photoAndroidOnly);
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  bool _available(RunStickerKind kind) {
    final s = snapshot;
    if (s == null) return false;
    return switch (kind) {
      RunStickerKind.route => s.route.length > 1,
      RunStickerKind.pace =>
        s.paceMillis != null && s.paceMillis!.isFinite && s.paceMillis! > 0,
      RunStickerKind.speed =>
        s.speedMps != null && s.speedMps!.isFinite && s.speedMps! >= 0,
      _ => true,
    };
  }

  String _label(RunStickerKind kind) => switch (kind) {
    RunStickerKind.route => AppStrings.route,
    RunStickerKind.distance => AppStrings.distance,
    RunStickerKind.time => AppStrings.time,
    RunStickerKind.pace => AppStrings.pace,
    RunStickerKind.speed => AppStrings.speed,
    RunStickerKind.summary => AppStrings.summarySticker,
  };
  void _add(RunStickerKind kind) {
    if (!_available(kind)) {
      final reason = snapshot == null
          ? AppStrings.stickerWaitingForRecord
          : kind == RunStickerKind.route
          ? widget.controller.routeStatus.message
          : AppStrings.unavailableAverage(_label(kind));
      ScaffoldMessenger.of(context)
          .showSnackBar(SnackBar(content: Text(reason)));
      return;
    }
    if (stickers.length >= 8) {
      setState(() => error = AppStrings.stickerLimit);
      return;
    }
    final s = RunSticker(kind, y: (.2 + stickers.length * .12).clamp(.1, .75));
    setState(() {
      stickers.add(s);
      selected = s;
      error = null;
      dirty = true;
      saved = false;
    });
    HapticFeedback.selectionClick();
  }

  Future<void> _save() async {
    if (busy || path == null) return;
    setState(() {
      busy = true;
      selected = null;
      error = null;
    });
    try {
      // An export may have succeeded while saving its session metadata failed.
      // Retrying completion must not create another copy in the photo album.
      if (saved && !dirty) {
        await _finishSavedPhoto();
        return;
      }
      await WidgetsBinding.instance.endOfFrame;
      if (!mounted) return;
      final box =
          boundary.currentContext!.findRenderObject()! as RenderRepaintBoundary;
      // Render only the photo canvas, at a bounded 1080 × 1920 export size.
      final image = await box.toImage(pixelRatio: 1080 / box.size.width);
      final bytes = await image.toByteData(format: ui.ImageByteFormat.png);
      image.dispose();
      if (bytes == null) throw StateError(AppStrings.imageExportFailed);
      final savedUri = await channel.invokeMethod<String>('save', {
        'bytes': bytes.buffer.asUint8List(),
      });
      if (savedUri == null) return;
      if (!mounted) return;
      setState(() {
        saved = true;
        dirty = false;
      });
      await _finishSavedPhoto();
    } catch (_) {
      if (mounted) {
        setState(() => error = AppStrings.photoSaveFailed);
      }
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> _finishSavedPhoto() async {
    final recorded = await widget.controller.markPhotoSaved(sessionId);
    if (!mounted) return;
    if (!recorded) {
      setState(() => error = AppStrings.photoMetadataFailed);
      return;
    }
    ScaffoldMessenger.of(
      context,
    ).showSnackBar(const SnackBar(content: Text(AppStrings.photoSavedToAlbum)));
    setState(() => allowPop = true);
    await WidgetsBinding.instance.endOfFrame;
    if (mounted) Navigator.pop(context);
  }

  Future<void> _close() async {
    if (busy || _closing) return;
    _closing = true;
    try {
      if (preview) {
        setState(() => preview = false);
        return;
      }
      if (dirty) {
        final leave = await showDialog<bool>(
          context: context,
          builder: (ctx) => AlertDialog(
            title: const Text(AppStrings.leaveEditorTitle),
            content: const Text(AppStrings.leaveEditorDescription),
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(ctx, false),
                child: const Text(AppStrings.keepEditing),
              ),
              FilledButton(
                onPressed: () => Navigator.pop(ctx, true),
                child: const Text(AppStrings.leave),
              ),
            ],
          ),
        );
        if (leave != true) return;
      }
      if (!mounted) return;
      setState(() => allowPop = true);
      await WidgetsBinding.instance.endOfFrame;
      if (mounted) Navigator.pop(context);
    } finally {
      _closing = false;
    }
  }

  @override
  Widget build(BuildContext context) => Theme(
    data: buildHomeTheme().copyWith(
      scaffoldBackgroundColor: const Color(0xFF17192B),
    ),
    child: PopScope(
      canPop: allowPop,
      onPopInvokedWithResult: (didPop, _) {
        if (!didPop) _close();
      },
      child: Scaffold(
        backgroundColor: const Color(0xFF17192B),
        appBar: AppBar(
          backgroundColor: const Color(0xFF17192B),
          foregroundColor: Colors.white,
          leading: IconButton(
            tooltip: preview ? AppStrings.backToEditor : AppStrings.close,
            onPressed: busy ? null : _close,
            icon: Icon(preview ? Icons.arrow_back_rounded : Icons.close),
          ),
          title: Text(
            preview
                ? AppStrings.photoPreviewTitle
                : AppStrings.photoEditorTitle,
            style: const TextStyle(fontSize: 16),
          ),
          actions: [
            if (path != null)
              TextButton(
                onPressed: busy
                    ? null
                    : preview
                    ? _save
                    : () => setState(() {
                        preview = true;
                        selected = null;
                      }),
                child: Text(
                  busy
                      ? AppStrings.processing
                      : preview
                      ? saved && !dirty
                            ? AppStrings.retryPhotoCompletion
                            : AppStrings.savePhoto
                      : AppStrings.preview,
                  style: const TextStyle(color: Color(0xFFCDC4FF)),
                ),
              ),
          ],
        ),
        body: SafeArea(
          child: Column(
            children: [
              Expanded(
                flex: 3,
                child: Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 16),
                  child: LayoutBuilder(
                    builder: (context, c) {
                      final w = math.min(c.maxWidth, c.maxHeight * 9 / 16);
                      return Center(
                        child: SizedBox(
                          width: w,
                          height: w * 16 / 9,
                          child: RepaintBoundary(
                            key: boundary,
                            child: ClipRRect(
                              borderRadius: BorderRadius.circular(18),
                              child: LayoutBuilder(
                                builder: (context, canvas) =>
                                    _canvas(canvas.maxWidth, canvas.maxHeight),
                              ),
                            ),
                          ),
                        ),
                      );
                    },
                  ),
                ),
              ),
              Flexible(
                flex: preview ? 0 : 2,
                fit: FlexFit.loose,
                child: SingleChildScrollView(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      if (error != null)
                        Padding(
                          padding: const EdgeInsets.all(10),
                          child: Text(
                            error!,
                            style: const TextStyle(
                              color: Colors.orangeAccent,
                              fontSize: 12,
                            ),
                            textAlign: TextAlign.center,
                          ),
                        ),
                      if (snapshot == null)
                        const Padding(
                          padding: EdgeInsets.all(10),
                          child: Text(
                            AppStrings.photoBeforeRecord,
                            style: TextStyle(
                              color: Colors.white70,
                              fontSize: 12,
                            ),
                          ),
                        ),
                      if (!preview) ...[
                        Padding(
                          padding: const EdgeInsets.fromLTRB(16, 10, 16, 4),
                          child: Row(
                            children: [
                              const Expanded(
                                child: Text(
                                  AppStrings.recordStickers,
                                  style: TextStyle(
                                    color: Colors.white,
                                    fontWeight: FontWeight.w700,
                                  ),
                                ),
                              ),
                              const Text(
                                AppStrings.watchRecordSource,
                                style: TextStyle(
                                  color: Colors.white54,
                                  fontSize: 11,
                                ),
                              ),
                              if (selected != null) ...[
                                IconButton(
                                  tooltip: AppStrings.stickerReset,
                                  onPressed: busy
                                      ? null
                                      : () {
                                          selected!.resetTransform();
                                          _markEdited();
                                        },
                                  icon: const Icon(
                                    Icons.restart_alt,
                                    color: Colors.white,
                                  ),
                                ),
                                IconButton(
                                  tooltip: AppStrings.deleteSticker,
                                  onPressed: busy
                                      ? null
                                      : () => setState(() {
                                          stickers.remove(selected);
                                          selected = null;
                                          dirty = true;
                                          saved = false;
                                        }),
                                  icon: const Icon(
                                    Icons.delete_outline,
                                    color: Colors.white,
                                  ),
                                ),
                              ],
                            ],
                          ),
                        ),
                        Padding(
                          padding: const EdgeInsets.symmetric(horizontal: 16),
                          child: Wrap(
                            spacing: 8,
                            runSpacing: 4,
                            children: [
                              for (final kind in RunStickerKind.values)
                                ActionChip(
                                  key: ValueKey('add-${kind.name}'),
                                  avatar: Icon(
                                    _available(kind)
                                        ? Icons.add
                                        : Icons.info_outline,
                                    size: 16,
                                  ),
                                  label: Text(_label(kind)),
                                  onPressed: !busy ? () => _add(kind) : null,
                                ),
                            ],
                          ),
                        ),
                        if (widget.controller.routeStatus !=
                                RunRouteStatus.ready &&
                            !stickers.any(
                              (s) => s.kind == RunStickerKind.route,
                            ))
                          Padding(
                            padding: const EdgeInsets.fromLTRB(16, 8, 16, 0),
                            child: Text(
                              widget.controller.routeStatus.message,
                              textAlign: TextAlign.center,
                              style: const TextStyle(
                                color: Colors.white70,
                                fontSize: 11,
                              ),
                            ),
                          ),
                        const Padding(
                          padding: EdgeInsets.only(top: 8),
                          child: Text(
                            AppStrings.stickerGestureHint,
                            style: TextStyle(
                              color: Colors.white54,
                              fontSize: 11,
                            ),
                          ),
                        ),
                        Wrap(
                          alignment: WrapAlignment.center,
                          children: [
                            TextButton.icon(
                              onPressed: busy ? null : _capture,
                              icon: const Icon(Icons.camera_alt_outlined),
                              label: const Text(AppStrings.retakePhoto),
                            ),
                            TextButton.icon(
                              onPressed: busy || widget.controller.loadingFinal
                                  ? null
                                  : widget.controller.loadFinal,
                              icon: const Icon(Icons.refresh),
                              label: const Text(AppStrings.refreshRecord),
                            ),
                          ],
                        ),
                      ] else
                        Padding(
                          padding: const EdgeInsets.all(16),
                          child: Text(
                            saved
                                ? AppStrings.photoSaved
                                : AppStrings.photoOriginalPreserved,
                            style: const TextStyle(
                              color: Colors.white70,
                              fontSize: 12,
                            ),
                          ),
                        ),
                      if (busy) const LinearProgressIndicator(minHeight: 2),
                    ],
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    ),
  );
  Widget _canvas(double w, double h) => Stack(
    fit: StackFit.expand,
    children: [
      const ColoredBox(color: Color(0xFF30334B)),
      if (path != null)
        Image.file(
          File(path!),
          fit: BoxFit.cover,
          cacheWidth: 1080,
          errorBuilder: (_, _, _) => const Center(
            child: Text(
              AppStrings.photoUnreadable,
              style: TextStyle(color: Colors.white),
            ),
          ),
        )
      else
        const Center(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(Icons.add_a_photo_outlined, color: Colors.white54, size: 48),
              SizedBox(height: 16),
              Text(
                AppStrings.photoCapturePrompt,
                style: TextStyle(color: Colors.white70),
              ),
            ],
          ),
        ),
      if (path != null)
        const IgnorePointer(
          child: DecoratedBox(
            decoration: BoxDecoration(
              gradient: LinearGradient(
                begin: Alignment.topCenter,
                end: Alignment.bottomCenter,
                colors: [Colors.transparent, Color(0x55000000)],
              ),
            ),
          ),
        ),
      if (snapshot != null)
        for (final s in stickers) _placed(s, w, h),
    ],
  );
  Widget _placed(RunSticker sticker, double width, double height) =>
      RunStickerView(
        key: ObjectKey(sticker),
        sticker: sticker,
        index: stickers.indexOf(sticker),
        canvasSize: Size(width, height),
        selected: selected == sticker,
        editable: !preview && !busy,
        onSelected: () => setState(() => selected = sticker),
        onChanged: _markEdited,
        child: sticker.kind == RunStickerKind.route
            ? CustomPaint(
                painter: RunRoutePainter(snapshot!.route, color: Colors.white),
              )
            : FittedBox(
                fit: BoxFit.contain,
                alignment: Alignment.centerLeft,
                child: _stickerContent(sticker.kind),
              ),
      );

  void _markEdited() {
    if (!mounted) return;
    setState(() {
      dirty = true;
      saved = false;
    });
  }

  Widget _stickerContent(RunStickerKind kind) {
    final s = snapshot!;
    final value = switch (kind) {
      RunStickerKind.distance => (s.distanceMeters / 1000).toStringAsFixed(2),
      RunStickerKind.time => runTime(s.seconds),
      RunStickerKind.pace => runPace(s.paceMillis),
      RunStickerKind.speed => runSpeed(s.speedMps),
      _ => (s.distanceMeters / 1000).toStringAsFixed(2),
    };
    final unit = switch (kind) {
      RunStickerKind.distance || RunStickerKind.summary => 'km',
      RunStickerKind.pace => '/km',
      RunStickerKind.speed => 'km/h',
      _ => '',
    };
    return DefaultTextStyle(
      style: const TextStyle(
        color: Colors.white,
        fontFamily: 'Pretendard',
        shadows: [Shadow(color: Colors.black38, blurRadius: 6)],
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Text(
            AppStrings.photoBrand,
            style: TextStyle(
              fontSize: 10,
              fontWeight: FontWeight.w700,
              letterSpacing: 1.5,
            ),
          ),
          Row(
            crossAxisAlignment: CrossAxisAlignment.baseline,
            textBaseline: TextBaseline.alphabetic,
            children: [
              Text(
                value,
                style: const TextStyle(
                  fontFamily: 'BarlowCondensed',
                  fontSize: 56,
                  fontWeight: FontWeight.w600,
                  height: 1.1,
                ),
              ),
              const SizedBox(width: 5),
              Text(unit, style: const TextStyle(fontSize: 14)),
            ],
          ),
          Text(_label(kind), style: const TextStyle(fontSize: 10)),
          if (kind == RunStickerKind.summary) ...[
            const SizedBox(height: 10),
            Text(
              '${runTime(s.seconds)}   ${runPace(s.paceMillis)} /km   ${runSpeed(s.speedMps)} km/h',
              style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w700),
            ),
          ],
        ],
      ),
    );
  }
}
