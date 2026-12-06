package com.isixs.paceon.api.aicomment.service;

import java.util.List;
import java.util.Map;

/**
 * 코멘트 생성 결과.
 *
 * @param output      검증을 통과한 응답. 실패하면 null
 * @param violations  마지막 시도의 위반 목록. 비어 있으면 성공
 * @param attempts    시도 횟수 (재시도 포함)
 * @param model       사용한 모델
 * @param promptVersion 사용한 프롬프트 버전
 */
public record CommentGenerationResult(
        Map<String, Object> output,
        List<String> violations,
        int attempts,
        String model,
        String promptVersion
) {

    public boolean succeeded() {
        return output != null && violations.isEmpty();
    }
}
