import '../models/analysis_report.dart';
import '../models/run_ai_comment.dart';
import '../models/running_session.dart';
import 'run_phone_event_state.dart';
import 'running_audio_settings.dart';

/// Typed boundary for the persisted run-session document.
///
/// Controllers work with domain values; JSON keys and defensive conversions
/// stay in this codec.
class RunningSessionDocument {
  const RunningSessionDocument({
    required this.goal,
    required this.goalConfigured,
    required this.goalDate,
    this.prescriptionRequestKey,
    this.prescriptionRequestZone,
    this.prescriptionRequestMinutes,
    required this.audioIntervalMeters,
    required this.sessionId,
    required this.serverId,
    required this.phase,
    required this.startedAt,
    required this.consented,
    required this.consentVersion,
    required this.rpe,
    required this.rpeAnswered,
    required this.photoSaved,
    required this.postRunCompleted,
    required this.ackedChunkIds,
    required this.endSent,
    required this.sentRpe,
    required this.report,
    this.phoneEvents = const [],
    this.phoneEventAcks = const <String>{},
    required this.newBadges,
    required this.newBadgesLoaded,
    this.aiComment,
    this.liveSplits = const [],
    this.rpeAwaitedRevision,
  });

  factory RunningSessionDocument.fromJson(Map<String, dynamic> json) {
    final sessionId = json['sessionId'] as String?;
    final storedAudioInterval = _integer(json['audioIntervalMeters']);
    final phoneEvents = normalizedPhoneEvents(json['phoneEvents']);
    return RunningSessionDocument(
      goal: RunningGoal.fromJson(_object(json['goal'])),
      goalConfigured: json['goalConfigured'] == true,
      goalDate: json['goalDate'] as String?,
      prescriptionRequestKey: json['prescriptionRequestKey'] is String
          ? json['prescriptionRequestKey'] as String
          : null,
      prescriptionRequestZone: json['prescriptionRequestZone'] is String
          ? json['prescriptionRequestZone'] as String
          : null,
      prescriptionRequestMinutes: _integer(json['prescriptionRequestMinutes']),
      audioIntervalMeters: sessionId == null
          ? null
          : RunningAudioSettings.intervals.contains(storedAudioInterval)
          ? storedAudioInterval
          : RunningAudioSettings.defaultIntervalMeters,
      sessionId: sessionId,
      serverId: json['serverId'] as String?,
      phase: RunPhase.values.byName(json['phase'] as String? ?? 'ready'),
      startedAt: _integer(json['startedAt']),
      consented: json['consent'] == true,
      consentVersion: _integer(json['consentVersion']),
      rpe: _integer(json['rpe']),
      rpeAnswered: json['rpeAnswered'] == true,
      photoSaved: json['photoSaved'] == true,
      postRunCompleted: json['postRunCompleted'] == true,
      ackedChunkIds: (json['acked'] as List? ?? const [])
          .whereType<String>()
          .toSet(),
      endSent: json['endSent'] == true,
      sentRpe: _integer(json['sentRpe']),
      report: json['analysisReport'] is Map
          ? AnalysisReport.fromJson(_object(json['analysisReport']))
          : null,
      phoneEvents: phoneEvents,
      phoneEventAcks: acknowledgedPhoneEventKeys({
        ...json,
        'phoneEvents': phoneEvents,
      }),
      newBadges: (json['newBadges'] as List? ?? const [])
          .whereType<Map>()
          .map((badge) => Map<String, dynamic>.from(badge))
          .toList(growable: false),
      newBadgesLoaded: json['newBadgesLoaded'] == true,
      aiComment: json['aiComment'] is Map
          ? RunAiComment.fromJson(_object(json['aiComment']))
          : null,
      liveSplits: (json['liveSplits'] as List? ?? const [])
          .whereType<Map>()
          .map((split) => Map<String, dynamic>.from(split))
          .toList(growable: false),
      rpeAwaitedRevision: _integer(json['rpeAwaitedRevision']),
    );
  }

  final RunningGoal goal;
  final bool goalConfigured;
  final String? goalDate;
  final String? prescriptionRequestKey;
  final String? prescriptionRequestZone;
  final int? prescriptionRequestMinutes;
  final int? audioIntervalMeters;
  final String? sessionId;
  final String? serverId;
  final RunPhase phase;
  final int? startedAt;
  final bool consented;
  final int? consentVersion;
  final int? rpe;
  final bool rpeAnswered;
  final bool photoSaved;
  final bool postRunCompleted;
  final Set<String> ackedChunkIds;
  final bool endSent;
  final int? sentRpe;
  final AnalysisReport? report;
  final List<Map<String, dynamic>> phoneEvents;
  final Set<String> phoneEventAcks;
  final List<Map<String, dynamic>> newBadges;
  final bool newBadgesLoaded;

  /// 확정된 해설만 보관한다. `PENDING` 은 아직 답이 아니라 다시 물어야 한다.
  final RunAiComment? aiComment;

  /// 기기에서 접은 분 단위 페이스·심박. 서버 리포트가 오기 전까지의 근거이고,
  /// 앱이 죽어도 러닝 요약 아래 그래프가 비지 않게 한다.
  final List<Map<String, dynamic>> liveSplits;

  /// 체감 강도 재처리를 기다리는 동안의 리포트 리비전 기준선.
  ///
  /// 이 값이 있으면 리포트가 READY 여도 설문값이 반영되기 전 리비전이다.
  /// 업로더가 갱신하고 컨트롤러가 되읽어 문서에 다시 실으므로, 화면 저장이
  /// 끼어들어도 사라지지 않는다.
  final int? rpeAwaitedRevision;

  Map<String, dynamic> toJson({required int viewedAt}) {
    final interval =
        audioIntervalMeters ?? RunningAudioSettings.defaultIntervalMeters;
    return <String, dynamic>{
      'goal': goal.toJson(),
      'goalConfigured': goalConfigured,
      'goalDate': goalDate,
      if (prescriptionRequestKey != null)
        'prescriptionRequestKey': prescriptionRequestKey,
      if (prescriptionRequestZone != null)
        'prescriptionRequestZone': prescriptionRequestZone,
      if (prescriptionRequestMinutes != null)
        'prescriptionRequestMinutes': prescriptionRequestMinutes,
      'audioIntervalMeters': interval,
      'settings_snapshot': {
        'ttsEnabled': interval != 0,
        'ttsIntervalKm': interval == 0 ? 1 : interval ~/ 1000,
      },
      'sessionId': sessionId,
      'serverId': serverId,
      'phase': phase.name,
      'startedAt': startedAt,
      'consent': consented,
      'consentVersion': consentVersion,
      'rpe': rpe,
      'rpeAnswered': rpeAnswered,
      'photoSaved': photoSaved,
      'postRunCompleted': postRunCompleted,
      'acked': ackedChunkIds.toList(),
      'endSent': endSent,
      'sentRpe': sentRpe,
      'phoneEvents': phoneEvents,
      'phoneEventAcks': phoneEventAcks.toList()..sort(),
      'phoneEventsSent': phoneEvents
          .where((event) => phoneEventAcks.contains(phoneEventKey(event)))
          .length,
      if (report != null) 'analysisReport': report!.toJson(),
      'newBadges': newBadges,
      'newBadgesLoaded': newBadgesLoaded,
      if (aiComment != null && !aiComment!.pending)
        'aiComment': aiComment!.toJson(),
      if (liveSplits.isNotEmpty) 'liveSplits': liveSplits,
      if (rpeAwaitedRevision != null) 'rpeAwaitedRevision': rpeAwaitedRevision,
      'viewedAt': viewedAt,
    };
  }

  static Map<String, dynamic> readyPointer({
    required RunningGoal goal,
    required bool goalConfigured,
    required String? goalDate,
    required int viewedAt,
  }) => <String, dynamic>{
    'goal': goal.toJson(),
    'goalConfigured': goalConfigured,
    'goalDate': goalDate,
    'sessionId': null,
    'serverId': null,
    'phase': RunPhase.ready.name,
    'startedAt': null,
    'consent': false,
    'rpe': null,
    'rpeAnswered': false,
    'photoSaved': false,
    'postRunCompleted': false,
    'acked': <String>[],
    'endSent': false,
    'sentRpe': null,
    'phoneEvents': <Map<String, dynamic>>[],
    'phoneEventAcks': <String>[],
    'phoneEventsSent': 0,
    'newBadges': <Map<String, dynamic>>[],
    'newBadgesLoaded': false,
    'viewedAt': viewedAt,
  };

  static Map<String, dynamic> _object(Object? value) =>
      value is Map ? Map<String, dynamic>.from(value) : <String, dynamic>{};

  static int? _integer(Object? value) => value is num ? value.toInt() : null;
}
