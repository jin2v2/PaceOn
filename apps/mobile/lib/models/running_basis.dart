import 'dart:convert';

import 'package:flutter/services.dart';

class RunningBasis {
  RunningBasis._(
    this.meta,
    this.legend,
    this.sections,
    this.references,
    this.referencesNote,
  );
  final Map<String, dynamic> meta, legend;
  final List<BasisSection> sections;
  final Map<String, Map<String, dynamic>> references;
  final String referencesNote;
  static Future<RunningBasis> load({AssetBundle? bundle}) async =>
      RunningBasis.fromJson(
        jsonDecode(
          await (bundle ?? rootBundle).loadString(
            'assets/content/running_basis.json',
          ),
        ) as Map<String, dynamic>,
      );
  factory RunningBasis.fromJson(Map<String, dynamic> json) {
    if (json['schemaVersion'] != '1.0') {
      throw const FormatException('Unsupported basis schema');
    }
    return RunningBasis._(
      Map.from(json['meta'] as Map),
      Map.from(json['legend'] as Map),
      (json['sections'] as List)
          .map(
            (s) => BasisSection.fromJson(Map<String, dynamic>.from(s as Map)),
          )
          .toList(),
      (json['references'] as Map).map(
        (key, value) =>
            MapEntry(key.toString(), Map<String, dynamic>.from(value as Map)),
      ),
      json['referencesNote'] as String,
    );
  }
}

class BasisSection {
  BasisSection({
    required this.id,
    required this.number,
    required this.heading,
    required this.blocks,
  });
  final String id, number, heading;
  final List<Map<String, dynamic>> blocks;
  factory BasisSection.fromJson(Map<String, dynamic> json) => BasisSection(
    id: json['id'] as String,
    number: json['num'] as String,
    heading: json['heading'] as String,
    blocks: (json['blocks'] as List)
        .map((b) => Map<String, dynamic>.from(b as Map))
        .toList(),
  );
}
