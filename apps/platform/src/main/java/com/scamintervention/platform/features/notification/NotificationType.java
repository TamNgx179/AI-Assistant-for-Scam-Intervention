package com.scamintervention.platform.features.notification;

import java.util.Locale;
import java.util.Optional;

/**
 * Every push the platform can send, with its Vietnamese text. Texts never carry an account
 * number, a balance, an email, a code or a token: a lock screen shows them to anyone.
 */
public enum NotificationType {

    SECURITY_PASSWORD_CHANGED("Mật khẩu đã được đổi",
            "Mật khẩu tài khoản của bạn vừa được đổi. Nếu không phải bạn, hãy đặt lại mật khẩu ngay."),
    SECURITY_GOOGLE_LINKED("Đã liên kết Google",
            "Tài khoản của bạn vừa được liên kết với Google. Nếu không phải bạn, hãy đặt lại mật khẩu ngay."),
    TEST("Thông báo thử", "Thông báo đẩy đã hoạt động trên thiết bị này.");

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
