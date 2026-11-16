package io.rcagent.common;

import java.util.regex.Pattern;

/** Best-effort recognizable credential redaction, not a claim to classify every arbitrary secret. */
public final class ObservationRedaction {
    private static final Pattern PRIVATE_KEY = Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----");
    private static final Pattern AUTH = Pattern.compile("(?i)(\\b(?:Bearer|Basic)\\s+)[A-Za-z0-9._~+/=-]+");
    private static final Pattern FIELD = Pattern.compile("(?i)(\\b(?:password|passwd|pwd|api[-_]?key|access[-_]?token|refresh[-_]?token|client[-_]?secret|secret|token)[\\\"']?\\s*[:=]\\s*)(?:\\\"[^\\\"]*\\\"|'[^']*'|[^\\s,;}\\\"']+)");
    private static final Pattern COOKIE = Pattern.compile("(?i)(\\b(?:set-cookie|cookie)\\s*:\\s*)[^\\r\\n]+");
    private static final Pattern URL = Pattern.compile("(?i)((?:https?|postgres(?:ql)?|mysql)://)[^/\\s:@]+:[^/\\s@]+@");
    private ObservationRedaction() {}
    public static String redact(String value) {
        if (value == null) return null;
        String result = PRIVATE_KEY.matcher(value).replaceAll("[REDACTED PRIVATE KEY]");
        result = COOKIE.matcher(result).replaceAll("$1[REDACTED]");
        result = AUTH.matcher(result).replaceAll("$1[REDACTED]");
        result = FIELD.matcher(result).replaceAll("$1[REDACTED]");
        return URL.matcher(result).replaceAll("$1[REDACTED]@");
    }
}
