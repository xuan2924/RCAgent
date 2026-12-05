import { api, json } from '../../shared/api/client'
import type { components } from '../../shared/api/generated/schema'

export type KnowledgeEntry = components['schemas']['KnowledgeEntry']
export type KnowledgeWrite = components['schemas']['KnowledgeWrite']
export type KnowledgePage = components['schemas']['KnowledgePage']
export type KnowledgeConfirmation = components['schemas']['KnowledgeConfirmation']
export type KnowledgeReportImport = components['schemas']['KnowledgeReportImport']

export const knowledge = {
  list: (query: string, offset: number, signal?: AbortSignal) => api<KnowledgePage>(`/knowledge?${new URLSearchParams({ query, offset: String(offset) })}`, { signal }),
  create: (input: KnowledgeWrite) => api<KnowledgeEntry>('/knowledge', json(input)),
  update: (id: string, input: KnowledgeWrite) => api<KnowledgeEntry>(`/knowledge/${encodeURIComponent(id)}`, { ...json(input), method: 'PUT' }),
  remove: (id: string, version: number, confirmed: boolean) => api<void>(`/knowledge/${encodeURIComponent(id)}`, { ...json({ version, confirmed } satisfies KnowledgeConfirmation), method: 'DELETE' }),
  report: (task: string, runId: string, title: string, confirmed: boolean) => api<KnowledgeEntry>(`/knowledge/reports/${encodeURIComponent(task)}`, json({ runId, title, confirmed } satisfies KnowledgeReportImport)),
}
