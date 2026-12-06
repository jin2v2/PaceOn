package com.isixs.paceon.domain.aicomment.type;

/** AI 코멘트 생성 상태. 앱은 이 셋을 구분해 스켈레톤·본문·폴백을 고른다. */
public enum AiCommentStatus {
    /** 생성 중이거나 아직 시도 전. */
    PENDING,
    /** 검증을 통과한 코멘트가 있다. */
    READY,
    /** 재시도까지 실패했다. 앱은 정적 문구로 폴백한다. */
    FAILED
}
