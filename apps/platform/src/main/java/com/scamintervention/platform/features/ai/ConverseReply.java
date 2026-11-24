package com.scamintervention.platform.features.ai;

import java.util.List;

/** Next step of a verification dialogue: ask again, or close with a recommendation. */
public sealed interface ConverseReply {

    List<String> reasonCodes();

    record NextQuestion(String question, List<String> reasonCodes) implements ConverseReply {
        public NextQuestion {
            reasonCodes = List.copyOf(reasonCodes);
        }
    }

    record Closed(Recommendation recommendation, List<String> reasonCodes) implements ConverseReply {
        public Closed {
            reasonCodes = List.copyOf(reasonCodes);
        }
    }
}
