import { mount } from '@vue/test-utils'
import { expect, it } from 'vitest'
import JsonTreeViewer from './JsonTreeViewer.vue'

it('renders structured JSON with vue-json-pretty and an accessible copy action', () => {
  const wrapper = mount(JsonTreeViewer, {
    props: { data: { body: 'gateway 504', attributes: { 'mock.epoch': '1' } }, defaultExpandDepth: 3 },
  })
  expect(wrapper.text()).toContain('body')
  expect(wrapper.text()).toContain('gateway 504')
  expect(wrapper.text()).toContain('mock.epoch')
  expect(wrapper.find('[aria-label="复制 JSON"]').exists()).toBe(true)
  wrapper.unmount()
})

it('shows the raw fallback without inventing a structure', () => {
  const wrapper = mount(JsonTreeViewer, { props: { data: 'plain text', rawFallback: 'plain text' } })
  expect(wrapper.text()).toContain('plain text')
  expect(wrapper.find('.vjs-tree').exists()).toBe(false)
  wrapper.unmount()
})
