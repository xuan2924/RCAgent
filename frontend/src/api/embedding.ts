import { api, json } from './client'
import type { components } from './generated/schema'

export type EmbeddingSettings = components['schemas']['EmbeddingSettings']
export type EmbeddingStatus = components['schemas']['EmbeddingStatus']
export type EmbeddingUpdate = components['schemas']['EmbeddingUpdate']
export type EmbeddingConfirmation = components['schemas']['EmbeddingConfirmation']
export type EmbeddingIndexRequest = components['schemas']['EmbeddingIndexRequest']
export type IndexResult = components['schemas']['EmbeddingIndexResult']
/** UI state machine labels; the wire value remains a plain string per the generated contract. */
export type IndexResultState = 'READY' | 'STALE' | 'NO_PENDING' | 'RUNNING' | 'RETRY_REQUIRED' | 'UNCERTAIN' | 'FAILED' | 'PROCESSING'

export const embedding = {
  status: (signal?: AbortSignal) => api<EmbeddingStatus>('/knowledge/embedding', { signal }),
  requestStatus: (requestId: string, signal?: AbortSignal) => api<IndexResult>(`/knowledge/embedding/requests/${encodeURIComponent(requestId)}`, { signal }),
  configure: (input: EmbeddingUpdate) => api<EmbeddingStatus>('/knowledge/embedding', { ...json(input), method: 'PUT' }),
  index: (input: EmbeddingIndexRequest) => api<IndexResult>('/knowledge/embedding/index-next', json(input)),
  retry: (input: EmbeddingConfirmation) => api<void>('/knowledge/embedding/retry-failed', json(input)),
}
