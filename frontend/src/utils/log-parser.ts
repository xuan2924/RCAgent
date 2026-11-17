import type { LogEntry } from '../api/logs'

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

export interface ParsedLogPayload {
  displayBody: string
  highlights: LogHighlight[]
  identityFields: LogDrawerField[]
  attributeFields: LogDrawerField[]
  protocolFields: LogDrawerField[]
  prettyJson: unknown | null
  isJson: boolean
}

const OTEL_ENVELOPE_KEYS = new Set([
  'body',
  'attributes',
  'scope',
  'scopeVersion',
  'scopeAttributes',
  'scopeSchemaUrl',
  'eventName',
  'flags',
  'eventTimeUnixNano',
  'observedTimeUnixNano',
  'timestampBasis',
  'severityText',
  'droppedAttributes',
])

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

function isEmptyNoise(value: unknown): boolean {
  if (value === null || value === undefined || value === '') return true
  if (Array.isArray(value) && value.length === 0) return true
  if (isPlainObject(value) && Object.keys(value).length === 0) return true
  return false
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

function formatScalarValue(value: unknown): string {
  if (value === null) return 'null'
  if (value === undefined) return '-'
  if (typeof value === 'string') return value
  if (typeof value === 'number' || typeof value === 'boolean') return String(value)
  return JSON.stringify(value)
}

function flattenEntries(
  obj: Record<string, unknown>,
  prefix = '',
): { key: string; value: string; raw: unknown }[] {
  const rows: { key: string; value: string; raw: unknown }[] = []
  for (const [key, value] of Object.entries(obj)) {
    const fullKey = prefix ? `${prefix}.${key}` : key
    if (isPlainObject(value)) {
      const nested = Object.keys(value)
      if (nested.length === 0) {
        rows.push({ key: fullKey, value: '{}', raw: value })
      } else {
        rows.push(...flattenEntries(value, fullKey))
      }
    } else {
      rows.push({ key: fullKey, value: formatScalarValue(value), raw: value })
    }
  }
  return rows
}

function extractBodyText(obj: Record<string, unknown>, rawFallback: string): string {
  const candidates = ['body', 'message', 'msg', 'error', 'err', 'detail', 'summary']
  for (const key of candidates) {
    if (!Object.hasOwn(obj, key)) continue
    const val = obj[key]
    if (typeof val === 'string' && val.trim().length > 0) return val
    if (isPlainObject(val)) {
      const inner = extractBodyText(val, '')
      if (inner) return inner
      return JSON.stringify(val)
    }
    if (val !== null && val !== undefined && val !== '') {
      return formatScalarValue(val)
    }
  }
  return rawFallback
}

function pickHighlights(
  attributeEntries: { key: string; value: string; raw: unknown }[],
  protocolEntries: { key: string; value: string; raw: unknown }[],
): LogHighlight[] {
  const pool = [...attributeEntries, ...protocolEntries].filter(
    item =>
      !isEmptyNoise(item.raw) &&
      item.value.length > 0 &&
      item.value.length <= 48 &&
      item.key !== 'severityText' &&
      item.key !== 'timestampBasis' &&
      item.key !== 'flags' &&
      item.key !== 'eventTimeUnixNano' &&
      item.key !== 'observedTimeUnixNano',
  )

  const picked: LogHighlight[] = []
  const seen = new Set<string>()

  for (const preferred of PREFERRED_HIGHLIGHT_KEYS) {
    const match = pool.find(item => item.key === preferred || item.key.endsWith(`.${preferred}`))
    if (match && !seen.has(match.key)) {
      seen.add(match.key)
      picked.push({ key: match.key.replace(/^attributes\./, ''), value: match.value })
      if (picked.length >= 3) return picked
    }
  }

  for (const item of pool) {
    if (seen.has(item.key)) continue
    seen.add(item.key)
    picked.push({ key: item.key.replace(/^attributes\./, ''), value: item.value })
    if (picked.length >= 3) break
  }

  return picked
}

/** Parses an incoming LogEntry into structured view-model fields while keeping raw XSS text inert. */
export function parseLogPayload(
  log: Pick<LogEntry, 'service' | 'instance' | 'severity' | 'timestamp' | 'eventId' | 'message' | 'traceId' | 'spanId'>,
): ParsedLogPayload {
  const identityFields: LogDrawerField[] = [
    { key: 'service', value: log.service },
    { key: 'instance', value: log.instance, filterKind: log.instance ? 'instance' : undefined },
    { key: 'severity', value: log.severity },
    { key: 'timestamp (UTC)', value: log.timestamp },
    { key: 'eventId', value: log.eventId },
    { key: 'traceId', value: log.traceId ?? '-', filterKind: log.traceId ? 'traceId' : undefined },
    { key: 'spanId', value: log.spanId ?? '-' },
  ]

  const parsed = tryParseJsonRecursive(log.message)
  if (!parsed || typeof parsed !== 'object') {
    return {
      displayBody: typeof parsed === 'string' ? parsed : log.message,
      highlights: [],
      identityFields,
      attributeFields: [],
      protocolFields: [],
      prettyJson: null,
      isJson: false,
    }
  }

  if (Array.isArray(parsed)) {
    return {
      displayBody: `JSON 数组（${parsed.length} 项）`,
      highlights: [],
      identityFields,
      attributeFields: [{ key: 'items', value: JSON.stringify(parsed), filterKind: 'keyword' }],
      protocolFields: [],
      prettyJson: parsed,
      isJson: true,
    }
  }

  const obj = parsed as Record<string, unknown>
  const isOtelEnvelope =
    Object.hasOwn(obj, 'body') ||
    Object.hasOwn(obj, 'attributes') ||
    Object.hasOwn(obj, 'eventTimeUnixNano') ||
    Object.hasOwn(obj, 'timestampBasis')

  const displayBody = extractBodyText(obj, log.message)
  const attributeEntries: { key: string; value: string; raw: unknown }[] = []
  const protocolEntries: { key: string; value: string; raw: unknown }[] = []

  if (isOtelEnvelope) {
    if (isPlainObject(obj.attributes)) {
      attributeEntries.push(...flattenEntries(obj.attributes))
    }
    if (isPlainObject(obj.scopeAttributes) && Object.keys(obj.scopeAttributes).length > 0) {
      attributeEntries.push(...flattenEntries(obj.scopeAttributes, 'scopeAttributes'))
    }
    for (const [k, v] of Object.entries(obj)) {
      if (k === 'body' || k === 'attributes' || k === 'scopeAttributes') continue
      if (OTEL_ENVELOPE_KEYS.has(k)) {
        protocolEntries.push({ key: k, value: formatScalarValue(v), raw: v })
      } else {
        attributeEntries.push(...(isPlainObject(v) ? flattenEntries(v, k) : [{ key: k, value: formatScalarValue(v), raw: v }]))
      }
    }
  } else {
    for (const [k, v] of Object.entries(obj)) {
      if (k === 'body' || k === 'message' || k === 'msg') continue
      attributeEntries.push(...(isPlainObject(v) ? flattenEntries(v, k) : [{ key: k, value: formatScalarValue(v), raw: v }]))
    }
  }

  const highlights = pickHighlights(attributeEntries, protocolEntries)

  return {
    displayBody,
    highlights,
    identityFields,
    attributeFields: attributeEntries
      .filter(entry => !isEmptyNoise(entry.raw))
      .map(entry => ({ key: entry.key, value: entry.value, filterKind: 'keyword' })),
    protocolFields: protocolEntries.map(entry => ({
      key: entry.key,
      value: entry.value,
      isNoiseEmpty:
        isEmptyNoise(entry.raw) ||
        (entry.key === 'droppedAttributes' && (entry.raw === 0 || entry.raw === '0')),
    })),
    prettyJson: parsed,
    isJson: true,
  }
}
