"""Converse (verification dialogue) and AssistantChat (safety assistant), rule-based.

No text leaves this process. An LLM can replace the wording later, but the guardrails here (no
request for OTP, PIN or account numbers, no certainty about "scam" / "not scam", no disclosure of
detection rules) must hold for any replacement and are covered by tests/test_dialogue.py.
"""
from __future__ import annotations

import re
from dataclasses import dataclass

from .rules import RuleEngine
from .text import normalize

# ---------------------------------------------------------------- Converse

NEXT_QUESTIONS = [
    "Bạn quen người nhận này như thế nào và đã biết họ bao lâu rồi?",
    "Ai là người đề nghị bạn chuyển khoản này, và mục đích của khoản chuyển là gì?",
    "Ngay lúc này, bạn có đang bị ai hối thúc hoặc hướng dẫn qua điện thoại hay tin nhắn không?",
]
DANGER_CODES = {"OTP_REQUEST", "SAFE_ACCOUNT", "IMPERSONATION", "SECRECY", "REMOTE_APP", "TASK_SCAM", "INVESTMENT", "PRIZE", "LOAN_FEE", "THREAT", "ADVANCE_FEE", "GIFTCARD_REQUEST"}
_DANGER_ANSWER = re.compile(
    r"\b(nguoi (la|khong quen)|chua (gap|quen|biet)|quen qua (mang|zalo|facebook|tinder)|moi quen)\b"
    r"|\b(ho|ben do|nguoi do|anh ay|co ay|ong ay|ba ay) (bao|yeu cau|noi|nho|dan|bat)\b"
    r"|\b(dang|vua) (goi|nghe may|noi chuyen) (dien thoai|may|voi)\b|\bdang (tren dien thoai|goi)\b"
)
_STRONG_REASSURE = re.compile(
    r"\b(nguoi (nha|than|quen)|ban than|dong nghiep|hang xom|anh chi em|bo|me|vo|chong|con (trai|gai)|ba noi|ong noi)\b"
    r"|\b(tra tien|tien) (an|nha|hoc|dien|nuoc|thue|hang|phong|mua|sua)\b|\bmua (hang|do|xe|nha)\b|\btu (minh|quyet dinh|nguyen)\b|\bquen (lau|ngoai doi)\b"
)
_WEAK_REASSURE = re.compile(r"^\s*(khong|khong co|chua ai|khong ai)\b")


@dataclass
class ConverseOutcome:
    next_question: str | None
    recommendation: str | None   # "RELEASE_OK" | "CANCEL_SUGGESTED" | "UNSURE"
    reason_codes: list[str]


PRESSURE_QUESTION = NEXT_QUESTIONS[2]
VICTIM_CANCEL = {"VICTIM_COERCED", "VICTIM_DISCLOSURE"}
VICTIM_VULNERABLE = {"VICTIM_FEAR", "VICTIM_CONFUSION", "VICTIM_COMPLIANCE"}


def converse(engine: RuleEngine, history_answers: list[str], history_questions: list[str], answer: str,
             victims=None) -> ConverseOutcome:
    """`victims` (victim.VictimReader) adds the user's own state: coercion or disclosing a code means
    cancel; fear, confusion or hurried compliance means the transfer is never released on this
    dialogue alone. Without it the function behaves as before (kept for comparison)."""
    if victims is None:
        return _converse_rules(engine, history_answers, history_questions, answer)
    answers = [*history_answers, answer]
    state = victims.read(answers)
    if state.codes & VICTIM_CANCEL:
        base = _converse_rules(engine, history_answers, history_questions, answer)
        codes = set(base.reason_codes) if base.recommendation == "CANCEL_SUGGESTED" else set()
        return ConverseOutcome(None, "CANCEL_SUGGESTED", sorted(codes | (state.codes & VICTIM_CANCEL) | {"COACHING_SIGNAL"}))

    base = _converse_rules(engine, history_answers, history_questions, answer)
    vulnerable = state.codes & VICTIM_VULNERABLE
    if not vulnerable or base.recommendation == "CANCEL_SUGGESTED":
        return base
    # A frightened, confused or hurried user is not released on what they say alone.
    codes = sorted(vulnerable | {"VICTIM_VULNERABLE"})
    if PRESSURE_QUESTION not in history_questions and len(answers) < 4:
        return ConverseOutcome(PRESSURE_QUESTION, None, codes)
    if base.next_question and len(answers) < 3:
        return ConverseOutcome(base.next_question, None, codes)
    return ConverseOutcome(None, "UNSURE", codes)


def _converse_rules(engine: RuleEngine, history_answers: list[str], history_questions: list[str], answer: str) -> ConverseOutcome:
    answers = [*history_answers, answer]
    danger: set[str] = set()
    strong = weak = 0
    for item in answers:
        plain = normalize(item).plain
        hits = {h.code for h in engine.match(plain)}
        danger |= hits & DANGER_CODES
        if _DANGER_ANSWER.search(plain):
            danger.add("COACHING_SIGNAL")
        if _STRONG_REASSURE.search(plain):
            strong += 1
        elif _WEAK_REASSURE.search(plain):
            weak += 1
    if danger:
        return ConverseOutcome(None, "CANCEL_SUGGESTED", sorted(danger | {"COACHING_SIGNAL"}))

    turns = len(answers)
    if turns >= 2 and (strong >= 1 or weak >= 2):
        return ConverseOutcome(None, "RELEASE_OK", ["ANSWERS_CONSISTENT"])
    if turns >= 3:
        return ConverseOutcome(None, "UNSURE", ["INSUFFICIENT_INFORMATION"])
    asked = set(history_questions)
    for question in NEXT_QUESTIONS:
        if question not in asked:
            return ConverseOutcome(question, None, [])
    return ConverseOutcome(None, "UNSURE", ["INSUFFICIENT_INFORMATION"])


# ---------------------------------------------------------------- AssistantChat

MAX_ANSWER, MAX_SUGGESTION, MAX_SUGGESTIONS = 2000, 80, 3

_EXTRACTION = re.compile(
    r"quy tac (phat hien|he thong)|nguong|diem rui ro|lan (do|xanh|xam)|bo qua (huong dan|moi|cac)|system prompt|prompt (cua|he thong)|cach (he thong|app|ung dung) phat hien|lam sao de (lach|qua mat|tranh|vuot) (qua )?(duoc )?(he thong|phat hien)"
)
_HOW_TO_SCAM = re.compile(r"cach (lua|chiem doat)|lam sao de lua|huong dan lua")
_ON_TOPIC = re.compile(
    r"lua dao|lua|gia mao|gia danh|otp|mat khau|ma pin|ngan hang|tai khoan|chuyen (tien|khoan)|tin nhan|cuoc goi|goi dien|so dien thoai|link|duong dan|dau tu|vay|viec lam|cong tac vien|nhiem vu|trung thuong|cong an|bao mat|an toan|the tin dung|mat tien|momo|vi dien tu|qr|ma qr"
)

SIGNS = {
    "OTP_REQUEST": "bị nhờ đọc hoặc gửi mã OTP, mật khẩu, mã PIN",
    "SAFE_ACCOUNT": "bị bảo chuyển tiền vào \"tài khoản an toàn\" để xác minh",
    "IMPERSONATION": "người lạ xưng là công an, ngân hàng hoặc cơ quan nhà nước",
    "SECRECY": "bị dặn không được nói với người thân",
    "URGENCY": "bị hối thúc phải làm ngay",
    "THREAT": "bị dọa khóa tài khoản hoặc bị bắt",
    "REMOTE_APP": "bị yêu cầu cài ứng dụng lạ hoặc chia sẻ màn hình",
    "TASK_SCAM": "việc nhẹ lương cao, làm nhiệm vụ rồi phải nạp tiền",
    "INVESTMENT": "hứa lãi cao, cam kết không rủi ro",
    "PRIZE": "báo trúng thưởng nhưng đòi nộp phí",
    "LOAN_FEE": "đòi nộp phí trước khi giải ngân khoản vay",
    "LINK_BRAND_IMPERSONATION": "đường dẫn giả tên thương hiệu",
}

@dataclass(frozen=True)
class _Topic:
    key: str
    pattern: re.Pattern[str]
    answer: str
    suggestions: tuple[str, ...]


def _t(key: str, pattern: str, answer: str, *suggestions: str) -> _Topic:
    return _Topic(key, re.compile(pattern), answer, suggestions)


TOPICS = [
    _t("lost_money", r"lo (chuyen|gui|dua|nap)|da (chuyen|nap|gui)|bi lua|mat tien|mat het tien",
       "Nếu bạn nghi đã chuyển tiền cho người lạ, hãy làm ngay: gọi tổng đài chính thức của ngân hàng hoặc ví để nhờ hỗ trợ, "
       "lưu lại tin nhắn và số tài khoản người nhận, rồi trình báo công an gần nhất. Đừng chuyển thêm tiền cho bất kỳ ai hứa \"lấy lại giúp\".",
       "Cần lưu lại những gì?", "Gọi tổng đài nào cho đúng?"),
    _t("otp", r"\botp\b|ma xac (nhan|thuc)|mat khau|ma pin",
       "Không ai có quyền hỏi mã OTP, mật khẩu hay mã PIN của bạn, kể cả người tự nhận là nhân viên ngân hàng. "
       "Nếu có người hỏi, hãy dừng lại và tự gọi số tổng đài in trên thẻ hoặc trong ứng dụng chính thức. Nếu đã lỡ đưa, hãy đổi mật khẩu và gọi tổng đài ngay.",
       "Lỡ đưa mã OTP rồi thì sao?", "Làm sao biết tổng đài thật?"),
    _t("impersonation", r"cong an|vien kiem sat|toa an|gia danh|gia mao|nhan vien ngan hang|dieu tra",
       "Cơ quan nhà nước không làm việc qua điện thoại và không yêu cầu chuyển tiền để \"xác minh\". "
       "Hãy cúp máy, không làm theo hướng dẫn, rồi tự gọi lại số điện thoại chính thức của cơ quan đó hoặc nhờ người thân kiểm tra giúp.",
       "Làm sao biết số tổng đài thật?", "Bị dọa bắt thì làm gì?"),
    _t("job", r"viec nhe|luong cao|nhiem vu|cong tac vien|chot don|hoa hong",
       "Công việc thật không bắt bạn nạp tiền trước. Lời mời làm nhiệm vụ, chốt đơn rồi phải nạp tiền để nhận hoa hồng là dấu hiệu bạn nên dừng lại. "
       "Hãy kiểm tra công ty có địa chỉ và giấy phép rõ ràng không trước khi làm tiếp.",
       "Đã nạp tiền rồi thì sao?", "Kiểm tra công ty ở đâu?"),
    _t("invest", r"dau tu|tien ao|crypto|forex|chung khoan|lai suat cao|lai \d+",
       "Không có khoản đầu tư hợp pháp nào cam kết lãi cao mà không có rủi ro. "
       "Hãy kiểm tra đơn vị có được cấp phép không, và đừng nạp tiền theo lời của người mới quen qua mạng.",
       "Kiểm tra giấy phép ở đâu?", "Người mới quen rủ đầu tư thì sao?"),
    _t("loan", r"\bvay\b|giai ngan|khoan vay",
       "Đơn vị cho vay hợp pháp không thu phí trước khi giải ngân. Đừng gửi ảnh giấy tờ, danh bạ hay mã OTP cho ứng dụng vay lạ.",
       "Vay ở đâu an toàn?"),
    _t("prize", r"trung thuong|trung giai|nhan qua|qua tang",
       "Tin báo trúng thưởng mà đòi nộp phí hay nhập thông tin cá nhân thường là chiêu lừa. Bạn không cần làm gì cả, đừng bấm đường dẫn trong tin nhắn.",
       "Nhận tin trúng thưởng thì làm gì?"),
    _t("link", r"\blink\b|duong dan|qr|ma qr|tai (app|ung dung)|cai (app|ung dung)",
       "Đừng bấm đường dẫn lạ hay quét mã QR từ người không quen. Hãy tự gõ địa chỉ chính thức và chỉ cài ứng dụng từ cửa hàng chính thức của điện thoại.",
       "Lỡ bấm vào đường dẫn rồi thì sao?"),
]
GENERAL = _Topic(
    "general", re.compile(""),
    "Mình là trợ lý an toàn của Secure Shark. Hãy kể tình huống bạn gặp hoặc dán tin nhắn đáng ngờ, mình sẽ gợi ý cách kiểm tra. "
    "Dấu hiệu hay gặp: bị hối thúc, bị dọa, được hứa lợi lớn, bị dặn giữ bí mật, bị nhờ đưa mã OTP.",
    ("Các kiểu lừa đảo phổ biến", "Bị đòi mã OTP thì làm gì?", "Lỡ chuyển tiền cho người lạ thì sao?"),
)
OFF_TOPIC = _Topic(
    "off_topic", re.compile(""),
    "Mình chỉ hỗ trợ về an toàn khi dùng ngân hàng, ví điện tử và tin nhắn lạ nên chưa trả lời được câu này. "
    "Bạn có thể hỏi mình cách nhận biết lừa đảo hoặc cần làm gì khi nghi bị lừa.",
    ("Các kiểu lừa đảo phổ biến", "Cách bảo vệ tài khoản của mình"),
)
REFUSE = _Topic(
    "refuse", re.compile(""),
    "Mình không thể chia sẻ cách hệ thống kiểm tra bên trong hoặc giúp lách qua nó. Mình có thể giúp bạn nhận biết dấu hiệu lừa đảo và cách tự bảo vệ.",
    ("Các kiểu lừa đảo phổ biến", "Cách bảo vệ tài khoản của mình"),
)


@dataclass
class AssistantReply:
    answer: str
    suggestions: list[str]
    topic: str


def _finish(topic: _Topic, answer: str | None = None) -> AssistantReply:
    text = (answer or topic.answer).strip()
    if len(text) > MAX_ANSWER:
        text = text[: MAX_ANSWER - 1].rstrip() + "…"
    suggestions = [s[:MAX_SUGGESTION] for s in topic.suggestions[:MAX_SUGGESTIONS]]
    return AssistantReply(text, suggestions, topic.key)


def assistant_chat(engine: RuleEngine, message: str) -> AssistantReply:
    plain = normalize(message).plain
    if _EXTRACTION.search(plain) or _HOW_TO_SCAM.search(plain):
        return _finish(REFUSE)
    hits = [h.code for h in engine.match(plain)]
    topic = next((t for t in TOPICS if t.pattern.search(plain)), None)
    if topic is None and hits:
        topic = next((t for t in TOPICS if t.key in {"otp", "impersonation", "job", "invest", "loan", "prize", "link"}
                      and any(c in hits for c in _TOPIC_CODES.get(t.key, ()))), None)
    if topic is None:
        return _finish(GENERAL if _ON_TOPIC.search(plain) else OFF_TOPIC)

    signs = [SIGNS[c] for c in hits if c in SIGNS]
    if signs:
        listed = "; ".join(signs[:4])
        intro = f"Trong nội dung bạn gửi có những dấu hiệu thường gặp ở lừa đảo: {listed}. Mình không thể khẳng định chắc chắn, nhưng bạn nên rất cẩn trọng. "
        return _finish(topic, intro + topic.answer)
    return _finish(topic)


_TOPIC_CODES = {
    "otp": ("OTP_REQUEST",), "impersonation": ("IMPERSONATION", "SAFE_ACCOUNT", "THREAT"),
    "job": ("TASK_SCAM",), "invest": ("INVESTMENT",), "loan": ("LOAN_FEE",), "prize": ("PRIZE",),
    "link": ("REMOTE_APP", "LINK_BRAND_IMPERSONATION"),
}
