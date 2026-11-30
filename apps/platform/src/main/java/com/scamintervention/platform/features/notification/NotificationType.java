package com.scamintervention.platform.features.notification;

import java.util.Locale;
import java.util.Optional;

/**
 * Every push the platform can send, with its Vietnamese text. Texts never carry an account
 * number, a balance, an email, a code or a token: a lock screen shows them to anyone.
 */
public enum NotificationType {

    TRANSFER_EXPIRING("Lệnh chuyển sắp hết hạn", "Lệnh chuyển đang giữ sắp hết hạn. Mở app để kiểm tra trạng thái hiện tại."),
    TRANSFER_EXPIRED("Lệnh chuyển đã hết hạn", "Lệnh chuyển đang giữ đã hết hạn. Tiền chưa được chuyển. Mở app để xem chi tiết."),

    SECURITY_PIN_CHANGED("Mã PIN đã được đổi", "Mã PIN chuyển tiền vừa được đổi. Mở app để kiểm tra bảo mật tài khoản."),
    TRANSFER_RELEASED("Lệnh chuyển đã hoàn tất", "Lệnh chuyển được giữ trước đó đã hoàn tất. Mở app để xem chi tiết."),
    TRANSFER_CANCELLED("Lệnh chuyển đã huỷ", "Lệnh chuyển đã được huỷ. Mở app để xem chi tiết."),

    SECURITY_PASSWORD_CHANGED("Mật khẩu đã được đổi",
            "Mật khẩu tài khoản của bạn vừa được đổi. Nếu không phải bạn, hãy đặt lại mật khẩu ngay."),
    SECURITY_GOOGLE_LINKED("Đã liên kết Google",
            "Tài khoản của bạn vừa được liên kết với Google. Nếu không phải bạn, hãy đặt lại mật khẩu ngay."),
    TEST("Thông báo thử", "Thông báo đẩy đã hoạt động trên thiết bị này."),
    TRANSFER_RECEIVED("Bạn vừa nhận tiền",
            "Có một khoản tiền vừa chuyển vào ví Secure Shark của bạn. Mở app để xem chi tiết."),
    TRANSFER_HELD("Lệnh chuyển đang được giữ",
            "Secure Shark tạm giữ lệnh chuyển của bạn để xác minh. Mở app để trả lời vài câu hỏi trước khi tiền đi."),
    /** P18: never carries message content; the app opens the conversation by its id. */
    CHAT_MESSAGE("Tin nhắn mới", "Bạn có tin nhắn mới. Mở app để xem.");

    private final String title;
    private final String body;

    NotificationType(String title, String body) {
        this.title = title;
        this.body = body;
    }

    public String title() {
        return title;
    }

    public String body() {
        return body;
    }

    /** {@code notification.<type in lower case>}, matched by the queue binding {@code notification.*}. */
    public String routingKey() {
        return "notification." + name().toLowerCase(Locale.ROOT);
    }

    static Optional<NotificationType> parse(String name) {
        if (name == null) {
            return Optional.empty();
        }
        for (NotificationType type : values()) {
            if (type.name().equals(name)) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }
}
