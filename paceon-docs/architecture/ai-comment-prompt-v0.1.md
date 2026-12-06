# PaceOn AI 코멘트 — system 프롬프트 초안 v0.1

> 작성일: 2026-09-19 · Phase 1 산출물 · 상태: **초안, 미검증**
> 대응 명세: `PaceOn_AI코멘트_입출력_명세_v2.md`
>
> `AI_PROMPT_VERSION` 값으로 `v0.1`을 쓴다. 수정할 때마다 올린다.

---

## 사용 방법

- 아래 **§프롬프트 본문**을 system 메시지로 넣는다.
- user 메시지에는 명세 §2의 입력 JSON을 그대로 넣는다. 다른 설명을 덧붙이지 않는다.
- 출력 형식은 **Structured Outputs(`json_schema`, strict)** 로 강제한다.
  스키마로 강제하면 형식 관련 지시가 줄어들고 파싱 실패가 사라진다.
- 재시도 시에는 §재시도 메시지를 user 메시지로 한 번 더 붙인다.

---

## 프롬프트 본문

원본은 [`data/ai-comment-eval/prompt/system_v0.1.txt`](../../data/ai-comment-eval/prompt/system_v0.1.txt) 이다.
실행 스크립트가 그 파일을 그대로 읽으므로, 프롬프트를 고칠 때는 **그 파일만** 고친다.
여기에 본문을 복사해 두면 두 벌이 어긋난다.


---

## 재시도 메시지

검증 실패 시 원래 대화에 user 메시지로 덧붙인다. 위반한 항목만 넣는다.

```
직전 응답에 문제가 있습니다.

{위반 내용}

같은 입력으로 다시 작성해 주세요.
```

`{위반 내용}` 예시:

| 검증 | 문구 |
|---|---|
| 2 | `입력에 vs_usual 블록이 없는데 sections.vs_usual 에 값을 넣었습니다. 반드시 null 이어야 합니다.` |
| 3 | `입력에 trend 블록이 없는데 sections.trend 에 값을 넣었습니다. 반드시 null 이어야 합니다.` |
| 5 | `suggestion_message 에 쓴 시간이 next_session.minutes({값})과 다릅니다.` |
| 6 | `"{숫자}"는 입력에 없는 값입니다. 입력에 있는 숫자만 사용하세요.` |

---

## 출력 스키마 (Structured Outputs)

```json
{
  "type": "object",
  "additionalProperties": false,
  "required": ["headline", "sections", "suggestion_message"],
  "properties": {
    "headline": { "type": "string" },
    "sections": {
      "type": "object",
      "additionalProperties": false,
      "required": ["today", "character", "vs_usual", "trend"],
      "properties": {
        "today":     { "type": ["string", "null"] },
        "character": { "type": ["string", "null"] },
        "vs_usual":  { "type": ["string", "null"] },
        "trend":     { "type": ["string", "null"] }
      }
    },
    "suggestion_message": { "type": ["string", "null"] }
  }
}
```

> `today`·`character`도 `null`을 허용한다. 데이터가 극단적으로 부족한 경우
> (심박 없는 첫 자유 러닝 등) 억지로 채우는 것보다 비우는 게 낫다.

---

## 튜닝 계획

이 프롬프트는 **미검증 초안**이다. Phase 1에서 다음 순서로 다듬는다.

1. 샘플 9건을 돌려 **형식 준수**부터 확인한다 (특히 5·6·7·9번의 `null`)
2. 형식이 안정되면 **문장 품질**을 본다
3. ~~잘 나온 결과 1~2건을 **few-shot 예시**로 추가한다~~ — **시도했고 철회했다**

   실제 출력 2건을 예시로 넣어 봤더니 모델이 **문장을 그대로 베꼈다.**
   headline 을 빼고 다시 넣어도 이번엔 `character` 문장을 복사했다.

   원인은 합성 샘플이다. 9건이 전부 같은 처방(30분 Z4)에서 나와
   예시와 입력이 거의 같은 러닝이라, 모델 입장에서는 베끼는 것이 합리적이다.

   예시 없이도 1회 통과 9/9 이고 headline 도 9건 모두 다르게 나오므로
   **얻는 것 없이 오염만 생긴다.** 실기기 데이터로 러닝 모양이 다양해지면
   다시 시도할 가치가 있다.
4. 규칙을 **줄이는 방향**으로 다듬는다. 모델이 이미 지키는 규칙은 뺀다

### 자주 생기는 실패와 대응

| 증상 | 대응 |
|---|---|
| `null`이어야 할 섹션을 채움 | 절대 규칙 2를 프롬프트 **맨 위**로 올린다 |
| 숫자를 직접 계산해서 씀 | 절대 규칙 1에 "응답 전체가 폐기됩니다"를 유지 |
| 문장이 길어짐 | 섹션별 문장 수 제한을 더 강하게 (`2문장`) |
| 말투가 딱딱함 | 말투 예시를 늘린다 |
| 숫자 나열 | 작성 지침의 "숫자를 나열하지 마세요"를 절대 규칙으로 올린다 |
