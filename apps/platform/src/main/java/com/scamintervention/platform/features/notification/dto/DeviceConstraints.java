package com.scamintervention.platform.features.notification.dto;

final class DeviceConstraints {

    /** Printable ASCII without space (0x21-0x7E), 1-4096 characters: what FCM tokens are made of. */
    static final String TOKEN = "[\\x21-\\x7E]{1,4096}";

    private DeviceConstraints() {
    }
}
