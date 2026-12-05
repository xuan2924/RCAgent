package io.rcagent.telemetry.logs;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class LogPayloadParserTest {
    private final ObjectMapper json = new ObjectMapper();
    private final LogPayloadParser parser = new LogPayloadParser(json);

    @Test void unescapesDoubleEncodedEnvelopeIntoBodyAttributesAndProtocol() throws Exception {
        String envelope = json.writeValueAsString(java.util.Map.of(
                "body", "simulated gateway returned HTTP 504 waiting for mock-orders",
                "attributes", java.util.Map.of("mock.epoch", "12", "rcagent.source", "mock"),
                "scopeSchemaUrl", "",
                "droppedAttributes", 0));
        var parsed = parser.parse(json.writeValueAsString(envelope));
        assertThat(parsed.structured()).isTrue();
        assertThat(parsed.body()).isEqualTo("simulated gateway returned HTTP 504 waiting for mock-orders");
        assertThat(parsed.attributes()).extracting(LogPayloadParser.Field::key, LogPayloadParser.Field::value)
                .contains(org.assertj.core.groups.Tuple.tuple("mock.epoch", "12"), org.assertj.core.groups.Tuple.tuple("rcagent.source", "mock"));
        assertThat(parsed.protocol()).filteredOn(f -> f.key().equals("scopeSchemaUrl")).allMatch(LogPayloadParser.Field::empty);
        assertThat(parsed.protocol()).filteredOn(f -> f.key().equals("droppedAttributes")).allMatch(LogPayloadParser.Field::empty);
    }

    @Test void scopeIsProtocolAndNotNoiseWhenPopulated() {
        var parsed = parser.parse("{\"body\":\"x\",\"scope\":\"gateway\",\"timestampBasis\":\"EVENT_TIME\"}");
        assertThat(parsed.protocol()).filteredOn(f -> f.key().equals("scope")).allMatch(f -> !f.empty());
        assertThat(parsed.body()).isEqualTo("x");
    }

    @Test void plainTextOnlyFillsBodyAndStaysInert() {
        var parsed = parser.parse("<script>untrusted()</script>");
        assertThat(parsed.structured()).isFalse();
        assertThat(parsed.body()).isEqualTo("<script>untrusted()</script>");
        assertThat(parsed.attributes()).isEmpty();
        assertThat(parsed.protocol()).isEmpty();
    }

    @Test void malformedJsonFallsBackToRawBodyWithoutThrowing() {
        var parsed = parser.parse("{\"body\": ");
        assertThat(parsed.structured()).isFalse();
        assertThat(parsed.body()).isEqualTo("{\"body\": ");
    }

    @Test void arrayIsSummarizedWithoutFlatteningItems() {
        var parsed = parser.parse("[1,2,3]");
        assertThat(parsed.structured()).isTrue();
        assertThat(parsed.body()).isEqualTo("JSON 数组（3 项）");
        assertThat(parsed.attributes()).hasSize(1);
    }

    @Test void nonEnvelopeObjectKeepsFieldsAsAttributesAndExtractsMessageBody() {
        var parsed = parser.parse("{\"msg\":\"boom\",\"http\":{\"status_code\":504},\"empty\":{}}");
        assertThat(parsed.body()).isEqualTo("boom");
        assertThat(parsed.attributes()).extracting(LogPayloadParser.Field::key).containsExactly("http.status_code");
        assertThat(parsed.protocol()).isEmpty();
    }
}
