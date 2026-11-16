package io.rcagent.workspace;

import io.rcagent.common.*;
import io.rcagent.task.TaskMapper;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkspaceMaterials {
    public record View(String path,int bytes,String actor,java.time.Instant importedAt) {}
    private final WorkspaceSessionMapper sessions;
    private final TaskMapper tasks;
    public WorkspaceMaterials(WorkspaceSessionMapper sessions,TaskMapper tasks) { this.sessions=sessions; this.tasks=tasks; }
    public List<View> list(UUID task) {
        if(tasks.find(task).isEmpty()) throw failure("TASK_NOT_FOUND");
        return sessions.materials(task).stream().map(file -> new View(file.path(),file.byteLength(),file.actor(),file.createdAt())).toList();
    }
    @Transactional public void importText(UUID task,String path,String content,String actor) {
        var target=new WorkspacePath(path); target.file();
        if(!path.startsWith("materials/") || content==null || content.length()>16000) throw failure("WORKSPACE_MATERIAL_INVALID");
        if(tasks.lockMany(Set.of(task)).isEmpty()) throw failure("TASK_NOT_FOUND");
        if(sessions.hasSession(task)) throw failure("WORKSPACE_MATERIALS_FROZEN");
        // Import is explicit administrator input. Redact credentials before durable storage or sandbox exposure.
        byte[] bytes=ObservationRedaction.redact(content).getBytes(StandardCharsets.UTF_8);
        var existing=sessions.materials(task);
        long size=existing.stream().filter(file -> !file.path().equals(path)).mapToLong(WorkspaceSessionMapper.Material::byteLength).sum()+bytes.length;
        long count=existing.stream().filter(file -> !file.path().equals(path)).count()+1;
        if(bytes.length>65536 || size>262144 || count>64) throw failure("WORKSPACE_MATERIAL_LIMIT");
        sessions.addMaterial(task,path,Base64.getEncoder().encodeToString(bytes),bytes.length,actor);
    }
    private static BusinessException failure(String code) {
        return new BusinessException(code,"材料不可导入；仅支持受限文本，工作区首次分配后材料冻结",HttpStatus.CONFLICT);
    }
}
