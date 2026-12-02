import type { LogView, LogField } from '../api/logs'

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
  log: Pick<LogView, 'service' | 'instance' | 'severity' | 'timestamp' | 'eventId' | 'traceId' | 'spanId' | 'body' | 'attributes' | 'protocol' | 'structured'>,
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
