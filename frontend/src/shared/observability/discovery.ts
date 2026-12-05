import dayjs from 'dayjs'
import { api, queryParams } from '../api/client'
import type { components } from '../api/generated/schema'

export type ServiceDiscoveryResult = components['schemas']['ServicesResult']
export type DiscoveredMetric = components['schemas']['MetricDescriptor']
export type MetricDiscoveryResult = components['schemas']['MetricsResolvedView']

export interface DiscoveryWindow {
  start: string
  end: string
}

export const SERVICE_NAME_PATTERN = /^[a-zA-Z0-9._:-]{1,128}$/

export function isValidServiceName(service: string): boolean {
  return SERVICE_NAME_PATTERN.test(service)
}

export function createDefaultDiscoveryWindow(hours = 1): DiscoveryWindow {
  const end = dayjs()
  return {
    start: end.subtract(hours, 'hour').toISOString(),
    end: end.toISOString(),
  }
}

export function normalizeDiscoveryWindow(start?: string, end?: string): DiscoveryWindow | null {
  if (!start || !end) return null
  const lower = dayjs(start)
  const upper = dayjs(end)
  if (!lower.isValid() || !upper.isValid() || !upper.isAfter(lower) || upper.diff(lower) > 86400000) {
    return null
  }
  return {
    start: lower.toISOString(),
    end: upper.toISOString(),
  }
}

export function discoverServices(window: DiscoveryWindow, signal?: AbortSignal): Promise<ServiceDiscoveryResult> {
  return api<ServiceDiscoveryResult>(`/telemetry/services?${queryParams(window)}`, { signal })
}

export function discoverMetrics(
  service: string,
  window: DiscoveryWindow,
  signal?: AbortSignal,
): Promise<MetricDiscoveryResult> {
  return api<MetricDiscoveryResult>(`/telemetry/metrics?${queryParams({ service, ...window })}`, { signal })
}
