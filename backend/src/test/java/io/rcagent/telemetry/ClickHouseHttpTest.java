package io.rcagent.telemetry;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import org.springframework.test.web.client.MockRestServiceServer;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static org.assertj.core.api.Assertions.*;

class ClickHouseHttpTest {
    @Test void preservesChineseAndEmojiAsUtf8RequestBytes() {
        var builder=RestClient.builder();
        var server=MockRestServiceServer.bindTo(builder).build();
        String statement="INSERT INTO logs FORMAT JSONEachRow\n{\"message\":\"连接超时 🔎\"}";
        server.expect(requestTo(org.hamcrest.Matchers.startsWith("http://example.invalid/")))
                .andExpect(content().bytes(statement.getBytes(StandardCharsets.UTF_8)))
                .andRespond(withSuccess());
        var transport=new ClickHouseHttp(URI.create("http://example.invalid/"),builder.build(),new StorageAdmission());
        assertThat(transport.insert(statement)).isEmpty();
        server.verify(); transport.close();
    }
}
