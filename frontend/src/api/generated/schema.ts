// 由 npm run generate:api-types 从 openapi/rcagent-api.json 生成，请勿手工修改。

export interface paths {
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
        ServicesResult: {
            /** Format: date-time */
            end: string;
            services: string[];
            /** Format: date-time */
            start: string;
            truncated: boolean;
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
