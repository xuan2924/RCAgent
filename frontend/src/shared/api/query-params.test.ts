import { expect, it } from 'vitest'
import { queryParams } from './client'
it('encodes signal filters while retaining zero and omitting absent values', () => {
  const params = queryParams({ offset: 0, keyword: '中文 & error', missing: undefined, empty: '', unknown: null })
  expect(params.get('offset')).toBe('0'); expect(params.get('keyword')).toBe('中文 & error')
  expect(params.has('missing')).toBe(false); expect(params.has('empty')).toBe(false); expect(params.has('unknown')).toBe(false)
})
