package io.rcagent.alias;

/** One alias maps to exactly one canonical service inside one business domain. */
public record ServiceAlias(String alias, String sourceSystem, String canonicalService, String domainId) {}
