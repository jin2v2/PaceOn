"""results/ 를 읽어 모델별 출력을 나란히 보는 HTML 한 장을 만든다.

    python build_report.py          # report.html 생성

표준 라이브러리만 쓴다. 블라인드 모드가 있어 모델 이름을 가리고 문체만 보고 고를 수 있다.
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
RESULTS = HERE / "results"
SAMPLES = HERE / "samples"
OUT = HERE / "report.html"

SECTION_LABELS = [("today", "오늘"), ("character", "이번 러닝의 특징"),
                  ("vs_usual", "평소와 비교"), ("trend", "기록 변화")]

SAMPLE_PURPOSE = {
    "01-as-planned": "기본 동작",
    "02-too-fast": "부정적 판정의 톤",
    "03-incomplete": "훈계하지 않는지",
    "04-free-run": "계획 대비 서술을 안 하는지",
    "05-first-run": "평소·추세 섹션이 비는지",
    "06-second-run": "1회 데이터로 습관을 단정하지 않는지",
    "07-no-hr": "심박을 언급하지 않는지",
    "08-condition-high": "의료 조언으로 번지지 않는지",
    "09-retest-due": "제안 문장이 비는지",
}


def collect() -> dict:
    models, samples = [], {}
    for d in sorted(RESULTS.iterdir()):
        if not d.is_dir():
            continue
        recs = sorted(d.glob("*.json"))
        if not recs:
            continue
        models.append(d.name)
        for f in recs:
            r = json.loads(f.read_text(encoding="utf-8"))
            samples.setdefault(f.stem, {})[d.name] = {
                "output": r.get("output"),
                "passed": r.get("passed"),
                "attempt": r.get("attempt"),
                "chars": r.get("chars"),
                "elapsed": r.get("elapsed_s"),
                "first_violations": (r.get("attempts") or [{}])[0].get("violations", []),
            }

    blocks = {}
    for p in sorted(SAMPLES.glob("*.json")):
        s = json.loads(p.read_text(encoding="utf-8"))
        blocks[p.stem] = [k for k in ("plan_vs_actual", "pauses", "vs_usual", "trend", "next_session") if k in s]

    totals = {}
    for m in models:
        rows = [samples[s][m] for s in samples if m in samples[s]]
        n = len(rows) or 1
        totals[m] = {
            "first": sum(1 for r in rows if r["passed"] and r["attempt"] == 1),
            "n": len(rows),
            "chars": round(sum(r["chars"] for r in rows) / n),
            "secs": round(sum(r["elapsed"] for r in rows) / n, 1),
        }
    return {"models": models, "samples": samples, "blocks": blocks, "totals": totals,
            "purpose": SAMPLE_PURPOSE, "sections": SECTION_LABELS}


TEMPLATE = """<title>러닝 코멘트 모델 비교</title>
<link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=IBM+Plex+Sans+KR:wght@400;500;600&family=IBM+Plex+Mono:wght@400;500&display=swap">
<style>
  :root{
    --ground:#F1F4F4; --surface:#FFFFFF; --raised:#F7F9F9;
    --ink:#131A1C; --muted:#5B6A6E; --faint:#8A989C;
    --line:#DCE3E4; --line-strong:#C3CDCF;
    --accent:#0B6E57; --accent-soft:#E2F0EB;
    --warn:#A8500B; --warn-soft:#F7EBDF;
    --sans:"IBM Plex Sans KR",system-ui,-apple-system,"Malgun Gothic",sans-serif;
    --mono:"IBM Plex Mono",ui-monospace,Menlo,monospace;
  }
  @media (prefers-color-scheme:dark){
    :root:not([data-theme="light"]){
      --ground:#0E1213; --surface:#161C1E; --raised:#1D2426;
      --ink:#E6ECEC; --muted:#9AA9AD; --faint:#6E7C80;
      --line:#283134; --line-strong:#3A4548;
      --accent:#43BE99; --accent-soft:#12312A;
      --warn:#E0954A; --warn-soft:#33240F;
    }
  }
  :root[data-theme="dark"]{
    --ground:#0E1213; --surface:#161C1E; --raised:#1D2426;
    --ink:#E6ECEC; --muted:#9AA9AD; --faint:#6E7C80;
    --line:#283134; --line-strong:#3A4548;
    --accent:#43BE99; --accent-soft:#12312A;
    --warn:#E0954A; --warn-soft:#33240F;
  }
  *{box-sizing:border-box}
  body{margin:0;background:var(--ground);color:var(--ink);font-family:var(--sans);line-height:1.65;
       -webkit-font-smoothing:antialiased}
  .wrap{max-width:1500px;margin:0 auto;padding-inline:16px;padding-block:28px 64px}
  h1{font-size:1.5rem;font-weight:600;margin:0 0 4px;letter-spacing:-.01em;text-wrap:balance}
  .sub{color:var(--muted);font-size:.85rem;margin:0 0 24px}
  .eyebrow{font-family:var(--mono);font-size:.68rem;letter-spacing:.09em;text-transform:uppercase;
           color:var(--faint);margin:0 0 8px}

  table.totals{width:100%;border-collapse:collapse;font-size:.85rem;margin-bottom:8px}
  table.totals th{text-align:left;font-weight:500;color:var(--muted);font-size:.72rem;
    letter-spacing:.06em;text-transform:uppercase;padding:0 12px 8px 0;border-bottom:1px solid var(--line)}
  table.totals td{padding:9px 12px 9px 0;border-bottom:1px solid var(--line);
    font-variant-numeric:tabular-nums}
  table.totals td.name{font-family:var(--mono);font-size:.8rem}
  .scroller{overflow-x:auto}

  .controls{display:flex;flex-wrap:wrap;gap:8px;align-items:center;margin:28px 0 18px;
            padding-top:20px;border-top:1px solid var(--line)}
  button.chip{font:inherit;font-size:.8rem;padding:6px 11px;border-radius:999px;cursor:pointer;
    border:1px solid var(--line-strong);background:var(--surface);color:var(--muted);transition:.12s}
  button.chip:hover{border-color:var(--accent);color:var(--ink)}
  button.chip[aria-pressed="true"]{background:var(--accent);border-color:var(--accent);color:#fff}
  button.chip:focus-visible{outline:2px solid var(--accent);outline-offset:2px}
  .spacer{flex:1 1 auto;min-width:8px}
  .purpose{font-size:.82rem;color:var(--muted);margin:0 0 4px}
  .purpose b{color:var(--ink);font-weight:500}
  .blocks{font-family:var(--mono);font-size:.7rem;color:var(--faint);margin:0 0 20px}

  .grid{display:grid;gap:14px;grid-template-columns:repeat(auto-fit,minmax(310px,1fr))}
  .col{background:var(--surface);border:1px solid var(--line);border-radius:10px;overflow:hidden;
       display:flex;flex-direction:column}
  .col > header{padding:11px 14px;border-bottom:1px solid var(--line);background:var(--raised);
       display:flex;align-items:baseline;gap:8px;flex-wrap:wrap}
  .model{font-family:var(--mono);font-size:.78rem;font-weight:500}
  .stat{font-family:var(--mono);font-size:.7rem;color:var(--faint);font-variant-numeric:tabular-nums}
  .flag{font-size:.68rem;padding:2px 7px;border-radius:4px;font-weight:500}
  .flag.ok{background:var(--accent-soft);color:var(--accent)}
  .flag.retry{background:var(--warn-soft);color:var(--warn)}
  .body{padding:14px;display:flex;flex-direction:column;gap:14px;flex:1}
  .headline{font-size:1rem;font-weight:600;line-height:1.45;margin:0;text-wrap:balance}
  .sec{display:flex;flex-direction:column;gap:3px}
  .sec .lab{font-family:var(--mono);font-size:.66rem;letter-spacing:.07em;text-transform:uppercase;
            color:var(--faint)}
  .sec p{margin:0;font-size:.88rem}
  .sec.empty p{color:var(--faint);font-style:italic}
  .sugg{margin-top:auto;padding:11px 12px;border-radius:8px;background:var(--accent-soft);
        color:var(--ink);font-size:.88rem}
  .sugg.none{background:transparent;border:1px dashed var(--line-strong);color:var(--faint);font-style:italic}
  .viol{margin:0;padding:9px 12px;background:var(--warn-soft);color:var(--warn);font-size:.76rem;
        border-top:1px solid var(--line)}
  @media (prefers-reduced-motion:reduce){*{transition:none!important}}
</style>

<div class="wrap">
  <p class="eyebrow">PaceOn · AI 코멘트 Phase 1</p>
  <h1>러닝 코멘트 모델 비교</h1>
  <p class="sub">같은 입력 9건을 네 모델에 동일 조건으로 넣은 결과입니다. 프롬프트 v0.1.</p>

  <div class="scroller">
    <table class="totals">
      <thead><tr><th>모델</th><th>1회 통과</th><th>평균 글자</th><th>평균 초</th></tr></thead>
      <tbody id="totals"></tbody>
    </table>
  </div>

  <div class="controls" id="samplebar"></div>
  <div class="controls" style="border:0;padding-top:0;margin-top:0">
    <span class="spacer"></span>
    <button class="chip" id="blind" aria-pressed="false">모델 이름 가리기</button>
  </div>

  <p class="purpose" id="purpose"></p>
  <p class="blocks" id="blocks"></p>
  <div class="grid" id="grid"></div>
</div>

<script>
const DATA = __DATA__;
let current = Object.keys(DATA.samples).sort()[0];
let blind = false;
const ALIAS = {};
DATA.models.forEach((m, i) => ALIAS[m] = "모델 " + "ABCDEFGH"[i]);

const esc = s => String(s).replace(/[&<>]/g, c => ({"&":"&amp;","<":"&lt;",">":"&gt;"}[c]));

function renderTotals(){
  document.getElementById("totals").innerHTML = DATA.models.map(m => {
    const t = DATA.totals[m];
    return `<tr><td class="name">${esc(blind ? ALIAS[m] : m)}</td>`
      + `<td>${t.first}/${t.n}</td><td>${t.chars}</td><td>${t.secs}</td></tr>`;
  }).join("");
}

function renderBar(){
  document.getElementById("samplebar").innerHTML = Object.keys(DATA.samples).sort().map(s =>
    `<button class="chip" data-s="${esc(s)}" aria-pressed="${s === current}">${esc(s.slice(0, 2))}</button>`
  ).join("");
}

function renderGrid(){
  document.getElementById("purpose").innerHTML =
    `<b>${esc(current)}</b> — ${esc(DATA.purpose[current] || "")}`;
  const b = DATA.blocks[current] || [];
  document.getElementById("blocks").textContent =
    "입력 블록: " + (b.length ? b.join(" · ") : "없음");

  document.getElementById("grid").innerHTML = DATA.models.map(m => {
    const r = (DATA.samples[current] || {})[m];
    if (!r) return "";
    const o = r.output || {};
    const sec = (DATA.sections).map(([k, label]) => {
      const v = (o.sections || {})[k];
      return `<div class="sec${v ? "" : " empty"}"><span class="lab">${esc(label)}</span>`
        + `<p>${v ? esc(v) : "— 비어 있음 —"}</p></div>`;
    }).join("");
    const parts = [o.suggestion_reason, o.suggestion_action].filter(Boolean);
    const sg = parts.length
      ? `<div class="sugg">${esc(parts.join(" "))}</div>`
      : `<div class="sugg none">제안 없음</div>`;
    const flag = r.attempt === 1
      ? `<span class="flag ok">1회 통과</span>`
      : `<span class="flag retry">재시도 ${r.attempt}회</span>`;
    const viol = (r.first_violations || []).length
      ? `<p class="viol">1회차: ${esc(r.first_violations[0])}</p>` : "";
    return `<article class="col"><header>`
      + `<span class="model">${esc(blind ? ALIAS[m] : m)}</span>${flag}`
      + `<span class="stat">${r.chars}자 · ${r.elapsed}초</span></header>`
      + `<div class="body"><p class="headline">${esc(o.headline || "—")}</p>${sec}${sg}</div>${viol}</article>`;
  }).join("");
}

function renderAll(){ renderTotals(); renderBar(); renderGrid(); }

document.getElementById("samplebar").addEventListener("click", e => {
  const b = e.target.closest("button[data-s]");
  if (!b) return;
  current = b.dataset.s;
  renderAll();
});
document.getElementById("blind").addEventListener("click", e => {
  blind = !blind;
  e.currentTarget.setAttribute("aria-pressed", String(blind));
  e.currentTarget.textContent = blind ? "모델 이름 보이기" : "모델 이름 가리기";
  renderAll();
});
renderAll();
</script>
"""


def main() -> None:
    try:
        sys.stdout.reconfigure(encoding="utf-8")  # type: ignore[attr-defined]
    except Exception:
        pass
    data = collect()
    if not data["models"]:
        raise SystemExit("results/ 가 비어 있습니다. 먼저 python run_eval.py 를 실행하세요.")
    html = TEMPLATE.replace("__DATA__", json.dumps(data, ensure_ascii=False))
    OUT.write_text(html, encoding="utf-8")
    print(f"모델 {len(data['models'])}개 · 샘플 {len(data['samples'])}건 → {OUT}")


if __name__ == "__main__":
    main()
