import { api, json } from './client'
export interface KnowledgeEntry {
  id: string; title: string; content: string; source: string; version: number
  reportTask: string | null; reportRun: string | null; createdBy: string; updatedBy: string; createdAt: string; updatedAt: string
}
export interface KnowledgeWrite { title: string; content: string; source: string; version: number | null; confirmed: boolean }
export interface KnowledgePage { entries: KnowledgeEntry[]; nextOffset: number | null; hasMore: boolean }
export const knowledge = {
  list: (query: string, offset: number) => api<KnowledgePage>(`/knowledge?${new URLSearchParams({ query, offset: String(offset) })}`),
  create: (input: KnowledgeWrite) => api<KnowledgeEntry>('/knowledge', json(input)),
  update: (id: string, input: KnowledgeWrite) => api<KnowledgeEntry>(`/knowledge/${encodeURIComponent(id)}`, { ...json(input), method: 'PUT' }),
  remove: (id: string, version: number, confirmed: boolean) => api<void>(`/knowledge/${encodeURIComponent(id)}`, { ...json({ version, confirmed }), method: 'DELETE' }),
  report: (task: string, runId: string, title: string, confirmed: boolean) => api<KnowledgeEntry>(`/knowledge/reports/${encodeURIComponent(task)}`, json({ runId, title, confirmed })),
}
