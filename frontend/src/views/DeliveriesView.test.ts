import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, expect, it, vi } from 'vitest'
import DeliveriesView from './DeliveriesView.vue'
import { outboundEvents, type OutboundEvent } from '../api/outbound'
import { useSession } from '../stores/session'

vi.mock('../api/outbound', () => ({
  outboundEvents: { dead: vi.fn(), retry: vi.fn() },
}))

function event(overrides: Partial<OutboundEvent> = {}): OutboundEvent {
  return {
    eventId: 'e-1',
    aggregateType: 'REMEDIATION_REQUEST',
    aggregateId: 'req-1',
    eventType: 'REMEDIATION_APPROVED',
    payload: { taskId: 'task', requestId: 'req-1' },
    state: 'DEAD',
    attempts: 8,
    nextAttemptAt: '2026-12-03T00:00:00Z',
    lastError: 'OUTBOUND_HTTP_503',
    createdAt: '2026-12-03T00:00:00Z',
    ...overrides,
  }
}

beforeEach(() => vi.resetAllMocks())

function render(username: string, roles: string[]) {
  const pinia = createPinia()
  setActivePinia(pinia)
  const session = useSession()
  session.username = username
  session.roles = roles
  return mount(DeliveriesView, {
    global: {
      plugins: [
        pinia,
        [VueQueryPlugin, {
          queryClient: new QueryClient({
            defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
          }),
        }],
      ],
    },
  })
}

function button(wrapper: ReturnType<typeof render>, text: string) {
  return wrapper.findAll('button').find(candidate => candidate.text().includes(text))
}

it('an operator sees dead events and revives one with the same event id', async () => {
  vi.mocked(outboundEvents.dead).mockResolvedValue([event()])
  vi.mocked(outboundEvents.retry).mockResolvedValue(
    event({ state: 'PENDING', attempts: 0, lastError: undefined }),
  )
  const wrapper = render('operator', ['OPERATOR'])
  await flushPromises()

  expect(wrapper.text()).toContain('REMEDIATION_APPROVED')
  expect(wrapper.text()).toContain('OUTBOUND_HTTP_503')
  expect(wrapper.text()).toContain('DEAD')
  expect(wrapper.text()).toContain('8')
  await button(wrapper, '手动重投')!.trigger('click')
  await flushPromises()

  expect(outboundEvents.retry).toHaveBeenCalledExactlyOnceWith('e-1')
  expect(wrapper.text()).toContain('event_id 保持不变')
  wrapper.unmount()
})

it('a viewer can inspect the dead letter queue but cannot retry it', async () => {
  vi.mocked(outboundEvents.dead).mockResolvedValue([event()])
  const wrapper = render('viewer', ['VIEWER'])
  await flushPromises()

  expect(wrapper.text()).toContain('REMEDIATION_APPROVED')
  expect(button(wrapper, '手动重投')).toBeUndefined()
  expect(outboundEvents.retry).not.toHaveBeenCalled()
  wrapper.unmount()
})

it('shows an explicit empty state when nothing is dead', async () => {
  vi.mocked(outboundEvents.dead).mockResolvedValue([])
  const wrapper = render('operator', ['OPERATOR'])
  await flushPromises()

  expect(wrapper.text()).toContain('暂无 DEAD 出站事件')
  wrapper.unmount()
})

it('surfaces a rejected manual retry instead of hiding it', async () => {
  vi.mocked(outboundEvents.dead).mockResolvedValue([event()])
  vi.mocked(outboundEvents.retry).mockRejectedValue(new Error('只有 DEAD 状态的出站事件可以手动重投'))
  const wrapper = render('operator', ['OPERATOR'])
  await flushPromises()

  await button(wrapper, '手动重投')!.trigger('click')
  await flushPromises()

  expect(wrapper.text()).toContain('只有 DEAD 状态的出站事件可以手动重投')
  wrapper.unmount()
})
