package com.scamintervention.platform.features.transfer;

/** Fixed fallback prompts. Answers never independently authorize moving money. */
final class ScriptedQuestions {
    static final String FIRST = TransferService.SCRIPTED_FIRST_QUESTION;
    static final String SECOND = "Bạn đã tự liên hệ người nhận qua kênh quen thuộc để xác minh yêu cầu chuyển tiền chưa?";
    private ScriptedQuestions() { }
}
