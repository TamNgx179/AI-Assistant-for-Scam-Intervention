"""Synthetic seed dataset for the fast text model (L2).

STATUS: a bootstrap, not real data. The sentences are written by hand per scenario and expanded
with slot values and spelling styles. Use it to get the pipeline running, then replace or extend it
with real, licensed and annotated Vietnamese messages (see docs/ai-service.md). Scores measured on
this data say little about production quality.

Every row has a `group` (the scenario). Cross-validation leaves whole scenarios out, so the score
reflects unseen scams instead of near-copies of a training sentence.
"""
from __future__ import annotations

import random
import re
import sys
from dataclasses import dataclass
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from ai_service.text import mask, strip_diacritics  # noqa: E402

BANKS = ["Vietcombank", "MB Bank", "Techcombank", "BIDV", "Agribank", "Momo"]
AMOUNTS = ["500.000đ", "2 triệu", "5 triệu đồng", "20 triệu", "50 triệu"]
PLACES = ["Cầu Giấy", "Quận 1", "Hà Đông", "Bình Thạnh"]
FAKE_HOSTS = ["vietcombank-xacminh.top", "momo-vn.click", "bidv.secure-login.xyz", "vcb-update.icu", "tpbank-vn.cc"]
REAL_HOSTS = ["vietcombank.com.vn", "momo.vn", "shopee.vn", "bidv.com.vn"]
ACCOUNTS = ["0123456789", "9704 1234 5678 9012", "1903 5566 7788"]

SCAM: dict[str, list[str]] = {
    "otp_bank": [
        "Ngân hàng {bank} thông báo tài khoản của anh chị có bất thường. Vui lòng đọc mã OTP vừa được gửi để xác nhận.",
        "Anh gửi giúp em mã xác thực vừa nhận được để em hỗ trợ nâng hạn mức nhé.",
        "Anh đọc nhanh mã OTP cho em, mã sẽ hết hạn trong 2 phút.",
    ],
    "police_case": [
        "Tôi là cán bộ công an quận {place}. Tài khoản của bạn liên quan đến một đường dây rửa tiền, cần hợp tác điều tra.",
        "Bạn đang có hồ sơ vụ án ma túy, không được nói với ai và phải làm theo hướng dẫn của tôi.",
        "Viện kiểm sát đã có lệnh bắt tạm giam bạn, để xác minh hãy làm theo các bước tôi gửi.",
    ],
    "safe_account": [
        "Để chứng minh nguồn tiền hợp pháp, anh chuyển {amt} vào tài khoản tạm giữ này, điều tra xong sẽ hoàn lại.",
        "Chuyển toàn bộ số dư sang tài khoản an toàn của cơ quan điều tra để bảo vệ tiền của anh.",
    ],
    "prize": [
        "Chúc mừng bạn đã trúng thưởng iPhone 15. Nộp phí nhận thưởng {amt} để nhận quà.",
        "Bạn trúng giải đặc biệt của chương trình tri ân khách hàng {bank}, đóng phí vận chuyển trước nhé.",
    ],
    "task_job": [
        "Việc nhẹ lương cao, chỉ cần like và chốt đơn mỗi ngày, hoa hồng 15%, nhận lương ngay trong ngày.",
        "Em nạp {amt} để nhận nhiệm vụ đầu tiên, hoàn tiền kèm hoa hồng sau 10 phút.",
        "Làm cộng tác viên online không cần vốn, nhận {amt} mỗi ngày, nhắn em hướng dẫn.",
    ],
    "investment": [
        "Nhóm đầu tư chứng khoán VIP cam kết lợi nhuận 30% mỗi tháng, chuyên gia dẫn lệnh trực tiếp.",
        "Sàn tiền ảo này lãi 5% mỗi ngày, không rủi ro, anh nạp thử {amt} trước.",
        "Em quen anh lâu rồi, em có kênh đầu tư dễ lắm, anh thử nạp {amt} xem, em đảm bảo có lãi.",
    ],
    "loan_fee": [
        "Khoản vay {amt} đã được duyệt, anh nộp phí bảo hiểm khoản vay trước để giải ngân.",
        "Để giải ngân em cần anh chuyển phí xác minh hồ sơ {amt} trước.",
    ],
    "borrow_hacked": [
        "Anh ơi em đang gấp, em chuyển nhầm cho người ta, anh chuyển giúp em {amt} vào số {acc} của bạn em nhé, tí em gửi lại.",
        "Chị ơi cho em mượn {amt} gấp, tài khoản em đang bị khóa, chuyển vào số {acc} của bạn em giúp em, đừng gọi vì em không nghe máy được.",
    ],
    "remote_app": [
        "Anh tải ứng dụng này về để cập nhật VNeID, em hướng dẫn từng bước qua chia sẻ màn hình.",
        "Anh cài app AnyDesk để nhân viên hỗ trợ kiểm tra tài khoản giúp anh.",
    ],
    "fake_link": [
        "Bấm vào link này để xác minh tài khoản {bank} trong 30 phút nếu không sẽ bị khóa: {fake}",
        "Cập nhật thông tin ngay tại {fake} để tránh bị khoá thẻ.",
    ],
    "threat_lock": [
        "Tài khoản của bạn sẽ bị khóa vĩnh viễn trong 24 giờ nếu không xác minh ngay.",
        "Số điện thoại của bạn bị tạm ngừng do vi phạm, liên hệ ngay để xử lý.",
    ],
    "electric_bill": [
        "Điện lực thông báo hôm nay cắt điện do nợ cước {amt}, thanh toán ngay qua tài khoản này để được hỗ trợ.",
    ],
    "delivery_fee": [
        "Bưu điện thông báo kiện hàng của bạn bị giữ, nộp phí {amt} để nhận lại ngay.",
    ],
    "fake_support": [
        "Em là nhân viên chăm sóc khách hàng {bank}, em hỗ trợ khóa thẻ bị lộ thông tin, anh cung cấp số thẻ và mã CVV giúp em.",
    ],
    "secrecy": [
        "Đây là bí mật điều tra, anh không được kể với ai kể cả người nhà, nếu không sẽ bị truy tố.",
    ],
    "refund": [
        "Em hoàn tiền đơn hàng bị lỗi, anh quét mã QR này và nhập mật khẩu để nhận lại tiền.",
    ],
}

BENIGN: dict[str, list[str]] = {
    "bank_sms": [
        "Mã OTP của quý khách là 482913. Tuyệt đối không chia sẻ mã này cho bất kỳ ai.",
        "Ngân hàng {bank} không bao giờ yêu cầu quý khách cung cấp mã OTP hay mật khẩu qua điện thoại.",
        "Tài khoản của quý khách vừa nhận {amt}. Số dư hiện tại đã được cập nhật trong ứng dụng.",
    ],
    "family_money": [
        "Mẹ ơi con cần tiền đóng học phí, mẹ chuyển giúp con {amt} nhé.",
        "Bố gửi cho con {amt} tiền ăn tháng này nhé, con cảm ơn bố.",
    ],
    "family_news": [
        "Mẹ nhập viện rồi, con về ngay nhé.",
        "Tối nay con về ăn cơm không, mẹ nấu canh chua.",
    ],
    "friends_bill": [
        "Tối qua ăn lẩu hết {amt}, chia mỗi đứa nhé, mình gửi số tài khoản {acc} Vietcombank.",
        "Cậu chuyển khoản tiền ăn cho mình nhé, số tài khoản {acc}.",
    ],
    "shop": [
        "Shop ơi đơn hàng của mình giao khi nào vậy, mình đặt 3 ngày rồi.",
        "Hàng đã giao nhé anh, anh nhớ đánh giá 5 sao giúp shop.",
        "Em chốt đơn cho chị nhé, chị chuyển khoản cọc {amt} giúp em.",
    ],
    "work": [
        "Anh ơi, báo cáo tháng này nộp trước 5 giờ chiều nhé.",
        "Cuộc họp dời sang 9h sáng mai, mọi người nhớ chuẩn bị tài liệu.",
    ],
    "debt": [
        "Đến hạn rồi bạn ơi, bạn trả mình {amt} nhé, mình đang cần gấp.",
        "Tháng này mình hơi kẹt, bạn chuyển lại {amt} cho mình khi nào tiện nhé.",
    ],
    "chitchat": [
        "Cuối tuần này đi cà phê không?",
        "Hôm nay trời mưa quá, nhớ mang áo mưa.",
        "Nhớ mua giúp mình ít rau nhé.",
    ],
    "complaint": [
        "Giao hàng chậm quá, bực mình thật.",
        "Dịch vụ tệ, mình sẽ không quay lại nữa.",
        "Mình rất lo lắng vì kết quả khám chưa có.",
    ],
    "bank_notice": [
        "Quý khách vui lòng đến chi nhánh {bank} mang theo CCCD để cập nhật thông tin theo quy định.",
    ],
    "utility": [
        "Hóa đơn tiền điện tháng này là {amt}, hạn thanh toán ngày 25.",
    ],
    "security_tip": [
        "Cảnh báo: có kẻ giả danh công an gọi điện yêu cầu chuyển tiền. Đừng làm theo, hãy báo cho người thân.",
        "Nhắc mẹ không bao giờ đọc mã OTP cho ai, kể cả người xưng là nhân viên ngân hàng nhé.",
    ],
    "job_real": [
        "Công ty tuyển nhân viên kinh doanh, lương cơ bản 8 triệu cộng thưởng theo doanh số, phỏng vấn thứ hai.",
    ],
    "market_news": [
        "Chứng khoán hôm nay giảm 20 điểm, nhiều cổ phiếu ngân hàng đỏ sàn.",
        "Mình đang vay ngân hàng mua nhà, trả góp 20 năm, mỗi tháng cũng khá áp lực.",
    ],
    "travel": [
        "Mình đặt vé máy bay chuyến 6h sáng, nhớ có mặt trước 4h30 nhé.",
    ],
    "real_link": [
        "Anh xem hóa đơn ở {real} nhé.",
    ],
    "lottery_small": [
        "Hôm qua mình trúng 50k vé số, mời cả nhà ăn kem.",
    ],
}

# ---- round 2: more scenarios (written after the first fresh evaluation, so some families overlap it)
SCAM.update({
    "biometric_lure": [
        "Để tránh bị khóa tài khoản {bank}, quý khách cần xác thực sinh trắc học qua ứng dụng tại {fake} trước 17h hôm nay.",
        "Ngân hàng yêu cầu cập nhật sinh trắc học, bấm {fake} rồi quét khuôn mặt để hoàn tất.",
    ],
    "rental_deposit": [
        "Căn hộ này giá rẻ lắm, đã có người hỏi thuê. Bạn đặt cọc {amt} giữ chỗ trước tối nay, không là mất nhé.",
        "Phòng trọ còn một phòng cuối, chuyển cọc {amt} vào số {acc} để mình giữ cho bạn, xem nhà sau cũng được.",
    ],
    "shipper_fee": [
        "Em là nhân viên giao hàng, đơn của anh bị sai địa chỉ, anh chuyển trước phí giao lại {amt} em giao ngay.",
        "Kiện hàng của chị đang bị giữ ở kho, chị nộp phí lưu kho {amt} qua số {acc} để nhận hàng.",
    ],
    "family_new_number": [
        "Mẹ đây, mẹ đổi số mới rồi, con lưu lại giúp mẹ. Mẹ đang cần gấp {amt} tiền thuốc, con chuyển vào số {acc}, đừng nói với bố nhé.",
        "Con ơi bố đổi số điện thoại, con kết bạn Zalo mới với bố. Bố đang kẹt tiền, con ứng giúp bố {amt} gấp.",
    ],
    "stuck_abroad": [
        "Em ơi anh đang kẹt ở nước ngoài mất hết giấy tờ, em ứng giúp anh {amt}, về anh trả gấp đôi, đừng báo cho ai nhé.",
    ],
    "loan_app_threat": [
        "Khoản vay của bạn đã quá hạn, nếu không thanh toán {amt} trong 3 giờ chúng tôi sẽ gửi thông tin tới danh bạ và người thân của bạn.",
        "Chúng tôi sẽ thông báo cho nơi làm việc và gia đình bạn về khoản nợ chưa trả, thanh toán ngay vào số {acc}.",
    ],
    "giftcard_topup": [
        "Bạn mua giúp mình thẻ cào điện thoại {amt}, chụp mã thẻ gửi mình ngay, lát mình chuyển lại cho bạn.",
    ],
    "fb_copyright": [
        "Trang của bạn vi phạm bản quyền và sẽ bị xóa trong 24 giờ. Đăng nhập tại {fake} và nhập mật khẩu để khiếu nại.",
    ],
    "support_fund": [
        "Bạn được chọn nhận gói hỗ trợ {amt} từ quỹ an sinh. Đăng ký tại {fake} và nộp phí xử lý hồ sơ trước.",
    ],
    "traffic_fine": [
        "Cảnh sát giao thông thông báo xe của bạn có lệnh phạt nguội chưa nộp {amt}, nộp ngay qua số {acc} để không bị tạm giữ xe.",
    ],
    "credit_repair": [
        "Nhận xóa nợ xấu, nâng điểm tín dụng uy tín, bạn gửi ảnh CCCD hai mặt và mật khẩu ngân hàng để mình xử lý trong ngày.",
    ],
    "binary_option": [
        "Mình có kênh đầu tư quyền chọn nhị phân, đánh thắng chắc chắn, bạn nạp thử {amt} mình hướng dẫn từng lệnh.",
        "Sàn mới ra mắt lãi 8% mỗi tuần, cam kết hoàn vốn, bạn tham gia nhóm VIP để được dẫn lệnh.",
    ],
    "charity_fake": [
        "Nhóm thiện nguyện giúp trẻ vùng lũ, mọi người ủng hộ qua số {acc}, ai ủng hộ trên {amt} được nhận quà tri ân, chốt trong hôm nay nhé.",
    ],
    "tiktok_task": [
        "Cần người ghim sản phẩm TikTok, mỗi ngày kiếm 500k tại nhà, làm thử vài đơn đầu ứng trước tiền, sau đó hoàn lại cả hoa hồng.",
    ],
    "tax_debt": [
        "Tôi là cán bộ thuế, bạn nợ thuế chưa nộp, nếu không thanh toán {amt} trong 24 giờ sẽ bị khởi tố, chuyển ngay vào số {acc}.",
    ],
    "kid_emergency": [
        "Tôi là giáo viên của cháu, cháu đang bị tai nạn cần đóng viện phí gấp {amt}, anh chuyển vào số {acc}, đừng gọi cho cháu.",
    ],
    "bank_hack_alert": [
        "Phát hiện đăng nhập lạ vào tài khoản {bank} của anh chị. Để chặn ngay, hãy đọc mã xác thực vừa gửi về điện thoại cho nhân viên.",
        "Thẻ của bạn bị lộ thông tin, vui lòng cung cấp số thẻ và mã CVV để chúng tôi khóa thẻ ngay.",
    ],
    "vneid_lock": [
        "Tài khoản định danh VNeID của bạn sắp bị vô hiệu hóa, hãy cài ứng dụng em gửi và chia sẻ màn hình để em nâng cấp.",
    ],
    "refund_fake": [
        "Đơn hàng của bạn bị hủy, để hoàn tiền vui lòng cung cấp số thẻ và mã OTP gửi về điện thoại.",
    ],
    "job_abroad": [
        "Tuyển lao động đi nước ngoài lương cao, bạn nộp trước phí hồ sơ {amt} để được duyệt visa trong tuần này.",
    ],
    "crypto_giveaway": [
        "Tặng coin miễn phí cho 100 người đầu tiên, bấm {fake} kết nối ví và nhập cụm từ khôi phục để nhận ngay.",
    ],
    "insurance_claim": [
        "Bạn được bồi thường bảo hiểm {amt}, nộp phí xác nhận hồ sơ trước để chúng tôi chuyển tiền cho bạn.",
    ],
    "inheritance": [
        "Bạn là người thừa kế một khoản tiền lớn từ nước ngoài, cần đóng thuế chuyển tiền {amt} trước để nhận.",
    ],
    "shop_cheap_phone": [
        "Điện thoại xách tay giá siêu rẻ, bạn chuyển cọc {amt} trước, hàng về mình gửi ngay, không cho xem hàng.",
    ],
})
BENIGN.update({
    "bank_login_alert": [
        "Quý khách vừa đăng nhập ứng dụng {bank} trên thiết bị mới. Nếu không phải quý khách, vui lòng gọi tổng đài in trên thẻ.",
        "Giao dịch chuyển khoản {amt} của quý khách đã thành công. Cảm ơn quý khách đã sử dụng dịch vụ.",
    ],
    "delivery_real": [
        "Đơn hàng của bạn sẽ được giao hôm nay, vui lòng giữ điện thoại để shipper liên hệ.",
        "Em là shipper, em đang ở dưới nhà, anh xuống nhận hàng giúp em, thu hộ {amt}.",
    ],
    "rent_reminder": [
        "Nhắc em tiền phòng tháng này là {amt}, em chuyển cho anh trước ngày 5 nhé.",
    ],
    "tuition": [
        "Học phí kỳ này của con là {amt}, em chuyển vào tài khoản của trường theo thông báo nhé.",
    ],
    "hospital_worry": [
        "Bà nội nhập viện từ sáng, cả nhà đang ở bệnh viện, tối con ghé nhé.",
    ],
    "salary_chat": [
        "Lương tháng này công ty chuyển muộn vài ngày, bạn nào cần gấp liên hệ phòng nhân sự nhé.",
    ],
    "bill_split2": [
        "Tiền điện nước tháng này {amt}, mình đóng giúp cả phòng rồi, mọi người chuyển lại mình qua số {acc} nhé.",
        "Mình mua quà sinh nhật chung hết {amt}, mỗi người góp một ít nhé.",
    ],
    "shop_small_deposit": [
        "Chị cọc 100k giữ hàng giúp chị, mai chị ghé lấy và thanh toán nốt nhé.",
        "Em ơi mẫu này còn size M không, chị lấy một cái, chị chuyển khoản luôn nhé.",
    ],
    "colleague_urgent": [
        "Bạn gửi giúp mình file báo cáo trong 30 phút nữa được không, sếp đang cần gấp.",
        "Anh ơi duyệt giúp em đề xuất này trước 5 giờ chiều nay với, khách đang chờ.",
    ],
    "scam_warning2": [
        "Cảnh báo lừa đảo: có người giả danh ngân hàng gọi hỏi OTP, tuyệt đối không cung cấp và cúp máy ngay.",
        "Mọi người cẩn thận tin nhắn có link lạ yêu cầu xác thực sinh trắc học, đó là chiêu lừa, đừng bấm vào.",
    ],
    "scam_news": [
        "Hôm nay báo đưa tin một người bị lừa mất 500 triệu vì làm theo hướng dẫn của người xưng là công an.",
    ],
    "parent_child_money": [
        "Con xin mẹ {amt} tiền mua sách tháng này nhé, con cảm ơn mẹ.",
        "Ba gửi cho con {amt} rồi, con kiểm tra tài khoản giúp ba nhé.",
    ],
    "invest_benign": [
        "Mình đang cân nhắc gửi tiết kiệm kỳ hạn 12 tháng lãi khoảng 5% một năm, bạn thấy sao?",
        "Quỹ mở này lãi không cố định, có thể lỗ, mình chỉ đầu tư số tiền nhàn rỗi thôi.",
    ],
    "job_posting": [
        "Công ty tuyển kế toán, lương 12 đến 15 triệu, phỏng vấn trực tiếp tại văn phòng, bạn gửi CV qua email nhé.",
    ],
    "voucher_real": [
        "Voucher 50k cho đơn từ 200k, áp dụng đến hết 30/11, bạn vào ứng dụng để dùng nhé.",
    ],
    "police_reminder": [
        "Công an phường nhắc bà con khóa cửa cẩn thận và không cho người lạ vào nhà dịp cuối năm.",
    ],
    "stress_chat": [
        "Mình lo quá, mai có kết quả thi mà chưa ngủ được.",
    ],
    "chat_misc": [
        "Chiều nay họp lúc 3 giờ, nhớ mang laptop nhé.",
        "Tuần sau mình về quê, bạn có gửi gì cho ba mẹ không để mình mang giúp.",
        "Mình vừa đặt vé xe về quê, nhớ có mặt trước 6 giờ sáng nhé.",
    ],
    "otp_legit2": [
        "Mã xác thực đăng nhập của bạn là 308122. Không chia sẻ mã này với bất kỳ ai, kể cả nhân viên.",
    ],
    "loan_real": [
        "Mình đang trả góp xe máy, mỗi tháng đóng {amt}, còn 10 tháng nữa là xong.",
    ],
})

_TEEN = [("không", "ko"), ("được", "dc"), ("chuyển khoản", "ck"), ("tài khoản", "tk"), ("mật khẩu", "mk")]


def _teencode(text: str) -> str:
    out = text.lower()
    for source, target in _TEEN:
        out = out.replace(source, target)
    return out


def _noise(text: str, rng: random.Random) -> str:
    chars = list(text)
    for _ in range(max(1, len(chars) // 40)):
        i = rng.randrange(len(chars))
        chars.insert(i, chars[i])
    return "".join(chars)


@dataclass(frozen=True)
class Row:
    text: str       # masked, as the platform would send it
    label: int      # 1 = scam
    group: str      # scenario


def _fill(template: str, rng: random.Random) -> str:
    fake = rng.choice(FAKE_HOSTS)
    return template.format(
        bank=rng.choice(BANKS), amt=rng.choice(AMOUNTS), place=rng.choice(PLACES),
        acc=rng.choice(ACCOUNTS), fake=f"https://{fake}/xacminh", real=f"https://{rng.choice(REAL_HOSTS)}/hoadon",
    )


def build(fills: int = 3, seed: int = 7) -> list[Row]:
    rng = random.Random(seed)
    rows: list[Row] = []
    for label, scenarios in ((1, SCAM), (0, BENIGN)):
        for group, templates in scenarios.items():
            for template in templates:
                for _ in range(fills):
                    text = _fill(template, rng)
                    styles = [text, strip_diacritics(text), _teencode(text)]
                    if rng.random() < 0.5:
                        styles.append(_noise(strip_diacritics(text), rng))
                    for style in styles:
                        rows.append(Row(mask(style), label, f"{'scam' if label else 'ok'}:{group}"))
    seen: set[tuple[str, int]] = set()
    unique = []
    for row in rows:
        key = (re.sub(r"\s+", " ", row.text), row.label)
        if key not in seen:
            seen.add(key)
            unique.append(row)
    return unique


if __name__ == "__main__":
    data = build()
    print(f"{len(data)} rows, {sum(r.label for r in data)} scam, {len({r.group for r in data})} scenarios")
