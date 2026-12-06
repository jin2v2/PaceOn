import 'package:flutter/material.dart';

import '../l10n/basis_strings.dart';
import '../models/running_basis.dart';
import '../theme/home_theme.dart';
import '../widgets/running_basis/basis_content.dart';
import '../widgets/running_basis/basis_diagram.dart';

class RunningBasisScreen extends StatefulWidget {
  const RunningBasisScreen({super.key});
  @override
  State<RunningBasisScreen> createState() => _RunningBasisScreenState();
}

class _RunningBasisScreenState extends State<RunningBasisScreen> {
  late Future<RunningBasis> _future = RunningBasis.load();
  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text(BasisStrings.title)),
    body: SafeArea(
      child: FutureBuilder<RunningBasis>(
        future: _future,
        builder: (context, snapshot) {
          if (snapshot.hasError) {
            return Center(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  const Text(BasisStrings.failed),
                  TextButton(
                    onPressed: () =>
                        setState(() => _future = RunningBasis.load()),
                    child: const Text(BasisStrings.retry),
                  ),
                ],
              ),
            );
          }
          if (!snapshot.hasData) {
            return const Center(child: CircularProgressIndicator());
          }
          return _BasisOverview(basis: snapshot.data!);
        },
      ),
    ),
  );
}

class _BasisOverview extends StatelessWidget {
  const _BasisOverview({required this.basis});
  final RunningBasis basis;
  @override
  Widget build(BuildContext context) => ListView(
    padding: const EdgeInsets.all(24),
    children: [
      const Text(
        BasisStrings.hero,
        style: TextStyle(
          fontSize: 28,
          height: 1.3,
          fontWeight: FontWeight.w700,
        ),
      ),
      const SizedBox(height: 14),
      const Text(
        BasisStrings.intro,
        style: TextStyle(height: 1.6, color: HomeColors.secondary),
      ),
      const SizedBox(height: 24),
      const BasisDiagram(section: 'overview'),
      const SizedBox(height: 24),
      for (final section in basis.sections)
        Padding(
          padding: const EdgeInsets.only(bottom: 12),
          child: Material(
            color: Colors.white,
            borderRadius: BorderRadius.circular(20),
            child: ListTile(
              contentPadding: const EdgeInsets.symmetric(
                horizontal: 18,
                vertical: 12,
              ),
              leading: CircleAvatar(
                backgroundColor: HomeColors.lavender,
                child: Text(
                  section.number,
                  style: const TextStyle(
                    color: HomeColors.primary,
                    fontWeight: FontWeight.w700,
                  ),
                ),
              ),
              title: Text(
                section.heading,
                style: const TextStyle(fontWeight: FontWeight.w700),
              ),
              subtitle: Text(
                BasisStrings.summaries[section.id] ?? section.heading,
                style: const TextStyle(height: 1.5),
              ),
              trailing: const Icon(Icons.chevron_right),
              onTap: () => Navigator.push<void>(
                context,
                MaterialPageRoute(
                  builder: (_) =>
                      BasisSectionScreen(basis: basis, section: section),
                ),
              ),
            ),
          ),
        ),
      const SizedBox(height: 12),
      TextButton(
        onPressed: () => Navigator.push<void>(
          context,
          MaterialPageRoute(builder: (_) => _BasisFullScreen(basis: basis)),
        ),
        child: const Text(BasisStrings.allContent),
      ),
      TextButton(
        onPressed: () => Navigator.push<void>(
          context,
          MaterialPageRoute(
            builder: (_) => BasisReferencesScreen(basis: basis),
          ),
        ),
        child: const Text(BasisStrings.references),
      ),
      const SizedBox(height: 12),
      const Text(
        BasisStrings.modelNotice,
        style: TextStyle(
          fontSize: 12,
          height: 1.7,
          color: HomeColors.secondary,
        ),
      ),
      Text(
        '${basis.meta['specVersion']} · ${basis.meta['algoVersion']}',
        style: const TextStyle(fontSize: 12, color: HomeColors.secondary),
      ),
    ],
  );
}

class BasisSectionScreen extends StatelessWidget {
  const BasisSectionScreen({
    super.key,
    required this.basis,
    required this.section,
  });
  final RunningBasis basis;
  final BasisSection section;
  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: Text('${section.number} ${section.heading}')),
    body: SafeArea(
      child: ListView(
        padding: const EdgeInsets.all(24),
        children: [
          Text(
            section.id == 'zones'
                ? BasisStrings.zonesHero
                : BasisStrings.summaries[section.id] ?? section.heading,
            style: const TextStyle(
              fontSize: 26,
              height: 1.35,
              fontWeight: FontWeight.w700,
            ),
          ),
          const SizedBox(height: 24),
          BasisDiagram(section: section.id),
          const SizedBox(height: 24),
          for (final block in section.blocks)
            BasisBlock(block: block, basis: basis),
        ],
      ),
    ),
  );
}

class _BasisFullScreen extends StatelessWidget {
  const _BasisFullScreen({required this.basis});
  final RunningBasis basis;
  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text(BasisStrings.allContent)),
    body: SafeArea(
      child: ListView(
        padding: const EdgeInsets.all(24),
        children: [
          Text(
            basis.meta['eyebrow'].toString(),
            style: const TextStyle(color: HomeColors.primary),
          ),
          const SizedBox(height: 10),
          Text(
            basis.meta['title'].toString(),
            style: const TextStyle(
              fontSize: 26,
              height: 1.4,
              fontWeight: FontWeight.w700,
            ),
          ),
          const SizedBox(height: 16),
          BasisText(text: basis.meta['standfirst'].toString(), basis: basis),
          const SizedBox(height: 24),
          for (final section in basis.sections) ...[
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 20),
              child: Text(
                '${section.number} ${section.heading}',
                style: const TextStyle(
                  fontSize: 24,
                  fontWeight: FontWeight.w700,
                ),
              ),
            ),
            BasisDiagram(section: section.id),
            const SizedBox(height: 20),
            for (final block in section.blocks)
              BasisBlock(block: block, basis: basis),
          ],
          Text(
            basis.meta['colophon'].toString(),
            style: const TextStyle(height: 1.5, color: HomeColors.secondary),
          ),
          TextButton(
            onPressed: () => Navigator.push<void>(
              context,
              MaterialPageRoute(
                builder: (_) => BasisReferencesScreen(basis: basis),
              ),
            ),
            child: const Text(BasisStrings.references),
          ),
        ],
      ),
    ),
  );
}

class BasisReferencesScreen extends StatelessWidget {
  const BasisReferencesScreen({super.key, required this.basis});
  final RunningBasis basis;
  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text(BasisStrings.references)),
    body: SafeArea(
      child: ListView(
        padding: const EdgeInsets.all(24),
        children: [
          const Text(BasisStrings.referenceNote, style: TextStyle(height: 1.6)),
          const SizedBox(height: 12),
          Text((basis.legend['cite'] as Map)['label'].toString()),
          Text((basis.legend['cite'] as Map)['gradeLegend'].toString()),
          const SizedBox(height: 20),
          for (final entry in basis.references.entries)
            Card(
              child: Padding(
                padding: const EdgeInsets.all(18),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '${entry.key} · ${entry.value['grade']}',
                      style: const TextStyle(
                        color: HomeColors.primary,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                    const SizedBox(height: 10),
                    SelectableText(
                      entry.value['text'].toString(),
                      style: const TextStyle(height: 1.6),
                    ),
                  ],
                ),
              ),
            ),
          const SizedBox(height: 16),
          Text(
            basis.referencesNote,
            style: const TextStyle(height: 1.6, color: HomeColors.secondary),
          ),
        ],
      ),
    ),
  );
}
