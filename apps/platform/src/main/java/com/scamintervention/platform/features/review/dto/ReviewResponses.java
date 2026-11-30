package com.scamintervention.platform.features.review.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.scamintervention.platform.features.transfer.TransferReviewDetails;
import com.scamintervention.platform.features.transfer.ManualTransferReview;

public final class ReviewResponses {
    private ReviewResponses() { }
    public record Participant(UUID id, String username, boolean deleted) { }
    public record Intervention(String status, String mode, String recommendation, String closeReason, Instant closedAt) { }
    public record Summary(UUID id, long version, Instant createdAt, long amountMinor, String status, String lane,
            String riskLevel, String holdReason, Instant expiresAt, Instant releasedAt,
            Participant sender, Participant recipient, Intervention intervention) { }
    public record Page(List<Summary> items, long total, String nextCursor, Instant asOf, Instant generatedAt) { }
    public record Stats(long total, Map<String,Long> byStatus, Map<String,Long> byRisk, Instant asOf, Instant generatedAt) { }
    public record Detail(Summary projected, TransferReviewDetails.Current current,
            TransferReviewDetails.State intervention, List<TransferReviewDetails.Turn> transcript,
            boolean sourceAhead, Instant asOf, Instant generatedAt, ManualTransferReview.State manualReview) {
        @Override public String toString() { return "ReviewDetail[redacted]"; }
    }
}
