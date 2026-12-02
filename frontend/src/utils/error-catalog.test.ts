import { expect, it } from 'vitest'
import { describeKnowledgeDegraded, describeTaskFailure } from './error-catalog'

it('translates internal backend failure codes into actionable Chinese titles while keeping code', () => {
  const guide = describeTaskFailure('FAILED', 'REPORT_OBSERVATION_REFERENCE_INVALID')
  expect(guide).not.toBeNull()
  expect(guide!.title).toContain('缺少有效的观测数据引用')
  expect(guide!.code).toBe('REPORT_OBSERVATION_REFERENCE_INVALID')
  expect(guide!.hint).toContain('INGESTION_LAGGING')
})

it('maps embedding degradation codes to human-readable Chinese explanations', () => {
  expect(describeKnowledgeDegraded('EMBEDDING_NOT_CONFIGURED')).toContain('关键词检索')
  expect(describeKnowledgeDegraded('KNOWLEDGE_INDEX_NOT_READY')).toContain('尚未就绪')
})
