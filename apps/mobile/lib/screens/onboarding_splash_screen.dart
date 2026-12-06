import 'package:flutter/material.dart';
import 'package:video_player/video_player.dart';

import '../widgets/onboarding_design.dart';

class OnboardingSplashScreen extends StatefulWidget {
  const OnboardingSplashScreen({
    super.key,
    this.playVideo = true,
    this.onReady,
  });

  final bool playVideo;
  final VoidCallback? onReady;

  @override
  State<OnboardingSplashScreen> createState() => _OnboardingSplashScreenState();
}

class _OnboardingSplashScreenState extends State<OnboardingSplashScreen> {
  VideoPlayerController? _controller;
  bool _attempted = false;
  bool _reportedReady = false;

  void _reportReady() {
    if (_reportedReady) return;
    _reportedReady = true;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) widget.onReady?.call();
    });
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (_attempted) return;
    _attempted = true;
    if (!widget.playVideo || MediaQuery.disableAnimationsOf(context)) {
      _reportReady();
      return;
    }
    final controller = VideoPlayerController.asset(
      'assets/onboard/onboard.mp4',
      videoPlayerOptions: VideoPlayerOptions(mixWithOthers: true),
    );
    _controller = controller;
    controller
        .initialize()
        .timeout(const Duration(seconds: 3))
        .then((_) async {
          await controller.setLooping(true);
          await controller.setVolume(0);
          await controller.play();
          if (mounted) {
            setState(() {});
            _reportReady();
          }
        })
        .catchError((Object _) {
          if (mounted) {
            setState(() {});
            _reportReady();
          }
        });
  }

  @override
  void dispose() {
    _controller?.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final controller = _controller;
    final ready = controller?.value.isInitialized == true;
    return Scaffold(
      backgroundColor: const Color(0xFF91C6E8),
      body: Stack(
        fit: StackFit.expand,
        children: [
          const DecoratedBox(
            decoration: BoxDecoration(
              gradient: LinearGradient(
                begin: Alignment.topCenter,
                end: Alignment.bottomCenter,
                colors: [
                  Color(0xFF9DD4F3),
                  Color(0xFFF7D99F),
                  Color(0xFF34587A),
                ],
                stops: [0, .58, 1],
              ),
            ),
          ),
          if (ready)
            FittedBox(
              fit: BoxFit.cover,
              child: SizedBox(
                width: controller!.value.size.width,
                height: controller.value.size.height,
                child: VideoPlayer(controller),
              ),
            ),
          const DecoratedBox(
            decoration: BoxDecoration(
              gradient: LinearGradient(
                begin: Alignment.topCenter,
                end: Alignment.bottomCenter,
                colors: [
                  Colors.transparent,
                  Color(0x1A071A34),
                  Color(0x99071A34),
                ],
                stops: [.45, .68, 1],
              ),
            ),
          ),
          SafeArea(
            child: Padding(
              padding: const EdgeInsets.fromLTRB(24, 24, 24, 18),
              child: Column(
                children: [
                  const Spacer(flex: 6),
                  const OnboardingLogo(width: 210),
                  const Spacer(flex: 4),
                  const Text(
                    '시작 준비 중',
                    style: TextStyle(
                      color: Colors.white,
                      fontSize: 16,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  const SizedBox(height: 42),
                  const Text(
                    '시작하면 위치 정보 및 활동 기록 이용 동의가 필요합니다.',
                    textAlign: TextAlign.center,
                    style: TextStyle(
                      color: Color(0xBFE8F0E8),
                      fontSize: 10,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }
}
