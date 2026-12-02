package io.rcagent.remediation;

import java.util.List;
import java.util.Optional;

/** Closed, service-name-free action catalog shared by the approval console and the dispatcher. */
public final class RemediationActions {
    public static final List<RemediationActionOption> OPTIONS =
            List.of(
                    new RemediationActionOption(
                            "EXPAND_DB_POOL", "扩容/重置数据库连接池", "释放连接池阻塞并扩容连接池"),
                    new RemediationActionOption(
                            "ISOLATE_SLOW_DOWNSTREAM", "熔断/降级慢下游依赖", "隔离慢下游调用，降低级联影响"),
                    new RemediationActionOption(
                            "ROLLBACK_BAD_DEPLOY", "回滚异常发布版本", "将发布版本回滚至上一稳定版本"),
                    new RemediationActionOption(
                            "RELIEVE_CPU_THROTTLE", "解除 CPU 配额限流", "恢复被限流的 CPU 配额"),
                    new RemediationActionOption(
                            "RESTORE_MOCK_OUTPUT", "通用模拟源复位", "兜底复位模拟源至基准阶段"));

    private RemediationActions() {}

    public static Optional<RemediationActionOption> find(String code) {
        return OPTIONS.stream().filter(option -> option.code().equals(code)).findFirst();
    }
}
