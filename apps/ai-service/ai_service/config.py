"""Settings read from environment variables (names only in .env.example, never values)."""
from __future__ import annotations

import os
from dataclasses import dataclass
from pathlib import Path

SERVICE_ROOT = Path(__file__).resolve().parents[1]


def _bool(name: str, default: bool) -> bool:
    value = os.environ.get(name)
    return default if value is None else value.strip().lower() in {"1", "true", "yes", "on"}


@dataclass(frozen=True)
class Settings:
    host: str
    port: int
    model_dir: Path
    enable_fast_model: bool
    max_workers: int
    max_queue: int
    model_budget_ms: int
    log_level: str
    enable_llm_tagger: bool = False
    use_self_lines: bool = False
    enable_tactic_model: bool = True
    tactic_weight_scale: float = 0.5
    openai_api_key: str = ""
    llm_model: str = "gpt-4o-mini"
    llm_timeout_ms: int = 2000
    llm_base_url: str = "https://api.openai.com/v1"

    @staticmethod
    def from_env() -> "Settings":
        return Settings(
            host=os.environ.get("AI_SERVICE_HOST", "127.0.0.1"),
            port=int(os.environ.get("AI_SERVICE_PORT", "50051")),
            model_dir=Path(os.environ.get("AI_MODEL_DIR", str(SERVICE_ROOT / "models"))),
            enable_fast_model=_bool("AI_ENABLE_FAST_MODEL", True),
            max_workers=int(os.environ.get("AI_MAX_WORKERS", "4")),
            max_queue=int(os.environ.get("AI_MAX_QUEUE", "64")),
            model_budget_ms=int(os.environ.get("AI_MODEL_BUDGET_MS", "1500")),
            log_level=os.environ.get("AI_LOG_LEVEL", "INFO"),
            enable_llm_tagger=_bool("AI_ENABLE_LLM_TAGGER", False),
            use_self_lines=_bool("AI_USE_SELF_LINES", False),
            enable_tactic_model=_bool("AI_ENABLE_TACTIC_MODEL", True),
            tactic_weight_scale=float(os.environ.get("AI_TACTIC_WEIGHT_SCALE", "0.5")),
            openai_api_key=os.environ.get("OPENAI_API_KEY", ""),
            llm_model=os.environ.get("AI_LLM_MODEL", "gpt-4o-mini"),
            llm_timeout_ms=int(os.environ.get("AI_LLM_TIMEOUT_MS", "2000")),
            llm_base_url=os.environ.get("AI_LLM_BASE_URL", "https://api.openai.com/v1"),
        )
