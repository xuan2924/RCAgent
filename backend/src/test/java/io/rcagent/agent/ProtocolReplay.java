package io.rcagent.agent;

import com.fasterxml.jackson.databind.*;
import io.rcagent.common.ObservationRedaction;
import io.rcagent.task.TaskView;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Test-only protocol boundaries. Nothing in main sources can load or select these fixtures. */
final class ProtocolReplay {
    static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    record Input(String service,String symptom,Instant start,Instant end,List<JsonNode> events) {}
    record Call(String id,String name,JsonNode arguments) {}
    record Round(List<Call> calls,JsonNode report,DiagnosticModel.Usage usage,String afterDenied) {}
    record Output(String source,boolean hasObservations,JsonNode content,DiagnosticTools.EvidenceScope scope) {}
    record Trace(Input task,List<Round> rounds,Map<String,Output> returns) {}
    record Saved(String source,DiagnosticTools.EvidenceScope scope,String contentDigest,boolean observed) {}
    record Receipt(int round,String mode,String state,DiagnosticModel.Usage usage) {}
    record Outcome(List<String> executed,List<String> denials,int modelBudget,int toolBudget,List<Saved> evidence,List<Receipt> ledger,String report) {}

    static Trace load(String name) throws IOException {
        try(var in=Objects.requireNonNull(ProtocolReplay.class.getResourceAsStream("/replay/"+name+".json"))) {
            var node=JSON.readTree(in); validateSanitized(node); return JSON.treeToValue(node,Trace.class);
        }
    }
    static void validateSanitized(JsonNode node) {
        if(node.isObject()) node.fields().forEachRemaining(field -> {
            String key=field.getKey().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");
            if(ObservationRedaction.isCredentialField(field.getKey()) || key.endsWith("apikey") || key.contains("reasoning") || key.contains("thinking") || key.contains("chainofthought") || key.contains("privatekey"))
                throw new IllegalArgumentException("Sensitive protocol field");
            validateSanitized(field.getValue());
        });
        else if(node.isArray()) node.forEach(ProtocolReplay::validateSanitized);
        else if(node.isTextual() && !node.asText().equals(ObservationRedaction.redact(node.asText()))) throw new IllegalArgumentException("Unsanitized protocol text");
    }

    static Outcome replay(Trace trace) {
        var input=trace.task(); assertThat(input.events()).isEmpty(); // Fixtures model manual task inputs.
        UUID task=UUID.randomUUID(),run=UUID.randomUUID();
        var journal=new Journal(new TaskView(task,input.symptom(),input.service(),input.start(),input.end(),"RUNNING","synthetic",input.end(),null),run);
        var rounds=trace.rounds().iterator(); var executed=new ArrayList<String>(); var pending=new HashMap<>(trace.returns());
        DiagnosticModel model=(messages,limits) -> {
            var round=rounds.next();
            if(round.afterDenied()!=null) {
                var reply=messages.getLast(); assertThat(reply.callId()).isEqualTo(round.afterDenied());
                var body=parse(reply.content()); assertThat(body.path("status").asText()).isEqualTo("TOOL_CONFIRMATION_REQUIRED");
                assertThat(body.get("executed")).isEqualTo(JSON.getNodeFactory().booleanNode(false));
            }
            String text=round.report()==null?null:round.report().toString();
            if(text!=null) for(int i=0;i<journal.ids.size();i++) text=text.replace(marker(i),journal.ids.get(i).toString());
            var calls=round.calls()==null?List.<DiagnosticModel.Call>of():round.calls().stream().map(c -> new DiagnosticModel.Call(c.id(),c.name(),c.arguments().toString())).toList();
            return new DiagnosticModel.Turn(text,calls,round.usage());
        };
        DiagnosticTools tools=(scope,call,active) -> {
            active.run(); var output=Objects.requireNonNull(pending.remove(call.id()),"No synthetic return for dispatched call");
            assertThat(output.source()).isEqualTo(ToolDefinitions.require(call.name()).source());
            assertThat(output.scope().service()).isEqualTo(scope.service());
            executed.add(call.name()+":"+call.id());
            return new DiagnosticTools.Result(output.source(),output.content().toString(),output.hasObservations(),output.hasObservations()?Set.of(scope.service()):Set.of(),Set.of(),output.scope());
        };
        var policy=ToolPolicy.defaults(); var allowed=ToolDefinitions.effectiveTools(policy,false);
        var limits=new AgentLimits(trace.rounds().size(),8,60000,16000); var budget=new RunBudget(limits);
        var approvals=mock(ApprovalStore.class);
        new DiagnosticRuntime(model,tools,journal,JSON,limits,AgentSettings.defaults().systemPrompt(allowed),new ApprovalGate(policy,approvals,JSON))
                .execute(task,run,new AnalysisContext(new RunEvidence(task,run),budget,allowed,false,""));
        verifyNoInteractions(approvals); assertThat(rounds.hasNext()).isFalse(); assertThat(pending).isEmpty();
        assertThat(journal.started).isEmpty();
        // Probe the remaining slots only after the runtime has returned; no synthetic call was executed.
        int unused=0; while(budget.reserveTools(1)) unused++;
        return new Outcome(executed,journal.denials,limits.rounds()-budget.remainingModels(false),limits.toolCalls()-unused,journal.saved,journal.receipts,journal.report);
    }
    private static String marker(int i) { return "{{evidence:"+i+"}}"; }
    private static JsonNode parse(String text) { try { return JSON.readTree(text); } catch(IOException e) { throw new AssertionError(e); } }
    private static String hash(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch(NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static final class Journal implements AgentJournal {
        final TaskView task; final UUID run;
        final List<UUID> ids=new ArrayList<>(); final List<Saved> saved=new ArrayList<>(); final List<String> denials=new ArrayList<>();
        final Map<UUID,Receipt> started=new HashMap<>(); final List<Receipt> receipts=new ArrayList<>(); String report;
        Journal(TaskView task,UUID run) { this.task=task; this.run=run; }
        public TaskView checkActive(UUID t,UUID r) { assertThat(t).isEqualTo(task.id()); assertThat(r).isEqualTo(run); return task; }
        public void event(UUID t,UUID r,String type,String summary) { checkActive(t,r); if(type.equals("TOOL_APPROVAL_DENIED")) denials.add(summary); }
        public UUID evidence(UUID t,UUID r,DiagnosticTools.Result result,boolean checkpoint) { return evidence(t,r,result); }
        public UUID evidence(UUID t,UUID r,DiagnosticTools.Result result) {
            checkActive(t,r); UUID id=UUID.randomUUID(); ids.add(id);
            saved.add(new Saved(result.source(),result.scope(),hash(result.content()),result.hasObservations())); return id;
        }
        public Map<UUID,DiagnosticTools.Result> resume(UUID t,UUID r) { return Map.of(); }
        public java.util.List<AgentJournal.AlertContext> alertContext(UUID t) { return java.util.List.of(); }
        public void event(UUID t,UUID r,String type,String summary,UUID invocation) { event(t,r,type,summary); }
        public UUID evidence(UUID t,UUID r,DiagnosticTools.Result result,boolean checkpoint,UUID invocation) { return evidence(t,r,result,checkpoint); }
        public void modelStart(UUID id,UUID t,UUID r,String role,UUID child,int round,String mode) {
            checkActive(t,r); assertThat(started.put(id,new Receipt(round,mode,"STARTED",null))).isNull();
        }
        public void modelFinish(UUID id,String state,DiagnosticModel.Usage usage,long latency) {
            var open=Objects.requireNonNull(started.remove(id)); receipts.add(new Receipt(open.round(),open.mode(),state,usage));
        }
        public void report(UUID t,UUID r,DiagnosticReport value) {
            checkActive(t,r); report=JSON.valueToTree(value).toString();
            for(int i=0;i<ids.size();i++) report=report.replace(ids.get(i).toString(),marker(i));
        }
    }
}
