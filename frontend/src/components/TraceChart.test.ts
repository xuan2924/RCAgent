import { mount, flushPromises } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import TraceChart from './TraceChart.vue'
import type { TraceNode } from '../api/traces'
vi.mock('vue-echarts', () => ({ default: { name: 'VChart', props: ['option'], render: () => null } }))
it('passes offsets and real zero durations to separate stacked series', async () => {
  const node: TraceNode = { span: { traceId: 't', spanId: 's', parentSpanId: null, service: 'orders', instance: 'one', name: 'checkout', kind: 'SERVER', start: '2026-01-01T00:00:00Z', end: '2026-01-01T00:00:00Z', status: 'ERROR', statusMessage: '', attributes: {} }, depth: 0, offsetMillis: 12.5, durationMillis: 0, warnings: [], conflictingVariants: [] }
  const wrapper = mount(TraceChart, { props: { nodes: [node] } })
  await flushPromises()
  const option = wrapper.findComponent({ name: 'VChart' }).props('option')
  expect(option.series[0].data).toEqual([12.5]); expect(option.series[1].data[0].value).toBe(0)
  expect(option.series[1].data[0].name).toContain('ERROR'); wrapper.unmount()
})
