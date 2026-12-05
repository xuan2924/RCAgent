import { ApiError } from '../api/client'

export const traceIdPattern = '(?!0{32}$)[0-9a-f]{32}'
export const traceIdMessage = 'Trace ID 须为非零的 32 位小写十六进制标识'
export function isTraceId(value: string): boolean { return new RegExp(`^${traceIdPattern}$`).test(value) }
export function requireTraceId(value: string): void {
  if (!isTraceId(value)) throw new ApiError(400, 'INVALID_TRACE_ID', traceIdMessage)
}
export function validateOptionalTraceId(value: string | null | undefined): void {
  if (value !== undefined && value !== null) requireTraceId(value)
}
