package com.scamintervention.platform.features.transfer;

import java.util.ArrayList;
import java.util.List;

import com.scamintervention.platform.features.transfer.dto.PrecheckDtos.PrecheckResponse;
import com.scamintervention.platform.features.transfer.dto.PrecheckDtos.Question;
import com.scamintervention.platform.features.transfer.dto.SignalsDto;

/**
 * What the "Khoan đã" pause tells the user (P28a, docs/spec.md rule 64): at most two facts the user
 * can recognise, most specific first, and one scenario question from a static table. It names
 * events, never thresholds or weights (P19). No I/O.
 */
final class PauseQuestions {

    static final int MAX_REASONS = 2;

    static final Question CALL = new Question("CALL_GUIDANCE",
            "Có ai đang trên điện thoại hướng dẫn bạn chuyển khoản này không?");
    static final Question CHAT = new Question("CHAT_PRESSURE",
            "Người nhận có đang nhắn tin hối thúc bạn, hoặc hứa sẽ trả lại tiền cho bạn không?");
    static final Question PASTED = new Question("PASTED_ACCOUNT",
            "Bạn có nhận số tài khoản này qua tin nhắn từ một người bạn chưa từng gặp không?");
    static final Question LARGE = new Question("LARGE_TRANSFER",
            "Có ai yêu cầu bạn chuyển gần hết tiền, hoặc một khoản lớn hơn bình thường không?");
    static final Question GUIDED = new Question("GUIDED",
            "Có ai đang hướng dẫn hoặc hối thúc bạn thực hiện giao dịch này không?");

    private PauseQuestions() {
    }

    static PrecheckResponse pause(RiskRules.Verdict verdict, boolean newRecipient, SignalsDto signals, boolean callSignal,
            RiskRules.ChatEffect chat, boolean drains) {
        // P29: "drains the balance" is a RiskScorecard signal now; the caller says whether it fired.
        boolean inCall = callSignal && Boolean.TRUE.equals(signals.callActive());
        boolean pasted = newRecipient && Boolean.TRUE.equals(signals.accountPasted());
        boolean large = verdict.fired().contains("AMOUNT_ABOVE_BASELINE");
        boolean chatRisk = chat != RiskRules.ChatEffect.NONE;
        List<String> reasons = new ArrayList<>();
        if (inCall) {
            reasons.add("CALL_ACTIVE");
        }
        if (newRecipient) {
            reasons.add("NEW_RECIPIENT");
        }
        if (drains) {
            reasons.add("DRAINS_BALANCE");
        }
        if (large) {
            reasons.add("LARGE_AMOUNT");
        }
        if (pasted) {
            reasons.add("ACCOUNT_PASTED");
        }
        if (chatRisk) {
            reasons.add("CHAT_RISK");
        }
        if (reasons.isEmpty()) {
            reasons.add("UNUSUAL_ACTIVITY");
        }
        Question question = inCall ? CALL : chatRisk ? CHAT : pasted ? PASTED : drains || large ? LARGE : GUIDED;
        return new PrecheckResponse(true, List.copyOf(reasons.subList(0, Math.min(MAX_REASONS, reasons.size()))), question);
    }
}
