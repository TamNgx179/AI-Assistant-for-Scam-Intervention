"""First verification question for a transfer, chosen from a fixed bank by the strongest reason.

Questions are not generated: the 300 ms and 800 ms paths cannot wait for an LLM, and fixed wording
can be reviewed in advance. Order matters: the first code present in the reasons wins.
"""
from __future__ import annotations

QUESTIONS: list[tuple[str, str]] = [
    ("CALL_ACTIVE", "Có ai đang gọi điện và hướng dẫn bạn chuyển khoản không?"),
    ("OTP_REQUEST", "Có ai vừa nhờ bạn đọc hoặc gửi mã OTP, mật khẩu hay mã PIN cho họ không?"),
    ("SAFE_ACCOUNT", "Có ai bảo bạn chuyển tiền vào một \"tài khoản an toàn\" để xác minh hoặc điều tra không?"),
    ("IMPERSONATION", "Người đang liên hệ với bạn có xưng là công an, ngân hàng hay cơ quan nhà nước không?"),
    ("SECRECY", "Có ai dặn bạn không được nói với người thân hoặc ngân hàng về khoản chuyển này không?"),
    ("REMOTE_APP", "Có ai yêu cầu bạn cài ứng dụng lạ hoặc chia sẻ màn hình điện thoại không?"),
    ("TASK_SCAM", "Bạn có đang chuyển tiền để nhận việc làm, nhiệm vụ hoặc hoa hồng không?"),
    ("INVESTMENT", "Bạn có đang chuyển tiền để đầu tư theo lời hứa lãi cao của ai đó không?"),
    ("PRIZE", "Bạn có đang chuyển tiền để nhận thưởng hoặc quà không?"),
    ("LOAN_FEE", "Bạn có đang trả phí trước để được giải ngân khoản vay không?"),
    ("LINK_BRAND_IMPERSONATION", "Bạn có bấm vào đường dẫn lạ rồi mới chuyển tiền không?"),
    ("MONEY_REQUEST", "Người nhận có đang hối thúc bạn chuyển tiền gấp không?"),
    ("NEW_PAYEE", "Đây là người nhận mới. Bạn đã xác minh số tài khoản này qua cách khác chưa?"),
]
DEFAULT_QUESTION = "Bạn có quen người nhận này ngoài đời không?"


def first_question(reasons: list[str] | set[str]) -> str:
    present = set(reasons)
    for code, question in QUESTIONS:
        if code in present:
            return question
    return DEFAULT_QUESTION
