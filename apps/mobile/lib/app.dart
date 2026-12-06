import 'l10n/app_strings.dart';

import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'controllers/home_controller.dart';
import 'controllers/running_controller.dart';
import 'models/running_session.dart';
import 'models/run_history_entry.dart';
import 'models/home_data.dart';
import 'screens/home_screen.dart';
import 'screens/my_page_screen.dart';
import 'screens/ranking_screen.dart';
import 'screens/running_tab.dart';
import 'screens/running/run_history_detail_screen.dart';
import 'screens/running/imported_run_detail_screen.dart';
import 'screens/running/prescription_detail_screen.dart';
import 'services/home_repository.dart';
import 'services/local_home_repository.dart';
import 'services/api_home_repository.dart';
import 'services/paceon_backend_api.dart';
import 'services/paceon_api_client.dart';
import 'services/openapi_running_api.dart';
import 'services/running_api.dart';
import 'services/run_history_repository.dart';
import 'services/initial_test_celebration.dart';
import 'services/local_account_store.dart';
import 'services/local_onboarding_repository.dart';
import 'services/local_sensor_consent_repository.dart';
import 'services/api_onboarding_repository.dart';
import 'services/api_sensor_consent_repository.dart';
import 'services/auth_session.dart';
import 'screens/running/running_goal_sheet.dart';
import 'screens/settings_screen.dart';
import 'screens/onboarding_screen.dart';
import 'screens/onboarding_splash_screen.dart';
import 'screens/google_login_screen.dart';
import 'screens/initial_test_screen.dart';
import 'screens/initial_test_completion_screen.dart';
import 'services/onboarding_repository.dart';
import 'services/initial_test_progress.dart';
import 'theme/home_theme.dart';
import 'widgets/adaptive_shell.dart';

class PacePetApp extends StatelessWidget {
  const PacePetApp({
    super.key,
    this.homeRepository,
    this.onHomeDestination,
    this.onboardingRepository,
    this.authSession,
    this.runningApi,
    this.startupSplashMinimum,
    this.localTestMode = false,
  });
  final OnboardingRepository? onboardingRepository;
  final HomeRepository? homeRepository;
  final ValueChanged<HomeDestination>? onHomeDestination;
  final AuthSessionController? authSession;
  final RunningApi? runningApi;
  final Duration? startupSplashMinimum;
  final bool localTestMode;

  @override
  Widget build(BuildContext context) => MaterialApp(
    title: 'PaceOn',
    debugShowCheckedModeBanner: false,
    theme: buildHomeTheme(),
    themeMode: ThemeMode.light,
    home: PacePetRoot(
      homeRepository: homeRepository,
      onHomeDestination: onHomeDestination,
      onboardingRepository: onboardingRepository,
      authSession: authSession,
      runningApi: runningApi,
      startupSplashMinimum: startupSplashMinimum ?? Duration.zero,
      localTestMode: localTestMode,
    ),
  );
}

class PacePetRoot extends StatefulWidget {
  const PacePetRoot({
    super.key,
    this.homeRepository,
    this.onHomeDestination,
    this.onboardingRepository,
    this.authSession,
    this.runningApi,
    this.startupSplashMinimum = Duration.zero,
    this.localTestMode = false,
  });
  final OnboardingRepository? onboardingRepository;
  final HomeRepository? homeRepository;
  final ValueChanged<HomeDestination>? onHomeDestination;
  final AuthSessionController? authSession;
  final RunningApi? runningApi;
  final Duration startupSplashMinimum;
  final bool localTestMode;

  @override
  State<PacePetRoot> createState() => _PacePetRootState();
}

class _PacePetRootState extends State<PacePetRoot> with WidgetsBindingObserver {
  var _index = homeDestinationIndex;
  late final HomeController _home;
  late final RunningController _running;
  late final PaceOnBackendApi _backend;
  bool _wasEnded = false;
  bool _runningRouteOpen = false;
  bool _runningRouteScheduled = false;
  bool _completionRouteOpen = false;
  late final OnboardingRepository _onboarding;
  late final AuthSessionController? _auth;
  late final LocalAccountStore _localAccount;
  late final InitialTestCelebration _celebration;
  OnboardingData? _setup;
  bool _setupLoaded = false, _showInitialSetup = false;
  bool _loadingSetup = false;
  bool _minimumStartupSplashElapsed = false;
  String? _setupError;
  AuthDestination? _lastAuthDestination;
  Timer? _startupSplashTimer;
  int _profileRevision = 0;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    if (widget.startupSplashMinimum <= Duration.zero) {
      _minimumStartupSplashElapsed = true;
    }
    const name = String.fromEnvironment('HOME_SCENARIO');
    final scenario = kDebugMode
        ? HomeScenario.values.firstWhere(
            (value) => value.name == name,
            orElse: () => HomeScenario.unset,
          )
        : HomeScenario.unset;
    // Debug-only local mode keeps the existing device data and never attempts
    // server requests while the public API host is unavailable.
    final unauthenticatedBackend = widget.localTestMode
        ? PaceOnBackendApi(
            PaceOnApiClient(
              baseUri: Uri(),
              tokenProvider: const StaticApiTokenProvider(''),
            ),
          )
        : PaceOnBackendApi.fromEnvironment();
    _auth = widget.localTestMode
        ? null
        : widget.authSession ??
              (unauthenticatedBackend.configured
                  ? AuthSessionController.fromEnvironment()
                  : null);
    final backend = _auth?.api ?? unauthenticatedBackend;
    _backend = backend;
    _localAccount = LocalAccountStore(
      accessToken: () => _auth?.credentials.accessToken() ?? Future.value(null),
      previewAccountId: widget.localTestMode ? 'preview' : null,
    );
    _celebration = InitialTestCelebration(_localAccount);
    final pendingConsent = LocalSensorConsentRepository(_localAccount);
    _running = RunningController(
      // Share the authenticated, refreshable client with run upload APIs.
      // The optional injection is reserved for tests and explicit previews.
      api: widget.runningApi ?? OpenApiRunningApi(backend.client),
      prescriptionApiEnabled: const bool.fromEnvironment(
        'PACEON_PRESCRIPTION_API_ENABLED',
        defaultValue: true,
      ),
      enforcePrescribedGoals: true,
      consentRepository: _auth == null
          ? pendingConsent
          : ApiSensorConsentRepository(
              api: _auth.api,
              pendingConsent: pendingConsent,
            ),
    )..addListener(_runningChanged);
    final localHome = LocalHomeRepository(
      store: _running.store,
      watch: _running.watch,
    );
    _home = HomeController(
      widget.homeRepository ??
          (kDebugMode && name.isNotEmpty
              ? SampleHomeRepository(scenario: scenario)
              : ApiHomeRepository(fallback: localHome, api: backend)),
    );
    unawaited(_running.initialize());
    _onboarding =
        widget.onboardingRepository ??
        (_auth == null
            ? LocalOnboardingRepository(_localAccount)
            : ApiOnboardingRepository(
                api: _auth.api,
                heartRateConsent: () => _running.consent,
                pendingProfile: LocalOnboardingRepository(_localAccount),
              ));
    // Explicit sample home repositories/scenarios are isolated design previews.
    if (_auth == null &&
        widget.onboardingRepository == null &&
        (widget.homeRepository is SampleHomeRepository ||
            (kDebugMode && name.isNotEmpty))) {
      _setupLoaded = true;
    } else if (_auth == null) {
      unawaited(_loadOnboarding());
    }
    if (_auth != null) {
      _auth.addListener(_authChanged);
      unawaited(_auth.restore());
    }
    if (scenario != HomeScenario.loading || widget.homeRepository != null) {
      unawaited(_home.refresh());
    }
  }

  Future<void> _loadOnboarding({bool startFirstSetupPage = false}) async {
    if (_loadingSetup) return;
    _loadingSetup = true;
    if (_setupLoaded && mounted) {
      setState(() {
        _setupLoaded = false;
        _setupError = null;
      });
    }
    try {
      late OnboardingData data;
      if (startFirstSetupPage && _onboarding is! LocalOnboardingRepository) {
        data = const OnboardingData(step: 1);
      } else {
        for (var attempt = 0; ; attempt++) {
          try {
            data = await _onboarding.load();
            break;
          } on MissingPluginException {
            rethrow;
          } catch (_) {
            if (attempt == 2) rethrow;
            await Future<void>.delayed(
              Duration(milliseconds: 150 * (attempt + 1)),
            );
          }
        }
      }
      if (!mounted) return;
      setState(() {
        _setup = data;
        _setupError = null;
        _showInitialSetup =
            !data.setupComplete && !_running.active && !_running.ended;
      });
      if (data.setupComplete) _auth?.completeOnboarding();
    } on MissingPluginException {
      // The native setup store is Android-only, like the watch integration.
    } catch (error) {
      if (kDebugMode) {
        debugPrint('Onboarding load failed: ${error.runtimeType}');
      }
      if (mounted) {
        setState(
          () => _setupError = '처음 설정을 불러오지 못했어요. 저장된 정보를 유지한 채 다시 시도해주세요.',
        );
      }
    } finally {
      _loadingSetup = false;
      if (mounted) setState(() => _setupLoaded = true);
    }
  }

  void _authChanged() {
    final auth = _auth;
    if (auth == null || !mounted) return;
    if (auth.initialized && auth.destination != _lastAuthDestination) {
      _lastAuthDestination = auth.destination;
      unawaited(_refreshAuthenticatedData());
      if (auth.destination == AuthDestination.onboarding) {
        unawaited(_loadOnboarding(startFirstSetupPage: true));
      }
    }
    setState(() {});
  }

  Future<void> _refreshAuthenticatedData() async {
    await _running.initialize();
    await _running.refreshConsent();
    if (!mounted) return;
    await _home.refresh();
    if (_running.ended) unawaited(_running.sync());
    unawaited(_running.syncHistory());
  }

  void _startStartupSplashTimer() {
    if (_minimumStartupSplashElapsed || _startupSplashTimer != null) return;
    _startupSplashTimer = Timer(widget.startupSplashMinimum, () {
      if (mounted) setState(() => _minimumStartupSplashElapsed = true);
    });
  }

  void _finishInitialSetup(OnboardingData value) {
    _auth?.completeOnboarding();
    setState(() {
      _setup = value;
      _showInitialSetup = false;
    });
  }

  bool _testsOpen = false;
  Future<void> _showTests({bool retest = false}) async {
    if (_testsOpen || _running.active || _runningRouteOpen) return;
    _testsOpen = true;
    var initialSequenceCompleted = false;
    try {
      if (!mounted) return;
      await Navigator.of(context).push<void>(
        MaterialPageRoute(
          settings: RouteSettings(
            name: retest ? '/monthly-retest' : '/initial-tests',
          ),
          builder: (_) => InitialTestScreen(
            running: _running,
            repository: _onboarding,
            retest: retest,
            onStart: (test) async {
              await _running.initialize();
              if (!mounted || _running.active) {
                throw StateError('Run in progress');
              }
              if (_running.ended && !await _running.newRun()) {
                throw StateError('Could not prepare the next run');
              }
              if (!await _running.setGoal(
                RunningGoal(test: test, minutes: initialTestMinutes(test)),
              )) {
                throw StateError('Could not save test goal');
              }
              await _showRunningPage();
            },
          ),
        ),
      );
      if (!mounted) return;
      await _home.refresh();
      if (!retest) {
        try {
          // 전후 차이가 아니라 "지금 완료 상태인데 아직 축하하지 않았는가"로
          // 판단한다. 마지막 테스트 뒤 앱이 종료돼도 다음 방문에 뜬다.
          final progress = await InitialTestProgress.load(
            _running.store,
            _running.watch,
            api: _running.api,
          );
          initialSequenceCompleted =
              progress.initialSequenceDone && !await _celebration.shown();
        } catch (_) {
          // A later visit can retry progress loading without forcing routes.
        }
      }
    } finally {
      _testsOpen = false;
    }
    if (mounted && initialSequenceCompleted) {
      await _showInitialTestCompletion();
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    _running.lifecycle(state == AppLifecycleState.resumed);
    if (state == AppLifecycleState.resumed && _index == homeDestinationIndex) {
      unawaited(_home.refresh());
    }
  }

  @override
  void dispose() {
    _startupSplashTimer?.cancel();
    WidgetsBinding.instance.removeObserver(this);
    _home.dispose();
    _auth?.removeListener(_authChanged);
    _running.removeListener(_runningChanged);
    _running.dispose();
    super.dispose();
  }

  void _runningChanged() {
    if (!mounted) return;
    // A restored run needs its own route, including when no tab was tapped.
    // Schedule navigation after build and coalesce repeated watch updates.
    if (_running.active && !_runningRouteOpen && !_runningRouteScheduled) {
      _showInitialSetup = false;
      _runningRouteScheduled = true;
      WidgetsBinding.instance.addPostFrameCallback((_) {
        _runningRouteScheduled = false;
        if (!mounted || !_running.active || _runningRouteOpen) return;
        setState(() => _index = homeDestinationIndex);
        unawaited(_showRunningPage());
      });
    }
    if (_running.ended && !_wasEnded) {
      unawaited(_home.refresh());
    }
    _wasEnded = _running.ended;
    setState(() {});
  }

  Future<void> _showInitialTestCompletion() async {
    if (!mounted || _completionRouteOpen) return;
    _completionRouteOpen = true;
    await _home.refresh();
    if (!mounted) {
      _completionRouteOpen = false;
      return;
    }
    final prepareGoal = await Navigator.of(context).push<bool>(
      MaterialPageRoute(
        settings: const RouteSettings(name: '/initial-tests-complete'),
        builder: (_) => const InitialTestCompletionScreen(),
      ),
    );
    _completionRouteOpen = false;
    await _celebration.markShown();
    if (mounted && prepareGoal == true) {
      await _openHomeDestination(HomeDestination.goalSetup);
    }
  }

  Future<void> _showRunningPage({RunningController? historyController}) async {
    if (!mounted || _runningRouteOpen) return;
    _runningRouteOpen = true;
    if (historyController == null) _running.resumeAiCommentPolling();
    try {
      await Navigator.of(context).push<void>(
        MaterialPageRoute(
          settings: RouteSettings(
            name: historyController == null ? '/running' : '/running-history',
          ),
          builder: (routeContext) => AdaptiveShell(
            index: homeDestinationIndex,
            homeStyle: true,
            hideNavigation: true,
            onDestinationSelected: (_) {},
            child: historyController != null
                ? RunHistoryDetailScreen(
                    controller: historyController,
                    onBack: () => Navigator.of(routeContext).maybePop(),
                  )
                : RunningTab(
                    controller: _running,
                    onBack: () => Navigator.of(routeContext).maybePop(),
                    onHome: () => Navigator.of(routeContext).popUntil(
                      (route) =>
                          route.settings.name != '/running' &&
                          route.settings.name != '/initial-tests' &&
                          route.settings.name != '/monthly-retest',
                    ),
                  ),
          ),
        ),
      );
    } finally {
      historyController?.closeHistory();
      if (historyController == null) _running.pauseAiCommentPolling();
      _runningRouteOpen = false;
      if (mounted) {
        unawaited(_home.refresh());
      }
    }
  }

  Future<bool> _showPrescriptionPage() async {
    if (!mounted) return false;
    return await Navigator.of(context).push<bool>(
          MaterialPageRoute(
            settings: const RouteSettings(name: '/prescription'),
            builder: (_) => PrescriptionDetailScreen(controller: _running),
          ),
        ) ??
        false;
  }

  bool _openingDestination = false;
  Future<void> _showMyRunningHistory() async {
    if (_openingDestination || _running.active) return;
    _openingDestination = true;
    // Browsing an archive must not replace the next run's draft or current run.
    final history = RunningController(
      store: _running.store,
      api: _running.api,
      watch: _running.watch,
      consentRepository: _running.consentRepository,
      audioSettings: _running.audioSettings,
    );
    try {
      await showRunningHistory(
        context,
        history,
        api: _backend,
        onSelected: () => _showRunningPage(historyController: history),
      );
    } finally {
      history.dispose();
      _openingDestination = false;
    }
  }

  Future<void> _openRecentHistory(RunHistoryEntry entry) async {
    if (_openingDestination || _running.active) return;
    _openingDestination = true;
    RunningController? history;
    try {
      if (entry.imported case final run?) {
        await Navigator.of(context).push<void>(
          MaterialPageRoute(builder: (_) => ImportedRunDetailScreen(run: run)),
        );
      } else {
        history = RunningController(
          store: _running.store,
          api: _running.api,
          watch: _running.watch,
          consentRepository: _running.consentRepository,
          audioSettings: _running.audioSettings,
        );
        await history.openHistory(entry.id, serverEntry: entry);
        if (mounted) await _showRunningPage(historyController: history);
      }
    } finally {
      history?.dispose();
      _openingDestination = false;
    }
  }

  Future<void> _showSettings() async {
    if (_openingDestination || _running.active) return;
    _openingDestination = true;
    try {
      await _running.initialize();
      if (!mounted || _running.active) return;
      await Navigator.of(context).push<void>(
        MaterialPageRoute(
          settings: const RouteSettings(name: '/settings'),
          builder: (_) => SettingsScreen(
            controller: _running,
            onboardingRepository: _onboarding,
            authSession: _auth,
          ),
        ),
      );
      if (mounted) setState(() => _profileRevision++);
    } finally {
      _openingDestination = false;
    }
  }

  Future<void> _openHomeDestination(HomeDestination destination) async {
    if (_openingDestination) return;
    if (widget.onHomeDestination case final callback?) {
      callback(destination);
      return;
    }
    if (destination == HomeDestination.settings) {
      await _showSettings();
      return;
    }
    final requiredTest = _home.data?.nextTest;
    if (requiredTest != null &&
        destination != HomeDestination.testPreparation) {
      await _showTests();
      return;
    }
    final startsNewRun =
        destination == HomeDestination.goalSetup ||
        destination == HomeDestination.runPreparation;
    var preparedFromEndedRun = false;
    if (startsNewRun) {
      _openingDestination = true;
      try {
        await _running.initialize();
        if (!mounted) return;
        if (_running.ended) {
          if (!_running.postRunCompleted &&
              (!_running.rpeAnswered || !_running.photoSaved)) {
            final startNewRun = await showDialog<bool>(
              context: context,
              builder: (dialogContext) => AlertDialog(
                title: const Text('이전 러닝을 마무리할까요?'),
                content: const Text(
                  '체감 강도 응답 또는 사진 저장이 남아 있습니다. 새 러닝을 시작해도 이전 기록은 보존됩니다.',
                ),
                actions: [
                  TextButton(
                    onPressed: () => Navigator.of(dialogContext).pop(false),
                    child: const Text('완료 화면 보기'),
                  ),
                  FilledButton(
                    onPressed: () => Navigator.of(dialogContext).pop(true),
                    child: const Text('새 러닝 시작'),
                  ),
                ],
              ),
            );
            if (!mounted) return;
            if (startNewRun == false) {
              await _showRunningPage();
              return;
            }
            if (startNewRun != true) return;
          }
          if (!await _running.newRun()) {
            if (mounted) {
              ScaffoldMessenger.of(context).showSnackBar(
                SnackBar(
                  content: Text(
                    _running.message ?? AppStrings.runCompletionFailed,
                  ),
                ),
              );
            }
            return;
          }
          preparedFromEndedRun = true;
        }
      } finally {
        _openingDestination = false;
      }
    }
    if (destination == HomeDestination.testPreparation) {
      final monthlyRetest =
          _home.data?.nextTest == null &&
          _home.data?.pendingTest == InitialTest.retest12;
      await _showTests(retest: monthlyRetest);
      return;
    }
    if (!mounted) return;
    if (destination == HomeDestination.goalSetup &&
        !_running.active &&
        !_running.ended) {
      _openingDestination = true;
      try {
        final selected = await showRunningGoal(context, _running);
        if (mounted) await _home.refresh();
        if (mounted && selected == true) {
          if (_running.goal.prescriptionId != null) {
            final prepare = await _showPrescriptionPage();
            if (mounted && prepare) await _showRunningPage();
          } else {
            await _showRunningPage();
          }
        }
      } finally {
        _openingDestination = false;
      }
      return;
    }
    if ([
      HomeDestination.goalSetup,
      HomeDestination.prescription,
      HomeDestination.runPreparation,
      HomeDestination.testPreparation,
      HomeDestination.watch,
    ].contains(destination)) {
      _openingDestination = true;
      try {
        await _running.initialize();
        if (!mounted) return;
        final homeData = _home.data;
        if (!_running.active &&
            !_running.ended &&
            (preparedFromEndedRun ||
                !_running.restored ||
                !_running.goalConfigured ||
                (destination == HomeDestination.prescription &&
                    homeData?.prescription?.id !=
                        _running.goal.prescriptionId)) &&
            homeData != null &&
            (homeData.prescription != null || homeData.nextTest != null)) {
          await _running.setGoal(RunningGoal.fromHome(homeData));
        }
        if (!mounted) return;
        if (destination == HomeDestination.prescription &&
            _running.goal.prescriptionId != null) {
          final prepare = await _showPrescriptionPage();
          if (!mounted || !prepare) return;
        }
        unawaited(_running.checkWatch());
        await _showRunningPage();
      } finally {
        _openingDestination = false;
      }
      return;
    }
    if (!mounted) return;
    ScaffoldMessenger.of(context)
      ..hideCurrentSnackBar()
      ..showSnackBar(
        SnackBar(content: Text(AppStrings.screenNotReady(destination.label))),
      );
  }

  void _selectDestination(int value) {
    if (_running.active) return;
    if (value == _index) return;
    setState(() => _index = value);
    if (value == homeDestinationIndex) unawaited(_home.refresh());
  }

  @override
  Widget build(BuildContext context) {
    final auth = _auth;
    if (!_minimumStartupSplashElapsed) {
      return OnboardingSplashScreen(onReady: _startStartupSplashTimer);
    }
    if (auth != null) {
      if (!auth.initialized) {
        return const OnboardingSplashScreen();
      }
      if (auth.destination == AuthDestination.login) {
        return GoogleLoginScreen(session: auth);
      }
    }
    if (!_running.active && !_runningRouteOpen) {
      if (auth?.destination != AuthDestination.home && !_setupLoaded) {
        return const OnboardingSplashScreen();
      }
      if (auth?.destination != AuthDestination.home && _setupError != null) {
        return Scaffold(
          body: SafeArea(
            child: Center(
              child: Padding(
                padding: const EdgeInsets.all(24),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Text(_setupError!),
                    FilledButton(
                      onPressed: () => _loadOnboarding(
                        startFirstSetupPage:
                            auth?.destination == AuthDestination.onboarding,
                      ),
                      child: const Text('다시 불러오기'),
                    ),
                    TextButton(
                      onPressed: () => setState(() => _setupError = null),
                      child: const Text('홈 둘러보기'),
                    ),
                  ],
                ),
              ),
            ),
          ),
        );
      }
      if (auth?.destination != AuthDestination.home &&
          _showInitialSetup &&
          _setup != null) {
        return OnboardingScreen(
          initial: _setup!,
          repository: _onboarding,
          running: _running,
          onDone: _finishInitialSetup,
          onExit: auth?.logout,
        );
      }
    }
    final page = switch (_index) {
      homeDestinationIndex => HomeScreen(
        controller: _home,
        onDestination: _openHomeDestination,
      ),
      0 => RankingScreen(api: _backend),
      _ => MyPageScreen(
        key: ValueKey(_profileRevision),
        onOpenRunningHistory: _showMyRunningHistory,
        onOpenRecentHistory: _openRecentHistory,
        recentHistoryLoader: () => RunHistoryRepository(
          store: _running.store,
          watch: _running.watch,
          api: _backend,
        ).load(),
        onOpenSettings: _showSettings,
        api: _auth?.api,
        localProfile: _auth != null && _onboarding is LocalOnboardingRepository
            ? _onboarding
            : null,
      ),
    };
    return PopScope(
      canPop: _index == homeDestinationIndex && !_running.active,
      onPopInvokedWithResult: (didPop, result) {
        if (!didPop && _index != homeDestinationIndex && !_running.active) {
          _selectDestination(homeDestinationIndex);
        }
      },
      child: AdaptiveShell(
        index: _index,
        onDestinationSelected: _selectDestination,
        homeStyle: true,
        hideNavigation: _running.active,
        child: KeyedSubtree(key: ValueKey('page-$_index'), child: page),
      ),
    );
  }
}
