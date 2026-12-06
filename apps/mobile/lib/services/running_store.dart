import 'dart:convert';

import 'package:flutter/services.dart';

abstract interface class RunningStore {
  Future<Map<String, dynamic>?> load();
  Future<Map<String, dynamic>?> byId(String sessionId);
  Future<List<Map<String, dynamic>>> all();
  Future<void> save(Map<String, dynamic> document);
  Future<List<Map<String, dynamic>>> raw(String sessionId);
}

class NativeRunningStore implements RunningStore {
  static const channel = MethodChannel('com.isixs.paceon/running');
  @override
  Future<Map<String, dynamic>?> byId(String sessionId) async {
    try {
      final json = await channel.invokeMethod<String>('sessionById', {
        'sessionId': sessionId,
      });
      return json == null ? null : jsonDecode(json) as Map<String, dynamic>;
    } on MissingPluginException {
      return null;
    }
  }

  @override
  Future<List<Map<String, dynamic>>> all() async {
    try {
      final json = await channel.invokeMethod<String>('listSessions');
      return (jsonDecode(json ?? '[]') as List)
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
    } on MissingPluginException {
      return [];
    }
  }

  @override
  Future<Map<String, dynamic>?> load() async {
    try {
      final json = await channel.invokeMethod<String>('loadSession');
      return json == null ? null : jsonDecode(json) as Map<String, dynamic>;
    } on MissingPluginException {
      return null;
    }
  }

  @override
  Future<void> save(Map<String, dynamic> document) async {
    await channel.invokeMethod<void>('saveSession', {
      'json': jsonEncode(document),
    });
  }

  @override
  Future<List<Map<String, dynamic>>> raw(String sessionId) async {
    try {
      final json = await channel.invokeMethod<String>('rawSession', {
        'sessionId': sessionId,
      });
      return (jsonDecode(json ?? '[]') as List)
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
    } on MissingPluginException {
      return [];
    }
  }
}

/// Serialize UI and upload metadata writes so a late ACK cannot undo completion.
