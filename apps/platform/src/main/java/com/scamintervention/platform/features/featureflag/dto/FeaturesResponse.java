package com.scamintervention.platform.features.featureflag.dto;

import java.util.Map;

/** Public view for the app: flag key to on/off, nothing about who changed it or why. */
public record FeaturesResponse(Map<String, Boolean> features) {
}
