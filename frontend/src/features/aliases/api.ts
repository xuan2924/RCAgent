import { api, json, queryParams } from '../../shared/api/client'
import type { components } from '../../shared/api/generated/schema'

export type ServiceAliasRow = components['schemas']['ServiceAliasRequest']
export type DomainRow = components['schemas']['CreateRequest']

function put(body: unknown): RequestInit {
  return { ...json(body), method: 'PUT' }
}

export const aliases = {
  list: (domainId?: string, signal?: AbortSignal) => {
    const query = queryParams({ domainId }).toString()
    return api<ServiceAliasRow[]>(`/service-aliases${query ? `?${query}` : ''}`, { signal })
  },
  create: (row: ServiceAliasRow) => api<void>('/service-aliases', json(row)),
  update: (row: ServiceAliasRow) => api<void>('/service-aliases', put(row)),
  remove: (row: Pick<ServiceAliasRow, 'alias' | 'sourceSystem' | 'domainId'>) =>
    api<void>(`/service-aliases?${queryParams({ alias: row.alias, sourceSystem: row.sourceSystem, domainId: row.domainId })}`, { method: 'DELETE' }),
}

export const domains = {
  list: (signal?: AbortSignal) => api<DomainRow[]>('/domains', { signal }),
  create: (row: DomainRow) => api<void>('/domains', json(row)),
  update: (row: DomainRow) => api<void>(`/domains/${encodeURIComponent(row.id)}`, put({ name: row.name })),
  remove: (id: string) => api<void>(`/domains/${encodeURIComponent(id)}`, { method: 'DELETE' }),
}
