"""L1: link checks on the host name only. The platform keeps just the host of a link, as "[LINK host]"."""
from __future__ import annotations

import hashlib
import re
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np

DATA = Path(__file__).parent / "data"

_LINK_TOKEN = re.compile(r"\[link ([^\]\s]+)\]")
_BARE_HOST = re.compile(r"\b((?:[a-z0-9-]+\.)+[a-z]{2,})\b")
_IPV4 = re.compile(r"^\d{1,3}(?:\.\d{1,3}){3}$")

RISKY_TLDS = {"top", "xyz", "click", "icu", "online", "site", "club", "vip", "work", "support", "live", "shop", "info", "cc", "ml", "tk", "gq", "cf", "ga"}
SHORTENERS = {"bit.ly", "tinyurl.com", "t.co", "goo.gl", "is.gd", "cutt.ly", "rb.gy", "shorturl.at", "tiny.cc", "ow.ly", "s.id", "bom.so"}
SECOND_LEVEL = {"com", "net", "org", "gov", "edu", "co", "ac"}

# brand label -> registered domains that really belong to it
BRANDS: dict[str, set[str]] = {
    "momo": {"momo.vn", "mservice.com.vn"},
    "vietcombank": {"vietcombank.com.vn", "vietcombank.com"},
    "vcb": {"vietcombank.com.vn"},
    "techcombank": {"techcombank.com.vn", "techcombank.com"},
    "mbbank": {"mbbank.com.vn"},
    "bidv": {"bidv.com.vn"},
    "vietinbank": {"vietinbank.vn"},
    "agribank": {"agribank.com.vn"},
    "acb": {"acb.com.vn"},
    "tpbank": {"tpb.vn", "tpbank.com.vn"},
    "vpbank": {"vpbank.com.vn"},
    "sacombank": {"sacombank.com.vn", "sacombank.com"},
    "vneid": {"vneid.gov.vn"},
    "shopee": {"shopee.vn", "shopee.com"},
    "lazada": {"lazada.vn"},
    "tiki": {"tiki.vn"},
    "zalopay": {"zalopay.vn"},
    "viettel": {"viettel.com.vn", "viettel.vn"},
    "facebook": {"facebook.com", "fb.com", "fb.me"},
    "zalo": {"zalo.me", "zalo.vn"},
    "buudien": {"vnpost.vn"},
    "vnpost": {"vnpost.vn"},
    "evn": {"evn.com.vn"},
    "dienluc": {"evn.com.vn"},
    "bhxh": {"baohiemxahoi.gov.vn"},
    "ghtk": {"giaohangtietkiem.vn"},
    "ghn": {"ghn.vn"},
}
TRUSTED = {"google.com", "youtube.com", "facebook.com", "zalo.me", "wikipedia.org", "gov.vn", "vnexpress.net", "tuoitre.vn", "thanhnien.vn"}
# Look-alike digits used in place of letters.
_HOMOGLYPHS = str.maketrans({"0": "o", "1": "l", "3": "e", "5": "s", "4": "a", "7": "t"})


@dataclass
class UrlVerdict:
    risk: float = 0.0
    codes: set[str] = field(default_factory=set)
    hosts: list[str] = field(default_factory=list)


def _registered_domain(host: str) -> str:
    labels = host.split(".")
    if len(labels) >= 3 and labels[-2] in SECOND_LEVEL and len(labels[-1]) == 2:
        return ".".join(labels[-3:])
    return ".".join(labels[-2:])


def _distance(a: str, b: str) -> int:
    previous = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        current = [i]
        for j, cb in enumerate(b, 1):
            current.append(min(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + (ca != cb)))
        previous = current
    return previous[-1]


def digest(host: str) -> int:
    """8-byte hash of a host. 400k hosts then cost about 3 MB instead of about 40 MB as Python strings."""
    return int.from_bytes(hashlib.blake2b(host.lower().encode(), digest_size=8).digest(), "big")


class BlockList:
    """Known bad hosts: a sorted array of hashes (models/blocklist.npy, built by scripts/update_blocklist.py)
    plus the hand-kept entries in data/blocklist.txt. A host is blocked if it or a parent domain is listed."""

    def __init__(self, hashes: np.ndarray | None = None, extra: set[str] | None = None) -> None:
        self._hashes = np.sort(hashes) if hashes is not None and hashes.size else np.empty(0, dtype=np.uint64)
        self._extra = extra or set()

    @staticmethod
    def load(model_dir: Path | None = None) -> "BlockList":
        extra: set[str] = set()
        manual = DATA / "blocklist.txt"
        if manual.exists():
            extra = {l.strip().lower() for l in manual.read_text(encoding="utf-8").splitlines() if l.strip() and not l.startswith("#")}
        hashes = None
        if model_dir and (model_dir / "blocklist.npy").exists():
            hashes = np.load(model_dir / "blocklist.npy")
        return BlockList(hashes, extra)

    def __len__(self) -> int:
        return int(self._hashes.size) + len(self._extra)

    def contains(self, host: str) -> bool:
        labels = host.lower().strip(".").split(".")
        for i in range(len(labels) - 1):                 # host, then each parent, never a bare TLD
            candidate = ".".join(labels[i:])
            if candidate in self._extra:
                return True
            if self._hashes.size:
                h = np.uint64(digest(candidate))
                pos = int(np.searchsorted(self._hashes, h))
                if pos < self._hashes.size and self._hashes[pos] == h:
                    return True
        return False


# Words that real brands rarely put in their domain but phishing kits do.
_PHISHING_WORDS = re.compile(
    r"xac-?minh|xac-?thuc|cap-?nhat|sinh-?trac|khieu-?nai|ho-?tro|qua-?tang|uu-?dai|nhan-?thuong|trung-?thuong|"
    r"ngan-?hang|nganhang|dinh-?danh|khoa-?tai-?khoan|mo-?khoa|verify|secure-?login|account-?update|appeal|support-?center"
)


class UrlChecker:
    def __init__(self, blocklist: BlockList | None = None) -> None:
        self._blocklist = blocklist or BlockList.load()

    @staticmethod
    def hosts(plain: str) -> list[str]:
        found = _LINK_TOKEN.findall(plain)
        remainder = _LINK_TOKEN.sub(" ", plain)
        found += [h for h in _BARE_HOST.findall(remainder) if not h.replace(".", "").isdigit() or _IPV4.match(h)]
        return list(dict.fromkeys(found))

    def check_host(self, host: str) -> tuple[float, set[str]]:
        host = host.lower().strip(".")
        if self._blocklist.contains(host):
            return 1.0, {"LINK_BLOCKLISTED"}
        registered = _registered_domain(host)
        if registered in TRUSTED or any(registered in owned for owned in BRANDS.values()):
            return 0.0, set()

        risk, codes = 0.05, set()          # an unknown link is mildly interesting, nothing more
        labels = host.split(".")
        if _IPV4.match(host):
            return 0.7, {"LINK_IP_HOST"}
        if "xn--" in host:
            risk, codes = max(risk, 0.6), codes | {"LINK_PUNYCODE"}
        if host in SHORTENERS:
            risk, codes = max(risk, 0.4), codes | {"LINK_SHORTENER"}
        if labels[-1] in RISKY_TLDS:
            risk, codes = max(risk, 0.5), codes | {"LINK_RISKY_TLD"}
        if len(labels) >= 5:
            risk, codes = max(risk, 0.25), codes | {"LINK_DEEP_SUBDOMAIN"}
        if host.count("-") >= 3:
            risk, codes = max(risk, 0.25), codes | {"LINK_MANY_HYPHENS"}

        if _PHISHING_WORDS.search(host):
            risk, codes = max(risk, 0.6), codes | {"LINK_PHISHING_WORDS"}

        # Brand names inside a domain that is not the brand's own.
        pieces = [p for label in labels[:-1] for p in re.split(r"[-]", label)]
        for brand in BRANDS:
            for label in labels[:-1] + pieces:
                folded = label.translate(_HOMOGLYPHS)
                # Short brands (acb, vcb) only count as a whole label: as a substring they hit ordinary words.
                inside = brand in folded if len(brand) >= 4 else brand == folded
                if inside or (len(brand) >= 5 and len(folded) >= 5 and _distance(brand, folded) <= 1):
                    risk, codes = max(risk, 0.9), codes | {"LINK_BRAND_IMPERSONATION"}
        return risk, codes

    def check(self, plain: str) -> UrlVerdict:
        verdict = UrlVerdict()
        for host in self.hosts(plain):
            risk, codes = self.check_host(host)
            verdict.hosts.append(host)
            verdict.risk = max(verdict.risk, risk)
            verdict.codes |= codes
        return verdict
