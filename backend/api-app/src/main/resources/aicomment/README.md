# AI 코멘트 프롬프트

`system_v0.1.txt` 는 `data/ai-comment-eval/prompt/system_v0.1.txt` 를 복사한 것이다.
런타임에 jar 밖을 읽을 수 없어 복사본을 둔다.

**원본은 `data/ai-comment-eval/prompt/` 다.** 프롬프트를 고칠 때는 그쪽을 고치고
아래로 복사한 뒤, 버전을 올렸다면 파일명과 `AI_PROMPT_VERSION` 을 함께 바꾼다.

    cp data/ai-comment-eval/prompt/system_v0.1.txt \
       backend/api-app/src/main/resources/aicomment/

프롬프트를 손볼 때는 `data/ai-comment-eval/run_eval.py` 로 샘플 9건을 돌려
1회 통과율을 확인한 뒤 복사한다.
