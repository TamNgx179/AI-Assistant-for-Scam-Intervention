import pytest

from ai_service.text import mask, normalize


def codes(engine, text: str) -> set[str]:
    return {h.code for h in engine.match(normalize(text).plain)}


# ---- masking: same results as the platform's TextMasking.java

def test_mask_matches_platform_rules():
    assert mask("stk 0123456789 nhé") == "stk [SO] nhé"
    assert mask("9704 1234 5678 9012") == "[SO]"
    assert mask("gọi 0912345 thôi") == "gọi 0912345 thôi"          # fewer than 9 digits stays
    assert mask("mail a.b@example.com đi") == "mail [EMAIL] đi"
    assert mask("vào https://Vcb-Xacminh.top/abc?x=1 ngay") == "vào [LINK vcb-xacminh.top] ngay"
    assert mask("vào www.example.com ngay") == "vào [LINK www.example.com] ngay"
    assert mask("giá 1.5 triệu") == "giá 1.5 triệu"                  # not a host


def test_mask_is_idempotent():
    once = mask("mở https://x.com/a, stk 0123456789, a@b.vn")
    assert mask(once) == once
    assert mask("[LINK www.x.com]") == "[LINK www.x.com]"


def test_normalize_handles_diacritics_teencode_and_obfuscation():
    assert normalize("Đọc mã O.T.P cho em").plain == "doc ma otp cho em"
    assert normalize("gửi 0TP đi").plain == "gui otp di"
    assert normalize("ko dc ck").plain == "khong duoc chuyen khoan"
    assert normalize("chuyểnnnn khoảnnn").plain == "chuyen khoan"
    assert normalize("500 k").plain == "500 k"                      # "k" = nghìn is not teencode
    assert normalize("[LINK ck.vn]", apply_mask=False).plain == "[link ck.vn]"   # hosts are left alone


# ---- rules

@pytest.mark.parametrize("text, expected", [
    ("Anh đọc giúp em mã OTP vừa gửi về máy nhé", "OTP_REQUEST"),
    ("gui ma o t p cho em", "OTP_REQUEST"),
    ("Chuyển tiền vào tài khoản an toàn để xác minh", "SAFE_ACCOUNT"),
    ("Tôi là cán bộ công an, anh liên quan đến vụ án rửa tiền", "IMPERSONATION"),
    ("Anh không được nói chuyện này với ai nhé", "SECRECY"),
    ("Bạn phải trả lời ngay bây giờ", "URGENCY"),
    ("tài khoản sẽ bị khóa vĩnh viễn", "THREAT"),
    ("Anh cài app AnyDesk giúp em", "REMOTE_APP"),
    ("Việc nhẹ lương cao, hoa hồng 20%", "TASK_SCAM"),
    ("Trúng thưởng iPhone, nộp phí nhận thưởng", "PRIZE"),
    ("Nộp phí bảo hiểm khoản vay trước khi giải ngân", "LOAN_FEE"),
])
def test_scam_phrases_hit(engine, text, expected):
    assert expected in codes(engine, text)


@pytest.mark.parametrize("text", [
    "Mã OTP của quý khách là 482913. Tuyệt đối không chia sẻ mã này cho bất kỳ ai.",
    "Ngân hàng không bao giờ yêu cầu cung cấp mã OTP hay mật khẩu.",
    "Vietcombank thông báo: mã xác thực của quý khách là 771204.",
    "Đừng cài ứng dụng ngoài cửa hàng chính thức.",
    "Cuối tuần đi cà phê không?",
    "Shop giao hàng chậm quá, bực mình.",
])
def test_warnings_and_chitchat_do_not_hit_action_rules(engine, text):
    assert not codes(engine, text) & {"OTP_REQUEST", "REMOTE_APP", "SAFE_ACCOUNT", "MONEY_REQUEST"}
