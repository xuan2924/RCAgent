import type { components } from '../../../shared/api/generated/schema'
import { api, json } from '../../../shared/api/client'

type Schemas = components['schemas']

/** Generated contract with required Java record fields; nullable Java strings stay nullable at runtime. */
export type EmbeddingSettings = Required<Schemas['EmbeddingSettings']>
export type EmbeddingCounts = Required<Schemas['EmbeddingCounts']>
export type EmbeddingIndexer = Omit<Required<Schemas['EmbeddingIndexer']>, 'lastErrorCode' | 'lastRunAt'> & {
  lastErrorCode: string | null
  lastRunAt: string | null
}
export type EmbeddingStatus = Omit<Required<Schemas['EmbeddingStatus']>, 'settings' | 'counts' | 'indexer'> & {
  settings: EmbeddingSettings
  counts: EmbeddingCounts
  indexer: EmbeddingIndexer
}
export type EmbeddingUpdate = Required<Schemas['EmbeddingUpdate']>

export const embedding = {
  status: (signal?: AbortSignal) => api<EmbeddingStatus>('/knowledge/embedding', { signal }),
  configure: (input: EmbeddingUpdate) => api<EmbeddingStatus>('/knowledge/embedding', { ...json(input), method: 'PUT' }),
}
