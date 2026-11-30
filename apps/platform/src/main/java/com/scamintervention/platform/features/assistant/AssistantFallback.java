package com.scamintervention.platform.features.assistant;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;

/**
 * The platform's own answers when the AI gives none (P19): picked by simple keywords in the question,
 * written as general advice. They never claim that something is or is not a scam.
 */
final class AssistantFallback {

    enum Topic { OTP, IMPERSONATION, JOB, INVESTMENT, LOAN, LINK, ALREADY_SENT, GENERAL }

    record Answer(Topic topic, String text, List<String> suggestions) {
    }

    static final List<String> SUGGESTIONS = List.of(
            "Các kiểu lừa đảo phổ biến",
            "Bị đòi mã OTP thì làm gì?",
            "Lỡ chuyển tiền cho kẻ gian thì làm gì?");

    private static final String NOTE = "\n\n(Trợ lý AI đang bận nên đây là lời khuyên chung. Bạn có thể hỏi lại sau ít phút.)";

    private AssistantFallback() {
    }

    static Answer answer(String question) {
        Topic topic = topic(question);
        return new Answer(topic, text(topic) + NOTE, SUGGESTIONS);
    }

    /** Keywords are matched without accents, so "cong an" and "công an" both count. Order matters. */
    static Topic topic(String question) {
        String q = plain(question);
        if (has(q, "lo chuyen", "da chuyen", "chuyen nham", "bi lua", "mat tien", "da gui tien")) {
            return Topic.ALREADY_SENT;
        }
        if (has(q, "otp", "ma xac thuc", "ma xac nhan", "mat khau", "ma pin", "password")) {
            return Topic.OTP;
        }
        if (has(q, "cong an", "vien kiem sat", "toa an", "ngan hang", "gia danh", "nha mang", "buu dien", "co quan thue")) {
            return Topic.IMPERSONATION;
        }
        if (has(q, "viec nhe", "luong cao", "nhiem vu", "cong tac vien", "ctv", "chot don", "like video", "viec lam")) {
            return Topic.JOB;
        }
        if (has(q, "dau tu", "tien ao", "crypto", "coin", "chung khoan", "lai suat cao", "loi nhuan")) {
            return Topic.INVESTMENT;
        }
        if (has(q, "vay", "giai ngan", "no xau")) {
            return Topic.LOAN;
        }
        if (has(q, "link", "duong dan", "http", "www", "trang web", "website", "app la", "ung dung la")) {
            return Topic.LINK;
        }
        return Topic.GENERAL;
    }

    private static String text(Topic topic) {
        return switch (topic) {
            case OTP -> """
                    Mã OTP, mật khẩu và mã PIN chỉ dành cho riêng bạn. Ngân hàng, ví điện tử, công an hay nhân viên hỗ trợ không bao giờ cần bạn đọc các mã này.
                    • Không đọc, không chụp, không gửi mã cho bất kỳ ai, kể cả người nói là người quen.
                    • Nếu đã lỡ đưa mã, hãy đổi mật khẩu ngay và gọi tổng đài chính thức của ngân hàng hoặc ví.
                    • Người đòi mã càng gấp gáp thì càng nên dừng lại.""";
            case IMPERSONATION -> """
                    Kẻ gian hay giả danh công an, ngân hàng, nhà mạng hoặc cơ quan thuế để làm bạn sợ và chuyển tiền.
                    • Cơ quan nhà nước không làm việc qua điện thoại, Zalo hay yêu cầu chuyển tiền "để xác minh".
                    • Cúp máy, tự tra số tổng đài chính thức và gọi lại để kiểm tra.
                    • Không cài ứng dụng, không bấm đường dẫn họ gửi.""";
            case JOB -> """
                    "Việc nhẹ lương cao", làm nhiệm vụ, chốt đơn hay like video thường bắt đầu bằng vài khoản thưởng nhỏ, rồi đòi bạn nạp tiền để "nhận hoa hồng".
                    • Công việc thật không bắt bạn nạp hay chuyển tiền trước.
                    • Khi bị yêu cầu nạp thêm để rút tiền, hãy dừng lại: số tiền đó thường không lấy lại được.
                    • Hỏi ý kiến người thân trước khi làm tiếp.""";
            case INVESTMENT -> """
                    Lời mời đầu tư hứa lãi cao, chắc chắn, "có chuyên gia dẫn dắt" là dấu hiệu cần rất cẩn trọng.
                    • Không có khoản đầu tư hợp pháp nào cam kết lãi cao mà không rủi ro.
                    • Sàn hay ứng dụng lạ có thể hiện số dư giả để bạn nạp thêm.
                    • Chỉ đầu tư qua công ty được cấp phép và tự kiểm tra thông tin.""";
            case LOAN -> """
                    Vay online "không cần thế chấp, duyệt ngay" có thể là bẫy: kẻ gian đòi phí hồ sơ, phí bảo hiểm hay "phí giải ngân" trước rồi biến mất.
                    • Đơn vị cho vay hợp pháp không thu phí trước khi giải ngân.
                    • Không gửi ảnh giấy tờ, danh bạ cho ứng dụng lạ.
                    • Vay qua ngân hàng hoặc công ty tài chính được cấp phép.""";
            case LINK -> """
                    Đường dẫn lạ có thể dẫn tới trang giả mạo để lấy mật khẩu, OTP hoặc cài ứng dụng điều khiển điện thoại.
                    • Không bấm đường dẫn từ tin nhắn, cuộc gọi hay người không quen.
                    • Tự gõ địa chỉ chính thức thay vì bấm đường dẫn được gửi.
                    • Không cài ứng dụng ngoài cửa hàng chính thức.""";
            case ALREADY_SENT -> """
                    Nếu bạn nghĩ mình đã chuyển tiền cho kẻ gian, hãy làm ngay:
                    • Gọi tổng đài chính thức của ngân hàng hoặc ví để báo và đề nghị hỗ trợ.
                    • Lưu lại tin nhắn, số điện thoại, số tài khoản người nhận.
                    • Báo công an nơi gần nhất và không chuyển thêm tiền cho ai hứa "lấy lại giúp".""";
            case GENERAL -> """
                    Một vài dấu hiệu thường gặp khi bị lừa: bị hối thúc, bị doạ, được hứa lợi lớn, hoặc bị yêu cầu giữ bí mật.
                    • Dừng lại, không chuyển tiền khi đang bị thúc ép.
                    • Tự kiểm tra qua kênh chính thức hoặc hỏi người thân.
                    • Không đưa OTP, mật khẩu, mã PIN cho bất kỳ ai.""";
        };
    }

    private static boolean has(String text, String... words) {
        for (String word : words) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }

    static String plain(String text) {
        String lower = (text == null ? "" : text).toLowerCase(Locale.ROOT).replace('đ', 'd');
        return Normalizer.normalize(lower, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
    }
}
