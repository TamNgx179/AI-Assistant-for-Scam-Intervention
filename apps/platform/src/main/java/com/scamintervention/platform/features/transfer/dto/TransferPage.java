package com.scamintervention.platform.features.transfer.dto;

import java.util.List;

/** One page of history, newest first; pass {@code nextCursor} back to get the next page (null: no more). */
public record TransferPage(List<TransferResponse> items, String nextCursor) {
}
