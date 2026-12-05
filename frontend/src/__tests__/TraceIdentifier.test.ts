import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { createRouter, createMemoryHistory } from 'vue-router'
import { afterEach, expect, it, vi } from 'vitest'
import LogsView from '../features/logs/LogsView.vue'
import TracesView from '../features/traces/TracesView.vue'
import EvidenceView from '../features/evidence/EvidenceView.vue'

afterEach(() => vi.unstubAllGlobals())
it.each([['logs', LogsView], ['traces', TracesView], ['evidence', EvidenceView]] as const)('%s rejects supplied invalid IDs and retains a valid filter', async (path, component) => {
  const fetcher = vi.fn(async (_url: string) => new Response(JSON.stringify({ rows: [], traces: [], nodes: [], edges: [], warnings: [], restrictions: [], candidateTraceIds: [], timeContext: [], linkedLogs: { state: 'NOT_REQUESTED' }, metrics: { state: 'NOT_REQUESTED' }, state: 'NO_DATA' })))
  vi.stubGlobal('fetch', fetcher)
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: `/${path}`, component }] })
  const scope = { service: 'orders', start: '2026-01-01T00:00:00Z', end: '2026-01-01T00:01:00Z' }
  await router.push({ path: `/${path}`, query: { ...scope, traceId: '00000000000000000000000000000000' } })
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const wrapper = mount(component, { global: { stubs: { TraceChart: true, TopologyChart: true }, plugins: [router, [VueQueryPlugin, { queryClient: client }]] } })
  try {
    for (const traceId of ['00000000000000000000000000000000', '', 'abc', 'A'.repeat(32), 'g'.repeat(32)]) {
      await router.push({ path: `/${path}`, query: { ...scope, traceId } }); await flushPromises()
      expect(wrapper.text()).toContain('Trace ID 须为非零的 32 位小写十六进制标识')
    }
    expect(fetcher).not.toHaveBeenCalled()
    await router.push({ path: `/${path}`, query: { ...scope, traceId: '1234567890abcdef1234567890abcdef' } }); await flushPromises()
    expect(fetcher.mock.calls.some(args => String(args[0]).includes('1234567890abcdef1234567890abcdef'))).toBe(true)
    await router.push({ path: `/${path}`, query: scope }); await flushPromises()
    expect(wrapper.text()).not.toContain('Trace ID 须为非零')
  } finally { wrapper.unmount(); client.clear() }
})
