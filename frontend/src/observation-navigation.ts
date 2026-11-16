import { computed, inject, watch, type Ref } from 'vue'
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

// Navigation instants retain their precision/offset until the corresponding input changes.
// Edited datetime-local values use ECMAScript local-time parsing (earlier overlap,
// forward across a DST gap); never infer an offset from the previous window.
export function useObservationWindow(start: Ref<string>, end: Ref<string>) {
  let originalStart = '', originalEnd = ''
  watch(start, () => { originalStart = '' }, { flush: 'sync' })
  watch(end, () => { originalEnd = '' }, { flush: 'sync' })
  return {
    restore(from: unknown, to: unknown) {
      start.value = localInputTime(from); end.value = localInputTime(to)
      originalStart = queryText(from); originalEnd = queryText(to)
    },
    resolve() {
      const from = originalStart || start.value, to = originalEnd || end.value
      const lower = Date.parse(from), upper = Date.parse(to)
      if (!Number.isFinite(lower) || !Number.isFinite(upper) || upper <= lower || upper - lower > 86400000) return null
      return { start: originalStart || new Date(lower).toISOString(), end: originalEnd || new Date(upper).toISOString() }
    },
  }
}
