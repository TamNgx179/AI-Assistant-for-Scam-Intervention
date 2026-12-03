"""Round-2 L1 changes: blocklist, phishing words in hosts, raw-text rules, wider negation, new rule codes."""
import numpy as np
import pytest

from ai_service.text import normalize
from ai_service.urls import BlockList, UrlChecker, digest


def codes(engine, text: str) -> set[str]:
    n = normalize(text)
    return {h.code for h in engine.match(n.plain, n.original.lower())}


# ---- blocklist

def test_blocklist_matches_host_and_parent_domains():
    checker = UrlChecker(BlockList(np.array([digest("evil-site.com")], dtype=np.uint64)))
    assert "LINK_BLOCKLISTED" in checker.check("[link evil-site.com]").codes
    assert "LINK_BLOCKLISTED" in checker.check("[link login.evil-site.com]").codes
    assert "LINK_BLOCKLISTED" not in checker.check("[link evil-site.org]").codes


def test_blocklist_never_matches_a_bare_tld():
    checker = UrlChecker(BlockList(np.array([digest("com")], dtype=np.uint64)))
    assert "LINK_BLOCKLISTED" not in checker.check("[link example.com]").codes


def test_manual_blocklist_entries():
    checker = UrlChecker(BlockList(extra={"bad.vn"}))
    assert checker.check("[link x.bad.vn]").risk == 1.0


@pytest.mark.parametrize("host", ["ngan-hang-sinhtrachoc.vip", "meta-support-appeal.com", "ansinh-hotro.net"])
def test_phishing_words_in_hosts(urls, host):
    assert "LINK_PHISHING_WORDS" in urls.check(f"[link {host}]").codes


# ---- diacritic-aware rules

def test_secrecy_toward_parents_uses_the_accented_text(engine):
    assert "SECRECY" in codes(engine, "Chuyển giúp mẹ nhé, đừng nói bố")
    assert "SECRECY" not in codes(engine, "Bỏ qua đi, không sao đâu")   # "bỏ" is not "bố"


def test_money_amount_rule_does_not_fire_on_chuyen_gia(engine):
    assert "MONEY_REQUEST" in codes(engine, "Anh chuyển 5 triệu cho em nhé")
    assert "MONEY_REQUEST" not in codes(engine, "Chuyên gia nói 5 triệu là đủ")


# ---- wider negation

@pytest.mark.parametrize("text", [
    "Không ai được yêu cầu bạn chia sẻ mã OTP, kể cả công an.",
    "Ngân hàng sẽ không bao giờ yêu cầu bạn cung cấp mật khẩu.",
    "Không tổ chức nào có quyền yêu cầu bạn cài ứng dụng lạ.",
])
def test_warnings_are_not_requests(engine, text):
    assert not codes(engine, text) & {"OTP_REQUEST", "REMOTE_APP"}


def test_negation_in_an_earlier_sentence_does_not_cancel_a_request(engine):
    assert "OTP_REQUEST" in codes(engine, "Không sao đâu anh. Anh đọc mã OTP cho em nhé.")


# ---- new codes

@pytest.mark.parametrize("text, code", [
    ("Bạn đặt cọc giữ chỗ trước 6 giờ tối nay, không là mất căn", "ADVANCE_FEE"),
    ("Bạn mua giúp mình thẻ cào 500k, chụp mã thẻ gửi mình", "GIFTCARD_REQUEST"),
    ("Mẹ đổi số mới rồi con, con kết bạn Zalo mới với mẹ", "NEW_NUMBER_CLAIM"),
    ("Chị phải làm việc trực tuyến, không được tắt máy", "ISOLATION"),
    ("Xác thực sinh trắc học qua link trước 18h hôm nay", "REMOTE_APP"),
    ("Chúng tôi sẽ gửi thông báo tới danh bạ và nơi làm việc của bạn", "THREAT"),
])
def test_new_rule_codes(engine, text, code):
    assert code in codes(engine, text)
