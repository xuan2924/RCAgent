package io.rcagent.telemetry.signals;

import io.rcagent.telemetry.read.ReadBulkheads;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;

@RestController
@RequestMapping("/api/topology")
public class TopologyController {
    private final ServiceTopology topology;
    private final ReadBulkheads bulkheads;
    public TopologyController(ServiceTopology topology, ReadBulkheads bulkheads) { this.topology=topology; this.bulkheads=bulkheads; }
    @GetMapping public ServiceTopology.Result query(@RequestParam String service,@RequestParam(required=false) String instance,
            @RequestParam Instant start,@RequestParam Instant end) { return bulkheads.ui(() -> topology.query(service,instance,start,end)); }
}
