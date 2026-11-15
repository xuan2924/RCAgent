package io.rcagent.mock;

import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceResponse;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.net.*;
import java.time.*;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static io.rcagent.mock.TelemetryPublisher.*;

class OtlpHttpPublisherTest {
    private final MockProperties config=new MockProperties(URI.create("http://collector:4318/"),"test-ingestion-token-not-a-real-secret","test-control-token-not-a-real-secret",1000,3,false);
    private ScenarioFrame frame() {
        var clock=Clock.fixed(Instant.parse("2026-01-01T00:00:10Z"),ZoneOffset.UTC);
        var control=new ScenarioControl(clock,UUID.randomUUID());
        return new ScenarioGenerator(clock,UUID::randomUUID,control.snapshot()).next(control.snapshot());
    }
    @Test void sendsActualProtobufToTheStandardEndpointAndOnlyClaimsCollectorAcceptance() throws Exception {
        var connection=new Connection(); var frame=frame();
        var publisher=new OtlpHttpPublisher(config,uri -> { assertThat(uri).isEqualTo(URI.create("http://collector:4318/v1/logs")); return connection; });
        assertThat(publisher.publish(Signal.LOGS,frame)).isEqualTo(Outcome.ACCEPTED);
        assertThat(connection.sent.toByteArray()).isEqualTo(frame.logs().toByteArray());
        assertThat(connection.getRequestProperty("Content-Type")).isEqualTo("application/x-protobuf");
        assertThat(connection.getConnectTimeout()).isEqualTo(2000); assertThat(connection.getReadTimeout()).isEqualTo(3000);
        assertThat(connection.closed).isTrue();
    }
    @Test void partialSuccessAndUnknownResponsesAreNotFullAcknowledgements() throws Exception {
        var connection=new Connection(); var response=ExportLogsServiceResponse.newBuilder();
        response.getPartialSuccessBuilder().setRejectedLogRecords(1).setErrorMessage("source rejected");
        connection.body=response.build().toByteArray();
        var publisher=new OtlpHttpPublisher(config,uri -> connection);
        assertThat(publisher.publish(Signal.LOGS,frame())).isEqualTo(Outcome.PARTIAL_REJECTED);
        connection.body=new byte[]{(byte)255}; assertThat(publisher.publish(Signal.LOGS,frame())).isEqualTo(Outcome.UNCERTAIN);
        connection.body=new byte[65537]; assertThat(publisher.publish(Signal.LOGS,frame())).isEqualTo(Outcome.UNCERTAIN);
        connection.body=new byte[0]; connection.contentType="text/html";
        assertThat(publisher.publish(Signal.LOGS,frame())).isEqualTo(Outcome.UNCERTAIN);
    }
    @Test void refusesRedirectsAndKeepsTimeoutsUncertain() throws Exception {
        var connection=new Connection(); connection.code=302;
        var publisher=new OtlpHttpPublisher(config,uri -> connection);
        assertThat(publisher.publish(Signal.LOGS,frame())).isEqualTo(Outcome.REJECTED);
        assertThat(connection.getInstanceFollowRedirects()).isFalse();
        connection.failure=new SocketTimeoutException("test timeout");
        assertThat(publisher.publish(Signal.LOGS,frame())).isEqualTo(Outcome.UNCERTAIN);
        assertThat(connection.closed).isTrue();
    }
    private static final class Connection extends HttpURLConnection {
        final ByteArrayOutputStream sent=new ByteArrayOutputStream();
        byte[] body=new byte[0]; int code=200; boolean closed; IOException failure;
        String contentType="application/x-protobuf";
        Connection() throws MalformedURLException { super(URI.create("http://collector:4318/").toURL()); }
        @Override public OutputStream getOutputStream() { return sent; }
        @Override public int getResponseCode() throws IOException { if (failure!=null) throw failure; return code; }
        @Override public String getContentType() { return contentType; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(body); }
        @Override public void disconnect() { closed=true; }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() {}
    }
}
