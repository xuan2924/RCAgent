package io.rcagent.telemetry.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/** Canonical original-key identity shared by OTLP projection and strict observed-series selectors. */
final class OtlpAttributeIdentity {
    private static final ObjectMapper JSON=new ObjectMapper();
    private OtlpAttributeIdentity() {}
    public static String digest(Collection<String> keys) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
                JSON.writeValueAsString(keys.stream().sorted().toList()).getBytes(StandardCharsets.UTF_8)));
        } catch(java.io.IOException | NoSuchAlgorithmException impossible) { throw new IllegalStateException("Canonical attribute identity unavailable",impossible); }
    }
}
