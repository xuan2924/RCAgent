package io.rcagent.telemetry;

public record IngestionReceipt(int accepted,String state) {
    public static IngestionReceipt kafka(int count) { return new IngestionReceipt(count,"KAFKA_ACCEPTED"); }
}
