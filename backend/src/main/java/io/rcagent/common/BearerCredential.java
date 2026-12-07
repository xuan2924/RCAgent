package io.rcagent.common;

/** Read-only bearer credential seam so feature packages do not depend on the ingestion package's properties type. */
public interface BearerCredential {
    String token();
    String previousToken();
}
