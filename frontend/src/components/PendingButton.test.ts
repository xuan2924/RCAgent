import { mount, flushPromises } from '@vue/test-utils'
import { expect, it, vi, beforeEach, afterEach } from 'vitest'
import PendingButton from './PendingButton.vue'
import HelpTip from './HelpTip.vue'
import StatusBadge from './StatusBadge.vue'

beforeEach(() => vi.stubGlobal('ResizeObserver', class { observe() {} unobserve() {} disconnect() {} }))
afterEach(() => vi.unstubAllGlobals())

it('keeps a pending operation disabled with a keyboard-focusable reason', async () => {
  const wrapper = mount(PendingButton, { attachTo: document.body, props: { pending: true, reason: '等待服务端确认' }, slots: { default: '保存' } })
  expect(wrapper.find('button').element.disabled).toBe(true)
  const trigger = wrapper.find('[tabindex="0"]')
  expect(trigger.attributes('aria-label')).toBe('等待服务端确认')
  ;(trigger.element as HTMLElement).focus()
  await flushPromises()
  expect(document.activeElement).toBe(trigger.element)
  await wrapper.setProps({ pending: false })
  expect(wrapper.find('button').element.disabled).toBe(false)
  await wrapper.find('button').trigger('click')
  expect(wrapper.emitted('click')).toHaveLength(1)
  wrapper.unmount()
})
it('retains accessible help and textual status independently of color', () => {
  const help = mount(HelpTip, { props: { text: '空数据不代表健康' } })
  expect(help.find('button').attributes('aria-label')).toBe('空数据不代表健康')
  const badge = mount(StatusBadge, { props: { status: 'WAITING_APPROVAL' } })
  expect(badge.text()).toBe('WAITING_APPROVAL')
  help.unmount(); badge.unmount()
})
