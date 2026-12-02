package io.rcagent.mock;

import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/mock")
public class MockController {
    private final ScenarioControl control;
    private final EmissionLoop emissions;
    private final OutboundEventInbox outboundEvents;
    public MockController(ScenarioControl control,EmissionLoop emissions,OutboundEventInbox outboundEvents) {
        this.control=control; this.emissions=emissions; this.outboundEvents=outboundEvents;
    }
    @GetMapping("/state") public ScenarioControl.State state() { return control.snapshot(); }
    @GetMapping("/delivery") public EmissionLoop.Status delivery() { return emissions.status(); }
    @PostMapping("/phase") public ScenarioControl.Receipt phase(@Valid @RequestBody ScenarioControl.Change command) { return control.change(command); }
    @PostMapping("/remediate") public ScenarioControl.Receipt remediate(@Valid @RequestBody ScenarioControl.Remediation command) { return control.remediate(command); }
    @PostMapping("/actions") public ScenarioControl.ActionReceipt action(@Valid @RequestBody ScenarioControl.ActionCommand command) { return control.applyAction(command); }
    @PostMapping("/events") public OutboundEventInbox.EventReceipt event(@Valid @RequestBody OutboundEventInbox.EventCommand command) { return outboundEvents.accept(command); }
    @ExceptionHandler({org.springframework.web.bind.MethodArgumentNotValidException.class,org.springframework.http.converter.HttpMessageNotReadableException.class})
    public ResponseEntity<Map<String,String>> invalidInput() {
        return ResponseEntity.badRequest().body(Map.of("code","INVALID_CONTROL_COMMAND","message","模拟控制命令须包含有效动作标识、实例、版本与允许阶段"));
    }
    @ExceptionHandler(ScenarioControl.Conflict.class)
    public ResponseEntity<Map<String,String>> conflict(ScenarioControl.Conflict failure) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("code",failure.code(),"message","模拟源实例、版本或动作标识不再匹配，请重新读取状态"));
    }
}
