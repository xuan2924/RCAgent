import { afterEach, describe, expect, it, vi } from 'vitest'
import { aliases, domains } from './api'

afterEach(() => vi.unstubAllGlobals())

function stubFetch(body: unknown = []) {
  const calls: { url: string; init: RequestInit }[] = []
  vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit = {}) => {
    calls.push({ url, init })
    if (url === '/api/session/csrf') return new Response(JSON.stringify({ headerName: 'X-CSRF-TOKEN', token: 'tok' }), { status: 200 })
    if (init.method === 'POST') return new Response(null, { status: 201 })
    if (init.method === 'PUT' || init.method === 'DELETE') return new Response(null, { status: 204 })
    return new Response(JSON.stringify(body), { status: 200 })
  }))
  return calls
}

const row = { alias: 'order-svc-prom', sourceSystem: 'prometheus', canonicalService: 'orders', domainId: 'shop' }

describe('alias and domain admin api', () => {
  it('lists aliases filtered by domain', async () => {
    const calls = stubFetch([row])
    expect(await aliases.list('shop')).toEqual([row])
    expect(calls[0]!.url).toBe('/api/service-aliases?domainId=shop')
    await aliases.list()
    expect(calls[1]!.url).toBe('/api/service-aliases')
  })

  it('creates and updates aliases as JSON with the CSRF header', async () => {
    const calls = stubFetch()
    await aliases.create(row)
    await aliases.update(row)
    const writes = calls.filter(c => c.url === '/api/service-aliases')
    expect(writes.map(c => c.init.method)).toEqual(['POST', 'PUT'])
    for (const w of writes) {
      expect(new Headers(w.init.headers).get('X-CSRF-TOKEN')).toBe('tok')
      expect(new Headers(w.init.headers).get('Content-Type')).toBe('application/json')
      expect(JSON.parse(w.init.body as string)).toEqual(row)
    }
  })

  it('deletes one scoped alias by query parameters so slashes survive', async () => {
    const calls = stubFetch()
    await aliases.remove({ ...row, alias: 'a/b' })
    const del = calls.find(c => c.init.method === 'DELETE')!
    expect(del.url).toBe('/api/service-aliases?alias=a%2Fb&sourceSystem=prometheus&domainId=shop')
    expect(new Headers(del.init.headers).get('X-CSRF-TOKEN')).toBe('tok')
  })

  it('maintains domains with the id in the path', async () => {
    const calls = stubFetch([{ id: 'shop', name: 'Shop' }])
    expect(await domains.list()).toEqual([{ id: 'shop', name: 'Shop' }])
    await domains.create({ id: 'shop', name: 'Shop' })
    await domains.update({ id: 'shop', name: 'Online Shop' })
    await domains.remove('shop')
    const writes = calls.filter(c => c.url.startsWith('/api/domains') && c.init.method)
    expect(writes.map(c => `${c.init.method} ${c.url}`)).toEqual([
      'POST /api/domains', 'PUT /api/domains/shop', 'DELETE /api/domains/shop',
    ])
    expect(JSON.parse(writes[1]!.init.body as string)).toEqual({ name: 'Online Shop' })
  })
})
