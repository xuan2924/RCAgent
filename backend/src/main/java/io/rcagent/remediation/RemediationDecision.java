package io.rcagent.remediation;

/** An APPROVER's decision bound to the exact fingerprint shown at request time. */
public record RemediationDecision(String decision, String fingerprint) {}
