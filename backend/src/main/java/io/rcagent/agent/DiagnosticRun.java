package io.rcagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.agent.model.DeepSeekDiagnosticModel;
import io.rcagent.agent.model.ModelGateway;
import io.rcagent.agent.model.ModelProperties;
import io.rcagent.agent.store.InvocationLedger;
import io.rcagent.agent.tools.AttachmentDiagnosticTools;
import io.rcagent.agent.tools.ChangeEventDiagnosticTools;
import io.rcagent.agent.tools.DiagnosticToolDispatcher;
import io.rcagent.agent.tools.DiagnosticTools;
import io.rcagent.agent.tools.KnowledgeDiagnosticTools;
import io.rcagent.agent.tools.LogDiagnosticTools;
import io.rcagent.agent.tools.MultiSignalDiagnosticTools;
import io.rcagent.agent.tools.ReadOnlyGuardrail;
import io.rcagent.agent.tools.ToolDefinitions;
import io.rcagent.attachment.AttachmentService;
import io.rcagent.common.BusinessException;
import io.rcagent.task.DiagnosticExecutor;

import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.TreeSet;
import java.util.UUID;

/**
 * One claimed diagnostic run: snapshots settings and tool policy, records the run manifest, and
 * hands the bounded loop to {@link DiagnosticRuntime}. The persisted lease remains the only
 * execution authority.
 */
public final class DiagnosticRun implements DiagnosticExecutor {
    private final AgentSettingsService settingsService;
    private final ModelProperties secrets;
    private final ModelGateway modelGateway;
    private final DiagnosticTools tools;
    private final AgentJournal journal;
    private final ObjectMapper json;
    private final ToolPolicyService policies;
    private final InvocationLedger ledger;
    private final AttachmentService attachmentService;

    public DiagnosticRun(
            AgentSettingsService settingsService,
            ModelProperties secrets,
            ModelGateway modelGateway,
            LogDiagnosticTools logs,
            MultiSignalDiagnosticTools observations,
            ChangeEventDiagnosticTools changes,
            KnowledgeDiagnosticTools knowledge,
            AgentJournal journal,
            ObjectMapper json,
            ToolPolicyService policies,
            InvocationLedger ledger,
            AttachmentDiagnosticTools attachments,
            AttachmentService attachmentService) {
        this.settingsService = settingsService;
        this.secrets = secrets;
        this.modelGateway = modelGateway;
        this.tools = new DiagnosticToolDispatcher(logs, observations, changes, knowledge, attachments);
        this.journal = journal;
        this.json = json;
        this.policies = policies;
        this.ledger = ledger;
        this.attachmentService = attachmentService;
    }

    @Override
    public void execute(UUID task, UUID run) {
        journal.checkActive(task, run);
        var settings = settingsService.settings();
        var policy = policies.settings();
        var authorization = new ReadOnlyGuardrail(policy);
        var allowedTools = ToolDefinitions.effectiveTools(policy);
        var model = new DeepSeekDiagnosticModel(secrets, settings, allowedTools, modelGateway, json);
        String prompt = settings.systemPrompt(allowedTools);

        var manifest = new LinkedHashMap<String, Object>();
        manifest.put("model", settings.model());
        if (secrets.backupConfigured())
            manifest.put("backupModel", secrets.backupModelOr(settings.model()));
        manifest.put("maxTokens", DeepSeekDiagnosticModel.MAX_OUTPUT_TOKENS);
        manifest.put("temperature", DeepSeekDiagnosticModel.TEMPERATURE);
        manifest.put("budget", settings.limits());
        manifest.put("hardCaps", secrets.caps());
        manifest.put("tools", new TreeSet<>(allowedTools));
        manifest.put("promptDigest", sha256(PromptAssembler.effectivePrompt(prompt)));
        if (ledger.manifest(task, run, json.valueToTree(manifest).toString()) != 1)
            throw new BusinessException(
                    "LEASE_LOST", "诊断运行已失去执行权限", HttpStatus.CONFLICT);

        var context =
                new AnalysisContext(
                        new RunEvidence(task, run, json),
                        new RunBudget(
                                settings.limits(),
                                secrets.caps(),
                                secrets.pricing(settings.model())),
                        allowedTools);
        new DiagnosticRuntime(
                        model,
                        tools,
                        journal,
                        json,
                        settings.limits(),
                        prompt,
                        authorization,
                        true,
                        attachmentService)
                .execute(task, run, context);
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
