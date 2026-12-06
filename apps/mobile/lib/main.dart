import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'app.dart';
import 'services/auth_session.dart';
import 'services/mobile_api_configuration.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  SystemChrome.setEnabledSystemUIMode(SystemUiMode.edgeToEdge);
  SystemChrome.setSystemUIOverlayStyle(
    const SystemUiOverlayStyle(
      statusBarColor: Colors.transparent,
      systemNavigationBarColor: Colors.transparent,
      statusBarIconBrightness: Brightness.light,
      systemNavigationBarIconBrightness: Brightness.light,
    ),
  );
  final configuration = await MobileApiConfiguration.load();
  if (configuration.apiBaseUrl.isEmpty ||
      configuration.googleOAuthServerClientId.isEmpty) {
    runApp(
      const MaterialApp(
        home: Scaffold(
          body: Center(child: Text('로그인 설정을 확인하지 못했어요. 앱 관리자에게 알려주세요.')),
        ),
      ),
    );
    return;
  }
  final auth = AuthSessionController.fromConfiguration(
    apiBaseUrl: configuration.apiBaseUrl,
    serverClientId: configuration.googleOAuthServerClientId,
  );
  runApp(
    PacePetApp(
      authSession: auth,
      startupSplashMinimum: const Duration(milliseconds: 2400),
    ),
  );
}
