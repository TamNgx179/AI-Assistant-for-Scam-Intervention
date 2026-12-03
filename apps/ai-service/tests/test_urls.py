import pytest

from ai_service.text import normalize


@pytest.mark.parametrize("text, code", [
    ("xem [LINK vietcombank-xacminh.top]", "LINK_BRAND_IMPERSONATION"),
    ("xem [LINK vietcombamk.com]", "LINK_BRAND_IMPERSONATION"),       # one letter off
    ("xem [LINK m0mo-vn.click]", "LINK_BRAND_IMPERSONATION"),          # 0 for o
    ("xem [LINK vietcombank.com.vn.xac-minh.top]", "LINK_BRAND_IMPERSONATION"),
    ("xem [LINK xn--vitcombank-9ya.com]", "LINK_PUNYCODE"),
    ("xem [LINK 192.168.4.5]", "LINK_IP_HOST"),
    ("xem [LINK bit.ly]", "LINK_SHORTENER"),
    ("xem [LINK qua-tang.click]", "LINK_RISKY_TLD"),
])
def test_suspicious_hosts(urls, text, code):
    verdict = urls.check(normalize(text, apply_mask=False).plain)
    assert code in verdict.codes
    assert verdict.risk > 0


@pytest.mark.parametrize("host", ["vietcombank.com.vn", "momo.vn", "shopee.vn", "www.google.com", "daihoc.edu.vn"])
def test_real_hosts_are_clean(urls, host):
    verdict = urls.check(f"[link {host}]")
    assert verdict.risk <= 0.05 and not verdict.codes


def test_short_brand_names_do_not_match_inside_words(urls):
    assert "LINK_BRAND_IMPERSONATION" not in urls.check("[link pacbook.com]").codes   # "acb" inside a word
