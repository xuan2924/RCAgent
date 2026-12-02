import { mount, flushPromises } from '@vue/test-utils'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { beforeEach, expect, it, vi } from 'vitest'
import AliasAdminView from './AliasAdminView.vue'
import { aliases, domains } from '../api/aliases'
import { ApiError } from '../api/client'

vi.mock('../api/aliases', () => ({
  aliases: { list: vi.fn(), create: vi.fn(), update: vi.fn(), remove: vi.fn() },
  domains: { list: vi.fn(), create: vi.fn(), update: vi.fn(), remove: vi.fn() },
}))

const row = { alias: 'order-svc-prom', sourceSystem: 'prometheus', canonicalService: 'orders', domainId: 'shop' }

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(domains.list).mockResolvedValue([{ id: 'shop', name: 'Shop' }])
  vi.mocked(aliases.list).mockResolvedValue([row])
})

function render() {
  return mount(AliasAdminView, {
    global: { plugins: [[VueQueryPlugin, { queryClient: new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }) }]] },
  })
}

it('lists domains and aliases with their canonical service', async () => {
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('order-svc-prom')
  expect(wrapper.text()).toContain('orders')
  expect(wrapper.text()).toContain('prometheus')
  expect(wrapper.text()).toContain('Shop')
  wrapper.unmount()
})

it('shows explicit empty states', async () => {
  vi.mocked(domains.list).mockResolvedValue([])
  vi.mocked(aliases.list).mockResolvedValue([])
  const wrapper = render()
  await flushPromises()
  expect(wrapper.text()).toContain('暂无业务域')
  expect(wrapper.text()).toContain('暂无服务别名')
  wrapper.unmount()
})

it('creates an alias in the chosen domain and refreshes the list', async () => {
  vi.mocked(aliases.create).mockResolvedValue(undefined)
  const wrapper = render()
  await flushPromises()
  await wrapper.get('input[aria-label="别名"]').setValue('cart-zbx')
  await wrapper.get('input[aria-label="来源系统"]').setValue('zabbix')
  await wrapper.get('input[aria-label="规范服务"]').setValue('cart')
  await wrapper.get('select[aria-label="业务域"]').setValue('shop')
  await wrapper.get('form[aria-label="添加别名"]').trigger('submit')
  await flushPromises()
  expect(aliases.create).toHaveBeenCalledWith({ alias: 'cart-zbx', sourceSystem: 'zabbix', canonicalService: 'cart', domainId: 'shop' })
  expect(vi.mocked(aliases.list).mock.calls.length).toBeGreaterThan(1)
  wrapper.unmount()
})

it('surfaces the 409 conflict message instead of failing silently', async () => {
  vi.mocked(aliases.create).mockRejectedValue(new ApiError(409, 'ALIAS_CONFLICT', '别名已映射到其他规范服务或业务域'))
  const wrapper = render()
  await flushPromises()
  await wrapper.get('input[aria-label="别名"]').setValue('order-svc-prom')
  await wrapper.get('input[aria-label="来源系统"]').setValue('prometheus')
  await wrapper.get('input[aria-label="规范服务"]').setValue('billing')
  await wrapper.get('select[aria-label="业务域"]').setValue('shop')
  await wrapper.get('form[aria-label="添加别名"]').trigger('submit')
  await flushPromises()
  expect(wrapper.get('[role="alert"]').text()).toContain('别名已映射到其他规范服务或业务域')
  wrapper.unmount()
})

it('deletes an alias and a domain through the API', async () => {
  vi.mocked(aliases.remove).mockResolvedValue(undefined)
  vi.mocked(domains.remove).mockResolvedValue(undefined)
  const wrapper = render()
  await flushPromises()
  await wrapper.get('button[aria-label="删除别名 order-svc-prom"]').trigger('click')
  await flushPromises()
  expect(aliases.remove).toHaveBeenCalledWith('order-svc-prom')
  await wrapper.get('button[aria-label="删除业务域 shop"]').trigger('click')
  await flushPromises()
  expect(domains.remove).toHaveBeenCalledWith('shop')
  wrapper.unmount()
})

it('creates a domain from id and name', async () => {
  vi.mocked(domains.create).mockResolvedValue(undefined)
  const wrapper = render()
  await flushPromises()
  await wrapper.get('input[aria-label="域标识"]').setValue('finance')
  await wrapper.get('input[aria-label="域名称"]').setValue('Finance')
  await wrapper.get('form[aria-label="添加业务域"]').trigger('submit')
  await flushPromises()
  expect(domains.create).toHaveBeenCalledWith({ id: 'finance', name: 'Finance' })
  wrapper.unmount()
})
