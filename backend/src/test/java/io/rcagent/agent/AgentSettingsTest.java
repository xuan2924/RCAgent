package io.rcagent.agent;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AgentSettingsTest {
    @Test void defaultPromptOpensKnowledgeOnlyAsHistoricalReference() {
        String prompt = AgentSettings.defaults().systemPrompt();
        assertThat(prompt).contains("search_knowledge", "历史参考", "不计作观测查询",
                "不能单独支撑CANDIDATES或NO_ANOMALY_OBSERVED");
    }
}
