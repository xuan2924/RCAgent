import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import EvidenceView from './EvidenceView.vue'
import { createRouter, createMemoryHistory } from 'vue-router'
import { queryCorrelation, queryTopology, type CorrelationResult, type ServiceTopology } from '../api/evidence'
import { discoverMetrics, discoverServices } from '../api/discovery'
vi.mock('../api/evidence', async importOriginal => ({ ...await importOriginal<typeof import('../api/evidence')>(), queryCorrelation: vi.fn(), queryTopology: vi.fn() }))
vi.mock('../api/discovery', async importOriginal => ({
  ...await importOriginal<typeof import('../api/discovery')>(),
  discoverServices: vi.fn(),
  discoverMetrics: vi.fn(),
}))
beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(discoverServices).mockResolvedValue({ services: [], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z' })
  vi.mocked(discoverMetrics).mockResolvedValue({ metrics: [], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z' })
})
const start = '2026-01-01T00:00:00Z', end = '2026-01-01T01:00:00Z'
const empty: CorrelationResult = { linkedLogs: { method: 'TRACE_ID', state: 'NOT_REQUESTED', page: null }, timeContext: [], timeContextState: 'NO_DATA', contextTruncated: false, metrics: { method: 'SERVICE_INSTANCE_TIME', state: 'NOT_REQUESTED', result: null }, start, end, source: 'CLICKHOUSE', consistency: 'INDEPENDENT_QUERIES' }
const noTopology: ServiceTopology = { nodes: [], edges: [], issues: [], restrictions: [], candidateTraceIds: [], truncated: false, completeness: 'UNKNOWN', state: 'NO_DATA', start, end, source: 'CLICKHOUSE' }
async function search(metricName = '') {
  const wrapper = mount(EvidenceView, { global: { stubs: { TopologyChart: true, RouterLink: true }, plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  const inputs = wrapper.findAll('input')
  await inputs[0]!.setValue('gateway'); await inputs[1]!.setValue('gateway-one'); await inputs[3]!.setValue(metricName)
  await inputs[4]!.setValue('2026-01-01T10:00'); await inputs[5]!.setValue('2026-01-01T10:10')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  return wrapper
}
it('requires adjustment instead of silently clipping an outward-rounded window over 24 hours', async () => {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/evidence', component: EvidenceView }] })
  await router.push({ path: '/evidence', query: { service: 'orders', start, end: '2026-01-02T00:00:00.001Z', windowRounded: '1' } }); await router.isReady()
  const wrapper = mount(EvidenceView, { global: { stubs: { TopologyChart: true }, plugins: [router, [VueQueryPlugin, { queryClient: new QueryClient() }]] } })
  await flushPromises(); expect(wrapper.find('[role="alert"]').text()).toContain('未自动截去观测')
  expect(queryTopology).not.toHaveBeenCalled(); expect(queryCorrelation).not.toHaveBeenCalled(); wrapper.unmount()
})
it('keeps unlinked logs and real zero metrics distinct from causal claims', async () => {
  vi.mocked(queryTopology).mockResolvedValue(noTopology)
  vi.mocked(queryCorrelation).mockResolvedValue({ ...empty, timeContext: [{ entry: { eventId: 'one', timestamp: start, service: 'gateway', instance: 'gateway-one', severity: 'INFO', message: 'observed', traceId: null, spanId: null }, relation: 'UNLINKED' }], timeContextState: 'READY', metrics: { method: 'SERVICE_INSTANCE_TIME', state: 'READY', result: { series: [{ identity: { service: 'gateway', instance: 'gateway-one', name: 'active', kind: 'GAUGE', unit: '1', labels: {} }, points: [{ timestamp: start, value: 0, sampleCount: 1, partial: false }] }], truncated: false, state: 'READY', start, end, aggregation: 'RAW', bucketSeconds: 60 } } })
  const wrapper = await search('active'); expect(wrapper.text()).toContain('未关联：无 Trace ID'); expect(wrapper.findAll('td')[1]!.text()).toBe('0'); wrapper.unmount()
})
it('shows empty topology without inventing absence of dependencies', async () => {
  vi.mocked(queryTopology).mockResolvedValue(noTopology); vi.mocked(queryCorrelation).mockResolvedValue(empty)
  const wrapper = await search(); expect(wrapper.text()).toContain('不代表服务没有上下游'); expect(wrapper.text()).toContain('未请求指标'); wrapper.unmount()
})
it('preserves known missing observations and the queried window even with no topology nodes', async () => {
  vi.mocked(queryCorrelation).mockResolvedValue(empty)
  vi.mocked(queryTopology).mockResolvedValue({ ...noTopology, candidateTraceIds: ['00000000000000000000000000000001'], completeness: 'INCOMPLETE', restrictions: ['SELECTED_TRACES_MISSING'] })
  const wrapper = await search()
  const panel = wrapper.findAll('section')[1]!
  expect(panel.text()).toContain('部分候选 Trace 未返回观测')
  expect(panel.text()).toContain('当前拓扑存在缺失、异常或截断')
  expect(panel.text()).toContain(`已查询窗口：${start} — ${end}`); wrapper.unmount()
})
it('shows sampling boundaries even when topology has no retained nodes', async () => {
  vi.mocked(queryCorrelation).mockResolvedValue(empty)
  const traceCoverage = { populationCoverage: 'UNKNOWN', historicalPolicy: 'UNKNOWN', samplingPossible: true, requestTotalsAvailable: false, notice: '采样可能遗漏整条 Trace，不能推断请求总量' } as const
  vi.mocked(queryTopology).mockResolvedValue({ ...noTopology, traceCoverage })
  const wrapper = await search()
  expect(wrapper.findAll('section')[1]!.text()).toContain(traceCoverage.notice)
  wrapper.unmount()
})
it('shows independent query failures rather than empty evidence', async () => {
  vi.mocked(queryTopology).mockRejectedValue(new Error('拓扑读取失败')); vi.mocked(queryCorrelation).mockRejectedValue(new Error('证据读取失败'))
  const wrapper = await search(); expect(wrapper.findAll('[role="alert"]').map(node => node.text()).join(' ')).toContain('证据读取失败'); wrapper.unmount()
})
it('cross-service navigation clears the previous instance but keeps the time window', async () => {
  vi.mocked(queryCorrelation).mockResolvedValue(empty)
  vi.mocked(queryTopology).mockResolvedValue({ ...noTopology, state: 'READY', nodes: [{ service: 'orders', instances: ['orders-one'], observedSpans: 1, errorSpans: 0, conflictingSpans: 0 }] })
  const wrapper = await search()
  await wrapper.findAll('button').find(button => button.text() === '以此服务继续排查')!.trigger('click'); await flushPromises()
  expect(queryTopology).toHaveBeenLastCalledWith(expect.objectContaining({ service: 'orders', instance: undefined }))
  expect(vi.mocked(queryTopology).mock.calls[0]![0].start).toBe(vi.mocked(queryTopology).mock.calls.at(-1)![0].start); wrapper.unmount()
})

it('discovers services and service metrics without hardcoded presets', async () => {
  vi.mocked(discoverServices).mockResolvedValue({ services: ['edge-gateway'], truncated: false, start, end })
  vi.mocked(discoverMetrics).mockResolvedValue({
    metrics: [{ name: 'upstream_5xx_total', kind: 'COUNTER', unit: '1', labelKeys: [], labelsTruncated: false }],
    truncated: false,
    start,
    end,
  })
  vi.mocked(queryCorrelation).mockResolvedValue(empty)
  vi.mocked(queryTopology).mockResolvedValue(noTopology)

  const wrapper = mount(EvidenceView, { global: { stubs: { TopologyChart: true, RouterLink: true }, plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await flushPromises()
  expect(wrapper.text()).not.toContain('order-service')
  await wrapper.findAll('[data-slot="service-discovery"] button').find(btn => btn.text() === 'edge-gateway')!.trigger('click')
  await flushPromises()
  expect(queryTopology).toHaveBeenCalledWith(expect.objectContaining({ service: 'edge-gateway' }))

  await wrapper.findAll('[data-slot="metric-discovery"] button').find(btn => btn.text().includes('upstream_5xx_total'))!.trigger('click')
  await flushPromises()
  expect(queryCorrelation).toHaveBeenLastCalledWith(expect.objectContaining({
    service: 'edge-gateway',
    metricName: 'upstream_5xx_total',
    metricKind: 'COUNTER',
  }))
  wrapper.unmount()
})
