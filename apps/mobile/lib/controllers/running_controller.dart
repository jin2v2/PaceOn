import 'dart:async';
import 'dart:math';

import 'package:flutter/foundation.dart';

import '../models/running_session.dart';
import '../models/run_history_entry.dart';
import '../models/run_ai_comment.dart';
import '../models/test_run_status.dart';
import '../services/running_repository.dart';
import '../services/running_session_document.dart';
import '../services/openapi_running_api.dart';
import '../services/api_identifiers.dart';
import '../services/run_route_repository.dart';
import '../services/sensor_consent_repository.dart';
import '../services/paceon_api_client.dart';
import '../l10n/app_strings.dart';
import '../services/live_split_recorder.dart';
import '../services/wear_sync_service.dart';
import '../services/running_watch.dart';
import '../services/running_audio_settings.dart';
import '../services/running_metronome_settings.dart';
export '../services/running_watch.dart';

class RunningController extends ChangeNotifier {
  static const _watchConnectionPollInterval = Duration(seconds: 5);
  static const _watchMetricsStaleAfter = Duration(seconds: 8);
  static const _watchCommandTimeout = Duration(seconds: 8);
  static const _defaultCancelAcknowledgementTimeout = Duration(seconds: 3);
  static const _defaultHistoryPollInterval = Duration(seconds: 10);
  static const _preparationPhases = <RunPhase>{
    RunPhase.preparing,
    RunPhase.starting,
    RunPhase.cancelling,
  };
  static const _pendingPhases = <RunPhase>{
    ..._preparationPhases,
    RunPhase.pausing,
    RunPhase.resuming,
    RunPhase.ending,
  };
  static const _runningConfirmationPhases = <RunPhase>{
    ..._preparationPhases,
    RunPhase.resuming,
  };

  RunningController({
    RunningWatch? watch,
    RunningStore? store,
    RunningApi? api,
    SensorConsentRepository? consentRepository,
    RunningAudioSettings? audioSettings,
    RunningMetronomeSettings? metronomeSettings,
    DateTime Function()? clock,
    this.prescriptionApiEnabled = const bool.fromEnvironment(
      'PACEON_PRESCRIPTION_API_ENABLED',
    ),
    this.enforcePrescribedGoals = false,
    this.historyPollInterval = _defaultHistoryPollInterval,
    this.cancelAcknowledgementTimeout = _defaultCancelAcknowledgementTimeout,
  }) : watch = watch ?? NativeRunningWatch(),
       store = store ?? NativeRunningStore(),
       api = api ?? OpenApiRunningApi.fromEnvironment(),
       consentRepository =
           consentRepository ?? const UnconfiguredSensorConsentRepository(),
       audioSettings = audioSettings ?? NativeRunningAudioSettings(),
       metronomeSettings =
           metronomeSettings ?? NativeRunningMetronomeSettings(),
       _now = clock ?? DateTime.now {
    _subscription = this.watch.events.listen(
      _event,
      onError: (_) {
        message = AppStrings.watchCheckAgain;
        _emit();
      },
    );
  }
  final RunningWatch watch;
  final RunningStore store;
  final RunningApi api;
  final SensorConsentRepository consentRepository;
  final RunningAudioSettings audioSettings;
  final RunningMetronomeSettings metronomeSettings;
  final bool prescriptionApiEnabled;
  final bool enforcePrescribedGoals;
  int audioIntervalMeters = RunningAudioSettings.defaultIntervalMeters;
  RunningMetronomeConfig metronome = const RunningMetronomeConfig();
  bool savingMetronome = false;
  int? _sessionAudioIntervalMeters;
  bool savingAudioSettings = false;
  final DateTime Function() _now;
  final Duration historyPollInterval;
  final Duration cancelAcknowledgementTimeout;
  SensorConsent? _sensorConsent;
  bool _sessionConsented = false;
  bool _savingConsent = false;
  bool savingGoal = false;
  Future<void>? _initialization;
  bool get consent => _sensorConsent?.isCurrent == true;
  bool get savingConsent => _savingConsent;
  RunningGoal goal = const RunningGoal();
  bool goalConfigured = false;
  String? goalDate;
  String? _prescriptionRequestKey;
  String? _prescriptionRequestZone;
  int? _prescriptionRequestMinutes;
  RunPhase phase = RunPhase.ready;
  RunDelivery delivery = RunDelivery.local;
  WearMetricsEvent? metrics;

  /// 서버 분석을 기다리지 않고 그리는 분 단위 값. 리포트가 오면 그쪽이 이긴다.
  LiveSplitRecorder _liveSplits = LiveSplitRecorder();
  List<ReportSplit> get liveSplits => _liveSplits.splits;
  WatchConnectionInfo? connectedWatch;
  WearStoredRunResult? _restoredObservation;
  RunPhotoSnapshot? photo;
  AnalysisReport? report;
  List<Map<String, dynamic>> newBadges = const [];
  bool newBadgesLoaded = false;
  bool newBadgesLoading = false;
  bool newBadgesFailed = false;
  RunAiComment? aiComment;
  bool aiCommentLoading = false;
  bool aiCommentFailed = false;
  Timer? _commentPoll;
  int _commentAttempts = 0;
  bool _commentPollingEnabled = true;

  /// 해설 생성은 러닝 종료 직후 시작되므로 리포트를 바로 열면 아직 `PENDING`
  /// 이다. 무한히 묻지 않도록 상한을 둔다.
  static const _commentPollDelays = <Duration>[
    Duration(seconds: 2),
    Duration(seconds: 4),
    Duration(seconds: 8),
    Duration(seconds: 12),
    Duration(seconds: 16),
  ];
  static final int _commentPollLimit = _commentPollDelays.length + 1;
  bool get aiCommentPending => aiComment?.pending ?? false;
  bool get aiCommentPollExhausted =>
      aiCommentPending &&
      !aiCommentLoading &&
      _commentAttempts >= _commentPollLimit;
  TestRunStatus? testStatus;
  bool testStatusLoading = false;
  bool _testStatusFailed = false;
  bool _testStatusRefreshQueued = false;
  bool get testStatusFailed => _testStatusFailed;
  NextSessionSuggestion? nextSuggestion;
  bool nextSuggestionLoading = false;
  bool _nextSuggestionLoaded = false;
  String? sessionId, serverId, message;
  int? rpe;
  bool rpeAnswered = false,
      connected = false,
      checking = false,
      restored = false;
  bool _watchConnectionCheckInFlight = false;
  bool persistenceFailed = false;
  bool photoSaved = false, postRunCompleted = false;
  bool viewingHistory = false, preparingNextRun = false;
  bool _answeringRpe = false;
  bool _resyncRequested = false;
  List<Map<String, dynamic>> history = [];
  bool _loadingFinal = false;
  bool _reloadFinal = false;
  RunRouteStatus routeStatus = RunRouteStatus.loading;
  bool get loadingFinal => _loadingFinal;
  bool get routeLoading =>
      routeStatus == RunRouteStatus.loading ||
      routeStatus == RunRouteStatus.receiving;
  bool _startInFlight = false;
  int? _scheduledStartAt;
  bool _schedulingStart = false;
  bool _cancellingStart = false;
  int _commandGeneration = 0;
  int _historyGeneration = 0;
  int? startedAt, countdown;
  int _sequence = -1;
  DateTime? _received;
  DateTime? _lastWatchConnectionCheck;
  Timer? _deadline, _clock, _poll;
  late StreamSubscription<WearSyncEvent> _subscription;
  bool _disposed = false, _syncing = false, _background = false;
  final Set<String> _acked = {};
  bool _endSent = false;
  int? _sentRpe;

  /// 체감 강도 재처리를 기다리는 리포트 리비전 기준선. 업로더가 문서에 쓰고
  /// 컨트롤러가 되읽는다. 그러지 않으면 사진 저장 같은 화면 쪽 저장이 문서를
  /// 다시 쓸 때 이 표시가 사라진다.
  int? _rpeAwaitedRevision;

  /// RPE 재처리 리비전을 기다린 횟수. 서버가 재처리를 발행하고도 새 리비전을
  /// 내놓지 못하는 경우까지 10초마다 무한히 두드리지 않는다.
  int _rpeRevisionAttempts = 0;
  static const _rpeRevisionPollLimit = 6;
  final List<Map<String, dynamic>> _phoneEvents = [];
  final Set<String> _phoneEventAcks = {};
  int? _currentSegmentNo;
  bool get active => phase != RunPhase.ready && phase != RunPhase.ended;
  bool get pending => _pendingPhases.contains(phase);
  bool get stale =>
      active &&
      (_received == null ||
          _now().difference(_received!) > _watchMetricsStaleAfter);
  bool get ended => phase == RunPhase.ended;
  int get seconds =>
      metrics?.activeDurationSeconds ??
      _restoredObservation?.activeDurationSeconds ??
      photo?.seconds ??
      0;
  double get distance =>
      metrics?.distanceMeters ??
      _restoredObservation?.distanceMeters ??
      photo?.distanceMeters ??
      0;

  Future<void> initialize({String? restoreId}) {
    if (restoreId != null) return _restore(restoreId: restoreId);
    return _initialization ??= _restore();
  }

  Future<void> _restore({String? restoreId}) async {
    viewingHistory = restoreId != null;
    try {
      try {
        _sensorConsent = await consentRepository.load();
      } catch (_) {
        _sensorConsent = null;
      }
      try {
        audioIntervalMeters = await audioSettings.load();
      } catch (_) {
        // An optional listening preference must never block run recovery.
      }
      try {
        metronome = await metronomeSettings.load();
      } catch (_) {
        // A beat preference must never block run recovery.
      }
      history = await store.all();
      final j = restoreId == null
          ? await store.load()
          : history.where((d) => d['sessionId'] == restoreId).firstOrNull;
      if (j != null) {
        _applyRestoredDocument(RunningSessionDocument.fromJson(j));
        restored = true;
        if (!viewingHistory &&
            ended &&
            (postRunCompleted || (rpeAnswered && photoSaved))) {
          await newRun();
        } else if (sessionId != null) {
          await loadFinal();
        }
        if (active) {
          message = AppStrings.watchRestoring;
          _startClock();
        }
      }
    } catch (_) {
      message = AppStrings.runRestoreFailed;
    }
    await checkWatch();
    if (ended && report?.status == RunDelivery.ready) {
      unawaited(_loadNewBadges(sessionId, serverId));
      unawaited(_loadAiComment(sessionId, serverId));
    }
    if (ended && !viewingHistory && goal.test != null) {
      unawaited(refreshTestStatus());
    }
    if (ended && !viewingHistory) unawaited(sync());
    unawaited(syncHistory());
  }

  Future<void> refreshConsent() async {
    try {
      _sensorConsent = await consentRepository.load();
    } catch (_) {
      _sensorConsent = null;
    }
    _emit();
  }

  void _applyRestoredDocument(RunningSessionDocument document) {
    goal = document.goal;
    goalConfigured = document.goalConfigured;
    goalDate = document.goalDate;
    _prescriptionRequestKey = document.prescriptionRequestKey;
    _prescriptionRequestZone = document.prescriptionRequestZone;
    _prescriptionRequestMinutes = document.prescriptionRequestMinutes;
    sessionId = document.sessionId;
    _sessionAudioIntervalMeters = document.audioIntervalMeters;
    serverId = document.serverId;
    startedAt = document.startedAt;
    _sessionConsented = document.consented;
    phase = document.phase;
    rpe = document.rpe;
    rpeAnswered = document.rpeAnswered;
    report = document.report;
    newBadges = document.newBadges;
    newBadgesLoaded = document.newBadgesLoaded;
    newBadgesLoading = false;
    newBadgesFailed = false;
    aiComment = document.aiComment;
    _liveSplits = LiveSplitRecorder.fromJson(document.liveSplits);
    aiCommentLoading = false;
    aiCommentFailed = false;
    _commentAttempts = 0;
    if (report != null) delivery = report!.status;
    photoSaved = document.photoSaved;
    postRunCompleted = document.postRunCompleted;
    _acked
      ..clear()
      ..addAll(document.ackedChunkIds);
    _endSent = document.endSent;
    _sentRpe = document.sentRpe;
    _rpeAwaitedRevision = document.rpeAwaitedRevision;
    _phoneEvents
      ..clear()
      ..addAll(document.phoneEvents);
    _phoneEventAcks
      ..clear()
      ..addAll(document.phoneEventAcks);
    _currentSegmentNo = _openSegment(document.phoneEvents);
  }

  Future<bool> setConsent(bool accepted) async {
    await _initialization;
    if (_disposed) return false;
    if (active || _savingConsent || preparingNextRun) return false;
    _savingConsent = true;
    _emit();
    try {
      final updated = accepted
          ? SensorConsent(
              version: SensorConsent.currentVersion,
              acceptedAt: _now().millisecondsSinceEpoch,
            )
          : null;
      await consentRepository.save(updated);
      _sensorConsent = updated;
      message = null;
      return true;
    } catch (error, stackTrace) {
      debugPrint(
        error is PaceOnApiException
            ? 'Sensor consent save failed: HTTP ${error.statusCode} ${error.code}'
            : 'Sensor consent save failed: ${error.runtimeType}: $error',
      );
      if (kDebugMode) debugPrintStack(stackTrace: stackTrace);
      message =
          error is PaceOnApiException &&
              (error.statusCode == 404 || error.statusCode == 503)
          ? AppStrings.consentServerUnavailable
          : AppStrings.consentSaveFailed;
      return false;
    } finally {
      _savingConsent = false;
      _emit();
    }
  }

  Future<bool> setGoal(RunningGoal value) async {
    await _initialization;
    if (_disposed || active || ended || preparingNextRun || savingGoal) {
      return false;
    }
    savingGoal = true;
    _emit();
    try {
      var savedGoal = value;
      final prescriptionApi = api;
      if (value.isFree && enforcePrescribedGoals) {
        message = AppStrings.prescriptionUnavailable;
        return false;
      }
      if (value.test == null && value.prescriptionId == null) {
        final canCreatePrescription =
            prescriptionApiEnabled &&
            prescriptionApi.configured &&
            prescriptionApi is RunningPrescriptionApi;
        if (!canCreatePrescription && enforcePrescribedGoals) {
          message = AppStrings.prescriptionUnavailable;
          return false;
        }
        if (canCreatePrescription) {
          if (_prescriptionRequestKey == null ||
              _prescriptionRequestZone != value.zone ||
              _prescriptionRequestMinutes != value.minutes) {
            _prescriptionRequestKey = newUuidV4(Random.secure());
            _prescriptionRequestZone = value.zone;
            _prescriptionRequestMinutes = value.minutes;
          }
          if (!await _save()) return false;
          try {
            savedGoal = await (prescriptionApi as RunningPrescriptionApi)
                .createPrescription(
                  value,
                  idempotencyKey: _prescriptionRequestKey!,
                );
            if (savedGoal.prescriptionId == null) {
              message = AppStrings.prescriptionCreateFailed;
              return false;
            }
          } on PaceOnApiException catch (error) {
            message = error.code == 'RUNNER_STATE_NOT_READY'
                ? AppStrings.prescriptionTestsNotReady
                : AppStrings.prescriptionCreateFailed;
            return false;
          } catch (_) {
            message = AppStrings.prescriptionCreateFailed;
            return false;
          }
        }
      }
      final date = _now().toIso8601String().substring(0, 10);
      final pendingRequest = (
        _prescriptionRequestKey,
        _prescriptionRequestZone,
        _prescriptionRequestMinutes,
      );
      _prescriptionRequestKey = null;
      _prescriptionRequestZone = null;
      _prescriptionRequestMinutes = null;
      if (!await _save({
        ..._document(),
        'goal': savedGoal.toJson(),
        'goalConfigured': true,
        'goalDate': date,
      })) {
        _prescriptionRequestKey = pendingRequest.$1;
        _prescriptionRequestZone = pendingRequest.$2;
        _prescriptionRequestMinutes = pendingRequest.$3;
        return false;
      }
      goal = savedGoal;
      goalConfigured = true;
      goalDate = date;
      restored = true;
      _emit();
      return true;
    } finally {
      savingGoal = false;
      _emit();
    }
  }

  Future<bool> loadPrescriptionDetails() async {
    await _initialization;
    final prescriptionId = goal.prescriptionId;
    final detailApi = api;
    if (_disposed || prescriptionId == null || savingGoal) return false;
    if (!prescriptionApiEnabled ||
        !detailApi.configured ||
        detailApi is! RunningPrescriptionDetailApi) {
      return goal.segments.isNotEmpty;
    }
    savingGoal = true;
    message = null;
    _emit();
    try {
      final detailedGoal = await (detailApi as RunningPrescriptionDetailApi)
          .prescription(prescriptionId);
      if (active || ended) {
        goal = detailedGoal;
        _emit();
        return true;
      }
      if (!await _save({..._document(), 'goal': detailedGoal.toJson()})) {
        return false;
      }
      goal = detailedGoal;
      goalConfigured = true;
      restored = true;
      _emit();
      return true;
    } catch (_) {
      message = AppStrings.prescriptionLoadFailed;
      return false;
    } finally {
      savingGoal = false;
      _emit();
    }
  }

  Future<void> checkWatch() => _checkWatch(showProgress: true);

  Future<void> _checkWatch({required bool showProgress}) async {
    if (_watchConnectionCheckInFlight || (!showProgress && active && !stale)) {
      return;
    }
    _watchConnectionCheckInFlight = true;
    if (showProgress) checking = true;
    _lastWatchConnectionCheck = _now();
    final hadFreshLiveData = active && !stale;
    if (showProgress) _emit();
    try {
      final info = await watch.connectionInfo().timeout(
        const Duration(seconds: 4),
      );
      if (hadFreshLiveData || (active && !stale)) {
        // Matching live events are stronger connection evidence than a node
        // lookup that can time out while Bluetooth is busy streaming metrics.
        connected = true;
        if (info != null) connectedWatch = info;
      } else {
        connectedWatch = info;
        connected = info != null;
      }
    } catch (_) {
      if (!(hadFreshLiveData || (active && !stale))) {
        connected = false;
        connectedWatch = null;
      }
    } finally {
      _watchConnectionCheckInFlight = false;
      if (showProgress) checking = false;
      _emit();
    }
  }

  Future<bool> setAudioInterval(int meters) async {
    await _initialization;
    if (_disposed ||
        active ||
        ended ||
        _startInFlight ||
        preparingNextRun ||
        savingAudioSettings ||
        !RunningAudioSettings.intervals.contains(meters)) {
      return false;
    }
    savingAudioSettings = true;
    _emit();
    try {
      await audioSettings.save(meters);
      audioIntervalMeters = meters;
      message = null;
      return true;
    } catch (_) {
      message = AppStrings.audioSettingsFailed;
      return false;
    } finally {
      savingAudioSettings = false;
      _emit();
    }
  }

  Future<bool> setMetronome(RunningMetronomeConfig value) async {
    await _initialization;
    if (_disposed ||
        ended ||
        preparingNextRun ||
        savingMetronome ||
        value.bpm < RunningMetronomeSettings.minBpm ||
        value.bpm > RunningMetronomeSettings.maxBpm ||
        value.bpm % 5 != 0) {
      return false;
    }
    savingMetronome = true;
    _emit();
    try {
      await metronomeSettings.save(value);
      metronome = value;
      message = null;
      return true;
    } catch (_) {
      message = AppStrings.metronomeSaveFailed;
      return false;
    } finally {
      savingMetronome = false;
      _emit();
    }
  }

  Future<void> start() async {
    await _initialization;
    if (phase != RunPhase.ready ||
        !consent ||
        _startInFlight ||
        _disposed ||
        savingGoal ||
        savingConsent ||
        savingAudioSettings ||
        savingMetronome ||
        preparingNextRun) {
      return;
    }
    if (enforcePrescribedGoals &&
        (goal.isFree || (goal.test == null && goal.prescriptionId == null))) {
      message = AppStrings.prescriptionUnavailable;
      _emit();
      return;
    }
    if (enforcePrescribedGoals &&
        prescriptionApiEnabled &&
        goal.test == null &&
        goal.prescriptionId != null &&
        goal.segments.isEmpty) {
      message = AppStrings.prescriptionLoadFailed;
      _emit();
      return;
    }
    _startInFlight = true;
    await checkWatch();
    if (_disposed) {
      _startInFlight = false;
      return;
    }
    if (!connected) {
      _startInFlight = false;
      message = AppStrings.watchOpenAndConnect;
      _emit();
      return;
    }
    final id = newUuidV4(Random.secure());
    sessionId = id;
    _sessionAudioIntervalMeters = audioIntervalMeters;
    _sessionConsented = consent;
    serverId = null;
    metrics = null;
    _restoredObservation = null;
    photo = null;
    routeStatus = RunRouteStatus.loading;
    report = null;
    _acked.clear();
    _endSent = false;
    _sentRpe = null;
    _rpeAwaitedRevision = null;
    _rpeRevisionAttempts = 0;
    _phoneEvents.clear();
    _phoneEventAcks.clear();
    _currentSegmentNo = null;
    _sequence = -1;
    _liveSplits = LiveSplitRecorder();
    rpe = null;
    rpeAnswered = false;
    photoSaved = false;
    postRunCompleted = false;
    viewingHistory = false;
    startedAt = null;
    _scheduledStartAt = null;
    _schedulingStart = false;
    phase = RunPhase.preparing;
    countdown = null;
    message = null;
    _received = null;
    delivery = RunDelivery.local;
    if (!await _save()) {
      _startInFlight = false;
      phase = RunPhase.ready;
      _emit();
      return;
    }
    _startClock();
    _emit();
    await _beginAudio(id);
    if (phase != RunPhase.preparing || _disposed) {
      await audioSettings.stop();
      _startInFlight = false;
      return;
    }
    await _command(() => watch.prepare(id), RunPhase.ready);
    if (phase == RunPhase.ready) await audioSettings.stop();
    _startInFlight = false;
  }

  Future<void> _schedulePreparedStart() async {
    if (phase != RunPhase.preparing ||
        _schedulingStart ||
        _scheduledStartAt != null) {
      return;
    }
    _schedulingStart = true;
    final id = sessionId!;
    // Preparation may outlive the native startup timeout. Recreate/re-arm the
    // service before startRun, while preserving an already active audio session.
    await _beginAudio(id);
    if (_disposed || phase != RunPhase.preparing || sessionId != id) {
      if (sessionId == id &&
          (_disposed ||
              phase == RunPhase.ready ||
              phase == RunPhase.cancelling)) {
        await audioSettings.stop();
      }
      _schedulingStart = false;
      return;
    }
    // A short delivery margin before the shared 3-second countdown.
    final at = _now().millisecondsSinceEpoch + 3500;
    _scheduledStartAt = at;
    message = AppStrings.synchronizingStart;
    _emit();
    try {
      if (!await _save() || phase != RunPhase.preparing || sessionId != id) {
        return;
      }
      final sent = await watch
          .start(id, at, limitSeconds: goal.limitSeconds)
          .timeout(_watchCommandTimeout);
      if (!sent && sessionId == id && phase == RunPhase.preparing) {
        message = AppStrings.startClockMismatch;
      }
    } catch (_) {
      if (sessionId == id && phase == RunPhase.preparing) {
        message = AppStrings.startClockMismatch;
      }
    } finally {
      _schedulingStart = false;
      _emit();
    }
  }

  Future<void> _beginAudio(String id) async {
    try {
      await audioSettings.begin(
        id,
        goalMeters: goal.prescriptionId == null || goal.distanceKm == null
            ? null
            : goal.distanceKm! * 1000,
      );
    } catch (_) {
      message = AppStrings.audioPreviewFailed;
    }
  }

  Future<void> cancelPreparation() async {
    if (_cancellingStart) return;
    if (!_preparationPhases.contains(phase) || sessionId == null) {
      return;
    }
    final id = sessionId!;
    _cancellingStart = true;
    phase = RunPhase.cancelling;
    countdown = null;
    message = AppStrings.cancellingPreparation;
    _emit();
    try {
      final sent = await _sendPreparationCancellation(id);
      if (_disposed || sessionId != id || phase != RunPhase.cancelling) return;
      if (!sent) {
        await _returnToPreparation(cancelled: true);
        return;
      }
      _deadline?.cancel();
      _deadline = Timer(cancelAcknowledgementTimeout, () {
        if (_disposed || sessionId != id || phase != RunPhase.cancelling) {
          return;
        }
        unawaited(_returnToPreparation(cancelled: true));
      });
    } finally {
      _cancellingStart = false;
    }
  }

  Future<bool> _sendPreparationCancellation(String id) async {
    try {
      return await watch.cancelStart(id).timeout(_watchCommandTimeout);
    } catch (_) {
      return false;
    }
  }

  Future<void> pause() async {
    if (phase != RunPhase.running) return;
    phase = RunPhase.pausing;
    _emit();
    await _command(() => watch.pause(sessionId!), RunPhase.running);
  }

  Future<void> resume() async {
    if (phase != RunPhase.paused) return;
    phase = RunPhase.resuming;
    _emit();
    await _command(() => watch.resume(sessionId!), RunPhase.paused);
  }

  Future<void> finish() async {
    if (!active || sessionId == null) return;
    if (phase == RunPhase.ending && message == null) return;
    final previous = phase;
    if (goal.limitSeconds > 0 && seconds < goal.limitSeconds) {
      _recordPhoneEvent('USER_END_EARLY', uniqueByType: true);
      unawaited(_save());
    }
    phase = RunPhase.ending;
    message = null;
    _emit();
    await _command(() => watch.end(sessionId!), previous);
  }

  Future<void> _command(Future<bool> Function() send, RunPhase previous) async {
    final commandSessionId = sessionId;
    final generation = ++_commandGeneration;
    _deadline?.cancel();
    bool sent = false;
    try {
      sent = await send().timeout(_watchCommandTimeout);
    } catch (_) {
      sent = false;
    }
    if (_disposed ||
        sessionId != commandSessionId ||
        generation != _commandGeneration) {
      return;
    }
    if (!sent) {
      if (pending) phase = previous;
      message = AppStrings.watchCommandFailed;
      _emit();
      return;
    }
    if (!pending) return;
    _deadline = Timer(const Duration(seconds: 15), () {
      if (_disposed ||
          !pending ||
          sessionId != commandSessionId ||
          generation != _commandGeneration) {
        return;
      }
      // A sent command may have succeeded. Do not lie about the watch state.
      message = phase == RunPhase.preparing || phase == RunPhase.cancelling
          ? AppStrings.preparationTimeout
          : phase == RunPhase.starting
          ? AppStrings.incompleteStart
          : AppStrings.watchResponseDelayed;
      countdown = null;
      _emit();
      unawaited(loadFinal());
    });
  }

  void _event(WearSyncEvent e) {
    if (e.sessionId != sessionId || _disposed || preparingNextRun) return;
    if (kDebugMode && e is WearStateEvent && !e.state.startsWith('error')) {
      // Lifecycle diagnostics only: never log identifiers or sensor samples.
      debugPrint('PaceOn watch-state=${e.state} phase=${phase.name}');
    }
    _received = _now();
    // A matching event proves that this session currently has a live path.
    // Do not race it with a separate Wear node lookup.
    connected = true;
    if (e is WearMetricsEvent) {
      _handleMetricsEvent(e);
      return;
    }
    if (e is WearStateEvent) _handleStateEvent(e);
  }

  void _handleMetricsEvent(WearMetricsEvent event) {
    if (ended) {
      unawaited(loadFinal());
      return;
    }
    if (event.sequence <= _sequence) {
      // Recovery can promote an already displayed durable sample to final
      // without changing its sequence. Re-read the native result instead of
      // discarding that terminal evidence as a duplicate.
      if (event.isFinal) unawaited(loadFinal());
      return;
    }
    _sequence = event.sequence;
    metrics = event;
    _liveSplits.observe(event);
    _updateSegmentEvents(event);
    _received = event.measuredAtEpochMs == null
        ? _now()
        : DateTime.fromMillisecondsSinceEpoch(event.measuredAtEpochMs!);
    final confirmedPhase = switch (event.exerciseState) {
      'ACTIVE' => RunPhase.running,
      'USER_PAUSED' || 'AUTO_PAUSED' => RunPhase.paused,
      _ => null,
    };
    if (_canAcceptMetricPhase(confirmedPhase)) {
      phase = confirmedPhase!;
      countdown = null;
      _deadline?.cancel();
      unawaited(_save());
    }
    if (event.isFinal) unawaited(loadFinal());
    _emit();
  }

  bool _canAcceptMetricPhase(RunPhase? confirmedPhase) =>
      confirmedPhase != null &&
      (!pending ||
          (confirmedPhase == RunPhase.running &&
              _runningConfirmationPhases.contains(phase)) ||
          (confirmedPhase == RunPhase.paused && phase == RunPhase.pausing));

  void _handleStateEvent(WearStateEvent event) {
    final state = event.state;
    if (state == 'prepared') {
      unawaited(_schedulePreparedStart());
      return;
    }
    if (state.startsWith('scheduled:')) {
      _acceptScheduledStart(state);
      return;
    }
    if (state == 'cancelled' && _preparationPhases.contains(phase)) {
      unawaited(_returnToPreparation(cancelled: true));
      return;
    }
    final confirmedPhase = switch (state) {
      'running' => RunPhase.running,
      'paused' => RunPhase.paused,
      'pausing' => RunPhase.pausing,
      'resuming' => RunPhase.resuming,
      'ending' => RunPhase.ending,
      _ => null,
    };
    if (confirmedPhase != null && !ended) {
      phase = confirmedPhase;
      countdown = null;
      message = null;
      if (!pending) _deadline?.cancel();
      unawaited(_save());
    }
    if (state == 'completed' || state == 'ended') unawaited(loadFinal());
    if (state.startsWith('error')) {
      final errorMessage = AppStrings.watchError(_watchErrorDetail(state));
      countdown = null;
      if (_preparationPhases.contains(phase)) {
        unawaited(_recoverFromStartError(errorMessage));
        return;
      }
      message = errorMessage;
    }
    _emit();
  }

  String _watchErrorDetail(String state) => state.startsWith('error:')
      ? state.substring('error:'.length)
      : state.substring('error'.length).trim();

  Future<void> _recoverFromStartError(String errorMessage) async {
    final recovered = await _returnToPreparation(cancelled: true);
    if (!_disposed && recovered) {
      message = errorMessage;
      _emit();
    }
  }

  void _acceptScheduledStart(String state) {
    final scheduledAt = int.tryParse(state.substring('scheduled:'.length));
    if (phase != RunPhase.preparing ||
        scheduledAt == null ||
        scheduledAt != _scheduledStartAt) {
      return;
    }
    if (scheduledAt <= _now().millisecondsSinceEpoch) {
      message = AppStrings.startClockMismatch;
      unawaited(cancelPreparation());
      return;
    }
    startedAt = scheduledAt;
    phase = RunPhase.starting;
    countdown = 3;
    message = null;
    _startClock();
    unawaited(_save());
    _emit();
  }

  void _startClock() {
    _clock?.cancel();
    _clock = Timer.periodic(const Duration(seconds: 1), (_) {
      if (!active) return;
      final now = _now();
      if (phase == RunPhase.starting && startedAt != null) {
        final n = ((startedAt! - now.millisecondsSinceEpoch) / 1000).ceil();
        countdown = n > 0 ? n.clamp(1, 3) : null;
      }
      _refreshWatchConnectionIfDue(now);
      _emit();
    });
  }

  void _refreshWatchConnectionIfDue(DateTime now) {
    if (!shouldPollWatchConnection(now)) return;
    unawaited(_checkWatch(showProgress: false));
  }

  @visibleForTesting
  bool shouldPollWatchConnection(DateTime now) {
    if (_background || _watchConnectionCheckInFlight || !stale) return false;
    final previous = _lastWatchConnectionCheck;
    if (previous != null &&
        !now.isBefore(previous) &&
        now.difference(previous) < _watchConnectionPollInterval) {
      return false;
    }
    return true;
  }

  Future<void> loadFinal() async {
    final id = sessionId;
    if (id == null || preparingNextRun) return;
    if (_loadingFinal) {
      _reloadFinal = true;
      return;
    }
    _loadingFinal = true;
    if (photo == null || photo!.route.length < 2) {
      routeStatus = RunRouteStatus.loading;
    }
    _emit();
    try {
      final result = await watch.result(id);
      if (_disposed || id != sessionId || preparingNextRun) return;
      if (result == null || !result.isFinal) {
        // A cached observation restores display values, never a new raw sample
        // or evidence that a disconnected watch is currently running.
        if (result != null && active) _restoredObservation = result;
        routeStatus = RunRouteStatus.receiving;
        return;
      }
      // Release the end screen before loading a potentially long route.
      photo ??= RunPhotoSnapshot.fromWatch(result, const []);
      phase = RunPhase.ended;
      countdown = null;
      message = null;
      _deadline?.cancel();
      _clock?.cancel();
      _emit();
      final route = await loadStoredRunRoute(store, id);
      if (_disposed || id != sessionId || preparingNextRun) return;
      routeStatus = route.status;
      photo = RunPhotoSnapshot.fromWatch(result, route.points);
      phase = RunPhase.ended;
      countdown = null;
      message = null;
      _deadline?.cancel();
      _clock?.cancel();
      _emit();
      await _save();
      history = await store.all();
      if (!viewingHistory) unawaited(sync());
    } catch (_) {
      if (_disposed || id != sessionId || preparingNextRun) return;
      routeStatus = RunRouteStatus.failed;
      message = AppStrings.finalRecordFailed;
      _emit();
    } finally {
      _loadingFinal = false;
      _emit();
      if (_reloadFinal && !_disposed) {
        _reloadFinal = false;
        unawaited(loadFinal());
      }
    }
  }

  Future<bool> answerRpe(int? value) async {
    if (_disposed ||
        _answeringRpe ||
        !ended ||
        sessionId == null ||
        rpe != null ||
        preparingNextRun ||
        (value != null && (value < 0 || value > 10))) {
      return false;
    }
    _answeringRpe = true;
    final id = sessionId;
    try {
      if (!await _save({
            ..._document(),
            'rpe': value,
            'rpeAnswered': true,
          }, true) ||
          sessionId != id) {
        return false;
      }
      rpe = value;
      rpeAnswered = true;
      _emit();
      if (_syncing && value != null) _resyncRequested = true;
      if (!await completePostRunIfReady(id)) unawaited(sync());
      return true;
    } finally {
      _answeringRpe = false;
    }
  }

  /// Mark only a successful native photo export; keep the editor open until
  /// its route is popped, then let the caller complete the post-run flow.
  Future<bool> markPhotoSaved(String? id) async {
    if (id == null || sessionId != id || preparingNextRun) return false;
    if (!await _save({..._document(), 'photoSaved': true}) || sessionId != id) {
      return false;
    }
    photoSaved = true;
    _emit();
    return true;
  }

  Future<bool> completePostRunIfReady(String? id) async {
    if (id == null ||
        sessionId != id ||
        !ended ||
        viewingHistory ||
        !rpeAnswered ||
        !photoSaved) {
      return false;
    }
    return newRun();
  }

  Map<String, dynamic> _document() => RunningSessionDocument(
    goal: goal,
    goalConfigured: goalConfigured,
    goalDate: goalDate,
    prescriptionRequestKey: _prescriptionRequestKey,
    prescriptionRequestZone: _prescriptionRequestZone,
    prescriptionRequestMinutes: _prescriptionRequestMinutes,
    audioIntervalMeters: _sessionAudioIntervalMeters ?? audioIntervalMeters,
    sessionId: sessionId,
    serverId: serverId,
    phase: phase,
    startedAt: startedAt,
    consented: _sessionConsented,
    consentVersion: _sensorConsent?.version,
    rpe: rpe,
    rpeAnswered: rpeAnswered,
    photoSaved: photoSaved,
    postRunCompleted: postRunCompleted,
    ackedChunkIds: _acked,
    endSent: _endSent,
    sentRpe: _sentRpe,
    rpeAwaitedRevision: _rpeAwaitedRevision,
    report: report,
    phoneEvents: _phoneEvents,
    phoneEventAcks: _phoneEventAcks,
    newBadges: newBadges,
    newBadgesLoaded: newBadgesLoaded,
    aiComment: aiComment,
    liveSplits: _liveSplits.toJson(),
  ).toJson(viewedAt: _now().millisecondsSinceEpoch);

  Future<bool> _save([
    Map<String, dynamic>? snapshot,
    bool rpeUpdate = false,
  ]) async {
    try {
      await RunningDocumentWriter.save(
        store,
        snapshot ?? _document(),
        rpeUpdate: rpeUpdate,
      );
      persistenceFailed = false;
      return true;
    } catch (_) {
      persistenceFailed = true;
      message = AppStrings.runSaveFailed;
      _emit();
      return false;
    }
  }

  Future<void> sync() async {
    if (_syncing || preparingNextRun) {
      return;
    }
    if (viewingHistory && serverId != null) {
      _syncing = true;
      try {
        await _loadHistoryReport(serverId!);
      } finally {
        _syncing = false;
        _emit();
      }
      return;
    }
    if (!ended || photo == null) return;
    if (!_serverRunSupported(goal)) {
      delivery = RunDelivery.unavailable;
      _emit();
      return;
    }
    if (!api.configured) {
      delivery = report?.status == RunDelivery.ready
          ? RunDelivery.ready
          : RunDelivery.unavailable;
      _emit();
      return;
    }
    if (!consent || !_sessionConsented) return;
    _syncing = true;
    final syncId = sessionId;
    delivery = RunDelivery.uploading;
    _emit();
    try {
      if (!await _save()) return;
      final id = syncId;
      final document = (await store.all()).firstWhere(
        (d) => d['sessionId'] == id,
      );
      final awaitingBefore = _rpeAwaitedRevision != null;
      final result = await RunningUploader(
        api,
        store,
        canUpload: () => consent,
      ).deliver(document);
      if (_disposed || sessionId != id || preparingNextRun) return;
      // 업로더가 문서에 남긴 기준선을 되읽어 컨트롤러가 다시 소유한다.
      final awaited = document[RunningUploader.awaitedRevisionKey];
      _rpeAwaitedRevision = awaited is num && awaited.isFinite
          ? awaited.toInt()
          : null;
      final awaitingRpeRevision = _rpeAwaitedRevision != null;
      serverId = document['serverId'] as String?;
      _phoneEventAcks
        ..clear()
        ..addAll(
          (document['phoneEventAcks'] as List? ?? const []).whereType<String>(),
        );
      if (report == null || result.revision >= report!.revision) {
        if (result.status == RunDelivery.ready ||
            report?.status != RunDelivery.ready) {
          report = result;
        }
      }
      delivery = result.status;
      if (awaitingBefore && !awaitingRpeRevision) {
        // 체감 강도가 반영된 리비전이 도착했다. 해설과 다음 제안은 같은
        // 파이프라인에서 그 값을 받아 다시 쓰이므로 캐시를 버린다.
        _rpeRevisionAttempts = 0;
        aiComment = null;
        aiCommentFailed = false;
        _commentAttempts = 0;
        _commentPoll?.cancel();
        _commentPoll = null;
        newBadgesLoaded = false;
        _invalidateNextSuggestion();
      }
      if (delivery == RunDelivery.ready) {
        unawaited(_loadAiComment(id, serverId));
        unawaited(_loadNewBadges(id, serverId));
        if (goal.test != null) unawaited(refreshTestStatus());
      }
      // 재처리를 기다리는 동안은 READY 도 최종이 아니다. 다만 끝내 오지 않는
      // 리비전을 무한히 기다리지는 않는다.
      final awaitRevision =
          awaitingRpeRevision && _rpeRevisionAttempts < _rpeRevisionPollLimit;
      if (awaitRevision) {
        _rpeRevisionAttempts++;
      } else if (!awaitingRpeRevision) {
        _rpeRevisionAttempts = 0;
      }
      if ((delivery == RunDelivery.processing || awaitRevision) &&
          !_background) {
        _poll?.cancel();
        _poll = Timer(const Duration(seconds: 10), () => unawaited(sync()));
      }
    } catch (_) {
      if (sessionId != syncId || preparingNextRun) return;
      delivery = RunDelivery.failed;
      message = AppStrings.runUploadFailed;
    } finally {
      _syncing = false;
      _emit();
      if (ended && (sessionId != syncId || _resyncRequested) && !_disposed) {
        _resyncRequested = false;
        unawaited(sync());
      }
    }
  }

  Future<void> retryNewBadges() =>
      _loadNewBadges(sessionId, serverId, force: true);

  Future<void> _loadNewBadges(
    String? expectedSessionId,
    String? remoteId, {
    bool force = false,
  }) async {
    if (!api.configured ||
        api is! RunningBadgeApi ||
        expectedSessionId == null ||
        remoteId == null ||
        report?.status != RunDelivery.ready ||
        newBadgesLoading ||
        (newBadgesLoaded && !force)) {
      return;
    }
    final badgeApi = api as RunningBadgeApi;
    newBadgesLoading = true;
    newBadgesFailed = false;
    _emit();
    try {
      final badges = await badgeApi
          .newBadges(remoteId)
          .timeout(const Duration(seconds: 20));
      if (_disposed || sessionId != expectedSessionId || serverId != remoteId) {
        return;
      }
      newBadges = badges
          .map((badge) => Map<String, dynamic>.unmodifiable(badge))
          .toList(growable: false);
      newBadgesLoaded = true;
      await _save();
    } catch (_) {
      if (!_disposed &&
          sessionId == expectedSessionId &&
          serverId == remoteId) {
        newBadgesFailed = true;
      }
    } finally {
      if (!_disposed &&
          sessionId == expectedSessionId &&
          serverId == remoteId) {
        newBadgesLoading = false;
        _emit();
      }
    }
  }

  /// 테스트 판정을 읽어 온다.
  ///
  /// 확정된 판정은 다시 묻지 않는다. 아직 분석 중(`PROCESSING`)이면 사용자가
  /// 다시 확인을 누를 때마다 물어본다 — 자동 폴링을 넣지 않은 이유는 분석이 몇
  /// 분 걸릴 수 있어 대기 화면을 켜 둔 채 도는 것이 낭비이고, 화면을 나가도
  /// 결과는 남기 때문이다.
  Future<void> refreshTestStatus({bool force = false}) async {
    final test = goal.test;
    if (!api.configured || api is! RunningTestStatusApi || test == null) {
      return;
    }
    if (testStatusLoading) {
      if (force) _testStatusRefreshQueued = true;
      return;
    }
    final known = testStatus?.stepOf(test);
    if (!force && known != null && !known.waiting) return;
    final statusApi = api as RunningTestStatusApi;
    testStatusLoading = true;
    _testStatusFailed = false;
    _emit();
    try {
      final loaded = await statusApi.testRunStatus().timeout(
        const Duration(seconds: 8),
      );
      if (_disposed) return;
      testStatus = loaded;
    } catch (_) {
      if (!_disposed) _testStatusFailed = true;
    } finally {
      if (!_disposed) {
        testStatusLoading = false;
        _emit();
        if (_testStatusRefreshQueued) {
          _testStatusRefreshQueued = false;
          unawaited(refreshTestStatus(force: true));
        }
      }
    }
  }

  /// 다음 세션 제안을 읽어 온다.
  ///
  /// 목표 설정 화면이 열릴 때 부른다. 제안은 러닝이 끝날 때 미리 만들어 두므로
  /// 여기서 LLM 지연이 실리지 않는다. 제안이 없거나 실패하면 기존 기본값
  /// 설문이 그대로 뜬다 — 오류로 알리지 않는다.
  Future<void> loadNextSuggestion({bool force = false}) async {
    if (!api.configured ||
        api is! RunningSuggestionApi ||
        nextSuggestionLoading ||
        (_nextSuggestionLoaded && !force)) {
      return;
    }
    final suggestionApi = api as RunningSuggestionApi;
    nextSuggestionLoading = true;
    _emit();
    try {
      final loaded = await suggestionApi.nextSuggestion().timeout(
        const Duration(seconds: 8),
      );
      if (_disposed) return;
      nextSuggestion = loaded;
      _nextSuggestionLoaded = true;
    } catch (_) {
      if (!_disposed) nextSuggestion = null;
    } finally {
      if (!_disposed) {
        nextSuggestionLoading = false;
        _emit();
      }
    }
  }

  /// 다음 세션 제안 캐시를 버린다.
  ///
  /// 제안은 러닝이 끝날 때 서버가 다시 쓴다. 한 번 읽은 값을 계속 들고 있으면
  /// 앱을 켠 채로 러닝을 여러 번 해도 첫 제안이 그대로 남는다.
  void _invalidateNextSuggestion() {
    nextSuggestion = null;
    _nextSuggestionLoaded = false;
  }

  Future<void> retryAiComment() =>
      _loadAiComment(sessionId, serverId, force: true);

  void pauseAiCommentPolling() {
    _commentPollingEnabled = false;
    _commentPoll?.cancel();
    _commentPoll = null;
  }

  void resumeAiCommentPolling() {
    if (_commentPollingEnabled) return;
    _commentPollingEnabled = true;
    if (ended && report?.status == RunDelivery.ready) {
      unawaited(_loadAiComment(sessionId, serverId));
    }
  }

  /// 해설을 읽어 온다.
  ///
  /// 생성은 서버가 러닝 종료 시점에 하므로 여기서는 조회만 한다. 아직
  /// 만들어지지 않았으면 `PENDING` 이고, 이는 오류가 아니라 잠시 뒤 다시
  /// 물어보라는 뜻이다. 상한([_commentPollLimit])까지만 되묻고 그 뒤에는
  /// 화면이 정적 문구로 남는다.
  Future<void> _loadAiComment(
    String? expectedSessionId,
    String? remoteId, {
    bool force = false,
  }) async {
    if (!api.configured ||
        api is! RunningAiCommentApi ||
        expectedSessionId == null ||
        remoteId == null ||
        report?.status != RunDelivery.ready ||
        (!_commentPollingEnabled && !force) ||
        aiCommentLoading ||
        (!force && _commentPoll != null) ||
        (!force && _commentAttempts >= _commentPollLimit) ||
        (!force && aiComment != null && !aiComment!.pending)) {
      return;
    }
    if (force) _commentAttempts = 0;
    final commentApi = api as RunningAiCommentApi;
    final historyGeneration = _historyGeneration;
    final wasViewingHistory = viewingHistory;
    _commentPoll?.cancel();
    _commentPoll = null;
    aiCommentLoading = true;
    aiCommentFailed = false;
    _emit();
    try {
      final loaded = await commentApi
          .aiComment(remoteId)
          .timeout(const Duration(seconds: 20));
      if (_disposed ||
          sessionId != expectedSessionId ||
          serverId != remoteId ||
          (wasViewingHistory &&
              (!viewingHistory || _historyGeneration != historyGeneration))) {
        return;
      }
      aiComment = loaded;
      _commentAttempts++;
      if (loaded.pending) {
        final delayIndex = _commentAttempts - 1;
        if (delayIndex >= 0 &&
            delayIndex < _commentPollDelays.length &&
            !_background &&
            _commentPollingEnabled) {
          _commentPoll = Timer(_commentPollDelays[delayIndex], () {
            _commentPoll = null;
            if (_disposed ||
                !_commentPollingEnabled ||
                sessionId != expectedSessionId ||
                serverId != remoteId) {
              return;
            }
            unawaited(_loadAiComment(expectedSessionId, remoteId));
          });
        }
        // 기록 열람 중에는 아무것도 남기지 않는다. 서버에만 있는 과거 러닝을
        // 저장하면 로컬 세션 문서가 새로 생겨 다음 실행에서 엉뚱한 세션이
        // 복원되고, 과거 러닝의 해설은 새 제안을 뜻하지도 않는다.
      } else if (!viewingHistory) {
        // 제안은 해설과 같은 파이프라인에서 함께 쓰인다. 해설이 확정됐다는 것은
        // 제안도 새로 쓰였다는 뜻이다.
        _invalidateNextSuggestion();
        await _save();
      }
    } catch (_) {
      if (!_disposed &&
          sessionId == expectedSessionId &&
          serverId == remoteId &&
          (!wasViewingHistory ||
              (viewingHistory && _historyGeneration == historyGeneration))) {
        aiCommentFailed = true;
      }
    } finally {
      if (!_disposed &&
          sessionId == expectedSessionId &&
          serverId == remoteId &&
          (!wasViewingHistory ||
              (viewingHistory && _historyGeneration == historyGeneration))) {
        aiCommentLoading = false;
        _emit();
      }
    }
  }

  bool _historySyncing = false;
  Future<void> syncHistory() async {
    if (!api.configured || !consent || _historySyncing || _disposed) return;
    _historySyncing = true;
    try {
      for (final d in await store.all()) {
        if (_disposed || !consent) break;
        if (d['phase'] != 'ended' ||
            d['sessionId'] == sessionId ||
            d['consent'] != true ||
            !_serverDocumentSupported(d)) {
          continue;
        }
        try {
          await RunningUploader(
            api,
            store,
            canUpload: () => consent,
          ).deliver(d);
        } catch (_) {
          /* Retained for next foreground retry. */
        }
      }
    } finally {
      _historySyncing = false;
    }
  }

  static bool _serverRunSupported(RunningGoal goal) =>
      goal.test != null || goal.prescriptionId != null;

  static bool _serverDocumentSupported(Map<String, dynamic> document) {
    final value = document['goal'];
    if (value is! Map) return false;
    final goal = Map<String, dynamic>.from(value);
    return goal['test'] is String || goal['prescriptionId'] is String;
  }

  void lifecycle(bool foreground) {
    final changed = _background != !foreground;
    _background = !foreground;
    if (changed && active && sessionId != null) {
      _recordPhoneEvent(foreground ? 'APP_FOREGROUND' : 'APP_BACKGROUND');
      unawaited(_save());
    }
    if (foreground) {
      unawaited(checkWatch());
      if (sessionId != null) unawaited(loadFinal());
      if (ended && report?.status == RunDelivery.ready) {
        unawaited(_loadNewBadges(sessionId, serverId));
        unawaited(_loadAiComment(sessionId, serverId));
      }
      if (ended && !viewingHistory && goal.test != null) {
        unawaited(refreshTestStatus());
      }
      if (ended) unawaited(sync());
      unawaited(syncHistory());
    } else {
      _poll?.cancel();
      _commentPoll?.cancel();
      _commentPoll = null;
    }
  }

  Future<bool> newRun() async {
    if (active) return false;
    return _returnToPreparation();
  }

  Future<bool> _returnToPreparation({bool cancelled = false}) async {
    if (preparingNextRun || (!cancelled && _startInFlight)) return false;
    preparingNextRun = true;
    _emit();
    try {
      if (cancelled) {
        unawaited(
          audioSettings.stop().catchError((_) {
            // Local recovery must not be blocked by optional audio cleanup.
          }),
        );
      }
      final archived = {
        ..._document(),
        'postRunCompleted': !cancelled,
        if (cancelled) ...{'phase': 'ready', 'cancelled': true},
      };
      if (sessionId != null && !await _save(archived)) return false;
      final savedHistory = await store.all();
      // Persist the ready pointer before clearing any visible state. Archive
      // stays ended and retains consent, RPE, raw packets and pending uploads.
      if (!await _save(
        RunningSessionDocument.readyPointer(
          goal: cancelled ? goal : const RunningGoal(),
          goalConfigured: cancelled ? goalConfigured : false,
          goalDate: cancelled ? goalDate : null,
          viewedAt: max(
            _now().millisecondsSinceEpoch,
            (archived['viewedAt'] as int) + 1,
          ),
        ),
      )) {
        return false;
      }
      history = savedHistory;
      _resetCurrent(preserveGoal: cancelled);
      unawaited(syncHistory());
      return true;
    } catch (_) {
      persistenceFailed = true;
      message = AppStrings.runCompletionFailed;
      return false;
    } finally {
      preparingNextRun = false;
      _emit();
    }
  }

  void _resetCurrent({bool preserveGoal = false}) {
    if (!preserveGoal) {
      goal = const RunningGoal();
      goalConfigured = false;
      goalDate = null;
      _prescriptionRequestKey = null;
      _prescriptionRequestZone = null;
      _prescriptionRequestMinutes = null;
    }
    restored = true;
    phase = RunPhase.ready;
    delivery = RunDelivery.local;
    sessionId = null;
    _sessionAudioIntervalMeters = null;
    _sessionConsented = false;
    serverId = null;
    photo = null;
    routeStatus = RunRouteStatus.loading;
    metrics = null;
    _restoredObservation = null;
    report = null;
    newBadges = const [];
    newBadgesLoaded = false;
    newBadgesLoading = false;
    newBadgesFailed = false;
    aiComment = null;
    aiCommentLoading = false;
    aiCommentFailed = false;
    _commentAttempts = 0;
    _commentPollingEnabled = true;
    _commentPoll?.cancel();
    _commentPoll = null;
    _invalidateNextSuggestion();
    testStatus = null;
    testStatusLoading = false;
    _testStatusFailed = false;
    _testStatusRefreshQueued = false;
    rpe = null;
    rpeAnswered = false;
    photoSaved = false;
    postRunCompleted = false;
    viewingHistory = false;
    startedAt = null;
    countdown = null;
    _sequence = -1;
    _liveSplits = LiveSplitRecorder();
    _scheduledStartAt = null;
    _schedulingStart = false;
    _received = null;
    _reloadFinal = false;
    message = null;
    _acked.clear();
    _endSent = false;
    _sentRpe = null;
    _rpeAwaitedRevision = null;
    _rpeRevisionAttempts = 0;
    _phoneEvents.clear();
    _phoneEventAcks.clear();
    _currentSegmentNo = null;
    _poll?.cancel();
    _clock?.cancel();
    _deadline?.cancel();
  }

  Future<void> openHistory(String id, {RunHistoryEntry? serverEntry}) async {
    if (active || preparingNextRun) return;
    final historyGeneration = ++_historyGeneration;
    _poll?.cancel();
    _poll = null;
    photo = null;
    _restoredObservation = null;
    routeStatus = RunRouteStatus.loading;
    metrics = null;
    report = null;
    _liveSplits = LiveSplitRecorder();
    newBadges = const [];
    newBadgesLoaded = false;
    newBadgesLoading = false;
    newBadgesFailed = false;
    aiComment = null;
    aiCommentLoading = false;
    aiCommentFailed = false;
    _commentAttempts = 0;
    _commentPollingEnabled = true;
    _commentPoll?.cancel();
    _commentPoll = null;
    _acked.clear();
    await initialize(restoreId: id);
    if (_disposed || historyGeneration != _historyGeneration) return;
    if (serverEntry?.serverBacked == true) {
      if (sessionId != id) {
        viewingHistory = true;
        restored = true;
        sessionId = id;
        phase = RunPhase.ended;
        routeStatus = RunRouteStatus.unsupported;
      }
      serverId = id;
      startedAt ??= serverEntry?.startedAt?.millisecondsSinceEpoch;
      photo = _mergeHistorySnapshot(photo, serverEntry!);
      await _loadHistoryReport(id, historyGeneration);
    }
    _emit();
  }

  void closeHistory() {
    if (!viewingHistory && _poll == null) return;
    _historyGeneration++;
    viewingHistory = false;
    pauseAiCommentPolling();
    _poll?.cancel();
    _poll = null;
  }

  Future<void> _loadHistoryReport(
    String remoteId, [
    int? expectedGeneration,
  ]) async {
    final historyGeneration = expectedGeneration ?? _historyGeneration;
    final expectedSessionId = sessionId;
    try {
      final archivedReport = await api.report(remoteId);
      if (_disposed ||
          !viewingHistory ||
          sessionId != expectedSessionId ||
          serverId != remoteId ||
          historyGeneration != _historyGeneration) {
        return;
      }
      report = archivedReport;
      delivery = archivedReport.status;
      if (delivery == RunDelivery.ready) {
        unawaited(_loadAiComment(expectedSessionId, remoteId));
        unawaited(_loadNewBadges(expectedSessionId, remoteId));
      }
      if (delivery == RunDelivery.processing && !_background) {
        _poll?.cancel();
        _poll = Timer(historyPollInterval, () {
          if (!_disposed &&
              viewingHistory &&
              sessionId == expectedSessionId &&
              serverId == remoteId &&
              historyGeneration == _historyGeneration) {
            unawaited(sync());
          }
        });
      }
    } catch (_) {
      if (!_disposed &&
          viewingHistory &&
          sessionId == expectedSessionId &&
          serverId == remoteId &&
          historyGeneration == _historyGeneration &&
          report == null) {
        delivery = RunDelivery.unavailable;
      }
    }
  }

  static RunPhotoSnapshot? _historySnapshot(RunHistoryEntry entry) {
    final distance = entry.distanceMeters;
    final seconds = entry.seconds;
    if (distance == null || seconds == null) return null;
    return RunPhotoSnapshot(
      sessionId: entry.id,
      seconds: seconds,
      distanceMeters: distance,
      isWatchMeasurement: false,
      paceMillis: entry.paceMillis,
      heartRate: entry.heartRate,
    );
  }

  static RunPhotoSnapshot? _mergeHistorySnapshot(
    RunPhotoSnapshot? local,
    RunHistoryEntry server,
  ) {
    if (local == null) return _historySnapshot(server);
    return RunPhotoSnapshot(
      sessionId: server.id,
      seconds: local.seconds,
      distanceMeters: local.distanceMeters,
      isWatchMeasurement: local.isWatchMeasurement,
      paceMillis: local.paceMillis ?? server.paceMillis,
      speedMps: local.speedMps,
      heartRate: local.heartRate ?? server.heartRate,
      route: local.route,
    );
  }

  void _emit() {
    if (!_disposed) notifyListeners();
  }

  void _updateSegmentEvents(WearMetricsEvent event) {
    if (goal.segments.isEmpty) return;
    var elapsed = event.activeDurationSeconds;
    int? current;
    for (var i = 0; i < goal.segments.length; i++) {
      if (elapsed < goal.segments[i].seconds) {
        current = i;
        break;
      }
      elapsed -= goal.segments[i].seconds;
    }
    if (current == _currentSegmentNo) return;
    final occurredAt = event.measuredAtEpochMs ?? _now().millisecondsSinceEpoch;
    if (_currentSegmentNo != null) {
      _recordPhoneEvent(
        'SEGMENT_END',
        segmentNo: _currentSegmentNo,
        occurredAt: occurredAt,
      );
    }
    if (current != null) {
      _recordPhoneEvent(
        'SEGMENT_START',
        segmentNo: current,
        occurredAt: occurredAt,
      );
    }
    _currentSegmentNo = current;
  }

  void _recordPhoneEvent(
    String type, {
    int? segmentNo,
    int? occurredAt,
    bool uniqueByType = false,
  }) {
    if (uniqueByType &&
        _phoneEvents.any((event) => event['event_type'] == type)) {
      return;
    }
    _phoneEvents.add({
      'occurred_at_ms': occurredAt ?? _now().millisecondsSinceEpoch,
      'event_type': type,
      'segment_no': segmentNo,
    });
  }

  static int? _openSegment(List<Map<String, dynamic>> events) {
    int? current;
    for (final event in events) {
      final segment = (event['segment_no'] as num?)?.toInt();
      if (event['event_type'] == 'SEGMENT_START') current = segment;
      if (event['event_type'] == 'SEGMENT_END' && current == segment) {
        current = null;
      }
    }
    return current;
  }

  @override
  void dispose() {
    _disposed = true;
    _historyGeneration++;
    _subscription.cancel();
    _clock?.cancel();
    _deadline?.cancel();
    _poll?.cancel();
    _commentPoll?.cancel();
    super.dispose();
  }
}
