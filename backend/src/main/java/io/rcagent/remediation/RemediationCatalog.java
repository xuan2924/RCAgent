package io.rcagent.remediation;

import java.util.List;
import java.util.UUID;

/** Request-side availability for one published report; never exposes a persistence row. */
public record RemediationCatalog(
        boolean configured,
        boolean eligible,
        UUID runId,
        String service,
        List<RemediationActionOption> actions) {}
