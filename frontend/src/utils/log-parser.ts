import type { LogEntry, LogField } from '../api/logs'

export interface LogHighlight {
  key: string
  value: string
}

export interface LogDrawerField {
  key: string
  value: string
  filterKind?: 'instance' | 'traceId' | 'keyword'
  isNoiseEmpty?: boolean
}

/** 日志展示视图模型：正文、属性与协议字段均由后端解析，前端只做展示编排。 */
export interface ParsedLogPayload {
  displayBody: string
  highlights: LogHighlight[]
  identityFields: LogDrawerField[]
  attributeFields: LogDrawerField[]
  protocolFields: LogDrawerField[]
  isJson: boolean
}

const PREFERRED_HIGHLIGHT_KEYS = [
  'mock.epoch',
  'mock.revision',
  'rcagent.source',
  'http.status_code',
  'http.method',
  'http.route',
  'error.type',
  'error',
  'status',
  'scope',
]

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
}

function unwrapJsonString(value: string, depth: number): unknown {
  if (depth <= 0) return value
  const trimmed = value.trim()
  if (!trimmed) return value
  const looksJson =
    (trimmed.startsWith('{') && trimmed.endsWith('}')) ||
    (trimmed.startsWith('[') && trimmed.endsWith(']')) ||
    (trimmed.startsWith('"') && trimmed.endsWith('"'))
  if (!looksJson) return value
  try {
    const parsed = JSON.parse(trimmed)
    if (typeof parsed === 'string') {
      return unwrapJsonString(parsed, depth - 1)
    }
    return unwrapNestedStrings(parsed, depth - 1)
  } catch {
    return value
  }
}

function unwrapNestedStrings(value: unknown, depth: number): unknown {
  if (depth <= 0) return value
  if (typeof value === 'string') {
    return unwrapJsonString(value, depth)
  }
  if (Array.isArray(value)) {
    return value.map(item => unwrapNestedStrings(item, depth - 1))
  }
  if (isPlainObject(value)) {
    const next: Record<string, unknown> = {}
    for (const [k, v] of Object.entries(value)) {
      next[k] = unwrapNestedStrings(v, depth - 1)
    }
    return next
  }
  return value
}

/** Recursively parses and unescapes JSON strings (up to 4 nesting levels) without throwing. */
export function tryParseJsonRecursive(raw: string, maxDepth = 4): unknown | null {
  if (!raw || typeof raw !== 'string') return null
  const trimmed = raw.trim()
  if (!trimmed) return null
  const looksStructured =
    trimmed.startsWith('{') ||
    trimmed.startsWith('[') ||
    (trimmed.startsWith('"') && (trimmed.includes('{\\"') || trimmed.includes('{"') || trimmed.includes('[\\"')))
  if (!looksStructured) return null
  try {
    const parsed = JSON.parse(trimmed)
    if (typeof parsed === 'string') {
      const inner = unwrapJsonString(parsed, maxDepth - 1)
      return typeof inner === 'string' && inner === parsed ? parsed : inner
    }
    return unwrapNestedStrings(parsed, maxDepth - 1)
  } catch {
    return null
  }
}

function pickHighlights(attributes: LogField[]): LogHighlight[] {
  const pool = attributes.filter(item => !item.empty && item.value.length > 0 && item.value.length <= 48)
  const picked: LogHighlight[] = []
  const seen = new Set<string>()

  for (const preferred of PREFERRED_HIGHLIGHT_KEYS) {
    const match = pool.find(item => item.key === preferred || item.key.endsWith(`.${preferred}`))
    if (match && !seen.has(match.key)) {
      seen.add(match.key)
      picked.push({ key: match.key, value: match.value })
      if (picked.length >= 3) return picked
    }
  }

  for (const item of pool) {
    if (seen.has(item.key)) continue
    seen.add(item.key)
    picked.push({ key: item.key, value: item.value })
    if (picked.length >= 3) break
  }

  return picked
}

/** 将后端 LogView 编排为展示字段；不再在前端解析 message 文本。 */
export function parseLogPayload(
  log: Pick<LogEntry, 'service' | 'instance' | 'severity' | 'timestamp' | 'eventId' | 'traceId' | 'spanId' | 'body' | 'attributes' | 'protocol' | 'structured'>,
): ParsedLogPayload {
  const attributes = log.attributes ?? []
  const protocol = log.protocol ?? []
  return {
    displayBody: log.body,
    highlights: pickHighlights(attributes),
    identityFields: [
      { key: 'service', value: log.service },
      { key: 'instance', value: log.instance, filterKind: log.instance ? 'instance' : undefined },
      { key: 'severity', value: log.severity },
      { key: 'timestamp (UTC)', value: log.timestamp },
      { key: 'eventId', value: log.eventId },
      { key: 'traceId', value: log.traceId ?? '-', filterKind: log.traceId ? 'traceId' : undefined },
      { key: 'spanId', value: log.spanId ?? '-' },
    ],
    attributeFields: attributes
      .filter(field => !field.empty)
      .map(field => ({ key: field.key, value: field.value, filterKind: 'keyword' as const })),
    protocolFields: protocol.map(field => ({ key: field.key, value: field.value, isNoiseEmpty: field.empty })),
    isJson: log.structured,
  }
}
