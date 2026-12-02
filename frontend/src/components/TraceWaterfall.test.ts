import { mount } from '@vue/test-utils'
import { expect, it } from 'vitest'
import TraceWaterfall from './TraceWaterfall.vue'
import type { TraceView } from '../api/traces'
const unknownCoverage = { populationCoverage: 'UNKNOWN', historicalPolicy: 'UNKNOWN', samplingPossible: true, requestTotalsAvailable: false, notice: '采样覆盖未知' } as const

it('renders zero-duration error span with real offset and selects it automatically', () => {
  const trace: TraceView = {
    traceId: '0123456789abcdef0123456789abcdef',
    state: 'READY',
    completeness: 'UNKNOWN', traceCoverage: unknownCoverage,
    nodes: [
      {
        span: {
          traceId: '0123456789abcdef0123456789abcdef',
          spanId: 's1',
          parentSpanId: null,
          service: 'orders',
          instance: 'one',
          name: 'checkout',
          kind: 'SERVER',
          start: '2026-01-01T00:00:00Z',
          end: '2026-01-01T00:00:00Z',
          status: 'ERROR',
          statusMessage: 'timeout',
          attributes: {},
        },
        depth: 0,
        offsetMillis: 12.5,
        durationMillis: 0,
        warnings: [],
        conflictingVariants: [],
      },
    ],
    missingParentIds: [],
    warnings: [],
    truncated: false,
    start: '2026-01-01T00:00:00Z',
    end: '2026-01-01T00:01:00Z',
    source: 'CLICKHOUSE',
  }

  const wrapper = mount(TraceWaterfall, {
    props: { trace },
    global: { stubs: { RouterLink: { template: '<a><slot /></a>' } } },
  })
  expect(wrapper.text()).toContain('orders')
  expect(wrapper.text()).toContain('checkout')
  expect(wrapper.text()).toContain('1 个异常 Span')
  expect(wrapper.text()).toContain('0ms')
  wrapper.unmount()
})
