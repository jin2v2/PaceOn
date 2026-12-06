import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pacepet_flutter/l10n/app_strings.dart';
import 'package:pacepet_flutter/l10n/profile_strings.dart';
import 'package:pacepet_flutter/models/home_data.dart';
import 'package:pacepet_flutter/screens/profile_screen.dart';
import 'package:pacepet_flutter/screens/samsung_health_screen.dart';
import 'package:pacepet_flutter/screens/health_connect_screen.dart';
import 'package:pacepet_flutter/services/health_import_repository.dart';
import 'package:pacepet_flutter/services/onboarding_repository.dart';
import 'package:pacepet_flutter/theme/home_theme.dart';
import 'package:pacepet_flutter/widgets/home/home_target.dart';

import 'onboarding_test.dart' show MemoryOnboarding;
import 'health_import_test.dart' show FakeHealthRepository;

class _NicknameRepository
    implements OnboardingRepository, NicknameAvailabilityRepository {
  OnboardingData data = const OnboardingData(
    step: 7,
    setupComplete: true,
    profileConsentVersion: OnboardingData.currentProfileConsentVersion,
    personalDataConsentedAt: 12345,
    healthProfileConsentedAt: 12346,
    nickname: '달림이',
    birthYear: 1999,
    heightCm: 175,
    weightKg: 68,
  );
  bool available = false;
  int writes = 0;
  final checked = <String>[];

  @override
  Future<OnboardingData> load() async => data;

  @override
  Future<bool> nicknameAvailable(String nickname) async {
    checked.add(nickname);
    return available;
  }

  @override
  Future<void> openHealthGuide() async {}

  @override
  Future<void> save(OnboardingData value) async {
    writes++;
    data = value;
  }
}

class _RejectedConsentRepository extends MemoryOnboarding {
  @override
  Future<void> save(OnboardingData value) async =>
      throw const ProfileConsentRequiredException();
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  setUpAll(() async {
    await (FontLoader(
      'Pretendard',
    )..addFont(rootBundle.load('assets/fonts/Pretendard-Regular.otf'))).load();
    await (FontLoader(
      'MaterialIcons',
    )..addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'))).load();
  });
  HomeData data({InitialTest? test = InitialTest.effort12}) => HomeData(
    localDate: DateTime(2026, 9, 15),
    weeklyDistanceKm: 0,
    activityDates: const [],
    runner: null,
    pendingTest: test,
  );
  Future<void> carousel(
    WidgetTester tester, {
    InitialTest? test = InitialTest.effort12,
    bool reduced = false,
    ValueChanged<bool>? changed,
  }) async {
    await tester.pumpWidget(
      MaterialApp(
        debugShowCheckedModeBanner: false,
        theme: buildHomeTheme(),
        home: MediaQuery(
          data: MediaQueryData(disableAnimations: reduced),
          child: Scaffold(
            body: SingleChildScrollView(
              child: Padding(
                padding: const EdgeInsets.all(24),
                child: HomeTarget(
                  data: data(test: test),
                  onTap: () {},
                  onPageChanged: changed,
                ),
              ),
            ),
          ),
        ),
      ),
    );
    await tester.pump();
  }

  testWidgets(
    'carousel advances then pauses after manual interaction and hides completed tests',
    (tester) async {
      final changes = <bool>[];
      await carousel(tester, changed: changes.add);
      expect(find.text('오늘의 러닝을\n설정해 주세요'), findsOneWidget);
      await tester.pump(const Duration(seconds: 6));
      await tester.pumpAndSettle();
      expect(changes.last, true);
      expect(find.text('월간 운동 능력 갱신 · 선택'), findsOneWidget);
      await tester.tap(find.byTooltip('오늘의 러닝 보기'));
      await tester.pumpAndSettle();
      await tester.pump(const Duration(seconds: 12));
      expect(changes.last, false);
      await carousel(tester, test: null, changed: changes.add);
      expect(find.byKey(const Key('home-running-carousel')), findsNothing);
    },
  );
  testWidgets('reduced motion keeps the first card until selected', (
    tester,
  ) async {
    final changes = <bool>[];
    await carousel(tester, reduced: true, changed: changes.add);
    await tester.pump(const Duration(seconds: 12));
    expect(changes, isEmpty);
    await tester.tap(find.byTooltip('남은 테스트 보기'));
    await tester.pumpAndSettle();
    expect(changes.last, true);
  });
  testWidgets('required initial test is shown without a run-choice carousel', (
    tester,
  ) async {
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: Scaffold(
          body: HomeTarget(
            data: HomeData(
              localDate: DateTime(2026, 9, 15),
              weeklyDistanceKm: 0,
              activityDates: const [],
              runner: null,
              nextTest: InitialTest.easy20,
            ),
            onTap: () {},
          ),
        ),
      ),
    );

    expect(find.byKey(const Key('home-running-carousel')), findsNothing);
    expect(find.text('남은 테스트 3/3'), findsOneWidget);
    expect(find.text('R1 테스트 알아보기'), findsNothing);
    expect(find.text(AppStrings.todayRunning), findsNothing);
  });
  testWidgets(
    'editing one profile field validates and preserves setup and other fields',
    (tester) async {
      final repo = MemoryOnboarding()
        ..data = const OnboardingData(
          step: 6,
          setupComplete: true,
          profileConsentVersion: OnboardingData.currentProfileConsentVersion,
          personalDataConsentedAt: 12345,
          healthProfileConsentedAt: 12346,
          nickname: '달림이',
          birthYear: 1999,
          heightCm: 175,
          weightKg: 68,
        );
      await tester.pumpWidget(
        MaterialApp(
          debugShowCheckedModeBanner: false,
          theme: buildHomeTheme(),
          home: ProfileScreen(repository: repo),
        ),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.text('출생연도'));
      await tester.pumpAndSettle();
      await tester.enterText(find.byType(TextField), '1899');
      await tester.tap(find.text('저장'));
      await tester.pumpAndSettle();
      expect(repo.writes, 0);
      await tester.enterText(find.byType(TextField), '1998');
      repo.fail = true;
      await tester.tap(find.text('저장'));
      await tester.pumpAndSettle();
      expect(repo.data.birthYear, 1999);
      expect(find.text('저장하지 못했어요. 다시 시도해주세요.'), findsOneWidget);
      repo.fail = false;
      await tester.tap(find.text('저장'));
      await tester.pumpAndSettle();
      expect(repo.data.birthYear, 1998);
      expect(repo.data.heightCm, 175);
      expect(repo.data.weightKg, 68);
      expect(repo.data.setupComplete, true);
      expect(repo.data.step, 6);
      expect(find.text('1998년'), findsOneWidget);
    },
  );
  testWidgets('lost consent on profile reload blocks saving and explains why', (
    tester,
  ) async {
    final repo = _NicknameRepository();
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: ProfileScreen(repository: repo),
      ),
    );
    await tester.pumpAndSettle();
    await tester.tap(find.text(ProfileStrings.weight));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField), '69');
    repo.data = const OnboardingData(
      step: 7,
      setupComplete: true,
      nickname: '달림이',
      birthYear: 1999,
      heightCm: 175,
      weightKg: 68,
    );
    await tester.tap(find.text(ProfileStrings.save));
    await tester.pumpAndSettle();
    expect(repo.writes, 0);
    expect(repo.data.weightKg, 68);
    expect(find.text(ProfileStrings.consentRequired), findsOneWidget);
    expect(find.text(ProfileStrings.saveFailed), findsNothing);
    expect(find.byType(TextField), findsOneWidget);
  });

  testWidgets('profile consent save rejection has a specific message', (
    tester,
  ) async {
    final repo = _RejectedConsentRepository()
      ..data = const OnboardingData(
        step: 7,
        setupComplete: true,
        nickname: '달림이',
        birthYear: 1999,
        heightCm: 175,
        weightKg: 68,
      );
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: ProfileScreen(repository: repo),
      ),
    );
    await tester.pumpAndSettle();
    await tester.tap(find.text(ProfileStrings.weight));
    await tester.pumpAndSettle();
    for (final key in ['personal-data-consent', 'health-profile-consent']) {
      final checkbox = find.byKey(ValueKey(key));
      await tester.ensureVisible(checkbox);
      await tester.tap(checkbox);
      await tester.pumpAndSettle();
    }
    await tester.tap(find.byKey(const ValueKey('profile-consent-accept')));
    await tester.pumpAndSettle();
    expect(find.text(ProfileStrings.consentRequired), findsOneWidget);
    expect(find.text(ProfileStrings.saveFailed), findsNothing);
    expect(find.byType(TextField), findsNothing);
  });

  testWidgets('body profile only accepts one decimal place', (tester) async {
    final repo = MemoryOnboarding()
      ..data = const OnboardingData(
        step: 6,
        setupComplete: true,
        profileConsentVersion: OnboardingData.currentProfileConsentVersion,
        personalDataConsentedAt: 12345,
        healthProfileConsentedAt: 12346,
        nickname: '러닝이',
        birthYear: 1999,
        heightCm: 175,
        weightKg: 68,
      );
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: ProfileScreen(repository: repo),
      ),
    );
    await tester.pumpAndSettle();
    await tester.tap(find.text(ProfileStrings.height));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField), '175.55');
    await tester.tap(find.text(ProfileStrings.save));
    await tester.pumpAndSettle();

    expect(repo.writes, 0);
    expect(find.textContaining('소수점 첫째 자리'), findsOneWidget);
  });
  testWidgets('nickname edit checks availability before saving', (
    tester,
  ) async {
    final repo = _NicknameRepository();
    await tester.pumpWidget(
      MaterialApp(
        debugShowCheckedModeBanner: false,
        theme: buildHomeTheme(),
        home: ProfileScreen(repository: repo),
      ),
    );
    await tester.pumpAndSettle();
    await tester.tap(find.text('닉네임'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField), '새러너');
    await tester.tap(find.text('저장'));
    await tester.pumpAndSettle();

    expect(repo.checked, ['새러너']);
    expect(repo.writes, 0);
    expect(find.text('이미 사용 중인 닉네임이에요.'), findsOneWidget);

    repo.available = true;
    await tester.tap(find.text('저장'));
    await tester.pumpAndSettle();

    expect(repo.checked, ['새러너', '새러너']);
    expect(repo.writes, 1);
    expect(repo.data.nickname, '새러너');
    expect(find.text('새러너'), findsOneWidget);
  });
  testWidgets('connection and profile visuals', (tester) async {
    await tester.binding.setSurfaceSize(const Size(390, 844));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(
      MaterialApp(
        debugShowCheckedModeBanner: false,
        theme: buildHomeTheme(),
        home: SamsungHealthScreen(repository: FakeHealthRepository()),
      ),
    );
    await tester.pumpAndSettle();
    await tester.runAsync(
      () => Future<void>.delayed(const Duration(milliseconds: 150)),
    );
    await tester.pumpAndSettle();
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/samsung_connection.png'),
    );
    await tester.tap(find.byKey(const Key('samsung-import')));
    await tester.pumpAndSettle();
    await expectLater(
      find.byType(Overlay).first,
      matchesGoldenFile('goldens/samsung_permission_notice.png'),
    );
    await tester.pumpWidget(const SizedBox());
    await tester.pumpWidget(
      MaterialApp(
        debugShowCheckedModeBanner: false,
        theme: buildHomeTheme(),
        home: ProfileScreen(
          repository: MemoryOnboarding()
            ..data = const OnboardingData(
              setupComplete: true,
              profileConsentVersion:
                  OnboardingData.currentProfileConsentVersion,
              personalDataConsentedAt: 12345,
              healthProfileConsentedAt: 12346,
              nickname: '달림이',
              birthYear: 1999,
              heightCm: 175,
              weightKg: 68,
            ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/profile.png'),
    );
    await tester.pumpWidget(const SizedBox());
    await carousel(tester);
    await tester.tap(find.byTooltip('남은 테스트 보기'));
    await tester.pumpAndSettle();
    await expectLater(
      find.byType(Scaffold),
      matchesGoldenFile('goldens/home_test_carousel.png'),
    );
  });
  testWidgets(
    'connection and carousel support narrow screens with large text',
    (tester) async {
      await tester.binding.setSurfaceSize(const Size(320, 568));
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      addTearDown(() {
        tester.binding.setSurfaceSize(null);
        tester.platformDispatcher.clearTextScaleFactorTestValue();
      });
      await tester.pumpWidget(
        MaterialApp(
          debugShowCheckedModeBanner: false,
          theme: buildHomeTheme(),
          home: SamsungHealthScreen(repository: FakeHealthRepository()),
        ),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('samsung-import')));
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.text('확인하고 권한 설정'));
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox());
      await tester.pumpWidget(
        MaterialApp(
          debugShowCheckedModeBanner: false,
          home: Scaffold(
            body: SingleChildScrollView(
              child: Padding(
                padding: const EdgeInsets.all(20),
                child: HomeTarget(data: data(), onTap: () {}),
              ),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.byTooltip('남은 테스트 보기'));
      await tester.tap(find.byTooltip('남은 테스트 보기'));
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets('partner-restricted installs offer the Health Connect fallback', (
    tester,
  ) async {
    final repository = FakeHealthRepository()
      ..connection = const HealthConnectionStatus(
        availability: 'partnerRequired',
      );
    await tester.pumpWidget(
      MaterialApp(
        theme: buildHomeTheme(),
        home: SamsungHealthScreen(repository: repository),
      ),
    );
    await tester.pumpAndSettle();

    final fallback = find.text('Health Connect로 연결');
    expect(fallback, findsOneWidget);
    await tester.tap(fallback);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));

    expect(find.byType(HealthConnectScreen), findsOneWidget);
  });
}
