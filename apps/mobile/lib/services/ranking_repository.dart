import '../models/weekly_ranking.dart';
import 'paceon_api_client.dart';
import 'paceon_backend_api.dart';

/// 랭킹 조회 결과의 상태.
///
/// [notReady] 를 [failed] 와 따로 둔다. 서버가 아직 이번 주 티어를 배정하지
/// 않은 것은 정상이고 사용자가 할 일이 없지만, 조회 실패는 다시 시도할 수
/// 있어야 한다. 하나로 뭉치면 둘 다 "다시 시도"가 되거나 둘 다 체념이 된다.
enum RankingLoadState { ready, notReady, failed, unconfigured }

class RankingLoad {
  const RankingLoad(this.state, [this.ranking]);
  final RankingLoadState state;
  final WeeklyRanking? ranking;
}

class RankingRepository {
  const RankingRepository(this.api);
  final PaceOnBackendApi api;

  Future<RankingLoad> load({
    RankingMetric metric = RankingMetric.distance,
    int? tier,
  }) async {
    if (!api.configured) {
      return const RankingLoad(RankingLoadState.unconfigured);
    }
    try {
      final data = await api
          .weeklyRanking(metric: metric.wire, tier: tier)
          .timeout(const Duration(seconds: 8));
      return RankingLoad(RankingLoadState.ready, WeeklyRanking.fromApi(data));
    } on PaceOnApiException catch (error) {
      // 티어 배정 전에는 랭킹 원장에 내 행이 없다. 오류가 아니다.
      return RankingLoad(
        error.code == 'RANKING_NOT_READY'
            ? RankingLoadState.notReady
            : RankingLoadState.failed,
      );
    } catch (_) {
      return const RankingLoad(RankingLoadState.failed);
    }
  }
}
