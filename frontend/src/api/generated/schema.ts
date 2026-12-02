// 由 npm run generate:api-types 从 openapi/rcagent-api.json 生成，请勿手工修改。

export interface paths {
    "/api/configuration/agent": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["configuration"];
        put: operations["configure"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/tasks/{id}/children": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["children"];
        put?: never;
        post?: never;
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
        get: operations["report"];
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
        get: operations["list"];
        put?: never;
        post: operations["upload"];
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
}
export type webhooks = Record<string, never>;
export interface components {
    schemas: {
        AgentLimits: {
            /** Format: int32 */
            contextCharacters?: number;
            /** Format: int32 */
            responseCharacters?: number;
            /** Format: int32 */
            rounds?: number;
            /** Format: int32 */
            toolCalls?: number;
        };
        AgentSettings: {
            limits?: components["schemas"]["AgentLimits"];
            model?: string;
            prompt?: string;
            roles?: {
                [key: string]: components["schemas"]["RoleSettings"];
            };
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
        DiagnosticReport: {
            affectedServices?: string[];
            causes?: components["schemas"]["Hypothesis"][];
            missingData?: string[];
            observations?: components["schemas"]["Observation"][];
            recommendations?: components["schemas"]["Recommendation"][];
            relatedTraces?: components["schemas"]["RelatedTrace"][];
            summary?: string;
            suspectedSources?: components["schemas"]["SuspectedSource"][];
            uncertainties?: string[];
            /** @enum {string} */
            verdict?: "CANDIDATES" | "NO_ANOMALY_OBSERVED" | "INSUFFICIENT_EVIDENCE";
        };
        Event: {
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
        Evidence: {
            content?: string;
            /** Format: date-time */
            createdAt?: string;
            hasObservations?: boolean;
            /** Format: uuid */
            id?: string;
            /** Format: uuid */
            invocationId?: string;
            /** Format: uuid */
            runId?: string;
            scope?: components["schemas"]["JsonNode"];
            source?: string;
        };
        Hypothesis: {
            description?: string;
            evidenceIds?: string[];
        };
        Invocations: {
            /** Format: int64 */
            knownUsage?: number;
            rows?: components["schemas"]["Row"][];
            /** Format: int32 */
            total?: number;
        };
        JsonNode: unknown;
        MetricDescriptor: {
            /** @enum {string} */
            kind?: "GAUGE" | "COUNTER";
            labelKeys?: string[];
            labelsTruncated?: boolean;
            name?: string;
            unit?: string;
        };
        MetricsResult: {
            /** Format: date-time */
            end?: string;
            metrics?: components["schemas"]["MetricDescriptor"][];
            /** Format: date-time */
            start?: string;
            truncated?: boolean;
        };
        Observation: {
            description?: string;
            evidenceIds?: string[];
        };
        Recommendation: {
            action?: string;
            commandExamples?: string[];
            preconditions?: string[];
            risk?: string;
            rollback?: string;
            steps?: string[];
            target?: string;
        };
        RelatedTrace: {
            evidenceIds?: string[];
            traceId?: string;
        };
        ReportView: {
            report?: components["schemas"]["DiagnosticReport"];
            /** Format: uuid */
            runId?: string;
            state?: string;
        };
        RoleSettings: {
            limits?: components["schemas"]["AgentLimits"];
            prompt?: string;
            tools?: string[];
        };
        Row: {
            actorRole?: string;
            /** Format: uuid */
            childId?: string;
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
        ServicesResult: {
            /** Format: date-time */
            end: string;
            services: string[];
            /** Format: date-time */
            start: string;
            truncated: boolean;
        };
        SseEmitter: {
            /** Format: int64 */
            timeout?: number | null;
        };
        SuspectedSource: {
            evidenceIds?: string[];
            service?: string;
        };
        View: {
            keyConfigured?: boolean;
            settings?: components["schemas"]["AgentSettings"];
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
                    "*/*": components["schemas"]["View"];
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
                    "*/*": components["schemas"]["View"];
                };
            };
        };
    };
    children: {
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
                    "*/*": components["schemas"]["View"][];
                };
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
                    "*/*": components["schemas"]["Event"][];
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
                    "*/*": components["schemas"]["Evidence"][];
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
    report: {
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
    list: {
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
    metrics: {
        parameters: {
            query: {
                service: string;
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
                    "*/*": components["schemas"]["MetricsResult"];
                };
            };
        };
    };
    services: {
        parameters: {
            query: {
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
                    "*/*": components["schemas"]["ServicesResult"];
                };
            };
        };
    };
}
