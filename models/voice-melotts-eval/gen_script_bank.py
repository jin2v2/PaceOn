#!/usr/bin/env python3
"""script_bank.csv 생성기.

문장 원본은 이 파일이다. script_bank.csv는 생성물이므로 직접 편집하지 않는다.
문장을 고칠 일이 생기면 SCRIPTS를 고치고 이 스크립트를 재실행한다.

톤 기준은 persona_style_guide.md, 의미 계약은 coaching_contracts.json.
"""
from __future__ import annotations

import csv
import hashlib
import json
from pathlib import Path

HERE = Path(__file__).resolve().parent
OUT_CSV = HERE / "script_bank.csv"
CONTRACTS = HERE / "coaching_contracts.json"

BANK_VERSION = "1.0.0"

# 설계서 §11.2 기준.
#   IMMEDIATE          — 즉시성 필요. 고도화에서도 LLM 선생성 대상이 아니다.
#   PREDICTABLE        — Trigger 시점 예측 가능. 고도화 LLM 선생성 대상.
#   SESSION_BOUNDARY   — 러닝 시작/종료. 시작 전에 Text 확정 가능.
TRIGGER_TYPE = {
    "RUN_STARTED": "SESSION_BOUNDARY",
    "RUN_ENDED": "SESSION_BOUNDARY",
    "PACE_TOO_FAST": "IMMEDIATE",
    "PACE_TOO_SLOW": "IMMEDIATE",
    "PACE_RECOVERED": "IMMEDIATE",
    "GPS_SIGNAL_WEAK": "IMMEDIATE",
    "DISTANCE_MILESTONE": "PREDICTABLE",
    "GOAL_NEAR": "PREDICTABLE",
    "PAST_SELF_COMPARE": "PREDICTABLE",
    "RELATIONSHIP_TALK": "PREDICTABLE",
}

# eventType -> [variant 문장]. Variant 순서가 variantId(V1..Vn)가 된다.
#
# STABLE(안정형)만 톤 검수 완료. 나머지 3개 Persona는 범위 밖이라 비워 둔다.
# 채울 때 persona_style_guide.md §3의 해당 Persona 항을 먼저 읽는다.
SCRIPTS: dict[str, dict[str, list[str]]] = {
    "STABLE": {
        "RUN_STARTED": [
            "오늘은 목표 페이스 유지 러닝이야. 초반부터 같은 리듬으로 가자.",
            "자, 시작하자. 서두르지 않고 편한 호흡부터 잡아보자.",
            "준비됐네. 오늘도 목표 범위 안에서 차분하게 가보자.",
        ],
        "DISTANCE_MILESTONE": [
            "지금까지 잘 왔어. 목표 범위 안이야, 이 리듬 그대로 가자.",
            "한 구간 넘겼어. 호흡 정리하고 계속 이어가자.",
            "여기까지 안정적이야. 지금 감각 유지하자.",
        ],
        "PACE_TOO_FAST": [
            "지금 목표 범위보다 빨라. 아직 갈 길이 남았으니까 조금만 속도를 낮추자.",
            "페이스가 조금 올라갔어. 어깨 풀고 보폭을 줄여보자.",
            "생각보다 빠르게 가고 있어. 지금은 힘을 아껴두는 게 좋아.",
        ],
        "PACE_TOO_SLOW": [
            "지금 목표 범위보다 느려. 무리하지 않는 선에서 리듬만 살려보자.",
            "조금 처졌어. 팔 흔드는 리듬부터 되돌려보자.",
            "페이스가 내려갔어. 호흡 맞춰서 천천히 올려보자.",
        ],
        "PACE_RECOVERED": [
            "좋아, 다시 목표 범위야. 이 리듬을 기억해두자.",
            "방금 조절 잘했어. 지금 감각 그대로 가자.",
            "다시 딱 좋은 페이스야.",
        ],
        "PAST_SELF_COMPARE": [
            "최근 러닝이랑 비슷한 흐름이야. 나쁘지 않아.",
            "지난번보다 안정적으로 가고 있어. 이대로 가자.",
        ],
        "GOAL_NEAR": [
            "목표 지점이 가까워졌어. 지금 리듬 그대로 마무리하자.",
            "거의 다 왔어. 호흡만 유지하면 충분해.",
            "마지막 구간이야. 무리하지 말고 끝까지 같은 속도로 가자.",
        ],
        "RUN_ENDED": [
            "오늘 러닝 끝났어. 수고했어, 결과는 화면에서 확인해보자.",
            "여기서 마무리하자. 오늘도 잘 해냈어.",
            "완주했어. 호흡 정리하고 천천히 걸어보자.",
        ],
        "GPS_SIGNAL_WEAK": [
            "위치 신호가 약해졌어. 기록이 잠깐 흔들릴 수 있어.",
            "신호가 불안정해. 페이스 안내가 잠시 정확하지 않을 수 있어.",
        ],
        "RELATIONSHIP_TALK": [
            "이렇게 같이 달리는 시간이 좋아.",
        ],
    },
    "ANXIOUS": {},
    "CONFUSED": {},
    "AVOIDANT": {},
}

FIELDS = [
    "scriptId",
    "triggerType",
    "eventType",
    "persona",
    "variantId",
    "text",
    "charCount",
    "priority",
    "mandatory",
    "source",
    "speechPolicy",
    "maxSentenceCount",
    "scriptVersion",
]


def content_hash() -> str:
    """문장 집합의 해시. 문장이 바뀌면 scriptVersion이 바뀌고 캐시 키가 무효화된다."""
    blob = json.dumps(SCRIPTS, ensure_ascii=False, sort_keys=True).encode("utf-8")
    return hashlib.sha256(blob).hexdigest()[:8]


def main() -> None:
    contracts = {c["eventType"]: c for c in json.loads(CONTRACTS.read_text(encoding="utf-8"))["contracts"]}
    version = f"{BANK_VERSION}+{content_hash()}"

    rows = []
    for persona, events in SCRIPTS.items():
        for event, variants in events.items():
            if event not in contracts:
                raise SystemExit(f"coaching_contracts.json에 없는 eventType: {event}")
            c = contracts[event]
            for i, text in enumerate(variants, 1):
                sentences = [s for s in text.replace("!", ".").replace("?", ".").split(".") if s.strip()]
                if len(sentences) > c["maxSentenceCount"]:
                    raise SystemExit(
                        f"{persona}/{event}/V{i}: 문장 {len(sentences)}개 > 계약 상한 {c['maxSentenceCount']}개"
                    )
                rows.append(
                    {
                        "scriptId": f"{persona}_{event}_V{i}",
                        "triggerType": TRIGGER_TYPE[event],
                        "eventType": event,
                        "persona": persona,
                        "variantId": f"V{i}",
                        "text": text,
                        "charCount": len(text),
                        "priority": c["priority"],
                        "mandatory": str(c["mandatory"]).lower(),
                        "source": "DEFAULT",
                        "speechPolicy": "FULL_UTTERANCE",
                        "maxSentenceCount": c["maxSentenceCount"],
                        "scriptVersion": version,
                    }
                )

    rows.sort(key=lambda r: (r["persona"], r["eventType"], r["variantId"]))
    with OUT_CSV.open("w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=FIELDS)
        w.writeheader()
        w.writerows(rows)

    print(f"{OUT_CSV.name} 생성: {len(rows)}행  scriptVersion={version}")
    for persona in SCRIPTS:
        sub = [r for r in rows if r["persona"] == persona]
        if not sub:
            print(f"  {persona:9s} 0행  (미작성 — 범위 밖)")
            continue
        chars = sum(r["charCount"] for r in sub)
        events = len({r['eventType'] for r in sub})
        print(
            f"  {persona:9s} {len(sub)}행  {events}개 이벤트  총 {chars}자  "
            f"평균 {chars / len(sub):.1f}자  최장 {max(r['charCount'] for r in sub)}자"
        )


if __name__ == "__main__":
    main()
