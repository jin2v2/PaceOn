import 'package:flutter/material.dart';

import '../../l10n/run_report_strings.dart';
import '../../models/run_ai_comment.dart';
import '../../theme/home_theme.dart';
import 'run_components.dart';

/// 리포트 화면의 AI 해설 영역.
///
/// 세 상태를 구분한다. `PENDING` 은 스켈레톤, `READY` 는 섹션 렌더,
/// `FAILED` 는 영역 자체를 그리지 않는다. 값이 없는 섹션에 "데이터가 없어요"
/// 같은 빈 카드를 만들지 않는다 — 첫 러닝 사용자에게 결핍을 강조할 이유가 없다.
class RunAiCommentCard extends StatelessWidget {
  const RunAiCommentCard({
    super.key,
    required this.comment,
    this.loading = false,
    this.failed = false,
    this.pollExhausted = false,
    this.onRetry,
  });

  final RunAiComment? comment;

  /// 조회 중. 첫 조회인지 되묻는 중인지 구분하지 않는다.
  final bool loading;

  /// 조회 자체가 실패했다. 서버가 생성에 실패한 `FAILED` 와 다르다.
  /// 이쪽은 다시 시도할 수 있다.
  final bool failed;
  final bool pollExhausted;
  final VoidCallback? onRetry;

  @override
  Widget build(BuildContext context) {
    final comment = this.comment;
    if (failed) {
      return _Shell(
        children: [
          const Text(
            RunReportStrings.aiCommentFailed,
            style: TextStyle(color: HomeColors.secondary, height: 1.6),
          ),
          if (onRetry != null)
            Align(
              alignment: Alignment.centerLeft,
              child: TextButton(
                key: const Key('ai-comment-retry'),
                onPressed: onRetry,
                child: const Text(RunReportStrings.retry),
              ),
            ),
        ],
      );
    }
    // 서버가 생성을 포기한 해설은 알릴 것이 없다. 조회 전에도 마찬가지다.
    if (comment == null) {
      return loading ? const _Shell(children: [_Skeleton()]) : const SizedBox();
    }
    if (comment.failed) return const SizedBox();
    if (comment.pending || !comment.hasBody) {
      return _Shell(
        children: [
          Text(
            pollExhausted
                ? RunReportStrings.aiCommentDelayed
                : RunReportStrings.aiCommentPending,
            style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 16),
          ),
          const SizedBox(height: 8),
          Text(
            pollExhausted
                ? RunReportStrings.aiCommentDelayedHint
                : RunReportStrings.aiCommentPendingHint,
            style: const TextStyle(
              color: HomeColors.secondary,
              height: 1.5,
              fontSize: 13,
            ),
          ),
          const SizedBox(height: 18),
          if (pollExhausted && onRetry != null)
            TextButton(
              key: const Key('ai-comment-retry'),
              onPressed: onRetry,
              child: const Text(RunReportStrings.retry),
            )
          else
            const _Skeleton(),
        ],
      );
    }
    return _Shell(
      key: const Key('ai-comment-body'),
      children: [
        if (comment.headline case final headline?)
          Text(
            headline,
            style: const TextStyle(
              fontSize: 19,
              fontWeight: FontWeight.w700,
              height: 1.5,
            ),
          ),
        for (final key in RunAiComment.sectionKeys)
          if (comment.sections[key] case final body?) ...[
            const SizedBox(height: 18),
            Text(
              RunReportStrings.aiCommentSections[key] ?? key,
              style: const TextStyle(
                fontSize: 13,
                fontWeight: FontWeight.w700,
                color: HomeColors.primary,
              ),
            ),
            const SizedBox(height: 6),
            Text(body, style: const TextStyle(height: 1.7)),
          ],
      ],
    );
  }
}

class _Shell extends StatelessWidget {
  const _Shell({super.key, required this.children});
  final List<Widget> children;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(bottom: 14),
    child: RunCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Text(
            RunReportStrings.aiComment,
            style: TextStyle(fontSize: 18, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 12),
          ...children,
        ],
      ),
    ),
  );
}

class _Skeleton extends StatelessWidget {
  const _Skeleton();

  @override
  Widget build(BuildContext context) => const ExcludeSemantics(
    child: Column(
      children: [
        _SkeletonLine(width: .9),
        SizedBox(height: 10),
        _SkeletonLine(width: 1),
        SizedBox(height: 10),
        _SkeletonLine(width: .55),
      ],
    ),
  );
}

class _SkeletonLine extends StatelessWidget {
  const _SkeletonLine({required this.width});
  final double width;

  @override
  Widget build(BuildContext context) => Align(
    alignment: Alignment.centerLeft,
    child: FractionallySizedBox(
      widthFactor: width,
      child: Container(
        height: 12,
        decoration: BoxDecoration(
          color: HomeColors.primary.withValues(alpha: .10),
          borderRadius: BorderRadius.circular(6),
        ),
      ),
    ),
  );
}
