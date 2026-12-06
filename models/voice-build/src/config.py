"""config/*.yaml 로딩과 검증.

정책값은 코드에 하드코딩하지 않는다. 여기서만 읽는다.
"""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import Any

import yaml

ROOT = Path(__file__).resolve().parent.parent
CONFIG_DIR = ROOT / "config"
SCRIPTS_DIR = ROOT / "scripts"

LANGS = ("ko", "en")

# 프롬프트에 들어가면 안 되는 표현. 성격/감정은 Script Bank 문구가 담당한다.
_FORBIDDEN_KO = (
    # 감정
    "불안", "무심", "격려", "다정", "냉정", "화난", "슬픈", "기쁜", "긴장",
    "짜증", "우울", "친절",
    # 성격 — 캐릭터 성격은 Script Bank 문구가 담당한다
    "장난기", "호기심", "얌전", "새침", "도도", "씩씩", "활발", "발랄",
    "성격", "느껴지", "묻어나",
    # 연기 지시 — 음색이 아니라 연기를 시키면 클립마다 톤이 흔들린다
    "연기", "말고", "~척", "흉내",
)
_FORBIDDEN_EN = (
    "anxious", "indifferent", "encouraging", "cheerful", "sad", "angry",
    "nervous", "kind", "warm-hearted", "cold-hearted", "friendly", "emotional",
    "confident", "shy", "playful", "curious", "mischievous", "personality",
    "acting", "pretend", "act like", "don't ",
)


def _load(path: Path) -> dict[str, Any]:
    if not path.exists():
        raise SystemExit(f"config 없음: {path}")
    with path.open(encoding="utf-8") as f:
        return yaml.safe_load(f) or {}


@dataclass(frozen=True)
class Voice:
    voice_id: str
    spec: dict[str, str]
    prompt_ko: str
    prompt_en: str
    n: int
    language: str
    reference_line: str
    compare_with: tuple[str, ...]
    fallback_axis: str | None

    def prompt(self, lang: str) -> str:
        if lang not in LANGS:
            raise SystemExit(f"지원하지 않는 프롬프트 언어: {lang} (가능: {', '.join(LANGS)})")
        return self.prompt_ko if lang == "ko" else self.prompt_en

    @property
    def spec_summary(self) -> str:
        s = self.spec
        return (f"{s.get('gender','')}/{s.get('age','')} 피치={s.get('pitch','')} "
                f"속도={s.get('rate','')} 질감={s.get('texture','')} 울림={s.get('resonance','')}")


@dataclass(frozen=True)
class ProbeLine:
    key: str
    event: str
    text: str


@dataclass(frozen=True)
class Config:
    audio: dict[str, Any]
    models: dict[str, Any]
    voices: dict[str, Voice]
    probes: tuple[ProbeLine, ...]
    # script_bank.yaml 의 meta.voice. 합성 시 --voice 를 생략하면 이 값을 쓴다.
    bank_voice: str | None

    @property
    def sample_rate(self) -> int:
        return int(self.audio["master"]["sample_rate"])

    @property
    def channels(self) -> int:
        return int(self.audio["master"]["channels"])

    @property
    def qc(self) -> dict[str, Any]:
        return self.audio["qc"]

    @property
    def ff_timeout(self) -> int:
        return int(self.audio["ffmpeg"]["timeout_sec"])

    def path(self, key: str) -> Path:
        p = Path(self.models["paths"][key])
        return p if p.is_absolute() else (ROOT / p).resolve()

    def voice(self, voice_id: str) -> Voice:
        if voice_id not in self.voices:
            raise SystemExit(
                f"음색 '{voice_id}' 없음. 가능: {', '.join(sorted(self.voices))}")
        return self.voices[voice_id]

    def probe(self, key: str) -> ProbeLine:
        for p in self.probes:
            if p.key == key:
                return p
        raise SystemExit(
            f"대사 '{key}' 없음. 가능: {', '.join(p.key for p in self.probes)}")


def _check_prompt(vid: str, lang: str, text: str) -> None:
    if not text or not text.strip():
        raise SystemExit(f"{vid}: prompt_{lang} 가 비어 있습니다.")
    low = text.lower()
    hits = [w for w in _FORBIDDEN_KO if w in text]
    hits += [w for w in _FORBIDDEN_EN if w in low]
    if hits:
        raise SystemExit(
            f"{vid}.prompt_{lang} 에 성격/감정 표현이 있습니다 -> {hits}\n"
            f"  프롬프트에는 성별·나이·피치·속도·질감·울림만 넣습니다.\n"
            f"  캐릭터 성격은 Script Bank 문구가 담당합니다."
        )


def load() -> Config:
    audio = _load(CONFIG_DIR / "audio_policy.yaml")
    models = _load(CONFIG_DIR / "models.yaml")
    personas = _load(CONFIG_DIR / "personas.yaml")
    bank = _load(SCRIPTS_DIR / "script_bank.yaml")

    defaults = personas.get("defaults", {})
    raw = personas.get("voices") or {}
    if not raw:
        raise SystemExit("personas.yaml 에 voices 항목이 없습니다.")

    voices: dict[str, Voice] = {}
    for vid, v in raw.items():
        for lang in LANGS:
            _check_prompt(vid, lang, v.get(f"prompt_{lang}", ""))
        voices[vid] = Voice(
            voice_id=vid,
            spec=v.get("spec", {}),
            prompt_ko=v["prompt_ko"].strip(),
            prompt_en=v["prompt_en"].strip(),
            n=int(v.get("n", defaults.get("n", 8))),
            language=v.get("language", defaults.get("language", "Korean")),
            reference_line=v.get("reference_line", defaults.get("reference_line", "medium")),
            compare_with=tuple(v.get("compare_with", [])),
            fallback_axis=v.get("fallback_axis"),
        )

    for vid, v in voices.items():
        for other in v.compare_with:
            if other not in voices:
                raise SystemExit(f"{vid}.compare_with 에 없는 음색: {other}")

    probe_raw = bank.get("design_probe") or {}
    missing = [k for k in ("short", "medium", "long") if k not in probe_raw]
    if missing:
        raise SystemExit(
            f"script_bank.yaml 의 design_probe 에 {missing} 가 없습니다.\n"
            f"  짧은/중간/긴 문장 3개가 모두 필요합니다."
        )
    # short/medium/long 은 필수, 그 외 키(numeric 등)는 있으면 함께 쓴다.
    extra = [k for k in probe_raw if k not in ("short", "medium", "long")]
    probes = []
    for key in ("short", "medium", "long", *sorted(extra)):
        item = probe_raw[key]
        text = str(item["text"]).strip()
        # 동적 수치는 음성에 넣지 않는다. 수치는 앱 화면이 담당한다.
        if any(ch.isdigit() for ch in text):
            raise SystemExit(
                f"design_probe.{key} 에 숫자가 있습니다: {text}\n"
                f"  스크립트 문장에 동적 수치를 넣지 않습니다."
            )
        probes.append(ProbeLine(key=key, event=str(item.get("event", "")), text=text))

    for v in voices.values():
        if v.reference_line not in [p.key for p in probes]:
            raise SystemExit(
                f"{v.voice_id}.reference_line='{v.reference_line}' 이 design_probe 에 없습니다.")

    bank_voice = (bank.get("meta") or {}).get("voice")
    if bank_voice and bank_voice not in voices:
        raise SystemExit(
            f"script_bank.yaml 의 meta.voice='{bank_voice}' 가 personas.yaml 에 없습니다.\n"
            f"  사용 가능: {', '.join(sorted(voices))}")

    return Config(audio=audio, models=models, voices=voices,
                  probes=tuple(probes), bank_voice=bank_voice)
