package com.scamintervention.platform.common.web;

import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.validation.FieldError;

/**
 * Turns a Bean Validation field error into a stable machine code plus a Vietnamese message the
 * app can show as is. Custom constraints use the code itself as their message.
 */
final class FieldErrorCodes {

    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]+");

    private static final Map<String, String> STANDARD = Map.of(
            "NotNull", "REQUIRED",
            "NotBlank", "REQUIRED",
            "NotEmpty", "REQUIRED",
            "Size", "INVALID_LENGTH",
            "Pattern", "INVALID_FORMAT");

    private static final Map<String, String> MESSAGES = Map.ofEntries(
            Map.entry("REQUIRED", "Trường này là bắt buộc."),
            Map.entry("INVALID_LENGTH", "Độ dài không hợp lệ."),
            Map.entry("INVALID_FORMAT", "Định dạng không hợp lệ."),
            Map.entry("EMAIL_INVALID", "Email không hợp lệ."),
            Map.entry("OTP_INVALID", "Mã OTP phải gồm 6 chữ số."),
            Map.entry("PASSWORD_TOO_SHORT", "Mật khẩu phải có ít nhất 8 ký tự."),
            Map.entry("PASSWORD_TOO_LONG", "Mật khẩu quá dài (tối đa 72 ký tự, 72 byte)."),
            Map.entry("PASSWORD_NEEDS_LETTER", "Mật khẩu phải có ít nhất một chữ cái."),
            Map.entry("PASSWORD_NEEDS_DIGIT", "Mật khẩu phải có ít nhất một chữ số."),
            Map.entry("PASSWORD_INVALID_CHARACTERS",
                    "Mật khẩu không được bắt đầu hoặc kết thúc bằng khoảng trắng hay chứa ký tự điều khiển."),
            Map.entry("DISPLAY_NAME_INVALID", "Tên hiển thị phải có 1–80 ký tự và không chứa ký tự điều khiển."),
            Map.entry("USERNAME_INVALID", "Username dài 3–30 ký tự, chỉ gồm chữ thường, số, dấu chấm, gạch dưới và bắt đầu bằng chữ."),
            Map.entry("DEVICE_TOKEN_INVALID", "Mã thiết bị không hợp lệ."),
            Map.entry("PLATFORM_INVALID", "Nền tảng phải là ANDROID hoặc IOS."),
            Map.entry("PAYEE_NAME_INVALID", "Tên gợi nhớ phải có 1–80 ký tự và không chứa ký tự điều khiển."));

    private FieldErrorCodes() {
    }

    static String code(FieldError error) {
        String message = error.getDefaultMessage();
        if (message != null && CODE.matcher(message).matches()) {
            return message;
        }
        String constraint = error.getCode();
        return constraint == null ? "INVALID" : STANDARD.getOrDefault(constraint, "INVALID");
    }

    static String message(String code) {
        return MESSAGES.getOrDefault(code, "Giá trị không hợp lệ.");
    }
}
