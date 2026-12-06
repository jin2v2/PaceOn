"""샘플 9건을 GMS 모델에 넣고 명세 §5 검증 규칙을 적용해 통과율을 낸다.

키는 `.env.local` 에서 읽는다. 표준 라이브러리만 쓴다.

    cp .env.example .env.local     # 값을 채운 뒤
    python run_eval.py                       # GMS_MODEL 의 모델 전부
    python run_eval.py --model gpt-5.4-mini  # 하나만
    python run_eval.py --only 05             # 샘플 하나만

결과는 results/<model>/<sample>.json 에 쌓이고, 표준출력에 통과율 표가 나온다.
"""

from __future__ import annotations

import argparse
import json
import re
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

HERE = Path(__file__).resolve().parent
SAMPLES = HERE / "samples"
RESULTS = HERE / "results"
PROMPT = HERE / "prompt" / "system_v0.1.txt"
PROMPT_VERSION = "v0.1"

def schema_for(sample: dict) -> dict:
    """입력에 근거가 없는 칸은 스키마에서 아예 뺀다.

    "null 로 두세요"를 프롬프트로 부탁하면 모델이 자주 어긴다.
    칸이 없으면 채울 수가 없다. 입력 설계와 같은 원리를 출력에도 적용한 것이다.
    """
    sections: dict[str, Any] = {
        "today": {"type": ["string", "null"]},
        "character": {"type": ["string", "null"]},
    }
    if "vs_usual" in sample:
        sections["vs_usual"] = {"type": ["string", "null"]}
    if "trend" in sample:
        sections["trend"] = {"type": ["string", "null"]}

    props: dict[str, Any] = {
        "headline": {"type": "string"},
        "sections": {
            "type": "object",
            "additionalProperties": False,
            "required": list(sections),
            "properties": sections,
        },
    }
    nxt = sample.get("next_session")
    if nxt is not None:
        # 근거는 reason_keys 가 있을 때만 칸을 준다. 없으면 근거를 지어낸다.
        if nxt.get("reason_keys"):
            props["suggestion_reason"] = {"type": "string"}
        props["suggestion_action"] = {"type": "string"}

    return {"type": "object", "additionalProperties": False,
            "required": list(props), "properties": props}


def gemini_schema(schema: dict) -> dict:
    """Gemini 는 OpenAPI 서브셋을 쓴다. union type 과 additionalProperties 를 받지 않는다."""
    def conv(node: dict) -> dict:
        t = node["type"]
        if isinstance(t, list):
            base = next(x for x in t if x != "null")
            out: dict[str, Any] = {"type": base.upper(), "nullable": True}
        else:
            out = {"type": t.upper()}
        if "properties" in node:
            out["properties"] = {k: conv(v) for k, v in node["properties"].items()}
            out["required"] = node["required"]
        return out
    return conv(schema)


# ---------------------------------------------------------------- 설정

def guard_example() -> None:
    """추적되는 템플릿에 값이 채워지면 멈춘다. .env.example 은 커밋되는 파일이다."""
    example = HERE / ".env.example"
    if not example.exists():
        return
    for line in example.read_text(encoding="utf-8").splitlines():
        if line.startswith("GMS_API_KEY=") and line.split("=", 1)[1].strip():
            raise SystemExit(
                f"{example} 에 키가 들어 있습니다.\n"
                "  .env.example 은 git 에 추적되는 템플릿입니다. 값을 넣으면 커밋됩니다.\n"
                "  키는 .env.local 에만 두고, .env.example 의 GMS_API_KEY= 는 비워 두세요."
            )


def load_env() -> dict[str, str]:
    guard_example()
    path = HERE / ".env.local"
    if not path.exists():
        raise SystemExit(
            f"{path} 가 없습니다.\n"
            "  cp .env.example .env.local  로 만들고 GMS_API_KEY 와 GMS_BASE_URL 을 채우세요."
        )
    env: dict[str, str] = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        env[k.strip()] = v.strip().strip('"').strip("'")
    for key in ("GMS_API_KEY", "GMS_BASE_URL"):
        if not env.get(key):
            raise SystemExit(f".env.local 에 {key} 가 비어 있습니다.")
    return env


# ---------------------------------------------------------------- 호출

def gms_root(base: str) -> str:
    """GMS_BASE_URL 에서 공급자 경로 앞까지 잘라낸다. 어떤 형태로 적어도 동작한다."""
    base = base.strip().rstrip("/")
    marker = "/gmsapi"
    i = base.find(marker)
    return base[: i + len(marker)] if i >= 0 else base


def provider_of(model: str) -> str:
    m = model.lower()
    if m.startswith("claude"):
        return "anthropic"
    if m.startswith("gemini"):
        return "google"
    return "openai"


def _post(url: str, body: dict, headers: dict, timeout: float) -> dict:
    req = urllib.request.Request(
        url, data=json.dumps(body).encode("utf-8"),
        headers={"Content-Type": "application/json", **headers}, method="POST")
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def call_model(env: dict[str, str], model: str, messages: list[dict], fmt: str,
                schema: dict) -> tuple[str, dict]:
    """messages 는 OpenAI 형식으로 받고, 공급자별 형식으로 바꿔 보낸다.

    구조화 출력은 공급자마다 방식이 다르다. 비교가 공정하도록 각 플랫폼에서
    가장 강한 방식을 쓴다: OpenAI 는 json_schema strict, Anthropic 은 도구 강제,
    Google 은 responseSchema.
    """
    root = gms_root(env["GMS_BASE_URL"])
    key = env["GMS_API_KEY"]
    timeout = float(env.get("GMS_TIMEOUT", "60"))
    provider = provider_of(model)

    if provider == "openai":
        body: dict[str, Any] = {"model": model, "messages": messages}
        if fmt == "json_schema":
            body["response_format"] = {"type": "json_schema", "json_schema": {
                "name": "run_comment", "strict": True, "schema": schema}}
        elif fmt == "json_object":
            body["response_format"] = {"type": "json_object"}
        p = _post(f"{root}/api.openai.com/v1/chat/completions", body,
                  {"Authorization": f"Bearer {key}"}, timeout)
        return p["choices"][0]["message"]["content"], p.get("usage", {})

    if provider == "anthropic":
        system = "\n".join(m["content"] for m in messages if m["role"] == "system")
        turns = [{"role": m["role"], "content": m["content"]} for m in messages if m["role"] != "system"]
        body = {"model": model, "max_tokens": 2000, "system": system, "messages": turns}
        if fmt != "none":
            body["tools"] = [{"name": "emit_comment", "description": "러닝 해설을 제출한다.",
                              "input_schema": schema}]
            body["tool_choice"] = {"type": "tool", "name": "emit_comment"}
        p = _post(f"{root}/api.anthropic.com/v1/messages", body,
                  {"x-api-key": key, "anthropic-version": "2023-06-01"}, timeout)
        for block in p.get("content", []):
            if block.get("type") == "tool_use":
                return json.dumps(block["input"], ensure_ascii=False), p.get("usage", {})
        text = "".join(b.get("text", "") for b in p.get("content", []))
        return text, p.get("usage", {})

    # google
    system = "\n".join(m["content"] for m in messages if m["role"] == "system")
    contents = [{"role": "model" if m["role"] == "assistant" else "user",
                 "parts": [{"text": m["content"]}]}
                for m in messages if m["role"] != "system"]
    body = {"contents": contents, "systemInstruction": {"parts": [{"text": system}]}}
    if fmt != "none":
        body["generationConfig"] = {"responseMimeType": "application/json",
                                    "responseSchema": gemini_schema(schema)}
    p = _post(f"{root}/generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
              body, {"x-goog-api-key": key}, timeout)
    cand = p["candidates"][0]
    text = "".join(part.get("text", "") for part in cand["content"]["parts"])
    return text, p.get("usageMetadata", {})


# ---------------------------------------------------------------- 검증 (명세 §5)

NUMBER_RE = re.compile(r"\d+:\d{2}|\d+(?:\.\d+)?")

# 입력 필드 이름이 사용자 문장에 새는 것을 잡는다. 닫힌 집합이라 정규식으로 충분하다.
FIELD_RE = re.compile(
    r"\b(condition|verdict|caution|splits?|pace_summary|plan_vs_actual|pauses|meta"
    r"|hr_drift_pct|run_count|reason_keys|next_session|vs_usual|trend|zone_label"
    r"|minutes|in_range|completion_pct|distance_km|avg_hr|avg_pace|headline|sections)\b"
    r"|(?<![A-Za-z])Z[1-5](?![0-9])")


def allowed_numbers(sample: dict) -> set[str]:
    """입력에 등장하는 모든 숫자 표기. 반올림 형태도 허용한다."""
    found: set[str] = set()

    def walk(v: Any) -> None:
        if isinstance(v, dict):
            for x in v.values():
                walk(x)
        elif isinstance(v, list):
            for x in v:
                walk(x)
        elif isinstance(v, str):
            found.update(NUMBER_RE.findall(v))
        elif isinstance(v, bool):
            pass
        elif isinstance(v, (int, float)):
            found.add(str(v))
            found.add(str(abs(v)))
            found.add(str(int(round(abs(v)))))
            found.add(f"{abs(v):.1f}")

    walk(sample)
    extra = {n.lstrip("0") or "0" for n in found}
    for n in list(found):
        if re.fullmatch(r"\d+\.0", n):
            extra.add(n[:-2])
    return found | extra


def validate(sample: dict, out: Any) -> list[str]:
    """위반 목록을 돌려준다. 빈 리스트면 통과."""
    v: list[str] = []

    if not isinstance(out, dict):
        return ["출력이 JSON 객체가 아닙니다."]
    sections = out.get("sections")
    if not isinstance(sections, dict):
        return ["sections 가 없거나 객체가 아닙니다."]
    for key in ("today", "character"):
        if key not in sections:
            v.append(f"sections.{key} 키가 없습니다.")
    if not isinstance(out.get("headline"), str) or not out["headline"].strip():
        v.append("headline 이 비어 있습니다.")

    if "vs_usual" not in sample and sections.get("vs_usual") is not None:
        v.append("입력에 vs_usual 블록이 없는데 sections.vs_usual 에 값을 넣었습니다. 반드시 null 이어야 합니다.")
    if "trend" not in sample and sections.get("trend") is not None:
        v.append("입력에 trend 블록이 없는데 sections.trend 에 값을 넣었습니다. 반드시 null 이어야 합니다.")

    nxt = sample.get("next_session")
    msg = " ".join(x for x in (out.get("suggestion_reason"), out.get("suggestion_action"))
                   if isinstance(x, str)) or None
    if nxt is None and msg is not None:
        v.append("입력에 next_session 블록이 없는데 제안 문장을 썼습니다.")
    elif nxt is not None:
        if not isinstance(out.get("suggestion_action"), str) or not out["suggestion_action"].strip():
            v.append("suggestion_action 이 비어 있습니다.")
        if not nxt.get("reason_keys") and out.get("suggestion_reason"):
            v.append("next_session 에 reason_keys 가 없는데 근거절을 썼습니다.")
        mins = re.findall(r"(\d+)\s*분", msg or "")
        if mins and str(nxt["minutes"]) not in mins:
            v.append(f"제안 문장의 시간이 next_session.minutes({nxt['minutes']})와 다릅니다.")

    for key, text in sections.items():
        if isinstance(text, str) and "\n" in text:
            v.append(f"sections.{key} 안에서 줄을 바꿨습니다. 각 섹션은 한 문단이어야 합니다.")

    allowed = allowed_numbers(sample)
    texts = [out.get("headline") or ""] + [s for s in sections.values() if isinstance(s, str)]
    if msg:
        texts.append(msg)
    for t in texts:
        for n in NUMBER_RE.findall(t):
            if n not in allowed:
                v.append(f'"{n}" 는 입력에 없는 값입니다. 입력에 있는 숫자만 사용하세요.')
        for f in set(FIELD_RE.findall(t)):
            v.append(f'"{f}" 는 입력 데이터의 필드 이름입니다. 사람이 쓰는 말로 바꿔 주세요.')

    return v


def char_count(out: dict) -> int:
    parts = [out.get("headline") or ""]
    parts += [s for s in (out.get("sections") or {}).values() if isinstance(s, str)]
    parts += [out[k] for k in ("suggestion_reason", "suggestion_action")
              if isinstance(out.get(k), str)]
    return sum(len(p) for p in parts)


# ---------------------------------------------------------------- 실행

def run_one(env: dict[str, str], model: str, name: str, sample: dict, fmt: str) -> dict:
    schema = schema_for(sample)
    system = PROMPT.read_text(encoding="utf-8")
    messages = [
        {"role": "system", "content": system},
        {"role": "user", "content": json.dumps(sample, ensure_ascii=False)},
    ]

    record: dict[str, Any] = {"sample": name, "model": model, "prompt_version": PROMPT_VERSION,
                              "attempts": []}
    t0 = time.time()
    for attempt in (1, 2):
        raw, usage = call_model(env, model, messages, fmt, schema)
        try:
            out = json.loads(raw)
        except json.JSONDecodeError:
            out, violations = None, ["JSON 파싱에 실패했습니다."]
        else:
            violations = validate(sample, out)

        record["attempts"].append({"n": attempt, "violations": violations, "output": out})
        record.update(attempt=attempt, usage=usage, output=out, violations=violations)
        if not violations:
            break
        if attempt == 1:
            messages += [
                {"role": "assistant", "content": raw},
                {"role": "user", "content": "직전 응답에 문제가 있습니다.\n\n"
                                            + "\n".join(f"- {x}" for x in violations)
                                            + "\n\n같은 입력으로 다시 작성해 주세요."},
            ]

    record["elapsed_s"] = round(time.time() - t0, 1)
    record["chars"] = char_count(record["output"]) if isinstance(record.get("output"), dict) else 0
    record["passed"] = not record["violations"]
    return record


def main() -> None:
    try:
        sys.stdout.reconfigure(encoding="utf-8")  # type: ignore[attr-defined]
    except Exception:
        pass

    ap = argparse.ArgumentParser()
    ap.add_argument("--model", help=".env.local 의 GMS_MODEL 대신 쓸 모델")
    ap.add_argument("--only", help="해당 번호로 시작하는 샘플만 (예: 05)")
    args = ap.parse_args()

    env = load_env()
    models = [m.strip() for m in (args.model or env.get("GMS_MODEL", "")).split(",") if m.strip()]
    if not models:
        raise SystemExit("모델이 지정되지 않았습니다. .env.local 의 GMS_MODEL 또는 --model 을 쓰세요.")
    fmt = env.get("GMS_RESPONSE_FORMAT", "json_schema")

    paths = sorted(SAMPLES.glob("*.json"))
    if args.only:
        paths = [p for p in paths if p.stem.startswith(args.only)]
    if not paths:
        raise SystemExit("샘플이 없습니다. 먼저 python build_samples.py 를 실행하세요.")

    for model in models:
        out_dir = RESULTS / model.replace("/", "_")
        out_dir.mkdir(parents=True, exist_ok=True)
        print(f"\n=== {model} (response_format={fmt}) ===")
        print(f"{'샘플':20s} {'1회':4s} {'최종':4s} {'글자':5s} {'초':5s} 위반")
        first_pass = passed = 0

        for p in paths:
            sample = json.loads(p.read_text(encoding="utf-8"))
            try:
                rec = run_one(env, model, p.stem, sample, fmt)
            except urllib.error.HTTPError as e:
                print(f"{p.stem:20s} HTTP {e.code}: {e.read().decode('utf-8', 'replace')[:200]}")
                continue
            except Exception as e:  # noqa: BLE001
                print(f"{p.stem:20s} 호출 실패: {type(e).__name__}: {e}")
                continue

            (out_dir / f"{p.stem}.json").write_text(
                json.dumps(rec, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

            ok1 = rec["passed"] and rec["attempt"] == 1
            first_pass += ok1
            passed += rec["passed"]
            mark1 = "O" if ok1 else "X"
            mark2 = "O" if rec["passed"] else "X"
            # 1회차에 걸린 이유를 보여준다. 재시도로 통과했어도 그 이유가 모델 선정의 정보다.
            first = rec["attempts"][0]["violations"]
            note = (rec["violations"] or first or [""])[0][:70]
            print(f"{p.stem:20s} {mark1:4s} {mark2:4s} {rec['chars']:<5d} {rec['elapsed_s']:<5} {note}")

        n = len(paths)
        print(f"\n1회 통과 {first_pass}/{n} · 재시도 포함 {passed}/{n} → {out_dir}")


if __name__ == "__main__":
    main()
