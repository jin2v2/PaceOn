abstract final class ProfileStrings {
  static const title = '내 정보';
  static const hero = '내 몸에 맞게\n정보를 관리해요';
  static const description = '처음 입력한 정보예요. 바뀐 항목만 눌러 수정할 수 있어요.';
  static const retainedLocal =
      '개발 테스트 중에는 프로필을 이 기기에 로그인 계정별로 저장해요. 다른 기기와 동기화되지 않아요.';
  static const retainedServer = '프로필은 로그인한 계정에 저장되며 러닝 분석과 맞춤 안내에 사용돼요.';
  static const loadFailed = '내 정보를 불러오지 못했어요. 다시 시도해주세요.';
  static const saveFailed = '저장하지 못했어요. 다시 시도해주세요.';
  static const consentRequired =
      '프로필 정보 이용 동의가 필요해요. 내 정보 화면에서 동의를 확인한 뒤 다시 저장해주세요.';
  static const retry = '다시 불러오기';
  static const enter = '입력하기';
  static const save = '저장';
  static const saving = '저장 중…';
  static const nickname = '닉네임';
  static const birthYear = '출생연도';
  static const height = '키';
  static const weight = '몸무게';
  static String edit(String label) => '$label 수정';
  static String prompt(String label) => '$label를 알려주세요';
}
