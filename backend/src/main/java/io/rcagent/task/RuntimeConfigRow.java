package io.rcagent.task;

/** Raw persisted row; content is the JSON text of RuntimeParameters. */
public record RuntimeConfigRow(long version, String content) {}
