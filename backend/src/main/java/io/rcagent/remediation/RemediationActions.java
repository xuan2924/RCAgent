package io.rcagent.remediation;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Action catalog shared by the approval console and the dispatcher. The built-in list is standard
 * operations wording with no environment-specific service or mock vocabulary; deployments extend it
 * through {@code rcagent.remediation.actions}. Unknown action codes are rejected when a request is
 * created, so the dispatcher only ever receives catalogued operations.
 */
@Component
public final class RemediationActions {
    public static final List<RemediationActionOption> DEFAULT_OPTIONS =
            List.of(
                    new RemediationActionOption(
                            "ROLLBACK_DEPLOYMENT", "回滚异常发布版本", "将发布版本回滚至上一稳定版本"),
                    new RemediationActionOption(
                            "SCALE_REPLICAS", "调整工作负载副本数", "按负载扩容或缩容工作负载副本"),
                    new RemediationActionOption(
                            "EXPAND_DB_POOL", "扩容/重置数据库连接池", "释放连接池阻塞并扩容连接池"),
                    new RemediationActionOption(
                            "RESTART_WORKLOAD", "重启工作负载", "滚动重启目标工作负载实例"),
                    new RemediationActionOption(
                            "SHIFT_TRAFFIC", "切换流量", "将流量切至健康副本或备用区域"));

    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{2,63}");
    private static final int MAX_LABEL = 120;
    private static final int MAX_DESCRIPTION = 500;

    private final List<RemediationActionOption> options;
    private final Map<String, RemediationActionOption> byCode;

    public RemediationActions(ActionDispatcherProperties properties) {
        List<RemediationActionOption> configured =
                properties == null ? List.of() : properties.actions();
        var merged = new LinkedHashMap<String, RemediationActionOption>();
        DEFAULT_OPTIONS.forEach(option -> merged.put(option.code(), option));
        for (int index = 0; index < configured.size(); index++) {
            RemediationActionOption option = configured.get(index);
            String name =
                    option == null || option.code() == null
                            ? "actions[" + index + "]"
                            : "action '" + option.code() + "'";
            if (option == null
                    || option.code() == null
                    || !CODE.matcher(option.code()).matches()) {
                throw new IllegalStateException(
                        name + ": code must match " + CODE.pattern());
            }
            if (option.label() == null
                    || option.label().isBlank()
                    || option.label().length() > MAX_LABEL) {
                throw new IllegalStateException(
                        name + ": label must be 1-" + MAX_LABEL + " characters");
            }
            if (option.description() == null
                    || option.description().isBlank()
                    || option.description().length() > MAX_DESCRIPTION) {
                throw new IllegalStateException(
                        name + ": description must be 1-" + MAX_DESCRIPTION + " characters");
            }
            if (merged.putIfAbsent(option.code(), option) != null) {
                throw new IllegalStateException(name + ": duplicate action code");
            }
        }
        this.options = List.copyOf(merged.values());
        var index = new LinkedHashMap<String, RemediationActionOption>();
        options.forEach(option -> index.put(option.code(), option));
        this.byCode = Map.copyOf(index);
    }

    public List<RemediationActionOption> options() {
        return options;
    }

    public Optional<RemediationActionOption> find(String code) {
        return code == null ? Optional.empty() : Optional.ofNullable(byCode.get(code));
    }
}
