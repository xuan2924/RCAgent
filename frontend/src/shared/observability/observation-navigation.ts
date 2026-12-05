import dayjs from 'dayjs'
import { computed, inject, watch, type Ref } from 'vue'
import { routeLocationKey } from 'vue-router'
export function useObservationQuery() {
  const route = inject(routeLocationKey, null)
  return computed(() => route?.query ?? {})
}
export function correlationLocation(span: { service: string; instance: string; traceId: string }, start: string, end: string) {
  const from = dayjs(start), parsedEnd = dayjs(end)
  const subMillis = /\.\d{3}(\d+)Z$/.exec(end)?.[1]
  const to = parsedEnd.valueOf() + (subMillis && /[1-9]/.test(subMillis) ? 1 : 0)
  const rounded = /\.\d{3}\d*[1-9]\d*Z$/.test(start) || to !== parsedEnd.valueOf()
  const lower = from.isValid() ? from.toISOString() : start
  const upper = Number.isFinite(to) ? dayjs(to).toISOString() : end
  return { path: '/evidence', query: { service: span.service, instance: span.instance, traceId: span.traceId, start: lower, end: upper, windowRounded: rounded ? '1' : undefined } }
}
export function queryText(value: unknown): string { return typeof value === 'string' ? value : '' }
export function localInputTime(value: unknown): string {
  const date = dayjs(queryText(value))
  return date.isValid() ? date.format('YYYY-MM-DDTHH:mm:ss.SSS') : ''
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
      const from = dayjs(originalStart || start.value), to = dayjs(originalEnd || end.value)
      if (!from.isValid() || !to.isValid() || !to.isAfter(from) || to.diff(from) > 86400000) return null
      return { start: originalStart || from.toISOString(), end: originalEnd || to.toISOString() }
    },
  }
}
