import { computed, inject } from 'vue'
import { routeLocationKey } from 'vue-router'
export function useObservationQuery() {
  const route = inject(routeLocationKey, null)
  return computed(() => route?.query ?? {})
}
export function correlationLocation(span: { service: string; instance: string; traceId: string }, start: string, end: string) {
  const from = Date.parse(start), parsedEnd = Date.parse(end)
  const subMillis = /\.\d{3}(\d+)Z$/.exec(end)?.[1]
  const to = parsedEnd + (subMillis && /[1-9]/.test(subMillis) ? 1 : 0)
  const rounded = /\.\d{3}\d*[1-9]\d*Z$/.test(start) || to !== parsedEnd
  const lower = new Date(from), upper = new Date(to)
  return { path: '/evidence', query: { service: span.service, instance: span.instance, traceId: span.traceId, start: Number.isFinite(lower.getTime()) ? lower.toISOString() : start, end: Number.isFinite(upper.getTime()) ? upper.toISOString() : end, windowRounded: rounded ? '1' : undefined } }
}
export function queryText(value: unknown): string { return typeof value === 'string' ? value : '' }
export function localInputTime(value: unknown): string {
  const date = new Date(queryText(value))
  if (!Number.isFinite(date.getTime())) return ''
  const local = new Date(date.getTime() - date.getTimezoneOffset() * 60000)
  return Number.isFinite(local.getTime()) ? local.toISOString().slice(0, 23) : ''
}
