// @vitest-environment node
import { readFileSync } from 'node:fs'
import { expect, it } from 'vitest'

it('documents the same alert source environment variable consumed by backend and Compose', () => {
  const root = new URL('../../../', import.meta.url)
  const read = (path: string) => readFileSync(new URL(path, root), 'utf8')
  expect(read('backend/src/main/resources/application.yml')).toContain('${ALERT_SOURCE_ID:primary}')
  expect(read('compose.yml')).toContain('ALERT_SOURCE_ID: ${ALERT_SOURCE_ID:-primary}')
  const documentation = read('docs/alert-ingestion.md')
  expect(documentation).toContain('`ALERT_SOURCE_ID`')
  expect(documentation).not.toMatch(/\bALERT_SOURCE\b/)
})
