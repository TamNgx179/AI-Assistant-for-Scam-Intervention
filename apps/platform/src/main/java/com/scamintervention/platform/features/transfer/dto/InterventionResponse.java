package com.scamintervention.platform.features.transfer.dto;

import java.time.Instant;
import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record InterventionResponse(String status, String mode, Turn turn, String recommendation,
        boolean canRelease, Instant releasableAt) {
    public record Turn(int seq, String question) { }
}
