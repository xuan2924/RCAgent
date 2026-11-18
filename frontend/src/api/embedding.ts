import { api, json } from './client'

export interface EmbeddingSettings { version: number; enabled: boolean; model: string; dimensions: number; minimumScore: number; providerIdentity: string }
export interface EmbeddingStatus { settings: EmbeddingSettings; keyConfigured: boolean; providerMatches: boolean; executionState: 'IDLE' | 'PROCESSING' | 'RETRY_REQUIRED'; counts: { pending: number; indexing: number; ready: number; failed: number } }
export interface EmbeddingUpdate { version: number; enabled: boolean; model: string; dimensions: number; minimumScore: number; confirmed: boolean }
export interface EmbeddingConfirmation { version: number; confirmed: boolean }
export interface EmbeddingIndexRequest extends EmbeddingConfirmation { requestId: string }
export type IndexResultState = 'READY' | 'STALE' | 'NO_PENDING' | 'RUNNING' | 'RETRY_REQUIRED' | 'UNCERTAIN' | 'FAILED' | 'PROCESSING'
export interface IndexResult { state: IndexResultState; entryId: string | null }

export const embedding = {
  status: () => api<EmbeddingStatus>('/knowledge/embedding'),
  requestStatus: (requestId: string) => api<IndexResult>(`/knowledge/embedding/requests/${encodeURIComponent(requestId)}`),
  configure: (input: EmbeddingUpdate) => api<EmbeddingStatus>('/knowledge/embedding', { ...json(input), method: 'PUT' }),
  index: (input: EmbeddingIndexRequest) => api<IndexResult>('/knowledge/embedding/index-next', json(input)),
  retry: (input: EmbeddingConfirmation) => api<void>('/knowledge/embedding/retry-failed', json(input)),
}
