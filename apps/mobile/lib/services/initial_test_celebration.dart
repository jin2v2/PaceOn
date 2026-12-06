import 'local_account_store.dart';

/// 초기 테스트 3회 완료 축하를 한 번만 띄우기 위한 기록.
///
/// 이전에는 테스트 화면을 여닫는 동안의 진행도 전후 차이로 판단했다. 마지막
/// 테스트를 끝내고 화면으로 돌아오기 전에 앱이 종료되면 그 비교가 성립하지
/// 않아 축하가 영구히 사라졌다. 띄웠다는 사실을 계정별로 남겨 둔다.
class InitialTestCelebration {
  const InitialTestCelebration(this.store);

  final LocalAccountStore store;

  static const _name = 'initialTestCelebration';

  Future<bool> shown() async {
    try {
      return (await store.readJson(_name))?['shown'] == true;
    } catch (_) {
      // 읽지 못하면 아직 안 띄운 것으로 본다. 한 번 더 축하하는 쪽이
      // 영구히 놓치는 쪽보다 낫다.
      return false;
    }
  }

  Future<void> markShown() async {
    try {
      await store.writeJson(_name, {'shown': true});
    } catch (_) {
      // 저장에 실패해도 축하는 이미 보여줬다. 다음에 한 번 더 뜰 뿐이다.
    }
  }
}
