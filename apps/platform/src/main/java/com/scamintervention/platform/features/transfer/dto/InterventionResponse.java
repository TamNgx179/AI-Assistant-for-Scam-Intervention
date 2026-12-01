package com.scamintervention.platform.features.transfer.dto;

import java.time.Instant;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record InterventionResponse(String status, String mode, Turn turn, String recommendation,
        boolean canRelease, Instant releasableAt, List<Answered> turns) {
    public record Turn(int seq, String question) { }

    /** P21: an answered turn of the sender's own dialogue, oldest first, for the verification chat. */
    public record Answered(int seq, String question, String answer) {
        @Override public String toString() { return "Answered[seq=" + seq + "]"; }
    }
}
