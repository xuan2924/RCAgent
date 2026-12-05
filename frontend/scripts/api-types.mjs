// 从已提交的后端 OpenAPI 快照生成前端类型，并校验已提交类型未偏离契约。
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import openapiTS, { astToString } from 'openapi-typescript'

const frontend = fileURLToPath(new URL('../', import.meta.url))
export const DEFAULT_SPEC = resolve(frontend, 'openapi/rcagent-api.json')
export const DEFAULT_TYPES = resolve(frontend, 'src/shared/api/generated/schema.ts')

const HEADER = '// 由 npm run generate:api-types 从 openapi/rcagent-api.json 生成，请勿手工修改。\n\n'

async function render(specPath) {
  const spec = JSON.parse(readFileSync(specPath, 'utf8'))
  const ast = await openapiTS(spec)
  return (HEADER + astToString(ast)).replace(/\r\n/g, '\n')
}

export async function generateApiTypes(specPath = DEFAULT_SPEC, typesPath = DEFAULT_TYPES) {
  const output = await render(specPath)
  mkdirSync(dirname(typesPath), { recursive: true })
  writeFileSync(typesPath, output)
}

export async function checkApiTypes(specPath = DEFAULT_SPEC, typesPath = DEFAULT_TYPES) {
  const hint = '后端契约与前端类型不一致：请运行 npm run generate:api-types 并提交生成结果'
  if (!existsSync(typesPath)) return { ok: false, message: `${hint}（缺少 ${typesPath}）` }
  const expected = await render(specPath)
  const actual = readFileSync(typesPath, 'utf8').replace(/\r\n/g, '\n')
  return actual === expected ? { ok: true } : { ok: false, message: hint }
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  const command = process.argv[2]
  if (command === 'generate') {
    await generateApiTypes()
    console.log(`Generated ${DEFAULT_TYPES}`)
  } else if (command === 'check') {
    const result = await checkApiTypes()
    if (!result.ok) {
      console.error(result.message)
      process.exit(1)
    }
    console.log('API types match the committed OpenAPI spec')
  } else {
    console.error('Usage: node scripts/api-types.mjs <generate|check>')
    process.exit(2)
  }
}
