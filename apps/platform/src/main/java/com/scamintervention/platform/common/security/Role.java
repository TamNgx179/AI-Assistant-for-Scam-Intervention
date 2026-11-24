package com.scamintervention.platform.common.security;

/** Account roles. Only a seed can create REVIEWER; registration always yields USER. */
public enum Role {
    USER,
    REVIEWER
}
