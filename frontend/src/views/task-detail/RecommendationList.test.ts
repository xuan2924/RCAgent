import { mount } from '@vue/test-utils'
import { expect, it } from 'vitest'
import RecommendationList from './RecommendationList.vue'
it('renders legacy omissions honestly and treats command examples only as text', () => {
  const wrapper = mount(RecommendationList, { props: { items: [
    { action: '旧建议', risk: '未知', target: null, steps: [], commandExamples: [], preconditions: [], rollback: null },
    { action: '核对', risk: '只读', target: 'mock-orders', steps: ['读指标'], preconditions: ['管理员确认'], commandExamples: ['<script>neverExecute()</script>'], rollback: '无需变更' },
  ] } })
  expect(wrapper.text()).toContain('目标：-')
  expect(wrapper.text()).toContain('<script>neverExecute()</script>')
  expect(wrapper.find('script').exists()).toBe(false)
  expect(wrapper.find('button').exists()).toBe(false)
  expect(wrapper.text()).toContain('无需变更')
})
