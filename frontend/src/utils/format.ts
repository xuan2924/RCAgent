export function formatCompactTime(value: string | null | undefined, withMillis = true): string {
  if (!value) return '-'
  const ms = Date.parse(value)
  if (!Number.isFinite(ms)) return value
  const d = new Date(ms)
  const pad = (n: number, len = 2) => String(n).padStart(len, '0')
  const hms = `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
  return withMillis ? `${hms}.${pad(d.getMilliseconds(), 3)}` : hms
}

export function formatCompactDateTime(value: string | null | undefined): string {
  if (!value) return '-'
  const ms = Date.parse(value)
  if (!Number.isFinite(ms)) return value
  const d = new Date(ms)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

export function formatCompactWindow(start: string | null | undefined, end: string | null | undefined): string {
  if (!start || !end) return '-'
  return `${formatCompactTime(start, false)} → ${formatCompactTime(end, false)}`
}

export function toLocalDateTimeInput(ms: number, withMillis = false): string {
  const local = new Date(ms - new Date(ms).getTimezoneOffset() * 60000)
  return withMillis ? local.toISOString().slice(0, 23) : local.toISOString().slice(0, 16)
}

export function shortId(id: string | null | undefined, len = 8): string {
  if (!id) return '-'
  return id.length > len ? id.slice(0, len) : id
}

export function tryParseJson(raw: string): unknown | null {
  const trimmed = raw.trim()
  if (!trimmed || (!trimmed.startsWith('{') && !trimmed.startsWith('['))) return null
  try {
    return JSON.parse(trimmed)
  } catch {
    return null
  }
}

export function extractStructuredFields(raw: string): Record<string, string> {
  const parsed = tryParseJson(raw)
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return {}
  const result: Record<string, string> = {}
  for (const [k, v] of Object.entries(parsed as Record<string, unknown>)) {
    if (v === null || v === undefined) continue
    if (typeof v === 'object' && !Array.isArray(v)) {
      for (const [nk, nv] of Object.entries(v as Record<string, unknown>)) {
        if (nv !== null && nv !== undefined) {
          result[`${k}.${nk}`] = typeof nv === 'object' ? JSON.stringify(nv) : String(nv)
        }
      }
    } else {
      result[k] = typeof v === 'object' ? JSON.stringify(v) : String(v)
    }
  }
  return result
}
