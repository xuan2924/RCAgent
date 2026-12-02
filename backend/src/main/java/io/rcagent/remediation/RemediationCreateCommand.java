package io.rcagent.remediation;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.UUID;

/** An OPERATOR's action request for a published report; parameters are fingerprinted server-side. */
public record RemediationCreateCommand(UUID requestId, String action, JsonNode parameters) {}
