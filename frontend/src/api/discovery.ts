import { api, queryParams } from './client'
import type { components } from './generated/schema'
import type { MetricKind } from './metrics'

export type ServiceDiscoveryResult = components['schemas']['ServicesResult']

export interface DiscoveredMetric {
  name: string
  kind: MetricKind
  unit: string
  labelKeys: string[]
  labelsTruncated: boolean
}

export interface MetricDiscoveryResult {
  metrics: DiscoveredMetric[]
  truncated: boolean
  start: string
  end: string
}

export interface DiscoveryWindow {
  start: string
  end: string
}

export const SERVICE_NAME_PATTERN = /^[a-zA-Z0-9._:-]{1,128}$/

export function isValidServiceName(service: string): boolean {
  return SERVICE_NAME_PATTERN.test(service)
}

export function createDefaultDiscoveryWindow(hours = 1): DiscoveryWindow {
  const endMs = Date.now()
  const startMs = endMs - hours * 3600_000
  return {
    start: new Date(startMs).toISOString(),
    end: new Date(endMs).toISOString(),
  }
}

export function normalizeDiscoveryWindow(start?: string, end?: string): DiscoveryWindow | null {
  if (!start || !end) return null
  const lower = Date.parse(start)
  const upper = Date.parse(end)
  if (!Number.isFinite(lower) || !Number.isFinite(upper) || upper <= lower || upper - lower > 86400000) {
    return null
  }
  return {
    start: new Date(lower).toISOString(),
    end: new Date(upper).toISOString(),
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
