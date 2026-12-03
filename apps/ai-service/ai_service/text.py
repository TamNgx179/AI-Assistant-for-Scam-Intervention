"""Text preparation shared by the rules, the fast model and the tactic model.

`mask` is a port of the platform's TextMasking (common/text/TextMasking.java). The platform already
masks chat and assistant text; masking again here is a safety net for fields it does not mask
(e.g. the transfer note) and is a no-op on text that is already masked.
"""
from __future__ import annotations

import re
import unicodedata
from dataclasses import dataclass

_EMAIL = re.compile(r"[\w.%+\-]+@[\w.\-]+\.[^\W\d_]{2,}")
_URL = re.compile(r"\b(https?://)?((?:[a-z0-9-]+\.)+[a-z]{2,})(/[^\s]*)?", re.IGNORECASE)
_DIGITS = re.compile(r"[0-9](?:[ .\-]?[0-9]){8,}")
_TOKEN = re.compile(r"\[(?:LINK [^\]\s]+|SO|EMAIL)\]")


def _mask_segment(text: str) -> str:
    text = _EMAIL.sub("[EMAIL]", text)

    def link(match: re.Match[str]) -> str:
        looks_like_link = bool(match.group(1) or match.group(3) or match.group(2).lower().startswith("www."))
        return f"[LINK {match.group(2).lower()}]" if looks_like_link else match.group(0)

    text = _URL.sub(link, text)
    return _DIGITS.sub("[SO]", text)


def mask(text: str | None) -> str:
    """Same output as the platform's masking; tokens that are already masked are left alone."""
    if not text:
        return ""
    out: list[str] = []
    last = 0
    for token in _TOKEN.finditer(text):
        out.append(_mask_segment(text[last:token.start()]))
        out.append(token.group(0))
        last = token.end()
    out.append(_mask_segment(text[last:]))
    return "".join(out)


_TEENCODE = {
    # A bare "k" is left alone on purpose: it also means "nghìn" in amounts ("500 k").
    "ko": "khong", "hok": "khong", "khg": "khong",
    "dc": "duoc", "j": "gi", "ntn": "nhu the nao", "trc": "truoc",
    "sdt": "so dien thoai", "mk": "mat khau", "tk": "tai khoan", "stk": "so tai khoan",
    "ck": "chuyen khoan", "vs": "voi", "gd": "giao dich", "ib": "nhan tin",
    "bik": "biet", "wa": "qua", "z": "vay",
}
_TEENCODE_RE = re.compile(r"\b(" + "|".join(sorted(map(re.escape, _TEENCODE), key=len, reverse=True)) + r")\b")

# Obfuscations scammers use to slip past keyword filters.
_OBFUSCATION = [
    (re.compile(r"\bo[\s.\-_*]{1,2}t[\s.\-_*]{1,2}p\b"), "otp"),
    (re.compile(r"\b0tp\b"), "otp"),
    (re.compile(r"\bs[\s.\-_*]t[\s.\-_*]k\b"), "stk"),
    (re.compile(r"\bc[\s.\-_*]k\b"), "ck"),
]
_REPEATED = re.compile(r"([^\W\d_])\1{2,}")
_SPACES = re.compile(r"\s+")


def strip_diacritics(text: str) -> str:
    decomposed = unicodedata.normalize("NFD", text.replace("đ", "d").replace("Đ", "D"))
    return unicodedata.normalize("NFC", "".join(c for c in decomposed if unicodedata.category(c) != "Mn"))


@dataclass(frozen=True)
class Normalized:
    original: str   # NFC, as received (after masking)
    plain: str      # lower-case, no diacritics, de-obfuscated, teencode expanded: what rules and L2 read


def normalize(text: str | None, *, apply_mask: bool = True) -> Normalized:
    raw = unicodedata.normalize("NFC", text or "")
    if apply_mask:
        raw = mask(raw)
    lowered = strip_diacritics(raw.lower())
    # Masked tokens such as "[link ck.vn]" must not be rewritten (the host is not teencode).
    parts = _LOWER_TOKEN.split(lowered)
    plain = "".join(part if _LOWER_TOKEN.fullmatch(part) else _clean(part) for part in parts)
    return Normalized(original=raw, plain=_SPACES.sub(" ", plain).strip())


_LOWER_TOKEN = re.compile(r"(\[(?:link [^\]\s]+|so|email)\])")


def _clean(segment: str) -> str:
    for pattern, replacement in _OBFUSCATION:
        segment = pattern.sub(replacement, segment)
    segment = _REPEATED.sub(r"\1", segment)
    return _TEENCODE_RE.sub(lambda m: _TEENCODE[m.group(1)], segment)
