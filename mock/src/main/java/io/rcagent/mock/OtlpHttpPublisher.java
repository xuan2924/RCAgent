package io.rcagent.mock;

import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceResponse;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceResponse;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceResponse;
import java.io.*;
import java.net.*;
import java.util.Locale;

/** Standard OTLP HTTP/protobuf only. A successful response is not a Kafka or database receipt. */
public final class OtlpHttpPublisher implements TelemetryPublisher {
    @FunctionalInterface public interface Connections { HttpURLConnection open(URI uri) throws IOException; }
    private final MockProperties config;
    private final Connections connections;
    public OtlpHttpPublisher(MockProperties config) { this(config,uri -> (HttpURLConnection)uri.toURL().openConnection()); }
    OtlpHttpPublisher(MockProperties config,Connections connections) { this.config=config; this.connections=connections; }
    @Override public Outcome publish(Signal signal,ScenarioFrame frame) {
        byte[] body=switch(signal) { case LOGS -> frame.logs().toByteArray(); case METRICS -> frame.metrics().toByteArray(); case TRACES -> frame.traces().toByteArray(); };
        if (body.length>500000) return Outcome.REJECTED;
        HttpURLConnection connection=null;
        try {
            connection=connections.open(config.collectorUrl().resolve("v1/"+signal.name().toLowerCase(Locale.ROOT)));
            connection.setConnectTimeout(2000); connection.setReadTimeout(3000); connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST"); connection.setRequestProperty("Content-Type","application/x-protobuf");
            connection.setRequestProperty("Authorization","Bearer "+config.ingestionToken());
            connection.setDoOutput(true); connection.setFixedLengthStreamingMode(body.length);
            try (var output=connection.getOutputStream()) { output.write(body); }
            int status=connection.getResponseCode();
            if (status!=200) return status==408 || status==429 || status>=500 || status>=200 && status<300?Outcome.UNCERTAIN:Outcome.REJECTED;
            String type=connection.getContentType();
            if (type==null || !type.split(";",2)[0].trim().equalsIgnoreCase("application/x-protobuf")) return Outcome.UNCERTAIN;
            byte[] response;
            try (var input=connection.getInputStream()) { response=input.readNBytes(65537); }
            if (response.length>65536) return Outcome.UNCERTAIN;
            long rejected; String warning;
            switch(signal) {
                case LOGS -> { var partial=ExportLogsServiceResponse.parseFrom(response).getPartialSuccess(); rejected=partial.getRejectedLogRecords(); warning=partial.getErrorMessage(); }
                case METRICS -> { var partial=ExportMetricsServiceResponse.parseFrom(response).getPartialSuccess(); rejected=partial.getRejectedDataPoints(); warning=partial.getErrorMessage(); }
                case TRACES -> { var partial=ExportTraceServiceResponse.parseFrom(response).getPartialSuccess(); rejected=partial.getRejectedSpans(); warning=partial.getErrorMessage(); }
                default -> throw new IllegalArgumentException("Unknown signal");
            }
            if (rejected<0) return Outcome.UNCERTAIN;
            if (rejected>0) return Outcome.PARTIAL_REJECTED;
            return warning.isEmpty()?Outcome.ACCEPTED:Outcome.ACCEPTED_WITH_WARNING;
        } catch (IOException uncertain) { return Outcome.UNCERTAIN; }
        finally { if (connection!=null) connection.disconnect(); }
    }
}
