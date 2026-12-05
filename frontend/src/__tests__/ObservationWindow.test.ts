import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { createRouter, createMemoryHistory } from 'vue-router'
import { expect, it, vi } from 'vitest'
import LogsView from '../features/logs/LogsView.vue'
import EvidenceView from '../features/evidence/EvidenceView.vue'
import TracesView from '../features/traces/TracesView.vue'

// Run with TZ=America/New_York: assert the real runtime zone, not a mocked formatter.
it.each([['logs', LogsView], ['evidence', EvidenceView], ['traces', TracesView]] as const)('%s preserves navigation instants until edited', async (path, component) => {
  expect(new Date('2026-11-01T06:30:00Z').getTimezoneOffset()).toBe(300)
  const requests: string[] = []
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    requests.push(String(url))
    return new Response(JSON.stringify({ rows: [], traces: [], nodes: [], edges: [], issues: [], restrictions: [], candidateTraceIds: [], timeContext: [], linkedLogs: { state: 'NOT_REQUESTED', page: null }, metrics: { state: 'NOT_REQUESTED', result: null }, state: 'NO_DATA' }), { status: 200 })
  }))
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: `/${path}`, component }] })
  const scope = { service: 'orders', start: '2026-11-01T06:30:00.123Z', end: '2026-11-01T06:31:00.456Z' }
  await router.push({ path: `/${path}`, query: scope })
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const wrapper = mount(component, { global: { stubs: { TopologyChart: true, TraceChart: true }, plugins: [router, [VueQueryPlugin, { queryClient: client }]] } })
  try {
    await flushPromises()
    for (let i = 0; i < 2; i++) {
      await wrapper.find('form').trigger('submit'); await flushPromises()
      expect(decodeURIComponent(requests.at(-1)!)).toContain('start=2026-11-01T06:30:00.123Z')
    }
    await router.push({ path: `/${path}`, query: { ...scope, service: 'payments', start: '2026-11-01T06:32:00.123Z', end: '2026-11-01T06:33:00.456Z' } })
    await flushPromises(); await wrapper.find('form').trigger('submit'); await flushPromises()
    expect(decodeURIComponent(requests.at(-1)!)).toContain('start=2026-11-01T06:32:00.123Z')
    await wrapper.find('input[aria-label="开始时间"]').setValue('2026-11-01T01:32:01.123')
    await wrapper.find('form').trigger('submit'); await flushPromises()
    expect(decodeURIComponent(requests.at(-1)!)).toContain('start=2026-11-01T05:32:01.123Z')
    const count = requests.length
    await wrapper.find('input[aria-label="结束时间"]').setValue('2026-10-31T00:00')
    await wrapper.find('form').trigger('submit'); await flushPromises()
    expect(wrapper.text()).toContain('时间范围须递增')
    expect(requests).toHaveLength(count)
  } finally { wrapper.unmount(); client.clear(); vi.unstubAllGlobals() }
})
