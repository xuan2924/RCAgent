import { mount, flushPromises } from '@vue/test-utils'
import { expect, it } from 'vitest'
import TopologyChart from './TopologyChart.vue'
import type { ServiceTopology } from '../api/evidence'
const unknownCoverage = { populationCoverage: 'UNKNOWN', historicalPolicy: 'UNKNOWN', samplingPossible: true, requestTotalsAvailable: false, notice: '采样覆盖未知' } as const

const topology: ServiceTopology = {
  nodes: [
    { service: 'mock-gateway', instances: ['gw-1'], observedSpans: 50, errorSpans: 5, conflictingSpans: 0 },
    { service: 'mock-orders', instances: ['ord-1', 'ord-2'], observedSpans: 100, errorSpans: 20, conflictingSpans: 0 },
  ],
  edges: [
    {
      source: 'mock-gateway',
      target: 'mock-orders',
      observedRelations: 50,
      errorRelations: 5,
      examples: [{ traceId: '00000000000000000000000000000001', parentSpanId: 'p1', spanId: 's1' }],
      examplesTruncated: false,
    },
  ],
  issues: [],
  restrictions: [],
  candidateTraceIds: [],
  truncated: false,
  completeness: 'UNKNOWN', traceCoverage: unknownCoverage,
  state: 'READY',
  start: '2026-01-01T00:00:00Z',
  end: '2026-01-01T01:00:00Z',
  source: 'CLICKHOUSE',
}

it('renders interactive SVG DAG nodes and directed edges with metrics and click selection', async () => {
  const wrapper = mount(TopologyChart, { props: { topology, selectedService: 'mock-gateway' } })
  await flushPromises()

  const svg = wrapper.find('svg[data-topology-graph]')
  expect(svg.exists()).toBe(true)

  const nodes = wrapper.findAll('[data-topology-node]')
  expect(nodes).toHaveLength(2)
  expect(nodes[0]!.text()).toContain('mock-gateway')
  expect(nodes[0]!.text()).toContain('Span 50')
  expect(nodes[1]!.text()).toContain('mock-orders')
  expect(nodes[1]!.text()).toContain('ERR 20')

  const edges = wrapper.findAll('[data-topology-edge]')
  expect(edges).toHaveLength(1)
  expect(edges[0]!.text()).toContain('50 reqs')
  expect(edges[0]!.text()).toContain('ERR 10%')

  await edges[0]!.trigger('click')
  expect(wrapper.emitted('select')).toBeUndefined()
  expect(wrapper.emitted('select-edge')).toEqual([[topology.edges[0]]])

  await nodes[1]!.trigger('click')
  expect(wrapper.emitted('select')).toEqual([['mock-orders']])
  wrapper.unmount()
})
