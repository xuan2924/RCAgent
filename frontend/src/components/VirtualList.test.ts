import { h, nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import { expect, it } from 'vitest'
import VirtualList from './VirtualList.vue'

it('mounts only a bounded window of rows for a large data set', async () => {
  const items = Array.from({ length: 1000 }, (_, index) => `row-${index}`)
  const wrapper = mount(VirtualList, {
    props: {
      items,
      estimateSize: 32,
      initialRect: { width: 800, height: 320 },
    },
    slots: {
      default: (props: { item: unknown }) => h('div', { 'data-slot': 'test-row' }, String(props.item)),
    },
  })
  await nextTick()

  const rendered = wrapper.findAll('[data-slot="test-row"]')
  expect(rendered.length).toBeGreaterThan(0)
  expect(rendered.length).toBeLessThan(30)
  expect(wrapper.text()).toContain('row-0')
  expect(wrapper.text()).not.toContain('row-900')

  const scroller = wrapper.get('[data-slot="virtual-list"]').element as HTMLElement
  scroller.scrollTop = 16_000
  scroller.dispatchEvent(new Event('scroll'))
  await nextTick()

  expect(wrapper.text()).toContain('row-500')
  expect(wrapper.text()).not.toContain('row-0')
  expect(wrapper.findAll('[data-slot="test-row"]').length).toBeLessThan(30)
  wrapper.unmount()
})
