import dayjs from 'dayjs'

/** All browser-side timestamp parsing/formatting goes through dayjs in the local zone. */
export function formatCompactTime(value: string | null | undefined, withMillis = true): string {
  if (!value) return '-'
  const time = dayjs(value)
  if (!time.isValid()) return value
  return time.format(withMillis ? 'HH:mm:ss.SSS' : 'HH:mm:ss')
}

export function formatCompactDateTime(value: string | null | undefined): string {
  if (!value) return '-'
  const time = dayjs(value)
  if (!time.isValid()) return value
  return time.format('MM-DD HH:mm:ss')
}

export function formatCompactWindow(start: string | null | undefined, end: string | null | undefined): string {
  if (!start || !end) return '-'
  return `${formatCompactTime(start, false)} → ${formatCompactTime(end, false)}`
}

export function toLocalDateTimeInput(ms: number, withMillis = false): string {
  return dayjs(ms).format(withMillis ? 'YYYY-MM-DDTHH:mm:ss.SSS' : 'YYYY-MM-DDTHH:mm')
}

export function shortId(id: string | null | undefined, len = 8): string {
  if (!id) return '-'
  return id.length > len ? id.slice(0, len) : id
}
