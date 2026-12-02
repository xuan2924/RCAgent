import { expect, it } from 'vitest'
import { formatCompactDateTime, formatCompactTime, formatCompactWindow, toLocalDateTimeInput } from './format'

// vite.config.ts pins TZ=America/New_York so these assertions exercise real local time.
it('formats UTC instants through dayjs in the browser local zone', () => {
  expect(formatCompactTime('2026-01-01T00:00:00.123Z')).toBe('19:00:00.123')
  expect(formatCompactTime('2026-01-01T00:00:00Z', false)).toBe('19:00:00')
  expect(formatCompactDateTime('2026-01-01T00:00:00Z')).toBe('12-31 19:00:00')
  expect(formatCompactWindow('2026-01-01T00:00:00Z', '2026-01-01T00:01:00Z')).toBe('19:00:00 → 19:01:00')
})

it('turns epoch milliseconds into datetime-local values without losing millisecond precision', () => {
  const epoch = Date.parse('2026-01-01T00:00:00Z')
  expect(toLocalDateTimeInput(epoch, true)).toBe('2025-12-31T19:00:00.000')
  expect(toLocalDateTimeInput(epoch)).toBe('2025-12-31T19:00')
})

it('keeps unparseable values visible instead of displaying a fabricated date', () => {
  expect(formatCompactTime('not-a-date')).toBe('not-a-date')
  expect(formatCompactTime(null)).toBe('-')
  expect(formatCompactWindow(null, '2026-01-01T00:00:00Z')).toBe('-')
})
