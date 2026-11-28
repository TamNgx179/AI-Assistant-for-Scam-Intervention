package com.scamintervention.platform.features.ai;

/** One earlier question/answer pair of a verification dialogue. */
public record PastTurn(int turnSeq, String question, String answer) {
}
