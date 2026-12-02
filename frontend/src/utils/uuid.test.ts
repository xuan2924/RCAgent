import { afterEach, expect, it, vi } from 'vitest'
import { newRequestId } from './uuid'

afterEach(() => vi.unstubAllGlobals())

it('prefers the platform randomUUID when the browser exposes it', () => {
  const randomUUID = vi.fn(() => '11111111-2222-4333-8444-555555555555')
  vi.stubGlobal('crypto', { randomUUID, getRandomValues: vi.fn() })
  expect(newRequestId()).toBe('11111111-2222-4333-8444-555555555555')
  expect(randomUUID).toHaveBeenCalledOnce()
})

it('generates a valid UUIDv4 from getRandomValues when randomUUID is absent on plain http', () => {
  // A non-secure intranet origin exposes getRandomValues but not randomUUID.
  const fill = vi.fn((bytes: Uint8Array) => {
    bytes.set([0x12, 0x34, 0x56, 0x78, 0x9a, 0xbc, 0xff, 0xee, 0xdd, 0xcc, 0xbb, 0xaa, 0x90, 0x80, 0x70, 0x60])
    return bytes
  })
  vi.stubGlobal('crypto', { getRandomValues: fill })
  expect(newRequestId()).toBe('12345678-9abc-4fee-9dcc-bbaa90807060')
  expect(fill).toHaveBeenCalledOnce()
})

it('never returns the literal undefined when no crypto API exists at all', () => {
  vi.stubGlobal('crypto', undefined)
  expect(newRequestId()).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
})
