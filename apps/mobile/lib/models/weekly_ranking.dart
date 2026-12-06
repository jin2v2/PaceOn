/// 같은 티어 안에서 겨루는 이번 주 랭킹.
///
/// 계약은 `GET /api/rankings/weekly/current` 다. 티어는 거리로만 배정되고
/// 그 안에서 거리·페이스 두 지표를 각각 줄 세운다. 별도의 페이스 티어는 없다
/// (`paceon-docs/PaceOn_기획서_v1.7.1/contracts/ranking-contract.md`).
library;

enum RankingMetric {
  distance('DISTANCE'),
  pace('PACE');

  const RankingMetric(this.wire);
  final String wire;
}

/// 랭킹 한 줄.
///
/// 거리 0이면 거리 랭킹에 행이 없고, 완주한 1km 구간이 없으면 페이스가 없다.
/// 가짜 0초 페이스를 만들지 않기 위해 [best1kmPaceSeconds] 는 없을 수 있다.
class RankingEntry {
  const RankingEntry({
    required this.rank,
    required this.nickname,
    required this.tier,
    required this.distanceMeters,
    this.best1kmPaceSeconds,
    this.isMe = false,
  });

  final int rank;
  final String nickname;
  final int tier;
  final int distanceMeters;
  final int? best1kmPaceSeconds;
  final bool isMe;

  factory RankingEntry.fromApi(Map<String, dynamic> value) {
    final rank = value['rank'];
    final nickname = value['nickname'];
    final tier = value['tier'];
    final distance = value['distance_m'];
    final pace = value['best_1km_pace_s'];
    final isMe = value['is_me'];
    if (rank is! int ||
        rank < 1 ||
        nickname is! String ||
        nickname.isEmpty ||
        tier is! int ||
        distance is! int ||
        distance < 0 ||
        (pace != null && (pace is! int || pace <= 0)) ||
        isMe is! bool) {
      throw const FormatException('Invalid ranking entry');
    }
    return RankingEntry(
      rank: rank,
      nickname: nickname,
      tier: tier,
      distanceMeters: distance,
      best1kmPaceSeconds: pace as int?,
      isMe: isMe,
    );
  }
}

class WeeklyRanking {
  const WeeklyRanking({
    required this.metric,
    required this.selectedTier,
    required this.myTier,
    required this.top,
    required this.neighbors,
    this.me,
    this.weekStart,
    this.weekEnd,
  });

  final RankingMetric metric;
  final int selectedTier;
  final int myTier;

  /// 상위 100위.
  final List<RankingEntry> top;

  /// 내 앞뒤 두 명. 100위 밖이면 이쪽으로 내 위치를 보여준다.
  final List<RankingEntry> neighbors;

  /// 내 행. 이번 주 참가 기록이 없으면 없다.
  final RankingEntry? me;
  final DateTime? weekStart;
  final DateTime? weekEnd;

  /// 상위권에 내 행이 이미 있는지. 있으면 이웃 목록을 따로 그리지 않는다.
  bool get meInTop => top.any((entry) => entry.isMe);

  /// 이 지표로 겨룰 기록이 아무도 없는 주.
  bool get empty => top.isEmpty && neighbors.isEmpty && me == null;

  factory WeeklyRanking.fromApi(Map<String, dynamic> data) {
    final metric = switch (data['metric']) {
      'DISTANCE' => RankingMetric.distance,
      'PACE' => RankingMetric.pace,
      _ => throw const FormatException('Unknown ranking metric'),
    };
    final selectedTier = data['selected_tier'];
    final myTier = data['my_tier'];
    if (selectedTier is! int ||
        selectedTier < 1 ||
        selectedTier > 5 ||
        myTier is! int ||
        myTier < 1 ||
        myTier > 5) {
      throw const FormatException('Invalid ranking tier');
    }
    final me = data['me'];
    if (me != null && me is! Map) {
      throw const FormatException('Invalid ranking me');
    }
    return WeeklyRanking(
      metric: metric,
      selectedTier: selectedTier,
      myTier: myTier,
      top: _entries(data['top']),
      neighbors: _entries(data['neighbors']),
      me: me == null
          ? null
          : RankingEntry.fromApi(Map<String, dynamic>.from(me as Map)),
      weekStart: _time(data['week_start']),
      weekEnd: _time(data['week_end']),
    );
  }

  static List<RankingEntry> _entries(Object? value) {
    if (value == null) return const [];
    if (value is! List) {
      throw const FormatException('Invalid ranking list');
    }
    return List.unmodifiable(
      value.map((item) {
        if (item is! Map) {
          throw const FormatException('Invalid ranking entry');
        }
        return RankingEntry.fromApi(Map<String, dynamic>.from(item));
      }),
    );
  }

  static DateTime? _time(Object? value) =>
      value is String ? DateTime.tryParse(value)?.toLocal() : null;
}
