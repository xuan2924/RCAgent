// 由 npm run generate:api-types 从 openapi/rcagent-api.json 生成，请勿手工修改。

export interface paths {
    "/api/admin/runtime-config": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["current"];
        put?: never;
        post: operations["publish"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/alerts": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["list_7"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/alerts/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["detail"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/alerts/{id}/events": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["events_1"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/changes/webhook": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["accept"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/configuration/agent": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["configuration"];
        put: operations["configure_2"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/configuration/tool-policy": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["policy"];
        put: operations["configure_1"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/correlation": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["query_4"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/domains": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["list_6"];
        put?: never;
        post: operations["create_4"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/domains/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put: operations["update_2"];
        post?: never;
        delete: operations["delete_2"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/knowledge": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["list_5"];
        put?: never;
        post: operations["create_3"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/knowledge/embedding": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["status"];
        put: operations["configure"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/knowledge/reports/{task}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["report"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/knowledge/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put: operations["update_1"];
        post?: never;
        delete: operations["delete_1"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/logs": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["query_3"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/metrics": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["query_2"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/outbound-events/dead": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["dead"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/outbound-events/{eventId}/retry": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["retry"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/reports/feedback/summary": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["summary"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/service-aliases": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["list"];
        put: operations["update"];
        post: operations["create"];
        delete: operations["delete"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/session": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["session"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/session/csrf": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["csrf"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["list_1"];
        put?: never;
        post: operations["create_1"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["get_1"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{id}/cancel": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["cancel"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{id}/events": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["events"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{id}/evidence": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["evidence"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{id}/invocations": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["invocations"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{id}/report": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["report_1"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{id}/stream": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["stream"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{task}/attachments": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["list_4"];
        put?: never;
        post: operations["upload"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{task}/attempts": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["view"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{task}/remediation-requests": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["list_3"];
        put?: never;
        post: operations["create_2"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{task}/remediation-requests/catalog": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["catalog"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{task}/remediation-requests/{id}/decision": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["decide"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{task}/remediation-requests/{id}/verifications": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["verifications"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{task}/report/feedback": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["list_2"];
        put?: never;
        post: operations["submit"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/telemetry/changes": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["query_1"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/telemetry/kafka-health": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["get"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/telemetry/metrics": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["metrics"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/telemetry/services": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["services"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/topology": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["query"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/traces": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["search"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/traces/{traceId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["trace"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
}
export type webhooks = Record<string, never>;
export interface components {
    schemas: {
        AgentLimits: {
            /** Format: int32 */
            contextCharacters: number;
            /** Format: int32 */
            responseCharacters: number;
            /** Format: int32 */
            rounds: number;
            /** Format: int32 */
            toolCalls: number;
        };
        AgentRunEvent: {
            /** Format: date-time */
            createdAt: string;
            id: string;
            /** Format: uuid */
            invocationId?: string;
            /** Format: uuid */
            runId: string;
            summary: string;
            type: string;
        };
        AgentRunEvidence: {
            content: string;
            /** Format: date-time */
            createdAt: string;
            hasObservations: boolean;
            /** Format: uuid */
            id: string;
            /** Format: uuid */
            invocationId?: string;
            /** Format: uuid */
            runId: string;
            scope?: components["schemas"]["JsonNode"];
            source: string;
        };
        AgentSettings: {
            limits: components["schemas"]["AgentLimits"];
            model: string;
            prompt: string;
        };
        AgentSettingsView: {
            keyConfigured: boolean;
            settings: components["schemas"]["AgentSettings"];
        };
        AlertDetail: {
            alert: components["schemas"]["AlertView"];
            labels: {
                [key: string]: string;
            };
        };
        AlertEventView: {
            alertId: string;
            annotations: {
                [key: string]: string;
            };
            /** Format: int64 */
            deliveries: number;
            /** Format: date-time */
            endsAt: string | null;
            /** Format: date-time */
            firstReceivedAt: string;
            groupId: string;
            groupKey: string;
            id: string;
            /** Format: date-time */
            lastReceivedAt: string;
            receiver: string;
            /** Format: date-time */
            startsAt: string;
            status: string;
            taskOutcome: string | null;
            /** Format: int64 */
            truncatedAlerts: number;
        };
        AlertPageAlertEventView: {
            hasMore: boolean;
            items: components["schemas"]["AlertEventView"][];
            nextCursor: string | null;
        };
        AlertPageAlertView: {
            hasMore: boolean;
            items: components["schemas"]["AlertView"][];
            nextCursor: string | null;
        };
        AlertView: {
            /** Format: date-time */
            createdAt: string;
            /** Format: date-time */
            endsAt: string | null;
            id: string;
            /** Format: date-time */
            lastReceivedAt: string;
            name: string | null;
            service: string | null;
            source: string;
            /** Format: date-time */
            startsAt: string;
            status: string;
            /** Format: uuid */
            taskId: string | null;
            taskStatus: string | null;
        };
        AttachmentView: {
            /** Format: int32 */
            byteLength: number;
            filename: string;
            /** Format: uuid */
            id: string;
            mediaType: string;
            /** Format: date-time */
            uploadedAt: string;
            uploadedBy: string;
        };
        ChangeEvent: {
            actor: string;
            /** @enum {string} */
            changeType: "DEPLOY" | "CONFIG" | "K8S_EVENT" | "DB_SCHEMA" | "SCALE";
            environment: string;
            /** Format: uuid */
            id: string;
            metadata: {
                [key: string]: unknown;
            };
            /** Format: date-time */
            occurredAt: string;
            service: string;
            source: string;
            summary: string;
            title: string;
            versionAfter: string | null;
            versionBefore: string | null;
        };
        ChangeEventReceipt: {
            /** Format: uuid */
            id: string;
        };
        ChangeEventRequest: {
            actor?: string;
            /** @enum {string} */
            changeType: "DEPLOY" | "CONFIG" | "K8S_EVENT" | "DB_SCHEMA" | "SCALE";
            environment?: string;
            /** Format: uuid */
            id?: string;
            metadata?: {
                [key: string]: unknown;
            };
            /** Format: date-time */
            occurredAt: string;
            service: string;
            source: string;
            summary?: string;
            title: string;
            versionAfter?: string;
            versionBefore?: string;
        };
        ChangeEventsView: {
            events: components["schemas"]["ChangeEvent"][];
            hasMore: boolean;
            /** Format: int32 */
            nextOffset: number | null;
            resolution: components["schemas"]["ServiceAliasResolution"];
            /** @enum {string} */
            state: "NO_DATA" | "READY";
        };
        CorrelationContextLog: {
            entry: components["schemas"]["LogView"];
            /** @enum {string} */
            relation: "UNLINKED" | "INVALID_TRACE_ID" | "TRACE_ID" | "OTHER_TRACE" | "HAS_TRACE_ID";
        };
        CorrelationLinkedLogs: {
            /** @enum {string} */
            method: "TRACE_ID";
            /** @description 仅在提供 traceId 时出现；未请求时省略 */
            page?: components["schemas"]["CorrelationLogPage"];
            /** @enum {string} */
            state: "NOT_REQUESTED" | "NO_DATA" | "READY";
        };
        CorrelationLogPage: {
            hasMore: boolean;
            /** Format: int32 */
            nextOffset: number | null;
            rows: components["schemas"]["LogView"][];
            /** @enum {string} */
            state: "NO_DATA" | "READY";
        };
        CorrelationMetrics: {
            /** @enum {string} */
            method: "SERVICE_INSTANCE_TIME";
            /** @description 仅在提供 metricName 时出现；未请求时省略 */
            result?: components["schemas"]["MetricResult"];
            /** @enum {string} */
            state: "NOT_REQUESTED" | "NO_DATA" | "READY";
        };
        CorrelationResult: {
            /** @enum {string} */
            consistency: "INDEPENDENT_QUERIES";
            contextTruncated: boolean;
            /** Format: date-time */
            end: string;
            linkedLogs: components["schemas"]["CorrelationLinkedLogs"];
            metrics: components["schemas"]["CorrelationMetrics"];
            source: string;
            /** Format: date-time */
            start: string;
            timeContext: components["schemas"]["CorrelationContextLog"][];
            /** @enum {string} */
            timeContextState: "NO_DATA" | "READY";
        };
        CreateRequest: {
            id: string;
            name: string;
        };
        CsrfView: {
            headerName?: string;
            token?: string;
        };
        DiagnosticReport: {
            affectedServices: string[];
            causes: components["schemas"]["Hypothesis"][];
            missingData: string[];
            observations: components["schemas"]["Observation"][];
            recommendations: components["schemas"]["Recommendation"][];
            relatedTraces: components["schemas"]["RelatedTrace"][];
            summary: string;
            suspectedSources: components["schemas"]["SuspectedSource"][];
            uncertainties: string[];
            /** @enum {string} */
            verdict: "CANDIDATES" | "NO_ANOMALY_OBSERVED" | "INSUFFICIENT_EVIDENCE";
        };
        Domain: {
            id?: string;
            name?: string;
        };
        EmbeddingCounts: {
            /** Format: int64 */
            pending?: number;
            /** Format: int64 */
            ready?: number;
            /** Format: int64 */
            total?: number;
        };
        EmbeddingIndexer: {
            /** Format: int32 */
            lastBatchSize?: number;
            lastErrorCode?: string;
            /** Format: int32 */
            lastFailed?: number;
            /** Format: int32 */
            lastPublished?: number;
            /** Format: date-time */
            lastRunAt?: string;
            running?: boolean;
        };
        EmbeddingSettings: {
            /** Format: int32 */
            dimensions: number;
            enabled: boolean;
            /** Format: double */
            minimumScore: number;
            model: string;
            providerIdentity: string;
            /** Format: int64 */
            version: number;
        };
        EmbeddingStatus: {
            counts?: components["schemas"]["EmbeddingCounts"];
            indexer?: components["schemas"]["EmbeddingIndexer"];
            keyConfigured?: boolean;
            providerMatches?: boolean;
            settings?: components["schemas"]["EmbeddingSettings"];
        };
        EmbeddingUpdate: {
            confirmed?: boolean;
            /** Format: int32 */
            dimensions?: number;
            enabled?: boolean;
            /** Format: double */
            minimumScore?: number;
            model?: string;
            /** Format: int64 */
            version?: number;
        };
        ErrorSampleView: {
            actualRootCause: string;
            latestNote?: string | null;
            /** Format: date-time */
            latestSubmittedAt: string;
            /** Format: uuid */
            latestTaskId: string;
            /** Format: int64 */
            occurrences: number;
        };
        FeedbackSummaryView: {
            /** Format: int64 */
            accurate: number;
            /** Format: double */
            accurateRatio: number;
            /** Format: int64 */
            inaccurate: number;
            service?: string | null;
            services: components["schemas"]["ServiceAccuracyView"][];
            /** Format: date-time */
            since?: string | null;
            topErrors: components["schemas"]["ErrorSampleView"][];
            /** Format: int64 */
            total: number;
            /** Format: date-time */
            until?: string | null;
        };
        Field: {
            /** @description 空值或协议噪声字段 */
            empty: boolean;
            key: string;
            value: string;
        };
        Hypothesis: {
            description: string;
            evidenceIds: string[];
        };
        Invocations: {
            /** Format: int64 */
            knownUsage?: number;
            rows?: components["schemas"]["Row"][];
            /** Format: int32 */
            total?: number;
        };
        JsonNode: unknown;
        KnowledgeConfirmation: {
            confirmed: boolean;
            /** Format: int64 */
            version: number;
        };
        KnowledgeEntry: {
            content: string;
            /** Format: date-time */
            createdAt: string;
            createdBy: string;
            /** Format: uuid */
            id: string;
            /** Format: uuid */
            reportRun: string | null;
            /** Format: uuid */
            reportTask: string | null;
            source: string;
            title: string;
            /** Format: date-time */
            updatedAt: string;
            updatedBy: string;
            /** Format: int64 */
            version: number;
        };
        KnowledgePage: {
            entries: components["schemas"]["KnowledgeEntry"][];
            hasMore: boolean;
            /** Format: int32 */
            nextOffset: number | null;
        };
        KnowledgeReportImport: {
            confirmed: boolean;
            /** Format: uuid */
            runId: string;
            title: string;
        };
        KnowledgeWrite: {
            confirmed: boolean;
            content: string;
            source: string;
            title: string;
            /** Format: int64 */
            version: number | null;
        };
        LogView: {
            attributes: components["schemas"]["Field"][];
            /** @description 可读正文；无法解析的普通文本只填此字段 */
            body: string;
            /** Format: uuid */
            eventId: string;
            instance: string;
            /** @description 原始存储文本 */
            message: string;
            protocol: components["schemas"]["Field"][];
            service: string;
            severity: string;
            spanId: string | null;
            /** @description message 是否为可解析的 JSON 结构 */
            structured: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId: string | null;
        };
        LogsResolvedView: {
            hasMore: boolean;
            /** Format: int32 */
            nextOffset: number | null;
            resolution: components["schemas"]["ServiceAliasResolution"];
            rows: components["schemas"]["LogView"][];
            /** @enum {string} */
            state: "NO_DATA" | "READY";
        };
        MetricDescriptor: {
            /** @enum {string} */
            kind: "GAUGE" | "COUNTER";
            labelKeys: string[];
            labelsTruncated: boolean;
            name: string;
            unit: string;
        };
        MetricIdentity: {
            instance: string;
            /** @enum {string} */
            kind: "GAUGE" | "COUNTER";
            labels: {
                [key: string]: string;
            };
            name: string;
            service: string;
            unit: string;
        };
        MetricPoint: {
            partial: boolean;
            /** Format: int64 */
            sampleCount: number;
            /** Format: date-time */
            timestamp: string;
            /** Format: double */
            value: number;
        };
        MetricResult: {
            /** @enum {string} */
            aggregation: "RAW" | "AVG" | "MIN" | "MAX" | "LAST" | "SUM";
            /** Format: int32 */
            bucketSeconds: number;
            /** Format: date-time */
            end: string;
            series: components["schemas"]["MetricSeries"][];
            /** Format: date-time */
            start: string;
            /** @enum {string} */
            state: "NO_DATA" | "READY";
            truncated: boolean;
        };
        MetricSeries: {
            identity: components["schemas"]["MetricIdentity"];
            points: components["schemas"]["MetricPoint"][];
        };
        MetricsQueryResolvedView: {
            /** @enum {string} */
            aggregation: "RAW" | "AVG" | "MIN" | "MAX" | "LAST" | "SUM";
            /** Format: int32 */
            bucketSeconds: number;
            /** Format: date-time */
            end: string;
            resolution: components["schemas"]["ServiceAliasResolution"];
            series: components["schemas"]["MetricSeries"][];
            /** Format: date-time */
            start: string;
            /** @enum {string} */
            state: "NO_DATA" | "READY";
            truncated: boolean;
        };
        MetricsResolvedView: {
            /** Format: date-time */
            end: string;
            metrics: components["schemas"]["MetricDescriptor"][];
            nextCursor: string | null;
            resolution: components["schemas"]["ServiceAliasResolution"];
            /** Format: date-time */
            start: string;
            truncated: boolean;
        };
        Observation: {
            description: string;
            evidenceIds: string[];
        };
        OutboundEventView: {
            aggregateId?: string;
            aggregateType?: string;
            /** Format: int32 */
            attempts?: number;
            /** Format: date-time */
            createdAt?: string;
            /** Format: date-time */
            deliveredAt?: string;
            /** Format: uuid */
            eventId?: string;
            eventType?: string;
            lastError?: string;
            /** Format: date-time */
            nextAttemptAt?: string;
            payload?: components["schemas"]["JsonNode"];
            state?: string;
        };
        Partition: {
            /** Format: int64 */
            committed?: number;
            /** Format: int64 */
            earliest?: number;
            invalid?: boolean;
            /** Format: int64 */
            lag?: number;
            /** Format: int64 */
            latest?: number;
            /** Format: int32 */
            partition?: number;
            topic?: string;
        };
        Recommendation: {
            action: string;
            commandExamples: string[];
            preconditions: string[];
            risk: string;
            rollback: string | null;
            steps: string[];
            target: string | null;
        };
        RecoveryVerificationView: {
            /** Format: date-time */
            checkedAt?: string;
            observations?: components["schemas"]["JsonNode"];
            reason?: string;
            /** Format: uuid */
            requestId?: string;
            ruleKey?: string;
            /** Format: uuid */
            taskId?: string;
            terminal?: boolean;
            verdict?: string;
            /** Format: int32 */
            version?: number;
            /** Format: date-time */
            windowEnd?: string;
            /** Format: date-time */
            windowStart?: string;
        };
        RelatedTrace: {
            evidenceIds: string[];
            traceId: string;
        };
        RemediationActionOption: {
            code: string;
            description: string;
            label: string;
        };
        RemediationCatalog: {
            actions: components["schemas"]["RemediationActionOption"][];
            configured: boolean;
            eligible: boolean;
            /** Format: uuid */
            runId: string | null;
            service: string | null;
        };
        RemediationCreateCommand: {
            action: string;
            parameters: components["schemas"]["JsonNode"];
            /** Format: uuid */
            requestId: string;
        };
        RemediationDecision: {
            /** @enum {string} */
            decision: "APPROVE" | "REJECT";
            fingerprint: string;
        };
        RemediationRequestView: {
            action: string;
            /** Format: date-time */
            consumedAt: string | null;
            /** Format: date-time */
            deadlineAt: string | null;
            /** Format: date-time */
            decidedAt: string | null;
            decidedBy: string | null;
            failure: string | null;
            fingerprint: string;
            /** Format: uuid */
            id: string;
            parameters: components["schemas"]["JsonNode"];
            receipt: string | null;
            /** Format: date-time */
            requestedAt: string;
            requestedBy: string;
            /** Format: uuid */
            runId: string;
            /** @enum {string} */
            state: "PENDING" | "APPROVED" | "REJECTED" | "EXPIRED" | "CONSUMED" | "DISPATCHED" | "UNCERTAIN" | "FAILED";
            /** Format: uuid */
            taskId: string;
            /** Format: int64 */
            version: number;
        };
        ReportFeedbackRequest: {
            accurate: boolean;
            actualRootCause?: string;
            note?: string;
        };
        ReportFeedbackView: {
            accurate: boolean;
            actualRootCause?: string | null;
            /** Format: uuid */
            id: string;
            note?: string | null;
            /** Format: uuid */
            runId: string;
            /** Format: date-time */
            submittedAt: string;
            submittedBy: string;
            /** Format: uuid */
            taskId: string;
            /** Format: date-time */
            updatedAt: string;
        };
        ReportView: {
            report?: components["schemas"]["DiagnosticReport"];
            /** Format: uuid */
            runId: string | null;
            /** @enum {string} */
            state: "PUBLISHED" | "NOT_PUBLISHED";
        };
        Row: {
            finishReason?: string;
            /** Format: date-time */
            finishedAt?: string;
            /** Format: int32 */
            inputTokens?: number;
            /** Format: uuid */
            invocationId?: string;
            /** Format: int64 */
            latencyMs?: number;
            mode?: string;
            model?: string;
            /** Format: int32 */
            outputTokens?: number;
            /** Format: int32 */
            roundNo?: number;
            /** Format: uuid */
            runId?: string;
            /** Format: date-time */
            startedAt?: string;
            state?: string;
            /** Format: uuid */
            taskId?: string;
            /** Format: int32 */
            totalTokens?: number;
        };
        RuntimeConfigRequest: {
            /** Format: int32 */
            leaseSeconds?: number;
            /** Format: int32 */
            maxAttempts?: number;
            /** Format: int32 */
            timeoutSeconds?: number;
        };
        RuntimeConfigVersion: {
            parameters?: components["schemas"]["RuntimeParameters"];
            /** Format: int64 */
            version?: number;
        };
        RuntimeParameters: {
            /** Format: int32 */
            leaseSeconds?: number;
            /** Format: int32 */
            maxAttempts?: number;
            /** Format: int32 */
            timeoutSeconds?: number;
        };
        ServiceAccuracyView: {
            /** Format: int64 */
            accurate: number;
            /** Format: double */
            accurateRatio: number;
            /** Format: int64 */
            inaccurate: number;
            service: string;
            /** Format: int64 */
            total: number;
        };
        ServiceAlias: {
            alias?: string;
            canonicalService?: string;
            domainId?: string;
            sourceSystem?: string;
        };
        ServiceAliasRequest: {
            alias: string;
            canonicalService: string;
            domainId: string;
            sourceSystem: string;
        };
        ServiceAliasResolution: {
            aliased: boolean;
            domain: string | null;
            input: string;
            service: string;
        };
        ServiceEdge: {
            /** Format: int32 */
            errorRelations: number;
            examples: components["schemas"]["ServiceEdgeExample"][];
            examplesTruncated: boolean;
            /** Format: int32 */
            observedRelations: number;
            source: string;
            target: string;
        };
        ServiceEdgeExample: {
            parentSpanId: string;
            spanId: string;
            traceId: string;
        };
        ServiceNode: {
            /** Format: int32 */
            conflictingSpans: number;
            /** Format: int32 */
            errorSpans: number;
            instances: string[];
            /** Format: int32 */
            observedSpans: number;
            service: string;
        };
        ServiceTopology: {
            candidateTraceIds: string[];
            /** @enum {string} */
            completeness: "UNKNOWN" | "INCOMPLETE";
            edges: components["schemas"]["ServiceEdge"][];
            /** Format: date-time */
            end: string;
            issues: components["schemas"]["TopologyIssue"][];
            nodes: components["schemas"]["ServiceNode"][];
            restrictions: string[];
            source: string;
            /** Format: date-time */
            start: string;
            /** @enum {string} */
            state: "NO_DATA" | "READY";
            traceCoverage: components["schemas"]["TraceCoverage"];
            truncated: boolean;
        };
        ServicesResult: {
            /** Format: date-time */
            end: string;
            nextCursor: string | null;
            services: string[];
            /** Format: date-time */
            start: string;
            truncated: boolean;
        };
        SessionView: {
            roles?: string[];
            username?: string;
        };
        Snapshot: {
            consistency?: string;
            partitions?: components["schemas"]["Partition"][];
        };
        SseEmitter: {
            /** Format: int64 */
            timeout?: number | null;
        };
        SuspectedSource: {
            evidenceIds: string[];
            service: string;
        };
        TaskAttemptsView: {
            /** Format: int32 */
            attemptTimeoutSeconds: number;
            /** Format: int32 */
            attempts: number;
            /** Format: int32 */
            maxAttempts: number;
            reason: string | null;
            replaySafe: boolean;
            /** Format: int32 */
            retries: number;
            status: string;
        };
        TaskCreatedView: {
            /** Format: date-time */
            createdAt: string;
            createdBy: string;
            /** Format: date-time */
            end: string;
            failure?: string;
            /** Format: uuid */
            id: string;
            resolution: components["schemas"]["ServiceAliasResolution"];
            service: string;
            /** Format: date-time */
            start: string;
            /** @enum {string} */
            status: "QUEUED" | "RUNNING" | "NEEDS_ATTENTION" | "COMPLETED" | "FAILED" | "CANCELLED" | "UNKNOWN";
            symptom: string;
        };
        TaskRequest: {
            domain?: string;
            /** Format: date-time */
            end: string;
            requestId: string;
            service: string;
            /** Format: date-time */
            start: string;
            symptom: string;
        };
        TaskView: {
            /** Format: date-time */
            createdAt: string;
            createdBy: string;
            /** Format: date-time */
            end: string;
            failure: string | null;
            /** Format: uuid */
            id: string;
            service: string;
            /** Format: date-time */
            start: string;
            /** @enum {string} */
            status: "QUEUED" | "RUNNING" | "NEEDS_ATTENTION" | "COMPLETED" | "FAILED" | "CANCELLED" | "UNKNOWN";
            symptom: string;
        };
        ToolPolicy: {
            tools: {
                [key: string]: "AUTO" | "DENY";
            };
        };
        TopologyIssue: {
            missingParentIds: string[];
            traceId: string;
            warnings: string[];
        };
        TraceCoverage: {
            /** @enum {string} */
            historicalPolicy: "UNKNOWN";
            notice: string;
            /** @enum {string} */
            populationCoverage: "UNKNOWN";
            requestTotalsAvailable: boolean;
            samplingPossible: boolean;
        };
        TraceMatch: {
            /** Format: date-time */
            firstSeen: string;
            /** Format: date-time */
            lastSeen: string;
            /** Format: int64 */
            matchedErrorCount: number;
            /** Format: int64 */
            matchedSpanCount: number;
            traceId: string;
        };
        TraceNode: {
            conflictingVariants: components["schemas"]["TraceSpan"][];
            /** Format: int32 */
            depth: number;
            /** Format: double */
            durationMillis: number;
            /** Format: double */
            offsetMillis: number;
            span: components["schemas"]["TraceSpan"];
            warnings: string[];
        };
        TraceSpan: {
            attributes: {
                [key: string]: string;
            };
            /** Format: date-time */
            end: string;
            instance: string;
            /** @enum {string} */
            kind: "INTERNAL" | "SERVER" | "CLIENT" | "PRODUCER" | "CONSUMER";
            name: string;
            parentSpanId?: string | null;
            service: string;
            spanId: string;
            /** Format: date-time */
            start: string;
            /** @enum {string} */
            status: "UNSET" | "OK" | "ERROR";
            statusMessage: string;
            traceId: string;
        };
        TraceView: {
            /** @enum {string} */
            completeness: "UNKNOWN" | "INCOMPLETE";
            /** Format: date-time */
            end: string;
            missingParentIds: string[];
            nodes: components["schemas"]["TraceNode"][];
            source: string;
            /** Format: date-time */
            start: string;
            /** @enum {string} */
            state: "NO_DATA" | "READY";
            traceCoverage: components["schemas"]["TraceCoverage"];
            traceId: string;
            truncated: boolean;
            warnings: string[];
        };
        TracesSearchResolvedView: {
            /** Format: date-time */
            end: string;
            resolution: components["schemas"]["ServiceAliasResolution"];
            source: string;
            /** Format: date-time */
            start: string;
            /** @enum {string} */
            state: "NO_DATA" | "READY";
            traceCoverage: components["schemas"]["TraceCoverage"];
            traces: components["schemas"]["TraceMatch"][];
            truncated: boolean;
        };
        UpdateRequest: {
            name: string;
        };
    };
    responses: never;
    parameters: never;
    requestBodies: never;
    headers: never;
    pathItems: never;
}
export type $defs = Record<string, never>;
export interface operations {
    current: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["RuntimeConfigVersion"];
                };
            };
        };
    };
    publish: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RuntimeConfigRequest"];
            };
        };
        responses: {
            /** @description Created */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["RuntimeConfigVersion"];
                };
            };
        };
    };
    list_7: {
        parameters: {
            query?: {
                service?: string;
                domain?: string;
                status?: "FIRING" | "RESOLVED";
                before?: string;
                limit?: number;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["AlertPageAlertView"];
                };
            };
        };
    };
    detail: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["AlertDetail"];
                };
            };
        };
    };
    events_1: {
        parameters: {
            query?: {
                before?: string;
                limit?: number;
            };
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["AlertPageAlertEventView"];
                };
            };
        };
    };
    accept: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ChangeEventRequest"];
            };
        };
        responses: {
            /** @description Accepted */
            202: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["ChangeEventReceipt"];
                };
            };
        };
    };
    configuration: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["AgentSettingsView"];
                };
            };
        };
    };
    configure_2: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AgentSettings"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["AgentSettingsView"];
                };
            };
        };
    };
    policy: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["ToolPolicy"];
                };
            };
        };
    };
    configure_1: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ToolPolicy"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["ToolPolicy"];
                };
            };
        };
    };
    query_4: {
        parameters: {
            query: {
                service: string;
                domain?: string;
                instance?: string;
                traceId?: string;
                start: string;
                end: string;
                metricName?: string;
                metricKind?: "GAUGE" | "COUNTER";
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["CorrelationResult"];
                };
            };
        };
    };
    list_6: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Domain"][];
                };
            };
        };
    };
    create_4: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CreateRequest"];
            };
        };
        responses: {
            /** @description Created */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    update_2: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["UpdateRequest"];
            };
        };
        responses: {
            /** @description No Content */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    delete_2: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description No Content */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    list_5: {
        parameters: {
            query?: {
                query?: string;
                offset?: number;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["KnowledgePage"];
                };
            };
        };
    };
    create_3: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["KnowledgeWrite"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["KnowledgeEntry"];
                };
            };
        };
    };
    status: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["EmbeddingStatus"];
                };
            };
        };
    };
    configure: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["EmbeddingUpdate"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["EmbeddingStatus"];
                };
            };
        };
    };
    report: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                task: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["KnowledgeReportImport"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["KnowledgeEntry"];
                };
            };
        };
    };
    update_1: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["KnowledgeWrite"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["KnowledgeEntry"];
                };
            };
        };
    };
    delete_1: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["KnowledgeConfirmation"];
            };
        };
        responses: {
            /** @description No Content */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    query_3: {
        parameters: {
            query: {
                service?: string;
                domain?: string;
                instance?: string;
                start: string;
                end: string;
                keyword?: string;
                traceId?: string;
                severity?: string;
                limit?: number;
                offset?: number;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["LogsResolvedView"];
                };
            };
        };
    };
    query_2: {
        parameters: {
            query: {
                service: string;
                domain?: string;
                name: string;
                kind?: "GAUGE" | "COUNTER";
                instance?: string;
                start: string;
                end: string;
                aggregation?: "RAW" | "AVG" | "MIN" | "MAX" | "LAST" | "SUM";
                bucketSeconds?: number;
                limit?: number;
                labelKey?: string;
                labelValue?: string;
                labelFilter?: string[];
                acrossInstances?: boolean;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["MetricsQueryResolvedView"];
                };
            };
        };
    };
    dead: {
        parameters: {
            query?: {
                limit?: number;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["OutboundEventView"][];
                };
            };
        };
    };
    retry: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                eventId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["OutboundEventView"];
                };
            };
        };
    };
    summary: {
        parameters: {
            query?: {
                since?: string;
                until?: string;
                service?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["FeedbackSummaryView"];
                };
            };
        };
    };
    list: {
        parameters: {
            query?: {
                domainId?: string;
                sourceSystem?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["ServiceAlias"][];
                };
            };
        };
    };
    update: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ServiceAliasRequest"];
            };
        };
        responses: {
            /** @description No Content */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ServiceAliasRequest"];
            };
        };
        responses: {
            /** @description Created */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    delete: {
        parameters: {
            query: {
                alias: string;
                sourceSystem?: string;
                domainId?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description No Content */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    session: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["SessionView"];
                };
            };
        };
    };
    csrf: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["CsrfView"];
                };
            };
        };
    };
    list_1: {
        parameters: {
            query?: {
                before?: string;
                limit?: number;
                service?: string;
                status?: string;
                sourceType?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["TaskView"][];
                };
            };
        };
    };
    create_1: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["TaskRequest"];
            };
        };
        responses: {
            /** @description Created */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["TaskCreatedView"];
                };
            };
        };
    };
    get_1: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["TaskView"];
                };
            };
        };
    };
    cancel: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description No Content */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    events: {
        parameters: {
            query?: {
                after?: number;
            };
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["AgentRunEvent"][];
                };
            };
        };
    };
    evidence: {
        parameters: {
            query: {
                run: string;
            };
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["AgentRunEvidence"][];
                };
            };
        };
    };
    invocations: {
        parameters: {
            query: {
                run: string;
            };
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Invocations"];
                };
            };
        };
    };
    report_1: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["ReportView"];
                };
            };
        };
    };
    stream: {
        parameters: {
            query?: {
                after?: number;
            };
            header?: {
                "Last-Event-ID"?: number;
            };
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "text/event-stream": components["schemas"]["SseEmitter"];
                };
            };
        };
    };
    list_4: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                task: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["AttachmentView"][];
                };
            };
        };
    };
    upload: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                task: string;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "multipart/form-data": {
                    /** Format: binary */
                    file: string;
                };
            };
        };
        responses: {
            /** @description No Content */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    view: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                task: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["TaskAttemptsView"];
                };
            };
        };
    };
    list_3: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                task: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["RemediationRequestView"][];
                };
            };
        };
    };
    create_2: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                task: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RemediationCreateCommand"];
            };
        };
        responses: {
            /** @description Created */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["RemediationRequestView"];
                };
            };
        };
    };
    catalog: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                task: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["RemediationCatalog"];
                };
            };
        };
    };
    decide: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                task: string;
                id: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RemediationDecision"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["RemediationRequestView"];
                };
            };
        };
    };
    verifications: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                task: string;
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["RecoveryVerificationView"][];
                };
            };
        };
    };
    list_2: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                task: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["ReportFeedbackView"][];
                };
            };
        };
    };
    submit: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                task: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ReportFeedbackRequest"];
            };
        };
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["ReportFeedbackView"];
                };
            };
        };
    };
    query_1: {
        parameters: {
            query: {
                service?: string;
                domain?: string;
                start: string;
                end: string;
                type?: "DEPLOY" | "CONFIG" | "K8S_EVENT" | "DB_SCHEMA" | "SCALE";
                limit?: number;
                offset?: number;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["ChangeEventsView"];
                };
            };
        };
    };
    get: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["Snapshot"];
                };
            };
        };
    };
    metrics: {
        parameters: {
            query: {
                service: string;
                domain?: string;
                start: string;
                end: string;
                prefix?: string;
                cursor?: string;
                limit?: number;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["MetricsResolvedView"];
                };
            };
        };
    };
    services: {
        parameters: {
            query: {
                start: string;
                end: string;
                prefix?: string;
                cursor?: string;
                limit?: number;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["ServicesResult"];
                };
            };
        };
    };
    query: {
        parameters: {
            query: {
                service: string;
                domain?: string;
                instance?: string;
                start: string;
                end: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["ServiceTopology"];
                };
            };
        };
    };
    search: {
        parameters: {
            query: {
                service: string;
                domain?: string;
                instance?: string;
                start: string;
                end: string;
                keyword?: string;
                limit?: number;
                status?: "UNSET" | "OK" | "ERROR";
                minDurationMs?: number;
                operationName?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["TracesSearchResolvedView"];
                };
            };
        };
    };
    trace: {
        parameters: {
            query: {
                start: string;
                end: string;
            };
            header?: never;
            path: {
                traceId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description OK */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["TraceView"];
                };
            };
        };
    };
}
