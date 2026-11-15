package io.rcagent.telemetry;

import org.springframework.web.bind.annotation.*;
import java.time.Instant;

@RestController
@RequestMapping("/api/topology")
public class TopologyController {
    private final ServiceTopology topology;
    public TopologyController(ServiceTopology topology) { this.topology=topology; }
    @GetMapping public ServiceTopology.Result query(@RequestParam String service,@RequestParam(required=false) String instance,
            @RequestParam Instant start,@RequestParam Instant end) { return topology.query(service,instance,start,end); }
}
