package com.scamintervention.platform.features.auth.dto;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import com.scamintervention.platform.features.auth.DisplayNames;
import com.scamintervention.platform.features.auth.PasswordPolicy;
import com.scamintervention.platform.features.auth.PhoneNumbers;

/**
 * Bean Validation constraints for the auth DTOs. Each message is the stable error code the API
 * returns in {@code errors[].code}; null is left to {@code @NotNull} so a missing field reports
 * REQUIRED instead of a format error.
 */
public final class AuthConstraints {

    private AuthConstraints() {
    }

    @Documented
    @Constraint(validatedBy = VietnamMobileValidator.class)
    @Target({ElementType.FIELD, ElementType.RECORD_COMPONENT, ElementType.PARAMETER})
    @Retention(RetentionPolicy.RUNTIME)
    public @interface VietnamMobile {
        String message() default "PHONE_INVALID";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    @Documented
    @Constraint(validatedBy = StrongPasswordValidator.class)
    @Target({ElementType.FIELD, ElementType.RECORD_COMPONENT, ElementType.PARAMETER})
    @Retention(RetentionPolicy.RUNTIME)
    public @interface StrongPassword {
        String message() default "PASSWORD_INVALID";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    @Documented
    @Constraint(validatedBy = DisplayNameValidator.class)
    @Target({ElementType.FIELD, ElementType.RECORD_COMPONENT, ElementType.PARAMETER})
    @Retention(RetentionPolicy.RUNTIME)
    public @interface DisplayName {
        String message() default "DISPLAY_NAME_INVALID";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    public static final class VietnamMobileValidator implements ConstraintValidator<VietnamMobile, String> {
        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            return value == null || PhoneNumbers.normalize(value).isPresent();
        }
    }

    /** Reports the specific rule broken (PASSWORD_TOO_SHORT, PASSWORD_NEEDS_DIGIT, ...). */
    public static final class StrongPasswordValidator implements ConstraintValidator<StrongPassword, String> {
        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            if (value == null) {
                return true;
            }
            return PasswordPolicy.violation(value).map(code -> {
                context.disableDefaultConstraintViolation();
                context.buildConstraintViolationWithTemplate(code).addConstraintViolation();
                return false;
            }).orElse(true);
        }
    }

    public static final class DisplayNameValidator implements ConstraintValidator<DisplayName, String> {
        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            return value == null || DisplayNames.normalize(value).isPresent();
        }
    }
}
