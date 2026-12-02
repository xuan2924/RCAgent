package io.rcagent.remediation;

/** Closed catalog of predefined remediation actions; no command or target host is accepted from the Agent. */
public record RemediationActionOption(String code, String label, String description) {}
