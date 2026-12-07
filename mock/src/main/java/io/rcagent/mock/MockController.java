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
    private final ChangeEventPublisher changes;
    public MockController(ScenarioControl control,EmissionLoop emissions,OutboundEventInbox outboundEvents,ChangeEventPublisher changes) {
        this.control=control; this.emissions=emissions; this.outboundEvents=outboundEvents; this.changes=changes;
    }
    @GetMapping("/state") public ScenarioControl.State state() { return control.snapshot(); }
    @GetMapping("/delivery") public EmissionLoop.Status delivery() { return emissions.status(); }
    @PostMapping("/phase") public ScenarioControl.Receipt phase(@Valid @RequestBody ScenarioControl.Change command) {
        var receipt=control.change(command);
        if (receipt.changed()) changes.publish(receipt.currentState());
        return receipt;
    }
    @PostMapping("/actions") public ScenarioControl.ActionReceipt action(@Valid @RequestBody ScenarioControl.ActionCommand command) {
        var receipt=control.applyAction(command);
        changes.publish(control.snapshot());
        return receipt;
    }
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
