import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
for path in (ROOT, ROOT / "gen"):
    sys.path.insert(0, str(path))

from ai_service.config import Settings  # noqa: E402
from ai_service.detector import Detector  # noqa: E402
from ai_service.rules import RuleEngine  # noqa: E402
from ai_service.urls import UrlChecker  # noqa: E402


@pytest.fixture(scope="session")
def engine() -> RuleEngine:
    return RuleEngine()


@pytest.fixture(scope="session")
def urls() -> UrlChecker:
    return UrlChecker()


@pytest.fixture(scope="session")
def rules_only() -> Detector:
    """No learned models, so tests do not depend on files under models/."""
    return Detector(Settings.from_env(), RuleEngine(), UrlChecker(), None)
