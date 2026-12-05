package io.rcagent.agent;

import io.rcagent.agent.tools.ToolPolicy;
import org.springframework.web.bind.annotation.*;

/** Deployment-owned tool policy; reads are open to viewers, writes are administrator-only. */
@RestController
@RequestMapping("/api")
public class ToolPolicyController {
    private final ToolPolicyService policy;

    public ToolPolicyController(ToolPolicyService policy) {
        this.policy = policy;
    }

    @GetMapping("/configuration/tool-policy")
    public ToolPolicy policy() {
        return policy.settings();
    }

    @PutMapping("/configuration/tool-policy")
    public ToolPolicy configure(@RequestBody ToolPolicy settings) {
        return policy.update(settings);
    }
}
