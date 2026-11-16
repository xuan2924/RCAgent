import { api, json } from './client'
export interface EmbeddingSettings { version: number; enabled: boolean; model: string; dimensions: number; minimumScore: number; providerIdentity: string }
export interface EmbeddingStatus { settings: EmbeddingSettings; keyConfigured: boolean; providerMatches: boolean; counts: { pending: number; indexing: number; ready: number; failed: number } }
export interface EmbeddingUpdate { version: number; enabled: boolean; model: string; dimensions: number; minimumScore: number; confirmed: boolean }
export interface EmbeddingConfirmation { version: number; confirmed: boolean }
export interface IndexResult { state: 'READY' | 'STALE' | 'NO_PENDING'; entryId: string | null }
export const embedding = {
  status: () => api<EmbeddingStatus>('/knowledge/embedding'),
  configure: (input: EmbeddingUpdate) => api<EmbeddingStatus>('/knowledge/embedding', { ...json(input), method: 'PUT' }),
  index: (input: EmbeddingConfirmation) => api<IndexResult>('/knowledge/embedding/index-next', json(input)),
  retry: (input: EmbeddingConfirmation) => api<void>('/knowledge/embedding/retry-failed', json(input)),
}
