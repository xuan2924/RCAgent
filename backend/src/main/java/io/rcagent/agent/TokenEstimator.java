package io.rcagent.agent;

/**
 * Mixed-script token estimate for budgeting. CJK characters are roughly 1.3 tokens each while
 * ASCII/code averages about 0.28; a single English "/4" heuristic underestimates Chinese contexts
 * by more than four times and makes an unknown-usage charge unsafe.
 */
final class TokenEstimator {
    static final double CJK_TOKENS_PER_CHARACTER = 1.3;
    static final double OTHER_TOKENS_PER_CHARACTER = 0.28;

    private TokenEstimator() {}

    static double estimate(String text) {
        if (text == null || text.isEmpty()) return 0;
        double tokens = 0;
        for (int index = 0; index < text.length(); ) {
            int point = text.codePointAt(index);
            tokens += isCjk(point) ? CJK_TOKENS_PER_CHARACTER : OTHER_TOKENS_PER_CHARACTER;
            index += Character.charCount(point);
        }
        return tokens;
    }

    /** Worst-case charge for an unaccountable provider at a given character bound. */
    static long worstCaseForCharacters(int characters) {
        return (long) Math.ceil(Math.max(0, characters) * CJK_TOKENS_PER_CHARACTER);
    }

    /** The actual prompt surface of a conversation, used when a provider omits usage details. */
    static int estimateMessages(java.util.List<io.rcagent.agent.model.DiagnosticModel.Message> messages) {
        double tokens = 0;
        for (var message : messages) {
            tokens += estimate(message.role());
            tokens += estimate(message.content());
            tokens += estimate(message.name());
            tokens += estimate(message.callId());
            for (var call : message.calls()) {
                tokens += estimate(call.name());
                tokens += estimate(call.arguments());
            }
        }
        return (int) Math.ceil(tokens);
    }

    private static boolean isCjk(int point) {
        return (point >= 0x2E80 && point <= 0x9FFF) // radicals through CJK unified ideographs
                || (point >= 0x3400 && point <= 0x4DBF) // extension A
                || (point >= 0xF900 && point <= 0xFAFF) // compatibility ideographs
                || (point >= 0xFF00 && point <= 0xFFEF) // full-width forms
                || (point >= 0x3000 && point <= 0x303F); // CJK punctuation
    }
}
