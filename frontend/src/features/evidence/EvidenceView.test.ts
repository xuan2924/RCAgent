import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import EvidenceView from './EvidenceView.vue'
import { createRouter, createMemoryHistory } from 'vue-router'
import { queryCorrelation, queryTopology, type CorrelationResult, type ServiceTopology } from './api'
import { discoverMetrics, discoverServices } from '../../shared/observability/discovery'
const unknownCoverage = { populationCoverage: 'UNKNOWN', historicalPolicy: 'UNKNOWN', samplingPossible: true, requestTotalsAvailable: false, notice: '采样覆盖未知' } as const

vi.mock('./api', async importOriginal => ({ ...await importOriginal<typeof import('./api')>(), queryCorrelation: vi.fn(), queryTopology: vi.fn() }))
vi.mock('../../shared/observability/discovery', async importOriginal => ({
  ...await importOriginal<typeof import('../../shared/observability/discovery')>(),
  discoverServices: vi.fn(),
  discoverMetrics: vi.fn(),
}))

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(discoverServices).mockResolvedValue({ services: [], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z', nextCursor: null })
  vi.mocked(discoverMetrics).mockResolvedValue({ metrics: [], truncated: false, start: '2026-01-01T00:00:00.000Z', end: '2026-01-01T01:00:00.000Z', nextCursor: null, resolution: { input: '', service: '', domain: null, aliased: false } })
})

const start = '2026-01-01T00:00:00Z', end = '2026-01-01T01:00:00Z'
const empty: CorrelationResult = { linkedLogs: { method: 'TRACE_ID', state: 'NOT_REQUESTED' }, timeContext: [], timeContextState: 'NO_DATA', contextTruncated: false, metrics: { method: 'SERVICE_INSTANCE_TIME', state: 'NOT_REQUESTED' }, start, end, source: 'CLICKHOUSE', consistency: 'INDEPENDENT_QUERIES' }
const noTopology: ServiceTopology = { nodes: [], edges: [], issues: [], restrictions: [], candidateTraceIds: [], truncated: false, completeness: 'UNKNOWN', state: 'NO_DATA', start, end, source: 'CLICKHOUSE', traceCoverage: unknownCoverage }

async function search(metricName = '') {
  const wrapper = mount(EvidenceView, { global: { stubs: { TopologyChart: true, MetricChart: true, RouterLink: true }, plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await wrapper.find('input[aria-label="服务"]').setValue('gateway')
  await wrapper.find('input[aria-label="实例（可选）"]').setValue('gateway-one')
  await wrapper.find('input[aria-label="指标名称"]').setValue(metricName)
  await wrapper.find('input[aria-label="开始时间"]').setValue('2026-01-01T10:00')
  await wrapper.find('input[aria-label="结束时间"]').setValue('2026-01-01T10:10')
  await wrapper.find('form').trigger('submit'); await flushPromises()
  return wrapper
}

it('requires adjustment instead of silently clipping an outward-rounded window over 24 hours', async () => {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/evidence', component: EvidenceView }] })
  await router.push({ path: '/evidence', query: { service: 'orders', start, end: '2026-01-02T00:00:00.001Z', windowRounded: '1' } }); await router.isReady()
  const wrapper = mount(EvidenceView, { global: { stubs: { TopologyChart: true }, plugins: [router, [VueQueryPlugin, { queryClient: new QueryClient() }]] } })
  await flushPromises(); expect(wrapper.find('[role="alert"]').text()).toContain('未自动截断')
  expect(queryTopology).not.toHaveBeenCalled(); expect(queryCorrelation).not.toHaveBeenCalled(); wrapper.unmount()
})

it('keeps unlinked logs and real zero metrics distinct from causal claims', async () => {
  vi.mocked(queryTopology).mockResolvedValue(noTopology)
  vi.mocked(queryCorrelation).mockResolvedValue({
    ...empty,
    timeContext: [{ entry: { eventId: 'one', timestamp: start, service: 'gateway', instance: 'gateway-one', severity: 'INFO', message: 'observed', body: 'observed', attributes: [], protocol: [], structured: false, traceId: null, spanId: null }, relation: 'UNLINKED' }],
    timeContextState: 'READY',
    metrics: { method: 'SERVICE_INSTANCE_TIME', state: 'READY', result: { series: [{ identity: { service: 'gateway', instance: 'gateway-one', name: 'active', kind: 'GAUGE', unit: '1', labels: {} }, points: [{ timestamp: start, value: 0, sampleCount: 1, partial: false }] }], truncated: false, state: 'READY', start, end, aggregation: 'RAW', bucketSeconds: 60 } },
  })
  const wrapper = await search('active')
  await wrapper.findAll('button').find(btn => btn.text().includes('时间上下文日志'))!.trigger('click')
  expect(wrapper.text()).toContain('未关联：无 Trace ID')
  await wrapper.findAll('button').find(btn => btn.text().includes('关联指标'))!.trigger('click')
  expect(wrapper.findAll('td')[1]!.text()).toBe('0')
  wrapper.unmount()
})

it('shows clean empty topology and unrequested metrics state', async () => {
  vi.mocked(queryTopology).mockResolvedValue(noTopology); vi.mocked(queryCorrelation).mockResolvedValue(empty)
  const wrapper = await search()
  expect(wrapper.text()).toContain('当前窗口暂无可用拓扑观测')
  await wrapper.findAll('button').find(btn => btn.text().includes('关联指标'))!.trigger('click')
  expect(wrapper.text()).toContain('未指定关联指标名称')
  wrapper.unmount()
})

it('preserves known missing observations in notice chip even with no topology nodes', async () => {
  vi.mocked(queryCorrelation).mockResolvedValue(empty)
  vi.mocked(queryTopology).mockResolvedValue({ ...noTopology, candidateTraceIds: ['00000000000000000000000000000001'], completeness: 'INCOMPLETE', restrictions: ['SELECTED_TRACES_MISSING'] })
  const wrapper = await search()
  const chip = wrapper.find('button[aria-label*="采样/拓扑受限"]')
  await chip.trigger('click')
  expect(wrapper.text()).toContain('部分候选 Trace 未返回观测')
  expect(wrapper.text()).toContain('当前拓扑存在缺失、异常或截断')
  wrapper.unmount()
})

it('shows sampling boundaries in compact chip even when topology has no retained nodes', async () => {
  vi.mocked(queryCorrelation).mockResolvedValue(empty)
  const traceCoverage = { populationCoverage: 'UNKNOWN', historicalPolicy: 'UNKNOWN', samplingPossible: true, requestTotalsAvailable: false, notice: '采样可能遗漏整条 Trace，不能推断请求总量' } as const
  vi.mocked(queryTopology).mockResolvedValue({ ...noTopology, traceCoverage })
  const wrapper = await search()
  const chip = wrapper.find('button[aria-label*="采样"]')
  expect(chip.attributes('aria-label')).toContain(traceCoverage.notice)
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
  await wrapper.findAll('button').find(button => button.text().includes('orders') && button.text().includes('Span 1'))!.trigger('click'); await flushPromises()
  expect(queryTopology).toHaveBeenLastCalledWith(expect.objectContaining({ service: 'orders', instance: undefined }), expect.anything())
  expect(vi.mocked(queryTopology).mock.calls[0]![0].start).toBe(vi.mocked(queryTopology).mock.calls.at(-1)![0].start); wrapper.unmount()
})

it('discovers services and service metrics without hardcoded presets', async () => {
  vi.mocked(discoverServices).mockResolvedValue({ services: ['edge-gateway'], truncated: false, start, end, nextCursor: null })
  vi.mocked(discoverMetrics).mockResolvedValue({
    metrics: [{ name: 'upstream_5xx_total', kind: 'COUNTER', unit: '1', labelKeys: [], labelsTruncated: false }],
    truncated: false,
    start,
    end,
    nextCursor: null,
    resolution: { input: 'edge-gateway', service: 'edge-gateway', domain: null, aliased: false },
  })
  vi.mocked(queryCorrelation).mockResolvedValue(empty)
  vi.mocked(queryTopology).mockResolvedValue(noTopology)

  const wrapper = mount(EvidenceView, { global: { stubs: { TopologyChart: true, MetricChart: true, RouterLink: true }, plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false } } }) }]] } })
  await flushPromises()
  await wrapper.findAll('[data-slot="service-discovery"] button').find(btn => btn.text() === 'edge-gateway')!.trigger('click')
  await flushPromises()
  expect(queryTopology).toHaveBeenCalledWith(expect.objectContaining({ service: 'edge-gateway' }), expect.anything())

  await wrapper.findAll('[data-slot="metric-discovery"] button').find(btn => btn.text().includes('upstream_5xx_total'))!.trigger('click')
  await flushPromises()
  expect(queryCorrelation).toHaveBeenLastCalledWith(expect.objectContaining({
    service: 'edge-gateway',
    metricName: 'upstream_5xx_total',
    metricKind: 'COUNTER',
  }), expect.anything())
  wrapper.unmount()
})

it('parses OTel logs in correlation tabs and filters linked signals when topology emits node or edge selection', async () => {
  vi.mocked(queryTopology).mockResolvedValue({
    ...noTopology,
    state: 'READY',
    nodes: [
      { service: 'gateway', instances: ['gw-1'], observedSpans: 10, errorSpans: 1, conflictingSpans: 0 },
      { service: 'orders', instances: ['ord-1'], observedSpans: 20, errorSpans: 2, conflictingSpans: 0 },
    ],
    edges: [{ source: 'gateway', target: 'orders', observedRelations: 10, errorRelations: 1, examples: [{ traceId: '00000000000000000000000000000001', parentSpanId: 'p1', spanId: 's1' }], examplesTruncated: false }],
  })
  vi.mocked(queryCorrelation).mockResolvedValue({
    ...empty,
    timeContextState: 'READY',
    timeContext: [
      {
        entry: {
          eventId: 'e1',
          timestamp: start,
          service: 'gateway',
          instance: 'gw-1',
          severity: 'ERROR',
          traceId: '00000000000000000000000000000001',
          spanId: 's1',
          message: JSON.stringify({ body: 'simulated gateway returned HTTP 504', attributes: { 'mock.epoch': '2' } }),
          body: 'simulated gateway returned HTTP 504',
          attributes: [{ key: 'mock.epoch', value: '2', empty: false }],
          protocol: [],
          structured: true,
        },
        relation: 'HAS_TRACE_ID',
      },
    ],
  })

  const wrapper = await search()
  await wrapper.findAll('button').find(btn => btn.text().includes('时间上下文日志'))!.trigger('click')
  expect(wrapper.text()).toContain('simulated gateway returned HTTP 504')
  expect(wrapper.text()).not.toContain('"attributes"')

  const topo = wrapper.findComponent({ name: 'TopologyChart' })
  topo.vm.$emit('select', 'orders')
  await flushPromises()
  expect(wrapper.text()).toContain('筛选节点：orders')
  wrapper.unmount()
})
