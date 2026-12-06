import 'package:flutter/material.dart';

import '../../l10n/basis_strings.dart';
import '../../models/running_basis.dart';
import '../../theme/home_theme.dart';

class BasisText extends StatelessWidget {
  const BasisText({super.key, required this.text, required this.basis});
  final String text;
  final RunningBasis basis;
  @override
  Widget build(BuildContext context) {
    final spans = <InlineSpan>[];
    final pattern = RegExp(r'\{\{cite:([^}]+)\}\}|\*\*(.*?)\*\*');
    var offset = 0;
    for (final match in pattern.allMatches(text)) {
      spans.add(TextSpan(text: text.substring(offset, match.start)));
      if (match.group(2) != null) {
        spans.add(
          TextSpan(
            text: match.group(2),
            style: const TextStyle(fontWeight: FontWeight.w700),
          ),
        );
      } else {
        final id = match.group(1)!;
        final reference = basis.references[id];
        final label = '근거 $id';
        final detailTitle = '$id · ${reference?['grade'] ?? ''}';
        spans.add(
          WidgetSpan(
            alignment: PlaceholderAlignment.baseline,
            baseline: TextBaseline.alphabetic,
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 2),
              child: InkWell(
                borderRadius: BorderRadius.circular(3),
                onTap: () => showDialog<void>(
                  context: context,
                  builder: (context) => AlertDialog(
                    title: Text(detailTitle),
                    content: Text(reference?['text']?.toString() ?? id),
                    actions: [
                      TextButton(
                        onPressed: () => Navigator.pop(context),
                        child: const Text(BasisStrings.close),
                      ),
                    ],
                  ),
                ),
                child: Text(
                  label,
                  style: const TextStyle(
                    fontSize: 13,
                    fontWeight: FontWeight.w600,
                    color: HomeColors.primary,
                    decoration: TextDecoration.underline,
                    decorationColor: HomeColors.primary,
                  ),
                ),
              ),
            ),
          ),
        );
      }
      offset = match.end;
    }
    spans.add(TextSpan(text: text.substring(offset)));
    return Text.rich(
      TextSpan(children: spans),
      style: const TextStyle(fontSize: 15, height: 1.75, color: HomeColors.ink),
    );
  }
}

class BasisBlock extends StatelessWidget {
  const BasisBlock({super.key, required this.block, required this.basis});
  final Map<String, dynamic> block;
  final RunningBasis basis;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(bottom: 20),
    child: switch (block['type']) {
      'paragraph' => BasisText(text: block['text'] as String, basis: basis),
      'formula' => Container(
        padding: const EdgeInsets.all(18),
        decoration: BoxDecoration(
          color: HomeColors.lavender,
          borderRadius: BorderRadius.circular(18),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            SelectableText(
              block['expression'] as String,
              style: const TextStyle(
                fontSize: 17,
                fontWeight: FontWeight.w700,
                height: 1.5,
              ),
            ),
            if (block['note'] != null) ...[
              const SizedBox(height: 12),
              BasisText(text: block['note'] as String, basis: basis),
            ],
          ],
        ),
      ),
      'rows' => Column(
        children: [
          for (final row in block['items'] as List)
            _LabeledContent(
              title: row['key'] as String,
              child: BasisText(text: row['text'] as String, basis: basis),
            ),
        ],
      ),
      'table' => _BasisTable(block: block, basis: basis),
      _ => const SizedBox.shrink(),
    },
  );
}

class _LabeledContent extends StatelessWidget {
  const _LabeledContent({required this.title, required this.child});
  final String title;
  final Widget child;
  @override
  Widget build(BuildContext context) => Container(
    width: double.infinity,
    margin: const EdgeInsets.only(bottom: 12),
    padding: const EdgeInsets.all(18),
    decoration: BoxDecoration(
      color: Colors.white,
      borderRadius: BorderRadius.circular(18),
    ),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          title,
          style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w700),
        ),
        const SizedBox(height: 10),
        child,
      ],
    ),
  );
}

class _BasisTable extends StatelessWidget {
  const _BasisTable({required this.block, required this.basis});
  final Map<String, dynamic> block;
  final RunningBasis basis;
  @override
  Widget build(BuildContext context) {
    final columns = (block['columns'] as List).cast<Map>();
    if (columns.first['key'] == 'zone') {
      return _IntensityTable(block: block);
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        for (final row in block['rows'] as List)
          _LabeledContent(
            title: row[columns.first['key']].toString(),
            child: Column(
              children: [
                for (final column in columns.skip(1))
                  Padding(
                    padding: const EdgeInsets.symmetric(vertical: 5),
                    child: Wrap(
                      spacing: 12,
                      runSpacing: 4,
                      children: [
                        Text(
                          column['label'].toString(),
                          style: const TextStyle(color: HomeColors.secondary),
                        ),
                        Text(
                          row[column['key']].toString(),
                          style: const TextStyle(fontWeight: FontWeight.w600),
                        ),
                      ],
                    ),
                  ),
              ],
            ),
          ),
        if (block['note'] != null)
          BasisText(text: block['note'] as String, basis: basis),
      ],
    );
  }
}

class _IntensityTable extends StatelessWidget {
  const _IntensityTable({required this.block});

  final Map<String, dynamic> block;

  @override
  Widget build(BuildContext context) {
    final rows = (block['rows'] as List).cast<Map>();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        for (final row in rows) ...[
          Container(
            width: double.infinity,
            margin: const EdgeInsets.only(bottom: 10),
            padding: const EdgeInsets.all(18),
            decoration: BoxDecoration(
              color: Colors.white,
              borderRadius: BorderRadius.circular(18),
              border: Border.all(color: const Color(0xFFE6E2F0)),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Text(
                      '${row['intensity']}/5',
                      style: const TextStyle(
                        color: HomeColors.primary,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Text(
                        row['zone'].toString(),
                        style: Theme.of(context).textTheme.titleMedium
                            ?.copyWith(fontWeight: FontWeight.w700),
                      ),
                    ),
                    Text(
                      row['daniels'].toString(),
                      style: const TextStyle(color: HomeColors.secondary),
                    ),
                  ],
                ),
                const SizedBox(height: 12),
                Row(
                  children: [
                    for (var level = 1; level <= 5; level++) ...[
                      Expanded(
                        child: Container(
                          height: 6,
                          decoration: BoxDecoration(
                            color: level <= (row['intensity'] as int)
                                ? HomeColors.primary
                                : HomeColors.lavender,
                            borderRadius: BorderRadius.circular(3),
                          ),
                        ),
                      ),
                      if (level < 5) const SizedBox(width: 5),
                    ],
                  ],
                ),
                const SizedBox(height: 14),
                Wrap(
                  spacing: 18,
                  runSpacing: 10,
                  children: [
                    _IntensityMetric(
                      label: '%VDOT',
                      value: row['pctVdot'].toString(),
                    ),
                    _IntensityMetric(
                      label: '%HRmax',
                      value: row['pctHrmax'].toString(),
                    ),
                    _IntensityMetric(
                      label: 'VDOT 42 페이스',
                      value: '${row['paceExample']} /km',
                    ),
                  ],
                ),
              ],
            ),
          ),
        ],
        const Padding(
          padding: EdgeInsets.only(top: 4),
          child: Text(
            BasisStrings.intensityExplanation,
            style: TextStyle(color: HomeColors.secondary, height: 1.5),
          ),
        ),
      ],
    );
  }
}

class _IntensityMetric extends StatelessWidget {
  const _IntensityMetric({required this.label, required this.value});

  final String label, value;

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Text(
        label,
        style: const TextStyle(fontSize: 12, color: HomeColors.secondary),
      ),
      const SizedBox(height: 3),
      Text(value, style: const TextStyle(fontWeight: FontWeight.w700)),
    ],
  );
}
