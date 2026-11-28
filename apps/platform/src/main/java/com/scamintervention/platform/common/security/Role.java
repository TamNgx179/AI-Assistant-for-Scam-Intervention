package com.scamintervention.platform.common.security;

/**
 * Account roles. Only a seed can create REVIEWER or ADMIN; registration always yields USER.
 * REVIEWER reads the review console; ADMIN also changes operational settings such as feature flags.
 */
public enum Role {
    USER,
    REVIEWER,
    ADMIN
}
