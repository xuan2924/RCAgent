import { expect, it } from 'vitest'
import { localInputTime, queryText, correlationLocation } from './observation-navigation'
it('widens nanosecond boundaries explicitly and never puts span content into a navigation URL', () => {
  const span = { service: 'orders', instance: 'one', traceId: 'trace', statusMessage: 'private detail', attributes: { payload: 'private' } }
  const target = correlationLocation(span, '2026-01-01T00:00:00.000000001Z', '2026-01-01T00:00:00.000000002Z')
  expect(target.query.start).toBe('2026-01-01T00:00:00.000Z'); expect(target.query.end).toBe('2026-01-01T00:00:00.001Z')
  expect(target.query.windowRounded).toBe('1'); expect(target.query).not.toHaveProperty('attributes'); expect(target.query).not.toHaveProperty('statusMessage')
})
it('rejects ambiguous query values and preserves millisecond input precision', () => {
  expect(queryText(['orders', 'gateway'])).toBe('')
  expect(localInputTime('invalid')).toBe('')
  expect(localInputTime('2026-01-01T00:00:00.123Z')).toMatch(/\.123$/)
})
it('does not throw when an untrusted extreme date overflows local-time conversion', () => {
  expect(() => localInputTime('+275760-09-13T00:00:00.000Z')).not.toThrow()
})
