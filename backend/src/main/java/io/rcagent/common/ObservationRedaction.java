package io.rcagent.common;

import java.util.regex.Pattern;

/** Best-effort recognizable credential redaction, not a claim to classify every arbitrary secret. */
public final class ObservationRedaction {
    private static final Pattern PRIVATE_KEY = Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----");
    private static final Pattern AUTH = Pattern.compile("(?i)(\\b(?:Bearer|Basic)\\s+)[A-Za-z0-9._~+/=-]+");
    private static final Pattern FIELD = Pattern.compile("(?i)\\b(?:password|passwd|pwd|api[-_]?key|access[-_]?token|refresh[-_]?token|client[-_]?secret|secret|token)[\\\"']?\\s*[:=]\\s*");
    private static final Pattern COOKIE = Pattern.compile("(?i)(\\b(?:set-cookie|cookie)\\s*:\\s*)[^\\r\\n]+");
    private static final Pattern URL = Pattern.compile("(?i)((?:https?|postgres(?:ql)?|mysql)://)[^/\\s:@]+:[^/\\s@]+@");
    private ObservationRedaction() {}
    public static boolean isCredentialField(String name) {
        return FIELD.matcher(name + "=").matches() || name.matches("(?i)(authorization|cookie|set-cookie|x[-_]api[-_]key)");
    }
    public static String redact(String value) {
        if (value == null) return null;
        String result = PRIVATE_KEY.matcher(value.replaceAll("[\\p{Cc}\\p{Cf}&&[^\\n\\r\\t]]", "")).replaceAll("[REDACTED PRIVATE KEY]");
        result = COOKIE.matcher(result).replaceAll("$1[REDACTED]");
        result = AUTH.matcher(result).replaceAll("$1[REDACTED]");
        result = fields(result);
        return URL.matcher(result).replaceAll("$1[REDACTED]@");
    }
    private static String fields(String value) {
        var matcher = FIELD.matcher(value);
        var output = new StringBuilder();
        int copied = 0;
        while (matcher.find()) {
            int end = matcher.end();
            output.append(value, copied, end).append("[REDACTED]");
            if (end < value.length() && (value.charAt(end) == '\"' || value.charAt(end) == '\'')) {
                char quote = value.charAt(end++);
                // Iteration avoids recursive-regex stack growth on long quoted values.
                while (end < value.length()) {
                    char next = value.charAt(end++);
                    if (next == '\\' && end < value.length()) end++;
                    else if (next == quote) break;
                }
            } else {
                while (end < value.length() && !Character.isWhitespace(value.charAt(end))
                        && ",;}\"'".indexOf(value.charAt(end)) < 0) end++;
            }
            copied = end;
            matcher.region(end, value.length());
        }
        return output.append(value, copied, value.length()).toString();
    }
}
