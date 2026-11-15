import { mount, flushPromises } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import TopologyChart from './TopologyChart.vue'
import type { ServiceTopology } from '../api/evidence'
vi.mock('vue-echarts', () => ({ default: { name: 'VChart', props: ['option'], emits: ['click'], render: () => null } }))
it('renders only supplied directed edges and navigates only known service nodes', async () => {
  const topology: ServiceTopology = { nodes: ['gateway', 'orders'].map(service => ({ service, instances: ['one'], observedSpans: 1, errorSpans: 0, conflictingSpans: 0 })), edges: [{ source: 'gateway', target: 'orders', observedRelations: 1, errorRelations: 0, examples: [], examplesTruncated: false }], issues: [], restrictions: [], candidateTraceIds: [], truncated: false, completeness: 'UNKNOWN', state: 'READY', start: '2026-01-01T00:00:00Z', end: '2026-01-01T01:00:00Z', source: 'CLICKHOUSE' }
  const wrapper = mount(TopologyChart, { props: { topology } }); await flushPromises()
  const renderer = wrapper.findComponent({ name: 'VChart' })
  expect(renderer.props('option').series[0].links).toHaveLength(1)
  expect(renderer.props('option').series[0].links[0]).toMatchObject({ source: 'gateway', target: 'orders', value: 1 })
  renderer.vm.$emit('click', { dataType: 'edge', data: { id: 'orders' } }); expect(wrapper.emitted('select')).toBeUndefined()
  renderer.vm.$emit('click', { dataType: 'node', data: { id: 'orders' } }); expect(wrapper.emitted('select')).toEqual([['orders']])
  wrapper.unmount()
})
