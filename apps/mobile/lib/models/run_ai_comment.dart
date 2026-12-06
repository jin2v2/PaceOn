/// 러닝 리포트의 AI 해설과 다음 세션 제안.
///
/// 계약은 `paceon-docs/architecture/ai-comment-io-spec.md` §5-2-6 이다. 해설은
/// 러닝이 끝날 때 서버가 미리 만들어 두고 앱은 조회만 한다. 아직 만들어지지
/// 않은 러닝을 조회하는 것은 오류가 아니라 `PENDING` 이다.
library;

enum AiCommentStatus { pending, ready, failed }

/// 러닝 하나의 AI 해설.
///
/// 근거가 없는 섹션은 서버가 키를 빼거나 `null` 로 준다. 둘 다 같은 뜻이므로
/// 여기서 미리 걸러 [sections] 에는 실제로 그릴 것만 남긴다. 빈 카드에
/// "데이터가 없어요" 를 적지 않기 위해서다.
class RunAiComment {
  const RunAiComment({
    required this.runId,
    required this.status,
    this.headline,
    this.sections = const {},
  });

  /// 서버가 쓰는 섹션 키와 표시 순서. 응답에 없는 키는 그리지 않는다.
  static const sectionKeys = ['today', 'character', 'vs_usual', 'trend'];

  final String runId;
  final AiCommentStatus status;
  final String? headline;
  final Map<String, String> sections;

  bool get pending => status == AiCommentStatus.pending;
  bool get failed => status == AiCommentStatus.failed;

  /// 그릴 내용이 있는지. `READY` 인데 본문이 비어 있으면 카드를 숨긴다.
  bool get hasBody => headline != null || sections.isNotEmpty;

  factory RunAiComment.fromApi(
    Map<String, dynamic> data, {
    required String runId,
  }) {
    if (data['run_id'] != runId) {
      throw const FormatException('AI comment run id mismatch');
    }
    final status = _status(data['comment_status']);
    final body = data['comment_json'];
    if (body == null) {
      if (status == AiCommentStatus.ready) {
        throw const FormatException('A ready AI comment needs a body');
      }
      return RunAiComment(runId: runId, status: status);
    }
    if (body is! Map) {
      throw const FormatException('Invalid AI comment body');
    }
    return RunAiComment(
      runId: runId,
      status: status,
      headline: _text(body['headline']),
      sections: _sections(body['sections']),
    );
  }

  factory RunAiComment.fromJson(Map<String, dynamic> json) => RunAiComment(
    runId: json['runId'] as String? ?? '',
    status: _status(json['status']),
    headline: _text(json['headline']),
    sections: _sections(json['sections']),
  );

  Map<String, dynamic> toJson() => <String, dynamic>{
    'runId': runId,
    'status': status.name.toUpperCase(),
    'headline': headline,
    'sections': sections,
  };

  static AiCommentStatus _status(Object? value) => switch (value) {
    'PENDING' => AiCommentStatus.pending,
    'READY' => AiCommentStatus.ready,
    'FAILED' => AiCommentStatus.failed,
    _ => throw const FormatException('Unknown AI comment status'),
  };

  /// 비어 있는 문자열은 없는 것과 같게 다룬다. 공백만 있는 문단을 카드로
  /// 그리면 사용자에게는 고장으로 보인다.
  static String? _text(Object? value) {
    if (value == null) return null;
    if (value is! String) {
      throw const FormatException('Invalid AI comment text');
    }
    final trimmed = value.trim();
    return trimmed.isEmpty ? null : trimmed;
  }

  static Map<String, String> _sections(Object? value) {
    if (value == null) return const {};
    if (value is! Map) {
      throw const FormatException('Invalid AI comment sections');
    }
    final sections = <String, String>{};
    for (final key in sectionKeys) {
      if (!value.containsKey(key)) continue;
      if (_text(value[key]) case final text?) sections[key] = text;
    }
    return Map.unmodifiable(sections);
  }
}

/// 다음 세션 제안.
///
/// 존과 시간은 룰이 정하고 문장만 LLM 이 쓴다. 둘이 어긋나면 안 되므로 항상
/// 같이 다룬다. [reason] 은 룰이 이유를 주지 않은 날에는 없다.
class NextSessionSuggestion {
  const NextSessionSuggestion({
    required this.zoneLabel,
    required this.minutes,
    required this.action,
    this.reason,
    this.generatedAt,
  });

  /// 서버의 존 라벨은 러닝 모델 존 표(`state_json.zones[].label`)에서 온다.
  /// 앱의 강도 선택지와 문구가 달라 코드로 맞춘다.
  static const _zoneCodes = {
    '회복': 'Z1',
    '편함': 'Z2',
    '보통': 'Z3',
    '힘듦': 'Z4',
    '매우 힘듦': 'Z5',
  };

  final String zoneLabel;
  final int minutes;
  final String action;
  final String? reason;
  final DateTime? generatedAt;

  /// 목표 선반영에 쓸 존 코드. 모르는 라벨이면 선반영하지 않는다.
  String? get zoneCode => _zoneCodes[zoneLabel];

  /// 앱은 근거와 제안을 이어 붙여 한 문장으로 보여준다.
  String get message => reason == null ? action : '$reason $action';

  /// 제안이 없으면 `null` 이다. 오류가 아니라 기본값 설문으로 넘어가라는 뜻이다.
  static NextSessionSuggestion? fromApi(Map<String, dynamic> data) {
    final value = data['next_suggestion'];
    if (value == null) return null;
    if (value is! Map) {
      throw const FormatException('Invalid next suggestion');
    }
    final zoneLabel = value['zone_label'];
    final minutes = value['minutes'];
    final action = value['action'];
    final reason = value['reason'];
    final generatedAt = value['generated_at'];
    if (zoneLabel is! String ||
        zoneLabel.trim().isEmpty ||
        minutes is! int ||
        minutes <= 0 ||
        action is! String ||
        action.trim().isEmpty ||
        (reason != null && reason is! String) ||
        (generatedAt != null && generatedAt is! String)) {
      throw const FormatException('Invalid next suggestion');
    }
    final reasonText = reason is String && reason.trim().isNotEmpty
        ? reason.trim()
        : null;
    return NextSessionSuggestion(
      zoneLabel: zoneLabel.trim(),
      minutes: minutes,
      action: action.trim(),
      reason: reasonText,
      generatedAt: generatedAt is String
          ? DateTime.tryParse(generatedAt)
          : null,
    );
  }
}
