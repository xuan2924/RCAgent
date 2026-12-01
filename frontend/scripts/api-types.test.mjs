// @vitest-environment node
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { checkApiTypes, generateApiTypes } from './api-types.mjs'

function spec(properties, required) {
  return {
    openapi: '3.1.0',
    info: { title: 'fixture', version: 'v0' },
    paths: {
      '/api/telemetry/services': {
        get: {
          operationId: 'services',
          responses: { 200: { description: 'OK', content: { '*/*': { schema: { $ref: '#/components/schemas/ServicesResult' } } } } },
        },
      },
    },
    components: { schemas: { ServicesResult: { type: 'object', properties, required } } },
  }
}

const base = {
  services: { type: 'array', items: { type: 'string' } },
  truncated: { type: 'boolean' },
}

let dir
beforeEach(() => { dir = mkdtempSync(join(tmpdir(), 'rcagent-api-types-')) })
afterEach(() => rmSync(dir, { recursive: true, force: true }))

describe('api type contract check', () => {
  it('generates strongly typed response schemas from the committed spec', async () => {
    const specPath = join(dir, 'spec.json'), typesPath = join(dir, 'schema.ts')
    writeFileSync(specPath, JSON.stringify(spec(base, ['services', 'truncated'])))
    await generateApiTypes(specPath, typesPath)
    const types = readFileSync(typesPath, 'utf8')
    expect(types).toMatch(/services: string\[\];/)
    expect(types).toMatch(/truncated: boolean;/)
    await expect(checkApiTypes(specPath, typesPath)).resolves.toEqual({ ok: true })
  })

  it('fails when the backend contract changed but types were not regenerated', async () => {
    const specPath = join(dir, 'spec.json'), typesPath = join(dir, 'schema.ts')
    writeFileSync(specPath, JSON.stringify(spec(base, ['services', 'truncated'])))
    await generateApiTypes(specPath, typesPath)
    writeFileSync(specPath, JSON.stringify(spec({ ...base, start: { type: 'string', format: 'date-time' } }, ['services', 'truncated', 'start'])))
    const result = await checkApiTypes(specPath, typesPath)
    expect(result.ok).toBe(false)
    expect(result.message).toContain('npm run generate:api-types')
  })

  it('fails when committed types are missing', async () => {
    const specPath = join(dir, 'spec.json')
    writeFileSync(specPath, JSON.stringify(spec(base, ['services', 'truncated'])))
    const result = await checkApiTypes(specPath, join(dir, 'absent.ts'))
    expect(result.ok).toBe(false)
  })
})
