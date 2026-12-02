import { api, json, queryParams } from './client'
import type { components } from './generated/schema'

export type ServiceAliasRow = components['schemas']['ServiceAliasRequest']
export type DomainRow = components['schemas']['CreateRequest']

function put(body: unknown): RequestInit {
  return { ...json(body), method: 'PUT' }
}

export const aliases = {
  list: (domainId?: string) => {
    const query = queryParams({ domainId }).toString()
    return api<ServiceAliasRow[]>(`/service-aliases${query ? `?${query}` : ''}`)
  },
  create: (row: ServiceAliasRow) => api<void>('/service-aliases', json(row)),
  update: (row: ServiceAliasRow) => api<void>('/service-aliases', put(row)),
  remove: (alias: string) => api<void>(`/service-aliases?${queryParams({ alias })}`, { method: 'DELETE' }),
}

export const domains = {
  list: () => api<DomainRow[]>('/domains'),
  create: (row: DomainRow) => api<void>('/domains', json(row)),
  update: (row: DomainRow) => api<void>(`/domains/${encodeURIComponent(row.id)}`, put({ name: row.name })),
  remove: (id: string) => api<void>(`/domains/${encodeURIComponent(id)}`, { method: 'DELETE' }),
}
