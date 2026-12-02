// 由 npm run generate:api-types 从 openapi/rcagent-api.json 生成，请勿手工修改。

export interface paths {
    "/api/domains": {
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
    "/api/domains/{id}": {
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
        get: operations["query_1"];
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
        get: operations["query"];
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
        get: operations["get"];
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
    "/api/tasks/{task}/attachments": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["list_2"];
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
        CreateRequest: {
            id: string;
            name: string;
        };
        Domain: {
            id?: string;
            name?: string;
        };
        LogEntry: {
            /** Format: uuid */
            eventId: string;
            instance: string;
            message: string;
            service: string;
            severity: string;
            spanId?: string;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        LogsResolvedView: {
            hasMore: boolean;
            /** Format: int32 */
            nextOffset?: number;
            resolution: components["schemas"]["Resolution"];
            rows: components["schemas"]["LogEntry"][];
            state: string;
        };
        MetricDescriptor: {
            /** @enum {string} */
            kind?: "GAUGE" | "COUNTER";
            labelKeys?: string[];
            labelsTruncated?: boolean;
            name?: string;
            unit?: string;
        };
        MetricIdentity: {
            instance?: string;
            /** @enum {string} */
            kind?: "GAUGE" | "COUNTER";
            labels?: {
                [key: string]: string;
            };
            name?: string;
            service?: string;
            unit?: string;
        };
        MetricsQueryResolvedView: {
            /** @enum {string} */
            aggregation: "RAW" | "AVG" | "MIN" | "MAX" | "LAST";
            /** Format: int32 */
            bucketSeconds: number;
            /** Format: date-time */
            end: string;
            resolution: components["schemas"]["Resolution"];
            series: components["schemas"]["Series"][];
            /** Format: date-time */
            start: string;
            state: string;
            truncated: boolean;
        };
        MetricsResolvedView: {
            /** Format: date-time */
            end: string;
            metrics: components["schemas"]["MetricDescriptor"][];
            resolution: components["schemas"]["Resolution"];
            /** Format: date-time */
            start: string;
            truncated: boolean;
        };
        Node: {
            conflictingVariants?: components["schemas"]["TraceSpan"][];
            /** Format: int32 */
            depth?: number;
            /** Format: double */
            durationMillis?: number;
            /** Format: double */
            offsetMillis?: number;
            span?: components["schemas"]["TraceSpan"];
            warnings?: string[];
        };
        Point: {
            partial?: boolean;
            /** Format: int64 */
            sampleCount?: number;
            /** Format: date-time */
            timestamp?: string;
            /** Format: double */
            value?: number;
        };
        Resolution: {
            aliased?: boolean;
            domain?: string;
            input?: string;
            service?: string;
        };
        Series: {
            identity?: components["schemas"]["MetricIdentity"];
            points?: components["schemas"]["Point"][];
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
        ServicesResult: {
            /** Format: date-time */
            end: string;
            services: string[];
            /** Format: date-time */
            start: string;
            truncated: boolean;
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
            resolution: components["schemas"]["Resolution"];
            service: string;
            /** Format: date-time */
            start: string;
            status: string;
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
            createdAt?: string;
            createdBy?: string;
            /** Format: date-time */
            end?: string;
            failure?: string;
            /** Format: uuid */
            id?: string;
            service?: string;
            /** Format: date-time */
            start?: string;
            status?: string;
            symptom?: string;
        };
        TraceCoverage: {
            historicalPolicy?: string;
            notice?: string;
            populationCoverage?: string;
            requestTotalsAvailable?: boolean;
            samplingPossible?: boolean;
        };
        TraceMatch: {
            /** Format: date-time */
            firstSeen?: string;
            /** Format: date-time */
            lastSeen?: string;
            /** Format: int64 */
            matchedErrorCount?: number;
            /** Format: int64 */
            matchedSpanCount?: number;
            traceId?: string;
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
            parentSpanId?: string;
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
            completeness?: string;
            /** Format: date-time */
            end?: string;
            missingParentIds?: string[];
            nodes?: components["schemas"]["Node"][];
            source?: string;
            /** Format: date-time */
            start?: string;
            state?: string;
            traceCoverage?: components["schemas"]["TraceCoverage"];
            traceId?: string;
            truncated?: boolean;
            warnings?: string[];
        };
        TracesSearchResolvedView: {
            /** Format: date-time */
            end: string;
            resolution: components["schemas"]["Resolution"];
            source: string;
            /** Format: date-time */
            start: string;
            state: string;
            traceCoverage?: components["schemas"]["TraceCoverage"];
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
    list_3: {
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
    create_2: {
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
    delete_1: {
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
    query_1: {
        parameters: {
            query: {
                service: string;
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
    query: {
        parameters: {
            query: {
                service: string;
                domain?: string;
                name: string;
                kind?: "GAUGE" | "COUNTER";
                instance?: string;
                start: string;
                end: string;
                aggregation?: "RAW" | "AVG" | "MIN" | "MAX" | "LAST";
                bucketSeconds?: number;
                limit?: number;
                labelKey?: string;
                labelValue?: string;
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
    list: {
        parameters: {
            query?: {
                domainId?: string;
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
    list_1: {
        parameters: {
            query?: {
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
    get: {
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
                domain?: string;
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
