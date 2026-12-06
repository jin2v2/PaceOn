/// Korean UI copy. Protocol values, storage keys and domain codes stay in their
/// own contracts; user-visible text belongs here (ready for an ARB migration).
abstract final class AppStrings {
  static const freePace = '자유 페이스';
  static const ranking = '랭킹';
  static const my = '마이';
  static const myPage = '마이페이지';
  static const weeklyRanking = '이번 주 랭킹';
  static const rankingDescription = '같은 티어의 러너들과 이번 주 기록을 비교해요.';
  static const distanceRanking = '누적 거리';
  static const paceRanking = '최고 1km 페이스';
  static const rankingPending = '랭킹을 준비하고 있어요';
  static const rankingPendingHint = '이번 주 티어와 순위는 준비되는 대로 보여드릴게요.';
  static const distanceRankingHint = '이번 주 누적 러닝 거리로 순위를 확인해요.';
  static const paceRankingHint = '유효한 처방 러닝에서 완주한 1km 구간의 최고 페이스를 비교해요.';
  static const selectRankingTier = '티어 선택';
  static const rankingLoading = '이번 주 순위를 확인하고 있어요';
  static const myRanking = '내 순위';
  static const nearMyRanking = '내 주변 순위';
  static const noMyRanking = '아직 내 순위가 없어요';
  static const noMyRankingHint = '이번 주 러닝을 완료하면 순위가 집계돼요.';
  static const otherTierHint = '내 순위는 내 티어에서 확인할 수 있어요.';
  static const emptyRankingHint = '해당 티어의 첫 번째 기록을 남겨보세요.';
  static const me = '나';
  static const noPaceRecord = '기록 없음';
  static String rankingTier(int tier) => '티어 $tier';
  static const topRanking = 'TOP 100';
  static const rankingTierAssignmentHint = '첫 주는 T1이며, 티어는 매주 최대 한 단계만 내려가요.';
  static String rankingTierCriteria(int tier) {
    final distanceRange = switch (tier) {
      1 => '10km 미만',
      2 => '10km 이상 20km 미만',
      3 => '20km 이상 30km 미만',
      4 => '30km 이상 40km 미만',
      5 => '40km 이상',
      _ => throw ArgumentError.value(tier, 'tier'),
    };
    return '티어 $tier 기본 기준: 지난주 일반 러닝 누적 거리 $distanceRange';
  }

  static String viewingOtherTier(int selectedTier, int myTier) =>
      '티어 $selectedTier 랭킹 · 내 티어 $myTier';
  static String rankingTierSemantics(int tier, {required bool isMine}) =>
      '티어 $tier${isMine ? ', 내 티어' : ''}';
  static String rankingEntrySemantics(
    int rank,
    String nickname,
    String value, {
    required bool isMe,
  }) => '$rank위, $nickname, $value${isMe ? ', 내 순위' : ''}';
  static const myRunning = '나의 러닝';
  static const myPageDescription = '달린 기록과 설정을 한곳에서 확인해요.';
  static const myProfile = '내 프로필';
  static const profilePending = '프로필 조회와 수정 기능을 준비하고 있어요.';
  static const prescriptionCreateFailed =
      '러닝 처방을 만들지 못했어요. 네트워크 연결을 확인한 뒤 다시 시도해 주세요.';
  static const prescriptionTestsNotReady =
      '테스트 결과가 서버에서 아직 준비되지 않았어요. 테스트 화면에서 분석 상태를 확인해 주세요.';
  static const myBadges = '나의 뱃지';
  static const badgesPending = '획득한 뱃지와 도전 중인 뱃지를 볼 수 있도록 준비하고 있어요.';
  static const myRunHistory = '러닝 기록';
  static const myRunHistoryHint = '저장한 러닝의 기록과 분석 결과를 확인해요.';
  static const sensorSettings = '센서 데이터 동의';
  static const sensorSettingsHint = '러닝 기록 수집·분석 동의를 관리해요.';
  static const audioIntervalTitle = '거리 리마인드';
  static const audioIntervalHint =
      '누적 거리와 직전 구간의 페이스를 폰이나 연결된 이어폰으로 알려드려요. 끄더라도 시작·수동 정지·재개·종료 안내는 유지해요. 다음 러닝에도 이 설정을 사용해요.';
  static const audioOff = '끄기';
  static const audioPreview = '음성 미리 듣기';
  static const audioPreviewFailed = '음성을 재생하지 못했어요. 미디어 음량과 오디오 연결을 확인해 주세요.';
  static const audioSettingsFailed = '음성 안내 간격을 저장하지 못했어요. 다시 선택해 주세요.';
  static const metronomeTitle = '메트로놈';
  static const metronomeEnable = '메트로놈 켜기';
  static const metronomeDisable = '메트로놈 끄기';
  static const metronomeHint = '한 박자에 한 걸음씩 맞춰 달려요. 러닝 중에도 켜고 끌 수 있어요.';
  static const metronomeSaveFailed = '메트로놈 설정을 저장하지 못했어요. 다시 시도해 주세요.';
  static String metronomeBpm(int bpm) => '$bpm BPM';
  static String audioInterval(int meters) => meters == 0
      ? audioOff
      : meters < 1000
      ? '${meters}m마다'
      : '${meters ~/ 1000}km마다';
  static const runRoute = '달린 경로';
  static const mapExpand = '지도 크게 보기';
  static const mapFitRoute = '전체 경로 보기';
  static const mapStart = '출발';
  static const mapEnd = '도착';
  static const mapPartial = '받은 좌표만 표시했어요. 끊긴 구간은 연결하지 않아요.';
  static const mapSource = '워치 GPS 정확도 필터 적용 · 지도는 Google Maps';
  static const mapUnavailable = '지도를 사용할 수 없어 경로 그림을 표시해요.';
  static const mapConnectionHint = '지도가 보이지 않으면 네트워크 연결을 확인해 주세요.';
  static const savedRunningRecords = '저장한 러닝 · 경로 · 사진';
  static const todayRunBadge = 'TODAY’S RUN';
  static const pausedBadge = 'PAUSED';
  static const syncingBadge = 'SYNCING';
  static const liveBadge = 'LIVE';
  static const photoBrand = 'PACEON';
  static const historyLoadFailed = '저장된 러닝을 불러오지 못했어요. 잠시 후 다시 확인해 주세요.';
  static const photoWithoutAnalysis = '분석 서버 연결 전에도 사진과 기록을 남길 수 있어요.';
  static const cancelPreparationQuestion = '시작 준비를 취소할까요?';
  static const cancelPreparationDescription = '워치에서 취소를 확인한 뒤 러닝 준비 화면으로 돌아가요.';
  static const weeklyLocalSource = '이 기기에 저장된 종료 기록 기준';
  static const home = '홈';
  static const pet = '펫';
  static const records = '기록';
  static String minutes(int value) => '$value분';
  static String remainingTests(int value) => '$value번의 테스트가 남았어요';
  static String durationInvitation(int value) => '$value분\n함께 달려볼까요?';
  static String selectedZone(String label) => '$label · 선택 강도';
  static String goalSummary(int minutes, String label) => '$minutes분 · $label';
  static String prescriptionSummary(int minutes, String label) =>
      '$minutes분 동안 ‘$label’ 달리는 목표예요.';
  static String overdueDays(int days) => '테스트 예정일이 $days일 지났어요';
  static String nextTestDays(int days) => '다음 테스트까지 $days일';
  static String testDescription(int remaining, String code, String label) =>
      '첫 페이스 테스트 $remaining회 남음. 지금 할 테스트 $code, $label';
  static String progress(int minutes, String duration) =>
      '$minutes분 목표 · $duration 진행';
  static String segmentLabel(String value) => switch (value) {
    'WU' => '준비 운동',
    'E' => '편안한 달리기',
    'M' => '마라톤 페이스',
    'T' => '템포 러닝',
    'I' => '인터벌',
    'JOG' || 'jog' => '회복 조깅',
    'CD' => '마무리 운동',
    _ => value,
  };
  static String segmentTarget(String label, String pace) =>
      '${segmentLabel(label)} · 목표 $pace /km';
  static String averages(String pace, String speed) =>
      '평균 페이스 $pace /km  ·  평균 속도 $speed km/h';
  static String rpeSaved(int score) => '체감 강도 $score/10으로 저장했어요.';
  static String saveRpe(int score) => '$score / 10으로 저장';
  static String todayCondition(String description) => '오늘 상태 · $description';
  static String runnerSchedule(String schedule) => '$schedule · 존별 페이스와 심박 확인';
  static String unavailableAverage(String metric) =>
      '이 러닝에는 평균 $metric 기록이 없어요. 거리·시간 스티커를 사용해 보세요.';
  static String watchError(String detail) => '워치에서 측정을 확인해 주세요. $detail';
  static String screenNotReady(String title) => '$title 화면을 준비 중이에요.';
  static String calendarDay(
    int month,
    int day,
    String weekday,
    bool today,
    String status,
  ) => '$month월 $day일 $weekday요일, ${today ? '오늘, ' : ''}$status';
  static const intensityLabels = {
    'Z1': '아주 가볍게',
    'Z2': '편하게 오래',
    'Z3': '적당히 힘들게',
    'Z4': '숨차게',
    'Z5': '짧고 강하게',
  };
  static const intensityGuides = {
    'Z1': (
      feeling: '노래를 불러도 될 정도예요',
      when: '어제 무리했거나 몸이 무거운 날',
      session: '처음부터 끝까지 한 가지 속도',
    ),
    'Z2': (
      feeling: '계속 대화하면서 뛸 수 있어요',
      when: '특별한 목표 없이 꾸준히 쌓는 날',
      session: '처음부터 끝까지 한 가지 속도',
    ),
    'Z3': (
      feeling: '짧은 문장 정도는 말할 수 있어요',
      when: '편한 러닝이 익숙해졌을 때',
      session: '가볍게 몸 풀고, 가운데를 꾸준한 속도로, 마무리 조깅',
    ),
    'Z4': (
      feeling: '몇 마디만 겨우 나와요',
      when: '기록을 끌어올리고 싶을 때',
      session: '충분히 몸 풀고, 숨찬 구간을 이어서 또는 나눠서, 마무리 조깅',
    ),
    'Z5': (
      feeling: '말하기 어려워요',
      when: '짧게 몰아붙이고 싶을 때',
      session: '길게 몸 풀고, 짧고 강한 구간을 여러 번, 사이사이 회복 조깅',
    ),
  };
  static String intensityLabel(String zone) =>
      intensityLabels[zone] ?? '선택한 강도';
  static const consentTitle = '심박·운동 기록 민감정보 수집·이용 동의';
  static const consentBody =
      '팀 isixs는 PaceOn의 러닝 기록·분석과 맞춤 안내를 위해 건강 관련 민감정보를 수집·이용합니다. 프로필 정보 동의 및 기기의 위치 권한과 구분하여 동의를 받습니다.\n\n수집 항목: 워치에서 측정한 심박수, 운동 시간, 거리, 속도, 페이스, 케이던스·걸음 수, 측정 시각. 위치 권한을 허용한 경우에는 경로 기록을 위한 위치 좌표와 GPS 정확도를 함께 처리합니다.\n\n이용 목적: 러닝 기록 저장·표시, 운동 강도 분석과 맞춤 러닝 안내. 기록은 휴대전화와 워치에 보관하며, 인증된 서버 연결 시 기록·분석 API로 전송될 수 있습니다. 러닝 중 앱이 화면에 보이지 않아도 워치는 측정을 계속합니다.\n\n보유 기간: 회원 탈퇴 또는 기록 삭제 요청에 따른 처리 완료 시까지. 기기에 남은 기록은 기록 삭제 또는 앱 데이터 삭제 시까지 보관합니다.\n\n동의를 거부할 수 있으며, 거부해도 프로필 설정과 일반 화면 이용은 가능합니다. 다만 심박·운동 센서를 이용한 러닝 기록·분석은 시작할 수 없습니다. 위치 권한을 거절하면 경로 없이 러닝을 기록할 수 있습니다.\n\n동의는 다음 러닝에도 적용되며 설정 > 권한 상태에서 철회할 수 있습니다. 인증된 계정의 심박 동의는 서버에, 가입 설정 중의 동의는 이 기기의 계정별 저장소에 보관합니다. 수집 목적이나 항목이 바뀌면 다시 안내합니다.';
  static const consentAccept = '동의하고 계속';
  static const consentAccepted = '센서 기록 수집·분석에 동의했어요';
  static const consentManage = '동의 관리';
  static const consentRequired = '처음 시작할 때 센서 기록 안내를 확인해 주세요.';
  static const consentRevoke = '이후 수집·전송 동의 해제';
  static const consentRevokeNote =
      '이미 보관한 기록은 삭제하지 않아요. 이후 러닝 시작과 대기 데이터의 추가 전송을 중단해요.';
  static const consentSaveFailed = '동의 상태를 저장하지 못했어요. 잠시 후 다시 시도해 주세요.';
  static const consentServerUnavailable =
      '서버의 센서 동의 저장 기능을 사용할 수 없어요. 서버 배포 상태를 확인해 주세요.';
  static const cancel = '취소';
  static const close = '닫기';
  static const save = '저장';
  static const saving = '저장 중…';
  static const settings = '설정';
  static const preparingWatch = '워치를 준비하고 있어요';
  static const preparingWatchDetail = '워치의 권한과 센서 준비를 확인한 뒤\n함께 카운트다운을 시작해요.';
  static const synchronizingStart = '워치와 시작 시각을 맞추고 있어요';
  static const countdownReady = '준비됐어요. 함께 출발해요!';
  static const go = '출발!';
  static const cancelPreparation = '시작 취소';
  static const cancellingPreparation = '워치에 취소를 요청하고 있어요';
  static const preparationTimeout =
      '워치 준비 응답이 늦어요. 워치에서 PaceOn과 권한 안내를 확인하거나 시작을 취소해 주세요.';
  static const startClockMismatch =
      '워치와 시작 시각을 맞추지 못했어요. 두 기기의 자동 날짜·시간 설정을 확인하고 다시 준비해 주세요.';
  static const incompleteStart = '측정 시작 응답을 기다리고 있어요. 워치를 확인해 주세요.';
  static const stickerReset = '크기·각도 초기화';
  static const stickerHandle = '모서리를 끌어 크기·회전 조절';
  static const enlargeSticker = '스티커 확대';
  static const shrinkSticker = '스티커 축소';
  static const rotateStickerLeft = '왼쪽으로 15도 회전';
  static const rotateStickerRight = '오른쪽으로 15도 회전';
  static const stickerGestureHint = '한 손가락으로 이동 · 두 손가락이나 모서리로 크기·회전 조절';
  static const stickerControlsHint = '스티커를 선택하면 크기·회전 조절 버튼이 나타나요.';
  static const localRunGoal = '내가 선택한 러닝 목표';
  static const localRecords = '기기에 저장된 기록 기준';
  static const runningPreparation = '러닝 준비하기';

  // Home, running, reports and photo editor copy.
  static const routeLoading = '워치의 경로 기록을 확인하고 있어요.';
  static const routeReceiving = '워치 기록이 아직 모두 도착하지 않았어요. 연결 후 기록을 다시 확인해 주세요.';
  static const routePartial = '일부 경로가 먼저 도착했어요. 받은 구간만 스티커로 사용할 수 있어요.';
  static const routeReady = '경로 스티커를 추가할 수 있어요.';
  static const routeMissing =
      '이 기록에는 경로를 그릴 좌표가 부족해요. 다음 러닝 전 워치의 정확한 위치 권한과 GPS를 확인해 주세요.';
  static const routeGpsUnavailable =
      '워치 위치 권한은 허용됐지만 GPS 좌표가 충분히 잡히지 않았어요. 실외에서 GPS가 잡힌 뒤 다시 달려 주세요.';
  static const routeLowAccuracy =
      'GPS 좌표는 있었지만 정확도가 낮거나 튀는 값을 제외하니 경로가 부족해요. 실외에서 GPS가 안정된 뒤 달려 주세요.';
  static const routePermissionMissing =
      '러닝 중 워치의 정확한 위치 권한이 허용되지 않았어요. 워치 설정에서 확인해 주세요.';
  static const routeLocationDisabled =
      '러닝 중 워치의 위치 기능이 꺼져 있었어요. 다음 러닝 전에 워치의 위치를 켜 주세요.';
  static const routeUnsupported = '이 워치에서는 러닝 경로 좌표 수집을 지원하지 않아요.';
  static const routeLegacy =
      '이 기록에는 경로 원본이 포함되지 않았어요. 워치 앱을 업데이트한 뒤 새 러닝에서 확인해 주세요.';
  static const routeFailed = '경로 기록을 읽지 못했어요. 기록 다시 확인을 눌러 주세요.';
  static const freeRunTitle = '자유 러닝';
  static const goalRunTitle = '목표 러닝';
  static const chooseRun = '어떻게 달릴까요?';
  static const startRun = '러닝 시작하기';
  static const freeRunDescription = '목표 없이 내 페이스로 달려요. 러닝 종료하기를 누르면 끝나요.';
  static const goalRunDescription = '시간과 강도를 정해 달려요. 운동 시간이 다 되면 자동으로 끝나요.';
  static const timedRunDescription = '일시정지를 제외한 운동 시간이 다 되면 자동으로 종료돼요.';
  static const prescribedRunTitle = '오늘의 목표 러닝';
  static const recovery = '회복';
  static const easy = '편함';
  static const moderate = '보통';
  static const hard = '힘듦';
  static const veryHard = '매우 힘듦';
  static const selectedIntensity = '선택한 강도';
  static const goalSetup = '러닝 목표 설정';
  static const prescriptionDetails = '처방 상세';
  static const prescriptionReady = '오늘의 처방이 준비됐어요';
  static const prescriptionReadyDescription =
      '준비 운동부터 마무리까지, 내 페이스에 맞춘 구간을 확인해 보세요.';
  static const prescriptionRequested = '요청 강도';
  static const prescriptionApplied = '적용 강도';
  static const prescriptionPlan = '구간별 러닝 계획';
  static const prescriptionAdjustment = '이렇게 조정했어요';
  static const prescriptionLoadFailed = '처방 상세를 불러오지 못했어요. 잠시 후 다시 시도해 주세요.';
  static const prescriptionRetry = '다시 불러오기';
  static const prepareRun = '러닝 준비하기';
  static const targetHeartRate = '목표 심박';
  static const runPreparation = '러닝 준비';
  static const testPreparation = '테스트 준비';
  static const runnerState = '러너 상태';
  static const watchConnection = '워치 연결';
  static const easyTestTitle = '편하게 20분';
  static const easyTestGuide =
      '20분 동안 편안한 속도로 달려요. 걷거나 끝까지 달리기 어려웠다면 기록을 바탕으로 다음 단계를 안내해요.';
  static const effort6Title = '최대 노력 6분';
  static const effort6Guide =
      '6분 동안 유지할 수 있는 최대 노력으로 달리는 테스트예요. 편하게 달리는 R1과는 다른 테스트예요.';
  static const effort12Title = '최대 노력 12분';
  static const effort12Guide =
      '12분 동안 유지할 수 있는 최대 노력으로 달려요. 기록을 바탕으로 나에게 맞는 페이스와 강도를 준비해요.';
  static const retest12Title = '운동 능력 갱신 12분';
  static const retest12Guide =
      '현재 운동 능력을 다시 확인하는 월간 테스트예요. 나중에 해도 목표 러닝은 계속 이용할 수 있어요.';
  static const prescriptionSegmentsHint =
      '준비 운동부터 마무리까지 구간별 페이스는 처방 상세에서 확인해요.';
  static const distanceCapped = '최근 30일 최장 거리를 기준으로 이번 러닝의 거리를 제한했어요.';
  static const intensityAdjusted = '선택한 시간에 맞게 운동 강도를 ‘편하게 오래’로 조정했어요.';
  static const timeUnfilled = '거리 제한으로 선택한 시간보다 짧게 구성되었어요.';
  static const weeklyIncreaseWarning = '이번 주 거리가 지난주보다 20% 넘게 늘었어요.';
  static const testOverdue = '러닝 테스트 기한이 지났어요';
  static const testDue = '러닝 테스트로 내 페이스를 확인해요';
  static const recentHardRun = '최근 48시간 안에 강도 높은 러닝을 했어요';
  static const weeklyDistanceIncreased = '이번 주 러닝 거리가 늘었어요';
  static const detrainingApplied = '쉬었던 기간을 반영한 러닝 상태예요';
  static const beginnerEncouragement = '내 페이스를 천천히 알아가요';
  static const steadyEncouragement = '내 페이스로 꾸준히 이어가요';
  static const testSchedulePending = '테스트 일정 확인 중';
  static const testToday = '오늘은 테스트 예정일이에요';
  static const rpeQuestion = '전체적으로 얼마나 힘들었나요?';
  static const rpeDescription = '통증이 아닌, 이번 러닝 전체의 힘든 정도예요.';
  static const rpeScale = '0 전혀 힘들지 않음  ·  10 최대한 힘듦';
  static const rpeChoose = '체감 강도를 선택해 주세요';
  static const rpeSkip = '응답 없이 계속하기';
  static const paceToggle = '현재 페이스와 평균 페이스 전환';
  static const averagePaceToggle = '평균 페이스 /km ↔';
  static const currentPaceToggle = '현재 페이스 /km ↔';
  static const watchCheckAgain = '워치 연결을 다시 확인해 주세요.';
  static const watchRestoring = '워치 상태를 다시 확인하고 있어요.';
  static const runRestoreFailed = '저장된 러닝 상태를 불러오지 못했어요.';
  static const watchOpenAndConnect = '워치에서 PaceOn을 열고 연결해 주세요.';
  static const watchCommandFailed = '워치에 요청을 전달하지 못했어요. 연결 후 다시 시도해 주세요.';
  static const watchResponseDelayed =
      '워치 응답이 늦어지고 있어요. 워치를 확인하거나 종료 요청을 다시 보내 주세요.';
  static const finalRecordFailed = '종료 기록을 다시 확인해 주세요. 원본은 기기에 보관돼요.';
  static const runSaveFailed = '기기에 상태를 저장하지 못했어요. 저장 공간을 확인한 뒤 다시 시도해 주세요.';
  static const prescriptionUnavailable =
      '목표 러닝은 맞춤 처방이 준비된 뒤 시작할 수 있어요. 잠시 후 다시 시도해 주세요.';
  static const runUploadFailed = '전송 또는 분석 상태를 확인하지 못했어요. 기록은 기기에 보관돼요.';
  static const runCompletionFailed = '기록 정리를 마치지 못했어요. 잠시 후 다시 시도해 주세요.';
  static const cameraOpenFailed = '카메라를 열거나 촬영한 사진을 읽지 못했어요. 다시 시도해 주세요.';
  static const photoOpenFailed = '사진을 열지 못했어요. 다시 시도해 주세요.';
  static const photoAndroidOnly = '촬영·사진 저장은 Android 기기에서 사용할 수 있어요.';
  static const route = '경로';
  static const distance = '거리';
  static const time = '시간';
  static const pace = '페이스';
  static const speed = '속도';
  static const summarySticker = '전체 기록';
  static const stickerWaitingForRecord =
      '워치 종료 기록을 기다리고 있어요. 기록이 도착하면 스티커를 추가할 수 있어요.';
  static const stickerLimit = '스티커는 최대 8개까지 추가할 수 있어요.';
  static const imageExportFailed = '이미지 생성 실패';
  static const photoSaveFailed = '사진을 저장하지 못했어요. 저장 공간을 확인하고 다시 시도해 주세요.';
  static const photoMetadataFailed =
      '사진은 앨범에 저장했지만 완료 상태를 저장하지 못했어요. 다시 시도해 주세요.';
  static const photoSavedToAlbum = 'PaceOn 앨범에 사진을 저장했어요.';
  static const leaveEditorTitle = '편집을 나갈까요?';
  static const leaveEditorDescription =
      '저장하지 않은 편집 내용은 사라져요. 원본 사진과 러닝 기록은 그대로 남아요.';
  static const keepEditing = '계속 꾸미기';
  static const leave = '나가기';
  static const backToEditor = '편집으로 돌아가기';
  static const photoPreviewTitle = '저장될 사진';
  static const photoEditorTitle = '오늘의 러닝 꾸미기';
  static const processing = '처리 중…';
  static const retryPhotoCompletion = '완료 다시 시도';
  static const savePhoto = '사진 저장';
  static const preview = '미리보기';
  static const photoBeforeRecord = '워치 종료 기록을 기다리고 있어요. 사진은 먼저 저장할 수 있어요.';
  static const recordStickers = '기록 스티커';
  static const watchRecordSource = '워치 기록 기준';
  static const deleteSticker = '선택한 스티커 삭제';
  static const retakePhoto = '다시 촬영';
  static const refreshRecord = '기록 다시 확인';
  static const photoSaved = '사진을 저장했어요.';
  static const photoOriginalPreserved = '원본 사진은 바뀌지 않아요. 완성본만 기기에 저장해요.';
  static const photoUnreadable = '사진을 읽지 못했어요. 다시 촬영해 주세요.';
  static const photoCapturePrompt = '오늘 달린 순간을 담아보세요';
  static const liveRunning = '함께 달리는 중';
  static const runEnded = '러닝을 마쳤어요';
  static const running = '러닝';
  static const completionGoHome = '홈으로';
  static const completingRun = '기록 정리 중…';
  static const completeRun = '마무리하고 새 러닝 준비';
  static const runCompleted = '기록은 보관했어요. 새로운 러닝을 준비해 보세요.';
  static const checkingWatch = '워치 확인 중…';
  static const startWithWatch = '워치와 러닝 시작';
  static const consentAndPrepare = '동의하고 러닝 준비';
  static const changeGoal = '목표 변경';
  static const viewTestGuide = '테스트 안내 보기';
  static const monthlyRetestNotice = '월간 운동 능력 갱신 테스트예요';
  static const runAtOwnRhythm = '오늘은 내 리듬으로';
  static const preRunEncouragement = '서두르지 않아도 괜찮아요.\n오늘의 리듬을 찾아봐요.';
  static const preTestEncouragement = '워치와 시작을 맞추고,\n내 페이스를 알아봐요.';
  static const currentTestGuide = '이번 테스트 안내';
  static const todayRunGoal = '오늘의 러닝 목표';
  static const selectedRunPlan = '선택한 러닝 조건';
  static const targetDistanceKm = 'km · 목표 거리';
  static const freeRun = '자유';
  static const ownPace = '내 페이스로 달리기';
  static const targetPace = '목표 페이스 /km';
  static const localGoalExplanation = '선택한 시간 동안 내 페이스로 자유롭게 달려요.';
  static const watchConnected = '워치가 연결되어 있어요';
  static const watchConnectRequired = '워치 연결을 확인해 주세요';
  static const openWatchApp = '워치에서 PaceOn을 열어 주세요.';
  static const refreshWatchConnection = '워치 연결 다시 확인';
  static const openSavedRuns = '이전에 저장한 러닝 보기';
  static const photoWhileWaiting = '기다리는 동안 사진 먼저 꾸미기';
  static const runDistance = '달린 거리';
  static const runDuration = '러닝 시간';
  static const heartRateBpm = 'bpm · 심박수';
  static const cadenceSpm = 'spm · 케이던스';
  static const runProgressTitle = '내 시간에 맞춰, 한 걸음씩';
  static const metricsStale = '워치 데이터 수신이 늦어지고 있어요. 마지막 수신 기록을 표시하고 있어요.';
  static const segmentsCompleted = '목표 구간을 모두 진행했어요. 편하게 마무리해 주세요.';
  static const waitingForFinal = '종료 기록을 기다리고 있어요';
  static const waitingForWatch = '워치 응답을 기다리고 있어요';
  static const retryEnd = '종료 요청 다시 보내기';
  static const resumeRun = '이어서 달리기';
  static const end = '종료';
  static const pause = '일시정지';
  static const runCelebration = '오늘도 한 걸음 더!';
  static const analysisIndependent = '기록을 남기는 동안 분석은 따로 진행돼요.';
  static const watchRecord = '워치 기록';
  static const runDistanceKm = 'km · 달린 거리';
  static const anotherPhoto = '사진 한 장 더 남기기';
  static const captureRunPhoto = '사진으로 오늘의 러닝 남기기';
  static const archivedPhotoSaved = '사진을 PaceOn 앨범에 저장한 기록이에요.';
  static const photoDoneRpeNext = '사진 저장 완료 · 체감 강도 응답 후 새 러닝을 준비해요.';
  static const postRunStepsHint =
      '사진과 체감 강도를 저장하면 새 러닝 준비로 돌아가요.\n사진은 남기지 않고 마무리해도 괜찮아요.';
  static const rpeSkipped = '체감 강도 입력을 건너뛰었어요.';
  static const recordLocal = '기기에 기록을 보관했어요';
  static const analysisUnavailable = '분석 서버 연결 대기';
  static const uploadingRaw = '원본 기록을 전송하고 있어요';
  static const analysisProcessing = '오늘의 러닝을 분석하고 있어요';
  static const analysisReady = '러닝 분석이 도착했어요';
  static const analysisFailed = '다시 확인이 필요해요';
  static const analysisUnavailableHint =
      '기록은 기기에 보관되어 있어요. 서버 연결 후 분석 결과를 확인할 수 있어요.';
  static const analysisReadyHint = '서버에서 분석한 결과를 확인해 보세요.';
  static const recordPreservedHint = '기록은 기기에 보관돼요. 이 화면을 나가도 다시 확인할 수 있어요.';
  static const openAnalysis = '분석 결과 확인 →';
  static const checkAgain = '다시 확인';
  static const openRunHistory = '저장된 러닝 기록 보기';
  static const finishRunQuestion = '러닝을 마칠까요?';
  static const finishRunDescription =
      '워치의 종료 기록을 보관해요. 사진 꾸미기는 서버 분석을 기다리지 않아도 돼요.';
  static const finishRun = '러닝 종료';
  static const runInProgress = '러닝이 진행 중이에요';
  static const leaveRunDescription =
      '러닝을 마치려면 일시정지 후 종료해 주세요. 앱을 배경으로 보내도 워치는 측정을 이어가요.';
  static const confirm = '확인';
  static const monday = '월';
  static const tuesday = '화';
  static const wednesday = '수';
  static const thursday = '목';
  static const friday = '금';
  static const saturday = '토';
  static const sunday = '일';
  static const weeklyRunning = '이번 주 러닝';
  static const checkingRecords = '기록 확인 중';
  static const dayHasRun = '러닝 기록 있음';
  static const futureDay = '다가오는 날';
  static const dayWithoutRun = '러닝 기록 없음';
  static const initialPaceTest = '첫 페이스 테스트';
  static const todayRunning = '오늘의 러닝';
  static const homeGoalUnset = '오늘의 러닝을\n설정해 주세요';
  static const homeGoalPrompt = '자유롭게 달리거나 시간과 강도를 정해 보세요';
  static const testsRemainingUnit = '회 남았어요';
  static const nextTest = '지금 할 테스트';
  static const averageTargetPace = '평균 목표 페이스';
  static const calculationPending = '산출 대기';
  static const watchConnectedBadge = '워치 연결됨';
  static const watchDisconnectedBadge = '워치 미연결';
  static const watchUnknownBadge = '워치 확인 중';
  static const homeLoadFailed = '홈 정보를 불러오지 못했어요';
  static const homeLoading = '오늘의 러닝을 준비하고 있어요';
  static const reload = '다시 불러오기';
  static const homeLocalCoaching =
      '내 시간과 리듬에 맞춰 달려봐.\n러닝 준비에서 워치 연결을 확인할 수 있어.';
  static const homeTestCoaching =
      '이 기록으로 너에게 맞는 페이스와 강도를 찾아갈게.\n준비되면 바로 시작해 줘.';
  static const homeUnsetCoaching = '선택한 조건에 맞춰 오늘의 러닝을\n한 번에 구성해 줄게.';
  static const homePrescribedCoaching = '세부 구간과 강도는 목표 안내에서\n미리 확인할 수 있어.';
  static const goalExplanationTitle = '이렇게 구성했어요';
  static const homeStale = '새 정보를 불러오지 못했어요. 이전 정보를 표시하고 있어요.';
  static const homeAnalysisProcessing =
      '최근 러닝을 분석하고 있어요. 아래 목표와 주간 기록은 새 결과 반영 전 정보예요.';
  static const homeAnalysisFailed = '최근 러닝 분석에 실패했어요. 이전 확정 정보를 표시하고 있어요.';
  static const homeTestAnalysisStalled =
      '러닝 보고서는 완료됐지만 테스트 결과가 하루 넘게 확인되지 않았어요. 같은 테스트를 다시 진행할 수 있어요.';
  static const showTestGuide = '테스트 안내 보기';
  static const hideGoalGuide = '목표 안내 접기';
  static const showGoalGuide = '목표 안내 보기';
  static const startTest = '테스트 러닝 시작';
  static const testAnalysisPending = '테스트 결과 확인';
  static const homeWatchDisconnected =
      '워치가 연결되어 있지 않아요. 러닝 준비 화면에서 연결 상태를 확인해요.';
  static const apiUnavailable = '분석 서버가 아직 연결되지 않았어요. 기록은 이 기기에 보관돼요.';
  static const waitingForRaw = '종료 원본 수신 대기';
  static const incompleteRaw = '원본 누락 또는 이전 워치 버전';
  static const runReport = '러닝 결과';
  static const reportComparison = '계획과 기록을 비교했어요';
  static const analysisDistance = 'km · 분석 거리';
  static const averagePace = '평균 페이스 /km';
  static const distanceSplits = '1km 구간 기록';
  static const timeSplits = '활동 시간 구간 기록';
  static const createRecordImage = '기록 이미지 만들기';
  static const savedRuns = '저장된 러닝';
  static const historyDescription = '기기에 보관된 러닝 기록과 분석 결과를 확인해요.';
  static const historyEmpty = '아직 완료한 러닝이 없어요.';
  static const savedLocally = '기기에 저장됨';
  static const goalDurationQuestion = '오늘 얼마나 달릴까요?';
  static const goalDuration = '러닝 시간';
  static const goalTimeRange = '10분부터 90분까지, 5분씩 선택해요';
  static const goalStyleQuestion = '오늘 어떻게 달릴까요?';
  static const goalStyleHint = '오늘 몸 상태에 맞는 러닝을 골라주세요.';
  static const goalWhen = '이럴 때 골라요';
  static const goalStructureGuide = '강도별 구성 안내';
  static const goalIntensity = '원하는 강도';
  static const goalLocalHint = '선택한 시간과 강도로 맞춤 러닝 처방을 준비해요.';
  static const confirmGoal = '이 조건으로 준비하기';
  static const initialTestCompleteTitle = '세 번의 테스트를\n모두 마쳤어요';
  static const initialTestCompleteBody = '이제 내 운동 능력을 바탕으로 목표 러닝 처방을 받을 수 있어요.';
  static const prepareFirstGoal = '첫 목표 러닝 준비하기';
  static const goHome = '홈으로';
}
