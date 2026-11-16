package io.rcagent.workspace;

import io.rcagent.common.BusinessException;
import java.util.Map;
import org.springframework.http.HttpStatus;

/** Narrow operation contract; no host path or container/image override; optional exact network target only. */
public record WorkspaceOperation(Kind kind, WorkspacePath path, String input, int seconds, String networkTarget) {
    public WorkspaceOperation(Kind kind,WorkspacePath path,String input,int seconds) { this(kind,path,input,seconds,null); }
    public enum Kind { READ, WRITE, LIST, SHELL }
    public WorkspaceOperation {
        if (kind == null || path == null || seconds < 1 || seconds > 30) throw invalid();
        if(networkTarget!=null) {
            if(kind!=Kind.SHELL) throw invalid();
            WorkspaceNetworkPolicy.parseTarget(networkTarget);
        }
        if (kind == Kind.WRITE || kind == Kind.SHELL) path.writable();
        if (kind == Kind.READ || kind == Kind.WRITE) path.file();
        if (kind == Kind.WRITE || kind == Kind.SHELL) {
            if (input == null || input.length() > 16000 || input.indexOf('\0') >= 0 || kind == Kind.SHELL && input.isBlank()) throw invalid();
        } else if (input != null) throw invalid();
    }
    public Map<String,Object> auditRequest() {
        var audit=new java.util.HashMap<String,Object>(helperRequest());
        audit.put("seconds",seconds);
        if(networkTarget!=null) audit.put("networkTarget",networkTarget);
        return Map.copyOf(audit);
    }
    public boolean readOnly() { return kind == Kind.READ || kind == Kind.LIST; }
    public Map<String, String> helperRequest() {
        return switch (kind) {
            case READ, LIST -> Map.of("operation", kind.name(), "path", path.value());
            case WRITE -> Map.of("operation", kind.name(), "path", path.value(), "content", input);
            case SHELL -> Map.of("operation", kind.name(), "cwd", path.value(), "command", input);
        };
    }
    private static BusinessException invalid() { return new BusinessException("WORKSPACE_INPUT_INVALID", "工作区操作或执行限制无效", HttpStatus.BAD_REQUEST); }
}
