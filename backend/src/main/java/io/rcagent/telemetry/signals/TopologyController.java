package io.rcagent.telemetry.signals;

import io.rcagent.alias.ServiceAliasService;
import io.rcagent.telemetry.read.ReadBulkheads;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;

@RestController
@RequestMapping("/api/topology")
public class TopologyController {
    private final ServiceTopology topology;
    private final ReadBulkheads bulkheads;
    private final ServiceAliasService aliases;
    public TopologyController(ServiceTopology topology, ReadBulkheads bulkheads, ServiceAliasService aliases) {
        this.topology=topology; this.bulkheads=bulkheads; this.aliases=aliases;
    }
    @GetMapping public ServiceTopology.Result query(@RequestParam String service,@RequestParam(required=false) String domain,
            @RequestParam(required=false) String instance,
            @RequestParam Instant start,@RequestParam Instant end) {
        var canonical = aliases.resolve(service.strip(),
                domain == null || domain.isBlank() ? null : domain.strip()).service();
        return bulkheads.ui(() -> topology.query(canonical,instance,start,end));
    }
}
