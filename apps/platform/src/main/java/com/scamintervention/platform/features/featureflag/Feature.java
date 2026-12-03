package com.scamintervention.platform.features.featureflag;

import java.util.Arrays;
import java.util.Optional;

/**
 * Mobile features an admin can switch off from the review console. The list lives in code; a
 * flag's row in {@code feature_flag} only stores its state. Login, password change or reset and
 * account deletion are deliberately absent: switching them off would lock people out of their
 * account or stop them from deleting their data.
 */
public enum Feature {
    REGISTRATION("Đăng ký tài khoản mới", "Tạo tài khoản bằng email, hoặc bằng Google lần đầu."),
    GOOGLE_SIGN_IN("Đăng nhập bằng Google", "Nút Google ở màn đăng nhập và đăng ký."),
    RECIPIENT_SEARCH("Tìm người nhận khi gõ", "Gợi ý theo username hoặc đầu số tài khoản. Khi tắt, người dùng phải nhập đúng username hoặc đủ số tài khoản."),
    QR_SCAN("Quét mã QR", "Mở camera quét mã QR người nhận. Chỉ ẩn trong app; kết quả quét vẫn đi qua tra cứu thường."),
    AVATAR_UPLOAD("Đổi ảnh đại diện", "Tải ảnh đại diện mới. Xoá ảnh vẫn luôn được."),
    USERNAME_CHANGE("Đổi username", "Đổi username đã có. Đặt username lần đầu vẫn luôn được."),
    PUSH_NOTIFICATIONS("Thông báo đẩy", "Worker gửi thông báo tới điện thoại. Khi tắt, thông báo bị bỏ và không gửi bù."),
    CHAT("Nhắn tin", "Chat 1-1 giữa hai người dùng. Khi tắt, không mở hay gửi tin được; lịch sử giữ nguyên."),
    CHAT_SCAN("Quét tin nhắn lừa đảo", "Gửi đoạn tin gần nhất (đã che số tài khoản, email) cho AI phân tích khi cả hai người đã bật quét. Khi tắt, không tin nào được gửi."),
    ASSISTANT("Trợ lý AI", "Hỏi đáp với trợ lý về lừa đảo. Câu hỏi được che số tài khoản, email trước khi gửi AI. Khi tắt, không hỏi được; lịch sử giữ nguyên và vẫn xoá được."),
    SIGNAL_CALL("Nhận biết cuộc gọi", "Dùng trạng thái đang có cuộc gọi (chỉ trạng thái, không số máy) để gợi ý và giữ lệnh chuyển tới người nhận mới. Khi tắt, platform bỏ qua tín hiệu này."),
    SIGNAL_SCREEN_CAPTURE("Nhận biết chia sẻ màn hình", "Khi màn hình đang bị chia sẻ hoặc quay: hiện cảnh báo, che dữ liệu nhạy cảm và chặn xác nhận chuyển tiền. Khi tắt, không cảnh báo và không chặn."),
    PAUSE_CHECK("Màn Khoan đã trước khi chuyển", "Hỏi nhanh trước bước nhập PIN khi platform sẽ giữ lệnh. Khi tắt, app đi thẳng tới PIN như trước; luật giữ lệnh vẫn chạy.");

    private final String title;
    private final String description;

    Feature(String title, String description) {
        this.title = title;
        this.description = description;
    }

    public String title() {
        return title;
    }

    public String description() {
        return description;
    }

    /** Every flag starts switched on. */
    public boolean defaultEnabled() {
        return true;
    }

    public static Optional<Feature> parse(String key) {
        return Arrays.stream(values()).filter(f -> f.name().equals(key)).findFirst();
    }
}
