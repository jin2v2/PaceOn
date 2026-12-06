import 'package:flutter/foundation.dart';

import '../models/home_data.dart';
import '../services/home_repository.dart';

class HomeController extends ChangeNotifier {
  HomeController(this.repository);

  final HomeRepository repository;
  HomeData? data;
  bool loading = true;
  bool failed = false;
  bool _disposed = false;
  int _request = 0;

  Future<void> refresh() async {
    if (_disposed) return;
    final request = ++_request;
    loading = true;
    failed = false;
    notifyListeners();
    try {
      final result = await repository.load();
      if (_disposed || request != _request) return;
      data = result;
    } catch (_) {
      if (_disposed || request != _request) return;
      failed = true;
    }
    if (_disposed || request != _request) return;
    loading = false;
    notifyListeners();
  }

  @override
  void dispose() {
    _disposed = true;
    super.dispose();
  }
}
